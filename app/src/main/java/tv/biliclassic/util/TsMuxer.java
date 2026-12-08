package tv.biliclassic.util;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Minimal CMAF (fragmented MP4) -> MPEG-TS transmuxer, ported from the
 * nico_legacy project (https://github.com/NtXp/nico_legacy, MIT License,
 * Copyright (c) NtXp). See LICENSE entry in this project's docs.
 *
 * Parses the init segment (moov) for codec config, parses each media
 * segment's moof for sample tables, and writes an MPEG-TS stream
 * (H.264 Annex B + AAC ADTS) that old Android MediaPlayer builds can play.
 * Pure Java, no native code, API 3 safe.
 */
public class TsMuxer {

    // ---------- parsed init info ----------
    public static class TrackInfo {
        public boolean video;
        public int timescale = 1;
        // video
        public byte[] sps, pps;
        public int nalLengthSize = 4;
        public int width, height, profile; // parsed from SPS (0 when unknown)
        // audio
        public int aacObjectType = 2; // AAC LC
        public int aacSampleRateIndex = 4;
        public int aacChannels = 2;
        public int sampleRate = 44100;
    }

    public static class Sample {
        public long dts;       // track timescale units
        public long cto;
        public int size;
        public int offset;     // absolute offset of sample data inside the segment byte[]
        public boolean key;
    }

    public static class SegmentSamples {
        public List<Sample> samples = new ArrayList<Sample>();
        /** Source bytes of the segment these samples came from. */
        byte[] segmentBytes;

        public void attach(byte[] seg) { segmentBytes = seg; }
        byte[] currentSegment() { return segmentBytes; }

        /** Consume the front sample (after writeVideo/AudioSample used it). */
        public void popFront() {
            samples.remove(0);
        }

        public boolean isEmpty() {
            return samples.isEmpty();
        }
    }

    // ---------- byte helpers ----------
    static int u8(byte[] b, int o) { return b[o] & 0xFF; }
    static int u16(byte[] b, int o) { return ((b[o] & 0xFF) << 8) | (b[o + 1] & 0xFF); }
    static long u32(byte[] b, int o) {
        return ((long) (b[o] & 0xFF) << 24) | ((b[o + 1] & 0xFF) << 16) | ((b[o + 2] & 0xFF) << 8) | (b[o + 3] & 0xFF);
    }
    static long u64(byte[] b, int o) { return (u32(b, o) << 32) | u32(b, o + 4); }
    static String type(byte[] b, int o) {
        // String(byte[],int,int,String) is API 1; the Charset overload is API 9+.
        try {
            return new String(b, o, 4, "US-ASCII");
        } catch (java.io.UnsupportedEncodingException e) {
            return new String(b, o, 4);
        }
    }
    static int boxHeader(byte[] b, int off) { return (u32(b, off) == 1) ? 16 : 8; }
    static long boxSize(byte[] b, int off, int limit) {
        long s = u32(b, off);
        if (s == 1) return u64(b, off + 8);
        if (s == 0) return limit - off;
        return s;
    }
    /** Find a direct child box of the given type within [start,end). Returns offset or -1. */
    static int findChild(byte[] b, int start, int end, String wanted) {
        int off = start;
        while (off + 8 <= end) {
            long size = boxSize(b, off, end);
            if (size < 8) break;
            if (type(b, off + 4).equals(wanted)) return off;
            off += (int) size;
        }
        return -1;
    }
    /** Find a box by path (e.g. moov/trak/mdia) from the top level. Returns offset or -1. */
    static int findPath(byte[] b, String... path) {
        int start = 0, end = b.length, off = -1;
        for (String p : path) {
            off = findChild(b, start, end, p);
            if (off < 0) return -1;
            int hdr = boxHeader(b, off);
            int parentEnd = end;
            start = off + hdr;
            end = off + (int) boxSize(b, off, parentEnd);
        }
        return off;
    }

    private static final int[] AAC_RATES = {96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350};

