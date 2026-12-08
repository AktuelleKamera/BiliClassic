package tv.biliclassic.util;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;

/** Structural EOF checks for encoded images. Older decoders can return partial bitmaps. */
public final class CompleteImageFile {
    private CompleteImageFile() {}

    public static boolean check(File file) {
        if (file == null || !file.isFile()) return false;
        RandomAccessFile input = null;
        try {
            input = new RandomAccessFile(file, "r");
            long length = input.length();
            if (length < 4) return false;
            int head = input.readInt();
            if ((head >>> 16) == 0xffd8) return checkJpeg(file);
            if (head == 0x89504e47 && input.readInt() == 0x0d0a1a0a) return checkPng(input, length);
            if (head == 0x47494638) return checkGif(input, length);
            if (head == 0x52494646) return checkWebP(input, length);
            if (head >>> 16 == 0x424d) {
                input.seek(2);
                return readLittleEndianSize(input) == length; // BMP file header
            }
            if (length >= 8 && input.readInt() == 0x66747970) return checkIsoImage(input, length, head); // ftyp
            if (head >>> 16 == 0) return checkWbmp(input, length);
            return false;
        } catch (IOException e) {
            return false;
        } finally {
            if (input != null) {
                try { input.close(); } catch (IOException ignored) {}
            }
        }
    }

    private static boolean checkWbmp(RandomAccessFile in, long length) throws IOException {
        in.seek(2); // Type 0 and fixed header 0.
        int width = readWbmpSize(in);
        int height = readWbmpSize(in);
        return width > 0 && height > 0 && ((width + 7L) / 8) * height == length - in.getFilePointer();
    }

    private static int readWbmpSize(RandomAccessFile in) throws IOException {
        int size = 0;
        for (int i = 0; i < 4; i++) {
            int b = in.readUnsignedByte();
            size = (size << 7) | (b & 127);
            if (b < 128) return size;
        }
        return 0;
    }

    private static boolean checkIsoImage(RandomAccessFile in, long length, int head) throws IOException {
        long brandEnd = head & 0xffffffffL;
        if (brandEnd < 16 || brandEnd > length || (brandEnd & 3) != 0) return false;
        boolean imageBrand = isIsoImageBrand(in.readInt());
        in.readInt(); // minor version
        while (!imageBrand && in.getFilePointer() < brandEnd) imageBrand = isIsoImageBrand(in.readInt());
        if (!imageBrand) return false;
        in.seek(brandEnd);
        boolean sawData = false;
        while (length - in.getFilePointer() >= 8) {
            long start = in.getFilePointer();
            long size = in.readInt() & 0xffffffffL;
            int type = in.readInt();
            if (size == 1) size = in.readLong();
            long header = in.getFilePointer() - start;
            if (size < header || size > length - start) return false;
            if (type == 0x6d646174 && size > header) sawData = true; // mdat
            in.seek(start + size);
        }
        return sawData && in.getFilePointer() == length;
    }

    private static boolean isIsoImageBrand(int brand) {
        return brand == 0x61766966 || brand == 0x61766973 // avif, avis
                || brand == 0x68656963 || brand == 0x68656978 // heic, heix
                || brand == 0x6d696631 || brand == 0x6d736631; // mif1, msf1
    }

    private static boolean checkJpeg(File file) throws IOException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file)));
        try {
            if (in.readUnsignedShort() != 0xffd8) return false;
            boolean inScan = false;
            boolean sawScan = false;
            while (true) {
                int b = in.readUnsignedByte();
                if (b != 0xff) {
                    if (!inScan) return false;
                    continue;
                }
                int marker;
                do { marker = in.readUnsignedByte(); } while (marker == 0xff);
                if (inScan && (marker == 0 || (marker >= 0xd0 && marker <= 0xd7))) continue;
                if (marker == 0xd9) return sawScan;
                if (marker == 0x01) continue;
                if (marker == 0 || (marker >= 0xd0 && marker <= 0xd8)) return false;
                int length = in.readUnsignedShort();
                if (length < 2 || in.skipBytes(length - 2) != length - 2) return false;
                // APP/COM payloads can contain embedded JPEG markers; only a real EOI counts.
                inScan = marker == 0xda || (inScan && marker == 0xdc);
                sawScan |= marker == 0xda;
            }
        } finally {
            in.close();
        }
    }

    private static boolean checkPng(RandomAccessFile in, long length) throws IOException {
        boolean sawImageData = false;
        while (length - in.getFilePointer() >= 12) {
            long size = in.readInt() & 0xffffffffL;
            int type = in.readInt();
            long data = in.getFilePointer();
            if (size > length - data - 4) return false;
            if (type == 0x49454e44) { // IEND
                return sawImageData && size == 0 && in.readInt() == 0xae426082;
            }
            if (type == 0x49444154) sawImageData = true; // IDAT
            in.seek(data + size + 4);
        }
        return false;
    }

    private static boolean checkGif(RandomAccessFile in, long length) throws IOException {
        int version = in.readUnsignedShort();
        if (version != 0x3761 && version != 0x3961) return false; // GIF87a / GIF89a
        in.seek(10);
        int flags = in.readUnsignedByte();
        in.seek(13 + gifColorTableBytes(flags));
        boolean sawImage = false;
        while (in.getFilePointer() < length) {
            switch (in.readUnsignedByte()) {
                case 0x3b: return sawImage;
                case 0x21: // extension
                    in.readUnsignedByte();
                    break;
                case 0x2c: // image descriptor
                    in.seek(in.getFilePointer() + 8);
                    flags = in.readUnsignedByte();
                    in.seek(in.getFilePointer() + gifColorTableBytes(flags));
                    in.readUnsignedByte(); // LZW code size
                    sawImage = true;
                    break;
                default: return false;
            }
            int block;
            while ((block = in.readUnsignedByte()) != 0) {
                long end = in.getFilePointer() + block;
                if (end >= length) return false;
                in.seek(end);
            }
        }
        return false;
    }

    private static int gifColorTableBytes(int flags) {
        return (flags & 0x80) == 0 ? 0 : 3 * (2 << (flags & 7));
    }

    private static boolean checkWebP(RandomAccessFile in, long length) throws IOException {
        if (readLittleEndianSize(in) + 8 != length || in.readInt() != 0x57454250) return false;
        boolean sawImage = false;
        while (length - in.getFilePointer() >= 8) {
            int type = in.readInt();
            long size = readLittleEndianSize(in);
            long padded = size + (size & 1);
            long data = in.getFilePointer();
            if (padded > length - data) return false;
            if (size > 0 && (type == 0x56503820 || type == 0x5650384c || type == 0x414e4d46)) {
                sawImage = true; // VP8, VP8L or an animation frame
            }
            in.seek(data + padded);
        }
        return sawImage && in.getFilePointer() == length;
    }

    private static long readLittleEndianSize(RandomAccessFile in) throws IOException {
        return (long) in.readUnsignedByte() | ((long) in.readUnsignedByte() << 8)
                | ((long) in.readUnsignedByte() << 16) | ((long) in.readUnsignedByte() << 24);
    }
}
