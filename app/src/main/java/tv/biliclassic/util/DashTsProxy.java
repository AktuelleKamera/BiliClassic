package tv.biliclassic.util;

import android.util.Log;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * DASH (fMP4) -> MPEG-TS streaming transmux proxy for the legacy system
 * decoder. Bilibili DASH delivers one fMP4 file per track (video/audio);
 * old Stagefright cannot parse fragmented MP4, but it can play MPEG-TS:
 * MPEG2TSExtractor shipped in 2010-06 (Froyo era) and its sniffer is
 * registered in RegisterDefaultSniffers since gingerbread (API 9/10 OK;
 * nico_legacy field-verified the streaming approach on 4.0.4/API 15).
 *
 *  1. fetches moov/sidx from both tracks via byte-range requests,
 *  2. serves a single unbounded HTTP/1.0 TS stream on /stream,
 *  3. interleaves video/audio segments by DTS while downloading,
 *  4. supports seek: MediaPlayer issues a fresh request with a Range
 *     header; the byte offset maps deterministically to a segment index
 *     (duration-proportional bookkeeping), PTS restarts near 0 so the
 *     TS timeline stays monotonic from the player's viewpoint.
 * Transmuxer core ported from the nico_legacy project
 * (https://github.com/NtXp/nico_legacy, MIT License, Copyright (c) NtXp)
 * in TsMuxer.java.
 */
public class DashTsProxy {

    private static final String TAG = "DashTsProxy";

    /** A sidx reference: one media segment (one moof) of a track. */
    private static final class SidxRef {
        long offset;      // absolute file offset of [styp/moof ...]
        long size;        // referenced_size (moof+mdat of this segment)
        long duration;    // subsegment_duration in track timescale
        long time;        // cumulative start time in track timescale
    }

    private static final class Track {
        String url;
        TsMuxer.TrackInfo info;
        List<SidxRef> segments = new ArrayList<SidxRef>();
        long timescale = 1;
        long totalDuration = 0;
        boolean ok = false;
    }

    private final Track mVideo = new Track();
    private final Track mAudio = new Track();
    private final long mDurationMs;
    private final Map<String, String> mRequestHeaders;
    private ServerSocket mServer;
    private Thread mServerThread;
    private volatile boolean mRunning;
    private volatile boolean mPrepared;
    private volatile String mFailReason = "";
    private volatile String mLocalUrl;
    private volatile Thread mMuxThread;
    private volatile boolean mCancelled;
    private volatile int mStartSegment;
    private long[] mSegTimeBaseMs; // cumulative video time at segment start (ms)
    /** 首对分片 DTS 对齐诊断（真机日志 + 可选 dump）。 */
    private boolean mDebugFirstPair = true;

        /** 首对分片 dump 目录（由宿主注入，null 则不 dump）。 */
    private static volatile java.io.File sDumpDir;
    /** TS 输出 tee 文件（诊断用；null 则不写）。 */
    private static volatile java.io.File sTeeFile;

    /** 宿主在 prepare 前调用；传 app 外部缓存目录。 */
    public static void setDumpDir(java.io.File dir) {
        sDumpDir = dir;
    }

    /** 诊断开关：把 mux 输出的 TS 流同步落盘（分析 PTS/PES/PCR）。 */
    public static void setTeeFile(java.io.File f) {
        sTeeFile = f;
    }

    /**
     * 首对分片 dump，供桌面离线分析 PTS/tfdt。
     * 文件名 dump_video_seg0.m4s / dump_audio_seg0.m4s（仅首对）。
     */
    private void dumpFirstSegments(byte[] vSeg, byte[] aSeg) {
        try {
            java.io.File dir = sDumpDir;
            if (dir == null) return;
            if (vSeg != null) {
                java.io.FileOutputStream fo = new java.io.FileOutputStream(
                        new java.io.File(dir, "dump_video_seg0.m4s"));
                fo.write(vSeg);
                fo.close();
            }
            if (aSeg != null) {
                java.io.FileOutputStream fo = new java.io.FileOutputStream(
                        new java.io.File(dir, "dump_audio_seg0.m4s"));
                fo.write(aSeg);
                fo.close();
            }
            Log.i(TAG, "first segments dumped to " + dir.getAbsolutePath());
        } catch (Throwable t) {
            Log.w(TAG, "dump failed: " + t.getMessage());
        }
    }

    /**
     * 转封装流写完（所有分片已写入本地 socket）时回调一次。无界 TS 没有
     * 可靠的 EOS 信号（NuPlayer 对 HTTP 流的 EOS 不一定触发 onCompletion，
     * 实测表现为卡最后一帧 + durationMs 解析成负数），由代理主动通知上层
     * 模拟播放完成。
     */
    public interface StreamEndListener {
        void onStreamEnd();
    }

    private volatile StreamEndListener mStreamEndListener;
    private volatile boolean mStreamEndFired;

    public void setStreamEndListener(StreamEndListener l) {
        mStreamEndListener = l;
    }

    private void fireStreamEnd() {
        if (mStreamEndFired) return;
        mStreamEndFired = true;
        StreamEndListener l = mStreamEndListener;
        if (l != null) {
            android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
            h.post(new Runnable() {
                public void run() {
                    StreamEndListener ll = mStreamEndListener;
                    if (ll != null) ll.onStreamEnd();
                }
            });
        }
    }

    public DashTsProxy(String videoUrl, String audioUrl, long durationMs,
                       Map<String, String> headers) {
        mVideo.url = videoUrl;
        mAudio.url = (audioUrl != null && audioUrl.length() > 0) ? audioUrl : null;
        mDurationMs = durationMs;
        mRequestHeaders = headers;
    }

    /**
     * Parse both tracks' init+sidx. Must succeed on the video track.
     * Call once before {@link #start()}.
     */
    public boolean prepare() {
        try {
            parseTrack(mVideo, true);
            if (mAudio.url != null) {
                try {
                    parseTrack(mAudio, false);
                } catch (Throwable t) {
                    Log.w(TAG, "audio track parse failed: " + t);
                    // video-only playback is acceptable
                }
            }
            if (!mVideo.ok || mVideo.segments.isEmpty()) {
                mFailReason = "video sidx not found";
                return false;
            }
            buildTimeBase();
            mPrepared = true;
            // Warm up the first video segment on a background thread so the
            // muxer can emit PAT/PMT + keyframe PES within the extractor's
            // ~1.5s sniff window even before its TCP data ramp-up. Without
            // this the first PES arrives after the window expired on slow
            // networks ("haveAudio=0, haveVideo=0" -> init failure).
            Thread warm = new Thread(new Runnable() {
                public void run() {
                    mWarmFetchActive = true;
                    try {
                        mWarmVideo = fetchSegment(mVideo, 0);
                        mWarmVideoIndex = 0;
                        if (mAudio.ok) {
                            mWarmAudio = fetchSegment(mAudio, alignAudioIndex(0));
                            mWarmAudioIndex = alignAudioIndex(0);
                        }
                    } catch (Throwable t) {
                        Log.w(TAG, "warmup failed (non-fatal): " + t);
                    } finally {
                        mWarmFetchActive = false;
                    }
                }
            }, "DashTsWarmup");
            warm.setDaemon(true);
            warm.start();
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "prepare failed", t);
            mFailReason = String.valueOf(t.getClass().getSimpleName()) + ": " + t.getMessage();
            return false;
        }
    }

    public String getFailReason() { return mFailReason; }

    /** sidx 参考表算出的真实视频时长（ms）；无 sidx 或未 prepare 返回 0。 */
    public long getSidxDurationMs() {
        if (!mVideo.ok || mVideo.timescale <= 0) return 0;
        return mVideo.totalDuration * 1000L / mVideo.timescale;
    }

    /** Media timestamp represented by the first sample of the active stream. */
    public long getActiveStartMs() { return mActiveStartMs; }

    /** True after {@link #start()} bound its server socket successfully. */
    public boolean isStarted() { return mLocalUrl != null; }

    /**
     * Application-level seek: prefetch the target segment NOW (before the
     * player reconnects), so the next /stream connection finds the bytes
     * in memory and the extractor's ~1.5s sniff window sees PAT/PMT + IDR
     * immediately. Must be called before reset/setDataSource; the player
     * reconnects with the same proxy URL.
     */
    public void requestSeek(long targetMs) {
        if (!mPrepared) return;
        int seg = segmentForTime(targetMs);
        Log.i(TAG, "requestSeek: " + targetMs + "ms -> segment " + seg);
        mWarmFetchActive = true;
        try {
            byte[] v = fetchSegment(mVideo, seg);
            mWarmVideo = v;
            mWarmVideoIndex = seg;
            if (mAudio.ok) {
                int aIdx = alignAudioIndex(seg);
                if (aIdx < mAudio.segments.size()) {
                    mWarmAudio = fetchSegment(mAudio, aIdx);
                    mWarmAudioIndex = aIdx;
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "seek prefetch failed (will inline fetch): " + t);
            mWarmVideo = null;
            mWarmVideoIndex = -1;
            mWarmAudio = null;
            mWarmAudioIndex = -1;
        } finally {
            mWarmFetchActive = false;
        }
    }

    /** The local TS URL; only valid when {@link #isStarted()} is true. */
    public String getLocalUrl() { return mLocalUrl; }

    /** Bind the server socket and return the local TS URL. */
    public String start() throws IOException {
        mServer = new ServerSocket();
        mServer.setReuseAddress(true);
        mServer.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
        int port = mServer.getLocalPort();
        mLocalUrl = "http://127.0.0.1:" + port + "/stream";
        mRunning = true;
        mServerThread = new Thread(new Runnable() {
            public void run() {
                acceptLoop();
            }
        }, "DashTsProxy");
        mServerThread.start();
        Log.i(TAG, "TS proxy started: " + mLocalUrl);
        return mLocalUrl;
    }

    public void stop() {
        mRunning = false;
        mCancelled = true;
        cancelMuxThread();
        if (mServer != null) {
            try { mServer.close(); } catch (IOException ignored) {}
        }
    }

    private void acceptLoop() {
        while (mRunning) {
            try {
                final Socket client = mServer.accept();
                Thread t = new Thread(new Runnable() {
                    public void run() {
                        handleRequest(client);
                    }
                }, "DashTsClient");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (mRunning) Log.w(TAG, "accept error: " + e);
            }
        }
    }

    // ---------- HTTP serving ----------

    private void handleRequest(Socket client) {
        try {
            client.setSoTimeout(60000);
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(client.getInputStream()));
            String requestLine = reader.readLine();
            if (requestLine == null) return;
            String rangeHeader = null;
            String line;
            while ((line = reader.readLine()) != null && line.length() > 0) {
                if (line.toLowerCase().startsWith("range:")) {
                    rangeHeader = line.substring(6).trim();
                }
            }
            String path = "/";
            String[] parts = requestLine.split(" ");
            if (parts.length > 1) path = parts[1];
            Log.i(TAG, "request path=" + path + " range=" + rangeHeader);

            if (!path.startsWith("/stream")) {
                OutputStream out = client.getOutputStream();
                out.write("HTTP/1.0 404 Not Found\r\nContent-Length: 0\r\n\r\n"
                        .getBytes("US-ASCII"));
                out.flush();
                return;
            }
            // App-level seek reconnect: ?b=<media-time-ms> marks the stream
            // start. requestSeek() already prefetched the target segment, so
            // the mux can emit PAT/PMT+IDR immediately on connect.
            long querySeekMs = -1;
            int q = path.indexOf('?');
            if (q >= 0) {
                String query = path.substring(q + 1);
                for (String kv : query.split("&")) {
                    if (kv.startsWith("b=")) {
                        try { querySeekMs = Long.parseLong(kv.substring(2)); }
                        catch (NumberFormatException ignored) {}
                    }
                }
            }
            serveStream(client, rangeHeader, querySeekMs);
        } catch (Throwable t) {
            if (!(t instanceof java.net.SocketException)) {
                Log.e(TAG, "handleRequest error", t);
            }
        } finally {
            try { client.close(); } catch (Exception ignored) {}
        }
    }

    private void serveStream(Socket client, String rangeHeader, long querySeekMs) {
        OutputStream out = null;
        Thread muxSession = null;
        try {
            out = client.getOutputStream();

            mStartSegment = 0;
            mHasSeekBase = false;
            if (querySeekMs >= 0) {
                // ?b= media-time start (app-level seek reconnect). The target
                // segment was prefetched by requestSeek(); reuse that cache.
                int seg = segmentForTime(querySeekMs);
                mStartSegment = seg;
                mSeekBaseMs = (seg < mSegTimeBaseMs.length) ? mSegTimeBaseMs[seg] : 0;
                mHasSeekBase = true;
                mActiveStartMs = mSeekBaseMs;
                Log.i(TAG, "stream start at segment " + seg + " base=" + mSeekBaseMs
                        + "ms (query b=" + querySeekMs + ")");
            } else if (rangeHeader != null) {
                long start = parseRangeStart(rangeHeader);
                if (start > 0) {
                    mStartSegment = segmentForTimeBytes(start);
                    mSeekBaseMs = (mStartSegment < mSegTimeBaseMs.length)
                            ? mSegTimeBaseMs[mStartSegment] : 0;
                    mHasSeekBase = true;
                    mActiveStartMs = mSeekBaseMs;
                    Log.i(TAG, "seek: byte=" + start + " -> segment " + mStartSegment
                            + " base=" + mSeekBaseMs + "ms");
                }
            }

            // Seek prefetch: the extractor re-sniffs on every reconnect, but
            // only when the seek came from a NuPlayer Range header (rare;
            // app-level seeks pass ?b= and requestSeek() already prefetched
            // -- re-fetching here would just delay the response headers).
            if (mStartSegment > 0 && querySeekMs < 0) {
                try {
                    mWarmVideo = fetchSegment(mVideo, mStartSegment);
                    mWarmVideoIndex = mStartSegment;
                    int aIdx = alignAudioIndex(mStartSegment);
                    if (mAudio.ok && aIdx < mAudio.segments.size()) {
                        mWarmAudio = fetchSegment(mAudio, aIdx);
                        mWarmAudioIndex = aIdx;
                    }
                    Log.i(TAG, "seek prefetch: seg " + mStartSegment
                            + " ready (" + (mWarmVideo != null ? mWarmVideo.length : 0) + "B)");
                } catch (Throwable t) {
                    Log.w(TAG, "seek prefetch failed (will inline fetch): " + t);
                }
            }

            // Content-Length makes NuPlayer treat the source as seekable
            // (HTTP/1.0 without length => unknown size => duration/seekTo
            // degraded). The synthetic length also drives NuPlayer's
            // seek-time->byte conversion, which segmentForTimeBytes inverts.
            // Range requests get 206 + Content-Range so MediaHTTPConnection
            // keeps the advertised geometry consistent.
            String head;
            if (querySeekMs >= 0) {
                // This is an app-level stream restart, not an HTTP byte-range
                // response. Its emitted mux size varies with sample sizes;
                // an estimated remaining Content-Length can cause NuPlayer
                // to declare EOS after only a few seconds. Duration and seek
                // position are supplied by the app from sidx instead.
                head = "HTTP/1.0 200 OK\r\n"
                        + "Content-Type: video/mp2t\r\n"
                        + "Connection: close\r\n\r\n";
            } else if (mHasSeekBase) {
                long totalBytes = estimateTotalBytes();
                long fromByte = syntheticByteOffset(mSeekBaseMs, totalBytes);
                long remaining = Math.max(1, totalBytes - fromByte);
                head = "HTTP/1.0 206 Partial Content\r\n"
                        + "Content-Type: video/mp2t\r\n"
                        + "Content-Range: bytes " + fromByte + "-" + (totalBytes - 1)
                            + "/" + totalBytes + "\r\n"
                        + "Content-Length: " + remaining + "\r\n"
                        + "Connection: close\r\n\r\n";
            } else {
                long totalBytes = estimateTotalBytes();
                head = "HTTP/1.0 200 OK\r\n"
                        + "Content-Type: video/mp2t\r\n"
                        + "Content-Length: " + totalBytes + "\r\n"
                        + "Accept-Ranges: bytes\r\n"
                        + "Connection: close\r\n\r\n";
            }
            out.write(head.getBytes("US-ASCII"));
            out.flush();

            cancelMuxThread();
            mCancelled = false;
            final OutputStream muxOut = out;
            final long baseMs = mHasSeekBase ? mSeekBaseMs : 0;
            Thread t = new Thread(new Runnable() {
                public void run() {
                    muxLoop(muxOut, baseMs);
                }
            }, "DashTsMux");
            t.setDaemon(true);
            muxSession = t;
            mMuxThread = t;
            t.start();

            // The mux loop owns writes; this thread waits for the client to
            // disconnect (seek / stop), then cancels the mux.
            while (mRunning && t.isAlive()) {
                try { Thread.sleep(250); } catch (InterruptedException ie) { break; }
            }
        } catch (Throwable t) {
            Log.e(TAG, "serveStream error", t);
        } finally {
            // Each accepted socket has its own handler thread. When a seek
            // closes the old socket, its finally block must not cancel the
            // newer connection's mux thread through the shared mMuxThread.
            if (muxSession != null && mMuxThread == muxSession) {
                mCancelled = true;
                muxSession.interrupt();
                stopPrefetchHelper();
            }
            if (out != null) {
                try { out.close(); } catch (Exception ignored) {}
            }
        }
    }

    /** Synthetic-space byte offset of a media time, same scale as Content-Length. */
    private long syntheticByteOffset(long ms, long totalBytes) {
        long durMs = getSidxDurationMs();
        if (durMs <= 0) return ms * SYNTHETIC_BYTES_PER_MS;
        return ms * totalBytes / durMs;
    }

    private static long parseRangeStart(String rangeHeader) {
        try {
            int eq = rangeHeader.indexOf('=');
            int dash = rangeHeader.indexOf('-');
            String s = rangeHeader.substring(eq + 1,
                    dash > eq ? dash : rangeHeader.length()).trim();
            return Long.parseLong(s);
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * MediaPlayer seeks by TS byte offset. NuPlayer computes the byte offset
     * as seekTime * estimatedBitrate, where the estimate comes from the
     * Content-Length we advertise divided by the duration. We therefore
     * advertise a synthetic Content-Length of actualReusedBytes and map any
     * offset linearly onto the real mux byte position (duration-proportional).
     */
    private static final long SYNTHETIC_BYTES_PER_MS = 16;

    /** Total TS bytes the mux loop will emit from segment 0 (estimate). */
    private long estimateTotalBytes() {
        if (!mVideo.ok || mVideo.segments.isEmpty()) return 0;
        // Sum the real fragment byte sizes from the sidx tables: that is the
        // payload we actually re-package. A duration*rate guess is wrong by
        // orders of magnitude (a 30-min video got 231KB => client hit
        // Content-Length EOF after 3 seconds of media).
        long input = 0;
        for (SidxRef r : mVideo.segments) input += r.size;
        if (mAudio.ok) {
            for (SidxRef r : mAudio.segments) input += r.size;
        }
        // TS remux overhead: PAT/PMT + PES headers + 188-byte packetization
        // stuffing, plus audio's per-frame PES cost (~4.5x its payload).
        // Deliberately generous: under-declaring makes NuPlayer hit a fake
        // EOS early; over-declaring only means it sees socket EOF at the
        // true end, which NuPlayer also reports as normal completion.
        return (long) (input * 1.12) + 4096;
    }

    /**
     * Application seek (requestSeek): map media time -> segment index with
     * the same lower-bound rule as segmentForTimeBytes (start at the first
     * IDR at/after the target; MPEG2TSExtractor would otherwise drop the
     * whole containing segment waiting for a sync point).
     */
    private int segmentForTime(long ms) {
        if (mSegTimeBaseMs == null || mSegTimeBaseMs.length < 2) return 0;
        int lo = 0, hi = mSegTimeBaseMs.length - 1;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (mSegTimeBaseMs[mid] < ms) lo = mid + 1;
            else hi = mid;
        }
        return Math.min(lo, mSegTimeBaseMs.length - 2);
    }

    /** Map a client Range byte offset (synthetic space) to video segment index. */
    private int segmentForTimeBytes(long byteOffset) {
        long durMs = getSidxDurationMs();
        long ms = (durMs > 0)
                ? byteOffset * durMs / Math.max(1, estimateTotalBytes())
                : byteOffset / SYNTHETIC_BYTES_PER_MS;
        if (mSegTimeBaseMs == null || mSegTimeBaseMs.length < 2) return 0;
        // Start at the FIRST segment whose IDR (segment start) is at/after
        // the requested time. Starting inside the containing segment would
        // make MPEG2TSExtractor discard every P-frame until the NEXT
        // segment's IDR (it only accepts PTS >= seekTime AND sync points),
        // so playback idled until the following 5s window. Starting at the
        // boundary makes the first video PES a sync point, accepted at once.
        int lo = 0, hi = mSegTimeBaseMs.length - 1;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (mSegTimeBaseMs[mid] < ms) lo = mid + 1;
            else hi = mid;
        }
        // T inside the last segment: lower-bound lands on the end-of-stream
        // entry; clamp back to the last playable segment.
        return Math.min(lo, mSegTimeBaseMs.length - 2);
    }

    /** Media time (ms) where a seek-restarted mux session begins. */
    private volatile long mSeekBaseMs;
    private volatile boolean mHasSeekBase;
    private volatile long mActiveStartMs;

    /** Prefetched segment bytes + index (-1 = none) from warmup/seek prefetch. */
    private volatile byte[] mWarmVideo;
    private volatile int mWarmVideoIndex = -1;
    private volatile byte[] mWarmAudio;
    private volatile int mWarmAudioIndex = -1;
    /** True while a warmup/seek prefetch download is in flight. */
    private volatile boolean mWarmFetchActive = false;

    // ---------- mux double-buffer prefetch ----------
    // The mux loop stalls ~1s per segment while it downloads serially; the
    // extractor's sniff clock and the player's buffering watchdog both see
    // that as a stalled stream. A helper thread keeps the NEXT video/audio
    // segment in memory so the mux loop never blocks on the network.
    private final Object mPrefetchLock = new Object();
    private int mPrefetchVideoSeg = -1;
    private int mPrefetchAudioSeg = -1;
    private byte[] mPrefetchVideoBytes = null;
    private byte[] mPrefetchAudioBytes = null;
    private volatile boolean mPrefetchStop = false;

    /** Ask the helper to load `index` of `track` into its slot. */
    private void requestPrefetch(final Track track, final int index) {
        if (index < 0 || index >= track.segments.size()) return;
        synchronized (mPrefetchLock) {
            if (track == mVideo) {
                if (mPrefetchVideoSeg == index) return; // already queued/loaded
                mPrefetchVideoSeg = index;
                mPrefetchVideoBytes = null;
            } else {
                if (mPrefetchAudioSeg == index) return;
                mPrefetchAudioSeg = index;
                mPrefetchAudioBytes = null;
            }
            mPrefetchLock.notifyAll();
        }
    }

    /**
     * Take bytes for `index`: slot hit, bounded wait for the helper, then
     * inline fetch as the last resort (helper dead / start of stream).
     */
    private byte[] takeSegment(final Track track, final int index, long waitMs) {
        long deadline = android.os.SystemClock.elapsedRealtime() + waitMs;
        synchronized (mPrefetchLock) {
            while (true) {
                if (track == mVideo && mPrefetchVideoSeg == index
                        && mPrefetchVideoBytes != null) {
                    byte[] b = mPrefetchVideoBytes;
                    mPrefetchVideoBytes = null;
                    mPrefetchVideoSeg = -1;
                    return b;
                }
                if (track == mAudio && mPrefetchAudioSeg == index
                        && mPrefetchAudioBytes != null) {
                    byte[] b = mPrefetchAudioBytes;
                    mPrefetchAudioBytes = null;
                    mPrefetchAudioSeg = -1;
                    return b;
                }
                long now = android.os.SystemClock.elapsedRealtime();
                if (mPrefetchStop || now >= deadline) break;
                try { mPrefetchLock.wait(100); } catch (InterruptedException ie) { break; }
            }
        }
        return fetchSegment(track, index);
    }

    private void startPrefetchHelper() {
        mPrefetchStop = false;
        Thread t = new Thread(new Runnable() {
            public void run() {
                while (!mPrefetchStop && mRunning && !mCancelled) {
                    int vSeg = -1, aSeg = -1;
                    synchronized (mPrefetchLock) {
                        if (mPrefetchVideoSeg >= 0 && mPrefetchVideoBytes == null) vSeg = mPrefetchVideoSeg;
                        if (mPrefetchAudioSeg >= 0 && mPrefetchAudioBytes == null) aSeg = mPrefetchAudioSeg;
                        if (vSeg < 0 && aSeg < 0) {
                            try { mPrefetchLock.wait(150); } catch (InterruptedException ie) { break; }
                            continue;
                        }
                    }
                    if (vSeg >= 0) {
                        byte[] b = null;
                        try { b = fetchSegment(mVideo, vSeg); } catch (Throwable t2) {
                            Log.w(TAG, "prefetch vseg " + vSeg + " failed: " + t2);
                        }
                        synchronized (mPrefetchLock) {
                            if (mPrefetchVideoSeg == vSeg) mPrefetchVideoBytes = b;
                            mPrefetchLock.notifyAll();
                        }
                    }
                    if (aSeg >= 0) {
                        byte[] b = null;
                        try { b = fetchSegment(mAudio, aSeg); } catch (Throwable t2) {
                            Log.w(TAG, "prefetch aseg " + aSeg + " failed: " + t2);
                        }
                        synchronized (mPrefetchLock) {
                            if (mPrefetchAudioSeg == aSeg) mPrefetchAudioBytes = b;
                            mPrefetchLock.notifyAll();
                        }
                    }
                }
            }
        }, "DashTsPrefetch");
        t.setDaemon(true);
        t.start();
    }

    private void stopPrefetchHelper() {
        mPrefetchStop = true;
        synchronized (mPrefetchLock) {
            mPrefetchVideoSeg = -1;
            mPrefetchAudioSeg = -1;
            mPrefetchVideoBytes = null;
            mPrefetchAudioBytes = null;
            mPrefetchLock.notifyAll();
        }
    }

    private void buildTimeBase() {
        int n = mVideo.segments.size();
        mSegTimeBaseMs = new long[n + 1];
        for (int i = 0; i < n; i++) {
            SidxRef r = mVideo.segments.get(i);
            mSegTimeBaseMs[i + 1] = (r.time + r.duration) * 1000L
                    / Math.max(1, mVideo.timescale);
        }
    }

    private void cancelMuxThread() {
        mCancelled = true;
        Thread t = mMuxThread;
        if (t != null) t.interrupt();
    }

    // ---------- mux loop ----------

    private void muxLoop(final OutputStream out, final long seekBaseMs) {
        // 诊断 tee：mux 输出同步落盘（分析 PTS/PES/PCR；文件在 sTeeFile）
        java.io.FileOutputStream tee = null;
        java.io.File teeFile = sTeeFile;
        if (teeFile != null) {
            try {
                tee = new java.io.FileOutputStream(teeFile);
            } catch (Throwable t) {
                Log.w(TAG, "tee open failed: " + t.getMessage());
            }
        }
        OutputStream muxOut = out;
        if (tee != null) {
            final java.io.FileOutputStream teeF = tee;
            final OutputStream clientOut = out;
            muxOut = new java.io.FilterOutputStream(new OutputStream() {
                public void write(int b) throws IOException {
                    clientOut.write(b);
                    teeF.write(b);
                }
                public void write(byte[] b, int off, int len) throws IOException {
                    clientOut.write(b, off, len);
                    teeF.write(b, off, len);
                }
                public void flush() throws IOException {
                    clientOut.flush();
                    teeF.flush();
                }
                public void close() throws IOException {
                    // 由 muxLoop finally 统一 close，避免重复关 socket
                }
            });
        }
        try {
            TsMuxer muxer = new TsMuxer(muxOut, mVideo.info, mAudio.ok ? mAudio.info : null);
            if (seekBaseMs > 0) {
                // Seek 重连：PTS/PCR 从 seek 目标时间起跳（90k 时钟），extractor
                // 的 getCurrentPosition() 才等于真实媒体时间（UI/字幕/弹幕/自动
                // 完成判断全部依赖它）。to90k 自带 +0.1s lead，无需额外补偿。
            }
            muxer.writeTables();
            out.flush(); // PAT/PMT reach the extractor before any network wait
            startPrefetchHelper();

            int total = mVideo.segments.size();
            int audioTotal = mAudio.ok ? mAudio.segments.size() : 0;
            int vi = Math.min(mStartSegment, total - 1);
            int ai = alignAudioIndex(vi);
            long audioStartDts = -1L;

            TsMuxer.SegmentSamples vSamples = null;
            TsMuxer.SegmentSamples aSamples = null;
            byte[] vSeg = null;
            byte[] aSeg = null;
            // prepare() warmed up segment 0 on a background thread; if it
            // landed we already have the bytes in memory, so PAT/PMT +
            // first video PES are on the wire within milliseconds -- well
            // inside the extractor's ~1.5s sniff window. Fall back to an
            // inline fetch when warmup missed (fast reconnect after seek).
            // The extractor sniff window is ~1.5s from response headers. If
            // the seek prefetch is still in flight (its own HTTP download can
            // take ~1-2s), WAIT for it here rather than racing it with an
            // inline fetch: a second parallel download makes the video PES
            // arrive even later, and the extractor then sniffs as audio-only
            // ("haveVideo=0") -> prepare succeeds with no video -> black
            // screen with sound.
            long waitStart = android.os.SystemClock.elapsedRealtime();
            while (vi == mWarmVideoIndex && mWarmVideo == null
                    && mWarmFetchActive
                    && android.os.SystemClock.elapsedRealtime() - waitStart < 4000
                    && mRunning && !mCancelled) {
                try { Thread.sleep(50); } catch (InterruptedException ie) { break; }
            }
            if (vi == mWarmVideoIndex && mWarmVideo != null) {
                vSeg = mWarmVideo;
                mWarmVideo = null;
                mWarmVideoIndex = -1;
                try {
                    vSamples = TsMuxer.parseSegment(vSeg);
                    if (vSamples != null) vSamples.attach(vSeg);
                } catch (Throwable t) {
                    Log.w(TAG, "warm seg parse failed, refetch: " + t);
                    vSamples = null;
                    vSeg = null;
                }
            }
            if (vSamples == null && vi < total) {
                // No warm cache (missed/failed warmup): route through the
                // prefetch helper so it starts downloading right away.
                requestPrefetch(mVideo, vi);
                vSeg = takeSegment(mVideo, vi, 8000);
                vSamples = (vSeg != null) ? TsMuxer.parseSegment(vSeg) : null;
                if (vSamples != null) {
                    vSamples.attach(vSeg);
                } else {
                    vi = total;
                }
            }
            // Mid-stream DASH fragment boundaries are not guaranteed to be
            // IDR boundaries. MPEG2TSExtractor needs an AVC sync sample to
            // instantiate its video track; if the stream starts with leading
            // non-sync samples, it may prepare audio-only and stay black.
            // Drop those leading samples (and, if necessary, whole fragments)
            // until the first sync sample, then rebase to its actual time.
            while (vSamples != null && vSamples.isEmpty() && vi + 1 < total) {
                vi++;
                requestPrefetch(mVideo, vi);
                vSeg = takeSegment(mVideo, vi, 8000);
                vSamples = (vSeg != null) ? TsMuxer.parseSegment(vSeg) : null;
                if (vSamples != null) vSamples.attach(vSeg);
            }
            while (vSamples != null && !vSamples.isEmpty()
                    && !vSamples.samples.get(0).key) {
                vSamples.popFront();
            }
            while (vSamples != null && vSamples.isEmpty() && vi + 1 < total) {
                vi++;
                requestPrefetch(mVideo, vi);
                vSeg = takeSegment(mVideo, vi, 8000);
                vSamples = (vSeg != null) ? TsMuxer.parseSegment(vSeg) : null;
                if (vSamples != null) {
                    vSamples.attach(vSeg);
                    while (!vSamples.isEmpty() && !vSamples.samples.get(0).key) {
                        vSamples.popFront();
                    }
                }
            }
            if (vSamples != null && !vSamples.isEmpty()) {
                long syncDts = vSamples.samples.get(0).dts;
                long syncTimeMs = syncDts * 1000L / Math.max(1, mVideo.timescale);
                mActiveStartMs = syncTimeMs;
                if (mAudio.ok) {
                    audioStartDts = syncDts * (long) mAudio.timescale
                            / Math.max(1, mVideo.timescale);
                }
                muxer.setPtsOffsets(syncTimeMs * 90L, syncTimeMs * 90L);
                ai = alignAudioIndex(vi);
                Log.i(TAG, "video sync start: segment=" + vi + " time=" + syncTimeMs
                        + "ms dts=" + syncDts);
            }
            if (ai == mWarmAudioIndex && mWarmAudio != null) {
                aSeg = mWarmAudio;
                mWarmAudio = null;
                mWarmAudioIndex = -1;
                try {
                    aSamples = TsMuxer.parseSegment(aSeg);
                    if (aSamples != null) aSamples.attach(aSeg);
                } catch (Throwable t) {
                    Log.w(TAG, "warm audio parse failed: " + t);
                    aSamples = null;
                    aSeg = null;
                }
            }
            if (aSamples == null && mAudio.ok && ai < audioTotal) {
                requestPrefetch(mAudio, ai);
                aSeg = takeSegment(mAudio, ai, 8000);
                aSamples = (aSeg != null) ? TsMuxer.parseSegment(aSeg) : null;
                if (aSamples != null) aSamples.attach(aSeg);
                else ai = audioTotal;
            }
            // Don't serialize audio leading up to the first decodable IDR.
            // It is not useful after a seek and can postpone the first video
            // PES by hundreds of AAC packets on older system extractors.
            while (aSamples != null && audioStartDts >= 0) {
                while (!aSamples.isEmpty()
                        && aSamples.samples.get(0).dts < audioStartDts) {
                    aSamples.popFront();
                }
                if (!aSamples.isEmpty()) break;
                aSamples = null;
                ai++;
                if (ai >= audioTotal) break;
                requestPrefetch(mAudio, ai);
                aSeg = takeSegment(mAudio, ai, 8000);
                aSamples = (aSeg != null) ? TsMuxer.parseSegment(aSeg) : null;
                if (aSamples != null) aSamples.attach(aSeg);
            }
            while (mRunning && !mCancelled) {
                boolean videoPending = (vSamples != null) || (vi < total);
                boolean audioPending = (aSamples != null)
                        || (mAudio.ok && ai < audioTotal);
                if (!videoPending && !audioPending) break; // both tracks done

                // Queue the NEXT segments while we still have samples to
                // write from -- the helper downloads in parallel with muxing.
                if (vSamples != null && vi + 1 < total) {
                    requestPrefetch(mVideo, vi + 1);
                }
                if (aSamples != null && mAudio.ok && ai + 1 < audioTotal) {
                    requestPrefetch(mAudio, ai + 1);
                }

                if (vSamples == null && videoPending) {
                    vSeg = takeSegment(mVideo, vi, 8000);
                    vSamples = (vSeg != null) ? TsMuxer.parseSegment(vSeg) : null;
                    if (vSamples != null) vSamples.attach(vSeg);
                    else vi = total; // network dead or bad segment: stop video side
                }
                if (aSamples == null && audioPending) {
                    aSeg = takeSegment(mAudio, ai, 8000);
                    aSamples = (aSeg != null) ? TsMuxer.parseSegment(aSeg) : null;
                    if (aSamples != null) aSamples.attach(aSeg);
                    else ai = audioTotal;
                }
                while (aSamples != null && audioStartDts >= 0) {
                    while (!aSamples.isEmpty()
                            && aSamples.samples.get(0).dts < audioStartDts) {
                        aSamples.popFront();
                    }
                    if (!aSamples.isEmpty()) break;
                    aSamples = null;
                    ai++;
                    if (ai >= audioTotal) break;
                    requestPrefetch(mAudio, ai);
                    aSeg = takeSegment(mAudio, ai, 8000);
                    aSamples = (aSeg != null) ? TsMuxer.parseSegment(aSeg) : null;
                    if (aSamples != null) aSamples.attach(aSeg);
                }
                if (vSamples == null && aSamples == null) break;

                if (mDebugFirstPair) {
                    mDebugFirstPair = false;
                    if (vSamples != null && aSamples != null) {
                        double v0 = vSamples.samples.get(0).dts
                                / (double) Math.max(1, mVideo.timescale);
                        double a0 = aSamples.samples.get(0).dts
                                / (double) Math.max(1, mAudio.timescale);
                        Log.i(TAG, "align check: video dts0=" + vSamples.samples.get(0).dts
                                + " (" + String.format("%.3f", v0) + "s, ts="
                                + mVideo.timescale + "), audio dts0="
                                + aSamples.samples.get(0).dts + " (" + String.format("%.3f", a0)
                                + "s, ts=" + mAudio.timescale + "), delta="
                                + String.format("%.3f", v0 - a0) + "s");
                    }
                    dumpFirstSegments(vSeg, aSeg);
                }

                boolean takeVideo;
                if (aSamples == null) takeVideo = true;
                else if (vSamples == null) takeVideo = false;
                else {
                    // Compare next-sample presentation seconds: each track's
                    // sample DTS is relative to its own timescale; sidx base
                    // time already equals the first sample's DTS, so plain
                    // seconds conversion aligns the two tracks.
                    double vt = vSamples.samples.get(0).dts
                            / (double) Math.max(1, mVideo.timescale);
                    double at = aSamples.samples.get(0).dts
                            / (double) Math.max(1, mAudio.timescale);
                    takeVideo = vt <= at;
                }

                if (takeVideo) {
                    muxer.writeVideoSampleFrom(vSamples);
                    vSamples.popFront();
                    if (vSamples.isEmpty()) {
                        vSamples = null;
                        vi++;
                    }
                } else {
                    muxer.writeAudioSampleFrom(aSamples);
                    aSamples.popFront();
                    if (aSamples.isEmpty()) {
                        aSamples = null;
                        ai++;
                    }
                }
            }
            Log.i(TAG, "mux done: video " + vi + "/" + total
                    + " audio " + ai + "/" + audioTotal
                    + (mCancelled ? " (cancelled)" : ""));
            // 全部写完且非取消/seek 重连：通知上层"播放已完成"（无界流无 EOS）
            if (!mCancelled && vi >= total && (audioTotal == 0 || ai >= audioTotal)) {
                fireStreamEnd();
            }
        } catch (Throwable t) {
            if (!mCancelled && mRunning) {
                Log.e(TAG, "mux loop error", t);
            }
        } finally {
            // Stop the prefetch helper; clear its slots so a new mux session
            // never consumes stale bytes from a previous one.
            if (Thread.currentThread() == mMuxThread) stopPrefetchHelper();
            if (tee != null) {
                try { tee.flush(); } catch (Throwable ignored) {}
                try { tee.close(); } catch (Throwable ignored) {}
            }
        }
    }

    /** Audio segment index whose start time is nearest the video position. */
    private int alignAudioIndex(int videoSegment) {
        if (!mAudio.ok || mAudio.segments.isEmpty()) return 0;
        long videoTime = (videoSegment <= 0 || mVideo.segments.isEmpty())
                ? 0 : mVideo.segments.get(Math.min(videoSegment, mVideo.segments.size()) - 1).time;
        List<SidxRef> as = mAudio.segments;
        int lo = 0, hi = as.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (as.get(mid).time < videoTime) lo = mid + 1;
            else hi = mid;
        }
        return Math.min(lo, as.size() - 1);
    }

    // ---------- segment fetching ----------

    private byte[] fetchSegment(Track track, int index) {
        try {
            SidxRef ref = track.segments.get(index);
            return readRangeBytes(track.url, ref.offset, ref.offset + ref.size - 1);
        } catch (Throwable t) {
            Log.e(TAG, "fetchSegment " + index + " failed: " + t);
            return null;
        }
    }

    private byte[] readRangeBytes(String url, long start, long endInclusive) throws IOException {
        RemoteConn conn = openRemoteConnection(url, "bytes=" + start + "-" + endInclusive);
        InputStream is = null;
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code + " for range " + start + "-" + endInclusive);
            }
            is = conn.getInputStream();
            int want = (int) (endInclusive - start + 1);
            if (want > 32 * 1024 * 1024) {
                throw new IOException("segment too large: " + want);
            }
            byte[] b = new byte[want];
            int n = 0, r;
            while (n < want && (r = is.read(b, n, want - n)) > 0) n += r;
            if (n < want) {
                byte[] c = new byte[n];
                System.arraycopy(b, 0, c, 0, n);
                return c;
            }
            return b;
        } finally {
            try { if (is != null) is.close(); } catch (Throwable t) {}
            try { conn.disconnect(); } catch (Throwable t) {}
        }
    }

    // ---------- MP4 structure parsing ----------

    private void parseTrack(Track track, boolean video) throws IOException {
        byte[] head = readRangeBytes(track.url, 0, 65535);
        int moov = findTopLevelBox(head, "moov");
        int sidx = findTopLevelBox(head, "sidx");
        // moov/sidx can exceed the initial window; extend progressively.
        while (moov < 0 || (sidx < 0 && head.length < 4 * 1024 * 1024)) {
            byte[] more = readRangeBytes(track.url, head.length, head.length + 262143);
            if (more == null || more.length == 0) break;
            byte[] grown = new byte[head.length + more.length];
            System.arraycopy(head, 0, grown, 0, head.length);
            System.arraycopy(more, 0, grown, head.length, more.length);
            head = grown;
            moov = findTopLevelBox(head, "moov");
            sidx = findTopLevelBox(head, "sidx");
        }
        if (moov < 0) throw new IOException("moov not found");

        track.info = TsMuxer.parseInit(head, video);
        track.timescale = track.info.timescale;
        if (sidx >= 0) {
            // The reference table can exceed the initial read window on long
            // videos; re-fetch the sidx box whole before parsing. parseSidx
            // throws when refCount exceeds what the buffer holds (truncated
            // table => only a few seconds playable) so grow and retry.
            while (true) {
                long sidxSize = TsMuxer.boxSize(head, sidx, head.length);
                byte[] sidxBuf = (sidx + sidxSize <= head.length)
                        ? head : readRangeBytes(track.url, sidx, sidx + sidxSize - 1);
                try {
                    parseSidx(sidxBuf, sidx < sidxBuf.length ? sidx : 0, track);
                    break;
                } catch (IOException truncated) {
                    if (head.length >= 8 * 1024 * 1024) throw truncated;
                    byte[] more = readRangeBytes(track.url, head.length,
                            head.length + 262143);
                    if (more == null || more.length == 0) throw truncated;
                    byte[] grown = new byte[head.length + more.length];
                    System.arraycopy(head, 0, grown, 0, head.length);
                    System.arraycopy(more, 0, grown, head.length, more.length);
                    head = grown;
                }
            }
        } else {
            // No sidx: treat everything after init as one giant segment so
            // playback still works (seek granularity suffers badly).
            SidxRef r = new SidxRef();
            r.offset = head.length;
            r.size = Integer.MAX_VALUE;
            track.segments.add(r);
            Log.w(TAG, "no sidx; single-segment fallback for "
                    + (video ? "video" : "audio"));
        }
        track.ok = true;
    }

    private static int findTopLevelBox(byte[] b, String wanted) {
        int off = 0;
        int end = b.length;
        while (off + 8 <= end) {
            long size = TsMuxer.boxSize(b, off, end);
            if (size < 8) break;
            if (TsMuxer.type(b, off + 4).equals(wanted)) return off;
            off += (int) size;
        }
        return -1;
    }

    private void parseSidx(byte[] b, int sidxOff, Track track) throws IOException {
        int p = sidxOff + TsMuxer.boxHeader(b, sidxOff);
        int version = TsMuxer.u8(b, p);
        int q = p + 4;          // version/flags
        q += 4;                 // reference_ID
        long timescale = TsMuxer.u32(b, q);
        if (timescale > 0) track.timescale = timescale;
        q += 4;
        long earliestPts, firstOffset;
        if (version == 0) {
            earliestPts = TsMuxer.u32(b, q);
            firstOffset = TsMuxer.u32(b, q + 4);
            q += 8;
        } else {
            earliestPts = TsMuxer.u64(b, q);
            firstOffset = TsMuxer.u64(b, q + 8);
            q += 16;
        }
        q += 2;                 // reserved (uint16!)
        int refCount = TsMuxer.u16(b, q);
        q += 2;
        // first_offset is relative to the first byte after the sidx box.
        long offset = sidxOff + (int) TsMuxer.boxSize(b, sidxOff, b.length) + firstOffset;
        long time = earliestPts;
        int parsed = 0;
        for (int i = 0; i < refCount && q + 12 <= b.length; i++, parsed++) {
            long ref = TsMuxer.u32(b, q);
            q += 4;
            long dur = TsMuxer.u32(b, q);
            q += 4;
            q += 4;             // SAP flags (uint32): skip
            long size = ref & 0x7FFFFFFFL;
            // reference_type bit31: 1 = the reference points to another sidx
            // (multi-level index), 0 = a regular movie-fragment reference.
            // Bilibili segments are flat, so bit31 is 0 for every entry —
            // only those carry media we can mux.
            boolean referencesSidx = (ref & 0x80000000L) != 0;
            if (!referencesSidx && size > 0) {
                SidxRef r = new SidxRef();
                r.offset = offset;
                r.size = size;
                r.duration = dur;
                r.time = time;
                track.segments.add(r);
            }
            offset += size;
            time += dur;
        }
        track.totalDuration = time;
        if (parsed < refCount) {
            // sidx 表被读窗口截断：refCount 声称 N 条却只解析出 parsed 条，
            // 停在这里会导致"播到几秒就无数据可写"，播放器卡最后一帧。
            // 抛 IOException 让 parseTrack 扩大读窗口重拉整个 sidx。
            Log.w(TAG, "sidx truncated: parsed " + parsed + "/" + refCount
                    + " refs (buffer " + b.length + "B)");
            throw new IOException("sidx truncated: " + parsed + "/" + refCount);
        }
        Log.i(TAG, (track == mVideo ? "video" : "audio") + " sidx: "
                + track.segments.size() + " segments, timescale "
                + track.timescale + ", duration "
                + (time * 1000L / Math.max(1, track.timescale)) + "ms");
    }

    // ---------- remote connection (mirrors LocalStreamProxy behavior) ----------

    private interface RemoteConn {
        int getResponseCode() throws IOException;
        InputStream getInputStream() throws IOException;
        void disconnect();
    }

    private RemoteConn openRemoteConnection(String targetUrl, String rangeHeader)
            throws IOException {
        // Prefer WolfSSL on old platforms that cannot negotiate modern TLS.
        if (targetUrl.startsWith("https://")
                && tv.biliclassic.util.WolfTls.isAvailable()) {
            try {
                return openWolfConnection(targetUrl, rangeHeader);
            } catch (IOException e) {
                Log.w(TAG, "WolfSSL fetch failed (" + e.getMessage()
                        + "), fallback to system connection");
            }
        }
        try {
            return openSystemConnection(targetUrl, rangeHeader);
        } catch (IOException e) {
            // Bilibili CDN generally accepts plain HTTP for the same asset;
            // on old devices the system TLS stack may fail outright.
            if (targetUrl.startsWith("https://")) {
                String httpUrl = "http://" + targetUrl.substring("https://".length());
                return openSystemConnection(httpUrl, rangeHeader);
            }
            throw e;
        }
    }

    private RemoteConn openWolfConnection(String targetUrl, String rangeHeader)
            throws IOException {
        String currentUrl = targetUrl;
        for (int redirect = 0; redirect < 6; redirect++) {
            tv.biliclassic.util.WolfTlsConnection conn =
                    new tv.biliclassic.util.WolfTlsConnection(currentUrl, null);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(60000);
            if (mRequestHeaders != null) {
                for (Map.Entry<String, String> e : mRequestHeaders.entrySet()) {
                    conn.setRequestProperty(e.getKey(), e.getValue());
                }
            }
            conn.setRequestProperty("User-Agent", tv.biliclassic.util.NetWorkUtil.USER_AGENT_WEB);
            conn.setRequestProperty("Accept", "*/*");
            if (rangeHeader != null) {
                conn.setRequestProperty("Range", rangeHeader);
            }
            conn.connect();
            final int code = conn.getResponseCode();
            if (code >= 300 && code < 400) {
                String location = conn.getHeader("Location");
                conn.disconnect();
                if (location == null || location.length() == 0) {
                    throw new IOException("TLS redirect without Location: " + code);
                }
                currentUrl = new java.net.URL(new java.net.URL(currentUrl), location).toString();
                continue;
            }
            final tv.biliclassic.util.WolfTlsConnection c = conn;
            return new RemoteConn() {
                public int getResponseCode() { return code; }
                public InputStream getInputStream() throws IOException { return c.getInputStream(); }
                public void disconnect() { c.disconnect(); }
            };
        }
        throw new IOException("too many TLS redirects");
    }

    private RemoteConn openSystemConnection(final String targetUrl, String rangeHeader)
            throws IOException {
        java.net.HttpURLConnection conn =
                (java.net.HttpURLConnection) new java.net.URL(targetUrl).openConnection();
        if (conn instanceof javax.net.ssl.HttpsURLConnection) {
            javax.net.ssl.HttpsURLConnection ssl = (javax.net.ssl.HttpsURLConnection) conn;
            try {
                javax.net.ssl.SSLSocketFactory f =
                        tv.biliclassic.util.NetWorkUtil.getTrustAllSSLSocketFactory();
                if (f != null) ssl.setSSLSocketFactory(f);
            } catch (Throwable ignored) {
            }
        }
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(60000);
        conn.setInstanceFollowRedirects(true);
        if (mRequestHeaders != null) {
            for (Map.Entry<String, String> e : mRequestHeaders.entrySet()) {
                conn.setRequestProperty(e.getKey(), e.getValue());
            }
        }
        conn.setRequestProperty("User-Agent", tv.biliclassic.util.NetWorkUtil.USER_AGENT_WEB);
        conn.setRequestProperty("Accept", "*/*");
        if (rangeHeader != null) {
            conn.setRequestProperty("Range", rangeHeader);
        }
        conn.connect();
        final java.net.HttpURLConnection c = conn;
        return new RemoteConn() {
            public int getResponseCode() throws IOException { return c.getResponseCode(); }
            public InputStream getInputStream() throws IOException { return c.getInputStream(); }
            public void disconnect() { c.disconnect(); }
        };
    }
}