    /** Parse an init segment (ftyp+moov) into TrackInfo. */
    public static TrackInfo parseInit(byte[] init, boolean video) throws IOException {
        TrackInfo t = new TrackInfo();
        t.video = video;
        int mdhd = findPath(init, "moov", "trak", "mdia", "mdhd");
        if (mdhd < 0) throw new IOException("mdhd not found");
        int c = mdhd + boxHeader(init, mdhd);
        int version = u8(init, c);
        if (version == 1) t.timescale = (int) u32(init, c + 4 + 16);
        else t.timescale = (int) u32(init, c + 4 + 8);
        if (t.timescale <= 0) t.timescale = video ? 90000 : 44100;

        int stsd = findPath(init, "moov", "trak", "mdia", "minf", "stbl", "stsd");
        if (stsd < 0) throw new IOException("stsd not found");
        int sc = stsd + boxHeader(init, stsd);
        int entry = sc + 8; // version/flags(4) + entry_count(4)
        String codec = type(init, entry + 4);
        if (video) {
            if (!"avc1".equals(codec) && !"avc3".equals(codec))
                throw new IOException("unexpected video codec: " + codec);
            int childStart = entry + 8 + 78; // avc1 sample-entry body is 78 bytes
            int entryEnd = entry + (int) boxSize(init, entry, init.length);
            int avcc = findChild(init, childStart, entryEnd, "avcC");
            if (avcc < 0) throw new IOException("avcC not found");
            int a = avcc + boxHeader(init, avcc);
            t.nalLengthSize = (u8(init, a + 4) & 0x03) + 1;
            int p = a + 5;
            int numSps = u8(init, p++) & 0x1F;
            if (numSps > 0) {
                int len = u16(init, p); p += 2;
                t.sps = new byte[len];
                System.arraycopy(init, p, t.sps, 0, len);
                p += len;
            }
            int numPps = u8(init, p++);
            if (numPps > 0) {
                int len = u16(init, p); p += 2;
                t.pps = new byte[len];
                System.arraycopy(init, p, t.pps, 0, len);
            }
            if (t.sps == null || t.pps == null) throw new IOException("SPS/PPS missing");
            parseSps(t.sps, t);
        } else {
            int childStart = entry + 8 + 28; // mp4a sample-entry body (version 0)
            int entryEnd = entry + (int) boxSize(init, entry, init.length);
            int esds = findChild(init, childStart, entryEnd, "esds");
            if (esds < 0) throw new IOException("esds not found");
            parseEsds(init, esds + boxHeader(init, esds) + 4, entryEnd, t);
        }
        return t;
    }

    // ---------- minimal SPS parser (profile / dimensions, for diagnostics) ----------
    private static class BitReader {
        private final byte[] d;
        private int p;
        BitReader(byte[] d) { this.d = d; }
        int bit() { int v = (d[p >> 3] >> (7 - (p & 7))) & 1; p++; return v; }
        int bits(int n) { int v = 0; for (int i = 0; i < n; i++) v = (v << 1) | bit(); return v; }
        int ue() {
            int z = 0;
            while (bit() == 0) { z++; if (z > 30) return 0; }
            return (1 << z) - 1 + bits(z);
        }
        int se() { int v = ue(); return (v % 2 == 1) ? (v + 1) / 2 : -(v / 2); }
    }

