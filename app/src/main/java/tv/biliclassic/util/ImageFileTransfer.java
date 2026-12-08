package tv.biliclassic.util;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;

/** Writes an encoded image to a private temporary file and returns it only if complete. */
public final class ImageFileTransfer {
    public static final int MAX_IMAGE_BYTES = 64 * 1024 * 1024;

    private ImageFileTransfer() {}

    /** Caller requests identity encoding and owns the returned file and the connection. */
    public static File receive(HttpURLConnection conn, File directory, int maxBytes) throws IOException {
        int status = conn.getResponseCode();
        if (status != HttpURLConnection.HTTP_OK || conn.getHeaderField("Content-Range") != null) {
            return null;
        }
        String encoding = conn.getHeaderField("Content-Encoding");
        if (encoding != null && !"identity".equalsIgnoreCase(encoding.trim())) return null;
        long expected = -1;
        String length = conn.getHeaderField("Content-Length");
        if (length != null) {
            try {
                expected = Long.parseLong(length.trim());
            } catch (NumberFormatException e) {
                return null;
            }
            if (expected <= 0 || expected > maxBytes) return null;
        }
        return copy(conn.getInputStream(), directory, expected, maxBytes);
    }

    /** Consumes and closes the stream, including on validation failure. */
    public static File copy(InputStream in, File directory, long expected, int maxBytes) throws IOException {
        if (in == null) return null;
        File file = null;
        boolean keep = false;
        try {
            file = File.createTempFile("image_", ".tmp", directory);
            long total = 0;
            FileOutputStream out = new FileOutputStream(file);
            try {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = in.read(buffer)) != -1) {
                    total += count;
                    if (total > maxBytes || (expected >= 0 && total > expected)) return null;
                    out.write(buffer, 0, count);
                }
            } finally {
                out.close();
            }
            keep = (expected < 0 || total == expected) && CompleteImageFile.check(file);
            return keep ? file : null;
        } finally {
            try { in.close(); } catch (IOException ignored) {}
            if (!keep && file != null) file.delete();
        }
    }
}