    private static void parseSps(byte[] sps, TrackInfo t) {
        try {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            for (int i = 1; i < sps.length; i++) {
                if (i + 2 < sps.length && sps[i] == 0 && sps[i + 1] == 0 && sps[i + 2] == 3) {
                    o.write(0); o.write(0); i += 2;
                } else {
                    o.write(sps[i]);
                }
            }
            BitReader r = new BitReader(o.toByteArray());
            t.profile = r.bits(8);
            r.bits(8); r.bits(8); // constraint flags, level
            r.ue(); // sps id
            if (t.profile == 100 || t.profile == 110 || t.profile == 122 || t.profile == 244
                    || t.profile == 44 || t.profile == 83 || t.profile == 86 || t.profile == 118
                    || t.profile == 128 || t.profile == 138 || t.profile == 139 || t.profile == 134
                    || t.profile == 135) {
                int chroma = r.ue();
                if (chroma == 3) r.bit();
                r.ue(); r.ue();
                r.bit();
                if (r.bit() != 0) {
                    int n = (chroma != 3) ? 8 : 12;
                    for (int i = 0; i < n; i++) {
                        if (r.bit() != 0) {
                            int cnt = (i < 6) ? 16 : 64;
                            for (int k = 0; k < cnt; k++) r.bits(8);
                        }
                    }
                }
            }
            r.ue(); // log2_max_frame_num
            int poc = r.ue();
            if (poc == 0) r.ue();
            else if (poc == 1) { r.bit(); r.se(); r.se(); r.ue(); }
            r.ue(); // num_ref_frames
            r.bit();
            int wmb = r.ue() + 1;
            int hmap = r.ue() + 1;
            int frameMbs = r.bit();
            if (frameMbs == 0) r.bit();
            r.bit();
            int crop = r.bit();
            int cl = 0, cr = 0, ct = 0, cb = 0;
            if (crop != 0) { cl = r.ue(); cr = r.ue(); ct = r.ue(); cb = r.ue(); }
            t.width = wmb * 16 - (cl + cr) * 2;
            t.height = (2 - frameMbs) * hmap * 16 - (ct + cb) * 2;
        } catch (Exception ignored) {
            // dimensions stay 0; playback does not depend on them
        }
    }

    /** Scan the esds content for the 0x05 descriptor (AudioSpecificConfig).
     *  Descriptor lengths are varints (0x80 continuation bytes), e.g. the
     *  bilibili packager writes 4-byte lengths: 05 80 80 80 02 <ASC>. */
    private static void parseEsds(byte[] b, int start, int end, TrackInfo t) throws IOException {
        for (int q = start; q + 4 <= end; q++) {
            if (u8(b, q) != 0x05) continue;
            int len = 0, p = q + 1, nbytes = 0;
            while (p <= end && nbytes < 4) {
                int x = u8(b, p++);
                len = (len << 7) | (x & 0x7F);
                nbytes++;
                if ((x & 0x80) == 0) break;
            }
            if (len < 2 || p + 1 > end) continue;
            int b0 = u8(b, p), b1 = u8(b, p + 1);
            int aot = (b0 >> 3) & 0x1F;
            int srIdx = ((b0 & 0x07) << 1) | ((b1 >> 7) & 0x01);
            int ch = (b1 >> 3) & 0x0F;
            if ((aot == 1 || aot == 2 || aot == 5 || aot == 29) && srIdx < AAC_RATES.length && ch >= 1 && ch <= 7) {
                t.aacObjectType = aot;
                t.aacSampleRateIndex = srIdx;
                t.aacChannels = ch;
                t.sampleRate = AAC_RATES[srIdx];
                return;
            }
        }
        throw new IOException("AudioSpecificConfig not found");
    }

    /** Parse a media segment's moof into a sample table. */
    public static SegmentSamples parseSegment(byte[] seg) throws IOException {
        SegmentSamples out = new SegmentSamples();
        int moof = findChild(seg, 0, seg.length, "moof");
        if (moof < 0) throw new IOException("moof not found");
        int moofEnd = moof + (int) boxSize(seg, moof, seg.length);
        int traf = findChild(seg, moof + boxHeader(seg, moof), moofEnd, "traf");
        if (traf < 0) throw new IOException("traf not found");
        int trafEnd = traf + (int) boxSize(seg, traf, seg.length);
        int trafContent = traf + boxHeader(seg, traf);

        long baseDts = -1;
        long defaultDuration = 0, defaultSize = 0, defaultFlags = 0;

        int tfhd = findChild(seg, trafContent, trafEnd, "tfhd");
        if (tfhd >= 0) {
            int c = tfhd + boxHeader(seg, tfhd);
            long flags = u32(seg, c) & 0xFFFFFF;
            int p = c + 4 + 4; // version/flags + track_ID
            if ((flags & 0x000001) != 0) p += 8;
            if ((flags & 0x000002) != 0) p += 4;
            if ((flags & 0x000008) != 0) { defaultDuration = u32(seg, p); p += 4; }
            if ((flags & 0x000010) != 0) { defaultSize = u32(seg, p); p += 4; }
            if ((flags & 0x000020) != 0) { defaultFlags = u32(seg, p); p += 4; }
        }
        int tfdt = findChild(seg, trafContent, trafEnd, "tfdt");
        if (tfdt >= 0) {
            int c = tfdt + boxHeader(seg, tfdt);
            baseDts = (u8(seg, c) == 1) ? u64(seg, c + 4) : u32(seg, c + 4);
        }

        long runningDts = (baseDts >= 0) ? baseDts : 0;
        int trunOff = trafContent;
        while (true) {
            int trun = findChild(seg, trunOff, trafEnd, "trun");
            if (trun < 0) break;
            int c = trun + boxHeader(seg, trun);
            int version = u8(seg, c);
            long flags = u32(seg, c) & 0xFFFFFF;
            long sampleCount = u32(seg, c + 4);
            int p = c + 8;
            long dataOffset = 0;
            long firstSampleFlags = -1;
            if ((flags & 0x000001) != 0) { dataOffset = (int) u32(seg, p); p += 4; }
            if ((flags & 0x000004) != 0) { firstSampleFlags = u32(seg, p); p += 4; }
            boolean hasDur = (flags & 0x000100) != 0;
            boolean hasSize = (flags & 0x000200) != 0;
            boolean hasFlags = (flags & 0x000400) != 0;
            boolean hasCto = (flags & 0x000800) != 0;
            long sampleDataPos = moof + dataOffset; // default-base-is-moof
            for (int i = 0; i < sampleCount; i++) {
                long dur = defaultDuration, size = defaultSize, sflags = defaultFlags, cto = 0;
                if (hasDur) { dur = u32(seg, p); p += 4; }
                if (hasSize) { size = u32(seg, p); p += 4; }
                if (hasFlags) { sflags = u32(seg, p); p += 4; }
                if (hasCto) { cto = (version == 1) ? (int) u32(seg, p) : u32(seg, p); p += 4; }
                if (i == 0 && firstSampleFlags >= 0) sflags = firstSampleFlags;
                Sample s = new Sample();
                s.dts = runningDts;
                s.cto = cto;
                s.size = (int) size;
                s.offset = (int) sampleDataPos;
                s.key = ((sflags >> 16) & 0x1) == 0; // sample_is_non_sync_sample bit clear = keyframe
                out.samples.add(s);
                sampleDataPos += size;
                runningDts += dur;
            }
            trunOff = trun + (int) boxSize(seg, trun, seg.length);
        }
        if (out.samples.isEmpty()) throw new IOException("no samples in segment");
        return out;
    }

    // ---------- TS writer ----------

    private static final int PID_PAT = 0x0000;
    private static final int PID_PMT = 0x1000;
    private static final int PID_VIDEO = 0x0100;
    private static final int PID_AUDIO = 0x0101;

    private final OutputStream out;
    private final TrackInfo videoInfo, audioInfo;
    private final int[] continuity = new int[8192];
    private long videoBaseDts = -1, audioBaseDts = -1;
    /** samples written so far (per track), used to keep PTS monotonic after seek */
    private long videoBaseWallOffsetMs = 0, audioBaseWallOffsetMs = 0;
    /** presentation offset applied to every subsequent video PTS (90k units) */
    private long videoPtsOffset90k = 0;
    private long audioPtsOffset90k = 0;

    public TsMuxer(OutputStream out, TrackInfo videoInfo, TrackInfo audioInfo) {
        this.out = out;
        this.videoInfo = videoInfo;
        this.audioInfo = audioInfo;
    }

    /**
     * Per-connection PTS/PCR offset in 90k units. Set before the first sample
     * so a seek-restart connection reports media time (seek target + elapsed)
     * instead of restarting near 0 — keeps extractor getCurrentPosition(),
     * bitrate estimation and subtitle/danmaku timelines correct after seeks.
     */
    public void setPtsOffsets(long videoOffset90k, long audioOffset90k) {
        this.videoPtsOffset90k = videoOffset90k;
        this.audioPtsOffset90k = audioOffset90k;
    }

    private static final int[] CRC_TABLE = new int[256];
    static {
        for (int i = 0; i < 256; i++) {
            int c = i << 24;
            for (int j = 0; j < 8; j++) c = ((c & 0x80000000) != 0) ? ((c << 1) ^ 0x04C11DB7) : (c << 1);
            CRC_TABLE[i] = c;
        }
    }
    static int crc32Mpeg(byte[] b, int off, int len) {
        int crc = 0xFFFFFFFF;
        for (int i = 0; i < len; i++) crc = (crc << 8) ^ CRC_TABLE[((crc >>> 24) ^ (b[off + i] & 0xFF)) & 0xFF];
        return crc;
    }

    /** Packetize one complete PES onto pid. First packet may carry PCR (video). */
    private void writePes(int pid, byte[] pes, boolean withPcr, long pcrBase) throws IOException {
        int off = 0;
        boolean first = true;
        while (true) {
            int remaining = pes.length - off;
            boolean pcr = first && withPcr;
            boolean last = remaining <= (pcr ? 176 : 184);
            int take, afl;
            boolean adaptation;
            if (!last) {
                take = pcr ? 176 : 184;
                adaptation = pcr;
                afl = pcr ? 7 : 0;
            } else {
                take = remaining;
                if (pcr) { adaptation = true; afl = 183 - take; }
                else if (take == 184) { adaptation = false; afl = 0; }
                else { adaptation = true; afl = 183 - take; }
            }
            byte[] pkt = new byte[188];
            pkt[0] = 0x47;
            pkt[1] = (byte) ((first ? 0x40 : 0x00) | ((pid >> 8) & 0x1F));
            pkt[2] = (byte) (pid & 0xFF);
            pkt[3] = (byte) (((adaptation ? 3 : 1) << 4) | (continuity[pid] & 0x0F));
            continuity[pid] = (continuity[pid] + 1) & 0x0F;
            int pos = 4;
            if (adaptation) {
                pkt[pos++] = (byte) afl;
                if (afl > 0) {
                    pkt[pos++] = (byte) (pcr ? 0x10 : 0x00); // adaptation flags (PCR flag)
                    if (pcr) {
                        long base = pcrBase & 0x1FFFFFFFFL;
                        pkt[pos++] = (byte) (base >> 25);
                        pkt[pos++] = (byte) (base >> 17);
                        pkt[pos++] = (byte) (base >> 9);
                        pkt[pos++] = (byte) (base >> 1);
                        pkt[pos++] = (byte) (((base & 0x1) << 7) | 0x7E);
                        pkt[pos++] = 0;
                    }
                    pos = 5 + afl; // remaining adaptation bytes are stuffing (zeros)
                }
            }
            if (take > 0) {
                System.arraycopy(pes, off, pkt, pos, take);
                off += take;
            }
            out.write(pkt);
            first = false;
            if (last) break;
        }
    }

    private static byte[] buildSection(byte[] body) {
        int crc = crc32Mpeg(body, 0, body.length);
        byte[] r = new byte[body.length + 4];
        System.arraycopy(body, 0, r, 0, body.length);
        r[body.length] = (byte) (crc >> 24);
        r[body.length + 1] = (byte) (crc >> 16);
        r[body.length + 2] = (byte) (crc >> 8);
        r[body.length + 3] = (byte) crc;
        return r;
    }

    static byte[] concat(byte[] a, byte[] b) {
        byte[] r = new byte[a.length + b.length];
        System.arraycopy(a, 0, r, 0, a.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    public void writeTables() throws IOException {
        // PAT: section_length = 9 (after-length fixed fields + one program entry) + 4 (CRC) = 13
        ByteArrayOutputStream patBody = new ByteArrayOutputStream();
        patBody.write(0x00); // table id
        int patSectionLen = 13;
        patBody.write(0xB0 | ((patSectionLen >> 8) & 0x0F));
        patBody.write(patSectionLen & 0xFF);
        patBody.write(0x00); patBody.write(0x01); // ts id
        patBody.write(0xC1); // version 0, current
        patBody.write(0x00); patBody.write(0x00);
        patBody.write(0x00); patBody.write(0x01); // program 1
        patBody.write(0xE0 | ((PID_PMT >> 8) & 0x1F)); patBody.write(PID_PMT & 0xFF);
        writePes(PID_PAT, concat(new byte[]{0x00}, buildSection(patBody.toByteArray())), false, 0);

        // PMT: after-length bytes: prog#(2)+ver(1)+sec(1)+last(1)+pcr(2)+proginfo(2)=9,
        // streams 5 each, CRC 4. Omit the audio entry when audioInfo == null
        // (video-only fallback keeps old extractors from waiting on a dead PID).
        boolean hasAudio = (audioInfo != null);
        int pmtSectionLen = 9 + (hasAudio ? 10 : 5) + 4;
        ByteArrayOutputStream pmtBody = new ByteArrayOutputStream();
        pmtBody.write(0x02);
        pmtBody.write(0xB0 | ((pmtSectionLen >> 8) & 0x0F));
        pmtBody.write(pmtSectionLen & 0xFF);
        pmtBody.write(0x00); pmtBody.write(0x01);
        pmtBody.write(0xC1);
        pmtBody.write(0x00); pmtBody.write(0x00);
        pmtBody.write(0xE0 | ((PID_VIDEO >> 8) & 0x1F)); pmtBody.write(PID_VIDEO & 0xFF); // PCR PID = video
        pmtBody.write(0xF0); pmtBody.write(0x00);
        pmtBody.write(0x1B); // H.264
        pmtBody.write(0xE0 | ((PID_VIDEO >> 8) & 0x1F)); pmtBody.write(PID_VIDEO & 0xFF);
        pmtBody.write(0xF0); pmtBody.write(0x00);
        if (hasAudio) {
            pmtBody.write(0x0F); // AAC (ADTS)
            pmtBody.write(0xE0 | ((PID_AUDIO >> 8) & 0x1F)); pmtBody.write(PID_AUDIO & 0xFF);
            pmtBody.write(0xF0); pmtBody.write(0x00);
        }
        writePes(PID_PMT, concat(new byte[]{0x00}, buildSection(pmtBody.toByteArray())), false, 0);
    }

    private static void writePts(ByteArrayOutputStream o, int prefix, long pts) {
        o.write((prefix << 4) | (((int) (pts >> 30) & 0x07) << 1) | 1);
        o.write((int) ((pts >> 22) & 0xFF));
        o.write((((int) (pts >> 15) & 0x7F) << 1) | 1);
        o.write((int) ((pts >> 7) & 0xFF));
        o.write((((int) pts & 0x7F) << 1) | 1);
    }

    private byte[] buildPes(int streamId, byte[] payload, boolean hasDts, long pts, long dts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(0); o.write(0); o.write(1);
        o.write(streamId);
        int pesLen = 0;
        if (streamId == 0xC0) {
            int total = 3 + (hasDts ? 10 : 5) + payload.length;
            pesLen = (total <= 0xFFFF) ? total : 0;
        }
        o.write((pesLen >> 8) & 0xFF); o.write(pesLen & 0xFF);
        o.write(0x80);
        o.write(hasDts ? 0xC0 : 0x80);
        o.write(hasDts ? 10 : 5);
        if (hasDts) { writePts(o, 3, pts); writePts(o, 1, dts); }
        else writePts(o, 2, pts);
        o.write(payload, 0, payload.length);
        return o.toByteArray();
    }

    private long to90k(long units, long baseUnits, int timescale) {
        return ((units - baseUnits) * 90000L) / timescale + 9000L; // +0.1s so first PTS > 0
    }

    public void writeVideoSampleFrom(TsMuxer.SegmentSamples seg) throws IOException {
        writeVideoSample(seg.currentSegment(), seg.samples.get(0));
    }

    public void writeAudioSampleFrom(TsMuxer.SegmentSamples seg) throws IOException {
        writeAudioSample(seg.currentSegment(), seg.samples.get(0));
    }

    public void writeVideoSample(byte[] seg, Sample s) throws IOException {
        if (videoBaseDts < 0) videoBaseDts = s.dts;
        long dts90 = to90k(s.dts, videoBaseDts, videoInfo.timescale) + videoPtsOffset90k;
        long pts90 = to90k(s.dts + s.cto, videoBaseDts, videoInfo.timescale) + videoPtsOffset90k;
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        if (s.key) {
            payload.write(new byte[]{0, 0, 0, 1, 0x09, (byte) 0xF0}); // AUD
            payload.write(new byte[]{0, 0, 0, 1});
            payload.write(videoInfo.sps, 0, videoInfo.sps.length);
            payload.write(new byte[]{0, 0, 0, 1});
            payload.write(videoInfo.pps, 0, videoInfo.pps.length);
        }
        int p = s.offset;
        int end = s.offset + s.size;
        while (p + videoInfo.nalLengthSize <= end) {
            long nalLen = 0;
            for (int i = 0; i < videoInfo.nalLengthSize; i++) nalLen = (nalLen << 8) | (seg[p + i] & 0xFF);
            p += videoInfo.nalLengthSize;
            if (nalLen <= 0 || p + nalLen > end) break;
            payload.write(new byte[]{0, 0, 0, 1});
            payload.write(seg, p, (int) nalLen);
            p += (int) nalLen;
        }
        byte[] pes = buildPes(0xE0, payload.toByteArray(), true, pts90, dts90);
        writePes(PID_VIDEO, pes, true, dts90);
    }

    public void writeAudioSample(byte[] seg, Sample s) throws IOException {
        if (audioBaseDts < 0) audioBaseDts = s.dts;
        long pts90 = to90k(s.dts, audioBaseDts, audioInfo.timescale) + audioPtsOffset90k;
        int frameLen = 7 + s.size;
        byte[] payload = new byte[frameLen];
        payload[0] = (byte) 0xFF;
        payload[1] = (byte) 0xF1; // sync, MPEG-4, layer 0, protection absent
        payload[2] = (byte) (((audioInfo.aacObjectType - 1) << 6) | (audioInfo.aacSampleRateIndex << 2) | (audioInfo.aacChannels >> 2));
        payload[3] = (byte) (((audioInfo.aacChannels & 0x3) << 6) | ((frameLen >> 11) & 0x3));
        payload[4] = (byte) ((frameLen >> 3) & 0xFF);
        payload[5] = (byte) (((frameLen & 0x7) << 5) | 0x1F);
        payload[6] = (byte) 0xFC;
        System.arraycopy(seg, s.offset, payload, 7, s.size);
        byte[] pes = buildPes(0xC0, payload, false, pts90, pts90);
        writePes(PID_AUDIO, pes, false, 0);
    }

    /** Write one segment pair (video + audio), interleaved by DTS. Either side may be null. */
    public void writeSegmentPair(byte[] vSeg, SegmentSamples vSamples, byte[] aSeg, SegmentSamples aSamples) throws IOException {
        writeTables();
        List<Sample> vs = (vSamples != null) ? vSamples.samples : new ArrayList<Sample>();
        List<Sample> as = (aSamples != null) ? aSamples.samples : new ArrayList<Sample>();
        int vi = 0, ai = 0;
        while (vi < vs.size() || ai < as.size()) {
            boolean takeVideo;
            if (ai >= as.size()) takeVideo = true;
            else if (vi >= vs.size()) takeVideo = false;
            else {
                double vt = vs.get(vi).dts * 1.0 / videoInfo.timescale;
                double at = as.get(ai).dts * 1.0 / audioInfo.timescale;
                takeVideo = vt <= at;
            }
            if (takeVideo) writeVideoSample(vSeg, vs.get(vi++));
            else writeAudioSample(aSeg, as.get(ai++));
        }
        out.flush();
    }
}
