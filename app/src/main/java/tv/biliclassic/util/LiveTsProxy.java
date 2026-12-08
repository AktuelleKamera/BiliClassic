package tv.biliclassic.util;

import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.StringReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 直播 HLS-TS 代理：轮询媒体播放列表（m3u8），把新出现的 MPEG-TS 分片按顺序
 * 下载并串联成一条**无界 TS 流**，经本地 HTTP（127.0.0.1）单流吐给系统
 * MediaPlayer，由 MPEG2TSExtractor 直接解复用（API 9+，见 DashTsProxy 注释）。
 *
 * 与 DashTsProxy 的区别：
 *  - DashTsProxy 处理点播 DASH（fMP4 -> TsMuxer 转封装，sidx seek）；
 *  - LiveTsProxy 处理直播 HLS：分片本身就是 TS，纯转发，无需转封装。
 *
 * 协议细节：
 *  - master m3u8（含 EXT-X-STREAM-INF）时自动下钻一层取第一个变体；
 *  - 用绝对序号（EXT-X-MEDIA-SEQUENCE + 窗口偏移）去重，只下载新分片；
 *  - 分片拉取失败不阻塞后续（窗口滚动会自动跳过）；列表连续失败
 *    MAX_POLL_FAILURES 次则断流（MediaPlayer 报错 -> 上层回退 IJK）。
 *
 * 局限：无界流 => 系统播放器时长 00:00、不可 seek（与 DashTsProxy 直播语义一致）。
 */
public class LiveTsProxy {

    private static final String TAG = "LiveTsProxy";
    /** 无新分片时轮询 m3u8 的间隔（直播 targetduration 通常 2~4s）。 */
    private static final long POLL_INTERVAL_MS = 1000;
    /** m3u8/分片下载超时；必须短于分片时长，否则会越攒越少。 */
    private static final int FETCH_TIMEOUT_MS = 8000;
    /** 列表连续失败该次数后进入恢复等待（停播窗口期），再超时才断流。 */
    private static final int MAX_POLL_FAILURES = 5;
    /** 恢复等待上限：覆盖"停播→重新开播（地址会换签名）"的窗口期。 */
    private static final long RECOVERY_TIMEOUT_MS = 90000L;
    /** 恢复等待期间列表/分片重试间隔。 */
    private static final long RECOVERY_RETRY_MS = 5000L;

    private final String mPlaylistUrl;
    private final Map<String, String> mRequestHeaders;

    private ServerSocket mServer;
    private Thread mServerThread;
    private volatile boolean mRunning;
    private volatile Thread mStreamThread;
    private volatile boolean mCancelled;
    private volatile String mLocalUrl;
    private volatile String mFailReason = "";
    /** streamLoop 实际使用的当前媒体列表地址（恢复期可被刷新替换）。 */
    private volatile String mPlaylistUrlRef;

    public LiveTsProxy(String playlistUrl, Map<String, String> requestHeaders) {
        mPlaylistUrl = playlistUrl;
        mRequestHeaders = requestHeaders;
    }

    public String getFailReason() { return mFailReason; }

    /** True after {@link #start()} bound its server socket successfully. */
    public boolean isStarted() { return mLocalUrl != null; }

    public String getLocalUrl() { return mLocalUrl; }

    /** Bind the server socket and start the accept loop. */
    public String start() throws IOException {
        mServer = new ServerSocket();
        mServer.setReuseAddress(true);
        mServer.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
        mLocalUrl = "http://127.0.0.1:" + mServer.getLocalPort() + "/stream";
        mRunning = true;
        mServerThread = new Thread(new Runnable() {
            public void run() {
                acceptLoop();
            }
        }, "LiveTsAccept");
        mServerThread.start();
        return mLocalUrl;
    }

    public void stop() {
        mRunning = false;
        cancelStreamThread();
        if (mServer != null) {
            try { mServer.close(); } catch (IOException ignored) {}
            mServer = null;
        }
    }

    private void acceptLoop() {
        while (mRunning) {
            final Socket client;
            try {
                client = mServer.accept();
            } catch (IOException e) {
                if (mRunning) Log.w(TAG, "accept failed: " + e.getMessage());
                break;
            }
            Thread t = new Thread(new Runnable() {
                public void run() {
                    handleRequest(client);
                }
            }, "LiveTsConn");
            t.setDaemon(true);
            t.start();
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
            String line;
            String rangeHeader = null;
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
            // 直播无界流不支持 Range seek（同 MPEG2TSExtractor 无 seek 能力），
            // Range 头仅记录日志，一律从当前直播边缘开始吐流。
            serveStream(client);
        } catch (Throwable t) {
            if (!(t instanceof java.net.SocketException)) {
                Log.e(TAG, "handleRequest error", t);
            }
        } finally {
            try { client.close(); } catch (Exception ignored) {}
        }
    }

    private void serveStream(Socket client) {
        OutputStream out = null;
        try {
            out = client.getOutputStream();
            out.write(("HTTP/1.0 200 OK\r\n"
                    + "Content-Type: video/mp2t\r\n"
                    + "Connection: close\r\n\r\n").getBytes("US-ASCII"));
            out.flush();

            cancelStreamThread();
            mCancelled = false;
            final OutputStream streamOut = out;
            Thread t = new Thread(new Runnable() {
                public void run() {
                    streamLoop(streamOut);
                }
            }, "LiveTsStream");
            t.setDaemon(true);
            mStreamThread = t;
            t.start();

            // The stream loop owns writes; this thread waits for the client to
            // disconnect (stop / reconnect), then cancels the loop.
            while (mRunning && t.isAlive()) {
                try { Thread.sleep(250); } catch (InterruptedException ie) { break; }
            }
        } catch (Throwable t) {
            Log.e(TAG, "serveStream error", t);
        } finally {
            cancelStreamThread();
            if (out != null) {
                try { out.close(); } catch (Exception ignored) {}
            }
        }
    }

    private void cancelStreamThread() {
        mCancelled = true;
        Thread t = mStreamThread;
        if (t != null && t.isAlive()) {
            try { t.join(1500); } catch (InterruptedException ignored) {}
        }
        mStreamThread = null;
    }

    // ---------- stream loop: playlist polling + segment relay ----------

    /**
     * 恢复等待回调：列表持续 404/超时（典型为停播后重新开播，签名地址已过期）时
     * 由代理调用，实现方应重新请求 getRoomPlayInfo 并返回新的 m3u8 地址；
     * 返回 null 表示房间仍未开播。
     */
    public interface PlaylistRefreshListener {
        String onPlaylistExpired();
    }

    private volatile PlaylistRefreshListener mRefreshListener;

    public void setPlaylistRefreshListener(PlaylistRefreshListener l) {
        mRefreshListener = l;
    }

    private void streamLoop(OutputStream out) {
        long nextSeq = -1;   // 下一个要下载的分片绝对序号
        int failCount = 0;
        try {
            String playlistUrl = resolveVariant(mPlaylistUrl);
            if (playlistUrl == null) {
                mFailReason = "playlist resolve failed";
                return;
            }
            mPlaylistUrlRef = playlistUrl;
            Log.i(TAG, "media playlist: " + playlistUrl);

            while (mRunning && !mCancelled) {
                HlsPlaylist pl = fetchPlaylist(mPlaylistUrlRef);
                if (pl == null) {
                    failCount++;
                    if (failCount >= MAX_POLL_FAILURES) {
                        // 进入恢复等待：停播→开播期间 socket 保持打开，
                        // MediaPlayer 侧表现为持续 buffering 而非报错。
                        if (!waitRecovery()) {
                            mFailReason = "playlist fetch failed x" + failCount;
                            Log.e(TAG, mFailReason);
                            return;
                        }
                        // waitRecovery 已把 mPlaylistUrlRef 换成新地址；
                        // 新列表的 MEDIA-SEQUENCE 从头计，必须重置游标
                        nextSeq = -1;
                        failCount = 0;
                        continue;
                    }
                    sleep(POLL_INTERVAL_MS);
                    continue;
                }
                failCount = 0;

                int windowEnd = pl.mediaSequence + pl.segments.size();
                for (int seq = (int) Math.max(nextSeq, pl.mediaSequence);
                        seq < windowEnd; seq++) {
                    if (mCancelled || !mRunning) return;
                    String segUrl = pl.segments.get(seq - pl.mediaSequence);
                    byte[] data = fetchSegment(segUrl);
                    if (data == null || data.length == 0) {
                        // 跳过失败分片（序号推进，窗口滚动后自动放弃）
                        Log.w(TAG, "segment fetch failed, skip seq " + seq);
                        continue;
                    }
                    out.write(data);
                    out.flush();
                }
                nextSeq = Math.max(nextSeq, windowEnd);
                sleep(POLL_INTERVAL_MS);
            }
        } catch (Throwable t) {
            // 客户端断开表现为 SocketException（write 失败），属正常退出
            if (!(t instanceof java.net.SocketException)) {
                Log.e(TAG, "streamLoop error", t);
            }
            if (mFailReason.length() == 0) {
                mFailReason = t.getMessage() == null ? t.toString() : t.getMessage();
            }
        } finally {
            try { out.close(); } catch (Exception ignored) {}
        }
    }

    private void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * 恢复等待：停播窗口期内保持客户端 socket 打开（MediaPlayer 持续 buffering），
     * 定期重试列表；超过 RECOVERY_TIMEOUT_MS 才放弃断流。
     * 若配置了刷新回调，先尝试拿新签名地址（停播后重新开播地址必换）。
     */
    private boolean waitRecovery() {
        long deadline = System.currentTimeMillis() + RECOVERY_TIMEOUT_MS;
        Log.i(TAG, "playlist unreachable, entering recovery wait (" + RECOVERY_TIMEOUT_MS / 1000 + "s)");
        while (mRunning && !mCancelled && System.currentTimeMillis() < deadline) {
            if (mRefreshListener != null) {
                String fresh = null;
                try {
                    fresh = mRefreshListener.onPlaylistExpired();
                } catch (Throwable t) {
                    Log.w(TAG, "refresh listener error: " + t.getMessage());
                }
                if (fresh != null && fresh.length() > 0 && !fresh.equals(mPlaylistUrl)) {
                    Log.i(TAG, "playlist refreshed");
                    // 换地址后重新 resolveVariant（master→media 一层）
                    String variant = resolveVariant(fresh);
                    if (variant != null) {
                        mPlaylistUrlRef = variant;
                        return true;
                    }
                }
                sleep(RECOVERY_RETRY_MS);
            } else {
                // 无回调：直接原地重试旧地址（短停播/CDN 抖动能自愈）
                String probe = resolveVariant(mPlaylistUrl);
                if (probe != null) {
                    mPlaylistUrlRef = probe;
                    return true;
                }
                sleep(RECOVERY_RETRY_MS);
            }
        }
        return false;
    }

    // ---------- HLS playlist ----------

    private static final class HlsPlaylist {
        int mediaSequence = 0;
        int targetDuration = 2;
        boolean endList = false;
        final List<String> segments = new ArrayList<String>();
    }

    /** master m3u8 -> 第一个变体；media m3u8 原样返回。失败返回 null。 */
    private String resolveVariant(String url) {
        try {
            String body = fetchText(url);
            if (body == null) return null;
            if (!body.contains("#EXT-X-STREAM-INF")) return url;
            URL base = new URL(url);
            BufferedReader r = new BufferedReader(new StringReader(body));
            boolean pending = false;
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.startsWith("#EXT-X-STREAM-INF")) {
                    pending = true;
                } else if (pending && line.length() > 0 && !line.startsWith("#")) {
                    return new URL(base, line).toString();
                }
            }
            return null;
        } catch (IOException e) {
            Log.w(TAG, "resolveVariant: " + e.getMessage());
            return null;
        }
    }

    private HlsPlaylist fetchPlaylist(String url) {
        try {
            String body = fetchText(url);
            if (body == null) return null;
            HlsPlaylist pl = new HlsPlaylist();
            URL base = new URL(url);
            BufferedReader r = new BufferedReader(new StringReader(body));
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.length() == 0) continue;
                if (line.startsWith("#EXT-X-MEDIA-SEQUENCE:")) {
                    pl.mediaSequence = parseAttrInt(line.substring(line.indexOf(':') + 1));
                } else if (line.startsWith("#EXT-X-TARGETDURATION:")) {
                    pl.targetDuration = parseAttrInt(line.substring(line.indexOf(':') + 1));
                } else if (line.startsWith("#EXT-X-ENDLIST")) {
                    pl.endList = true;
                } else if (line.startsWith("#EXT-X-MAP:")) {
                    // fmp4 播放列表才会出现；纯 TS 模式不处理 init 分片
                    Log.i(TAG, "EXT-X-MAP present (fmp4 playlist?)");
                } else if (!line.startsWith("#")) {
                    pl.segments.add(new URL(base, line).toString());
                }
            }
            return pl;
        } catch (IOException e) {
            Log.w(TAG, "fetchPlaylist: " + e.getMessage());
            return null;
        }
    }

    private static int parseAttrInt(String s) {
        try {
            int end = 0;
            while (end < s.length() && Character.isDigit(s.charAt(end))) end++;
            return Integer.parseInt(s.substring(0, end));
        } catch (Throwable t) {
            return 0;
        }
    }

    // ---------- remote fetch (mirrors DashTsProxy / LocalStreamProxy) ----------

    private String fetchText(String url) throws IOException {
        RemoteConn conn = openRemoteConnection(url, null);
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code + " for playlist");
            }
            InputStream is = new BufferedInputStream(conn.getInputStream(), 16384);
            StringBuilder sb = new StringBuilder();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) {
                sb.append(new String(buf, 0, n, "UTF-8"));
            }
            is.close();
            return sb.toString();
        } finally {
            try { conn.disconnect(); } catch (Throwable t) {}
        }
    }

    private byte[] fetchSegment(String url) {
        RemoteConn conn = null;
        InputStream is = null;
        try {
            conn = openRemoteConnection(url, null);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code + " for segment");
            }
            is = new BufferedInputStream(conn.getInputStream(), 32768);
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream(128 * 1024);
            byte[] buf = new byte[32768];
            int n;
            while ((n = is.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            is.close();
            return bos.toByteArray();
        } catch (Throwable t) {
            Log.w(TAG, "fetchSegment: " + t.getMessage());
            return null;
        } finally {
            try { if (is != null) is.close(); } catch (Throwable t) {}
            try { if (conn != null) conn.disconnect(); } catch (Throwable t) {}
        }
    }

    // ---------- remote connection (copied from DashTsProxy) ----------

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
            conn.setReadTimeout(FETCH_TIMEOUT_MS);
            if (mRequestHeaders != null) {
                for (Map.Entry<String, String> e : mRequestHeaders.entrySet()) {
                    conn.setRequestProperty(e.getKey(), e.getValue());
                }
            }
            conn.setRequestProperty("User-Agent", tv.biliclassic.util.NetWorkUtil.USER_AGENT_WEB);
            conn.setRequestProperty("Accept", "*/*");
            conn.connect();
            final int code = conn.getResponseCode();
            if (code >= 300 && code < 400) {
                String location = conn.getHeader("Location");
                conn.disconnect();
                if (location == null || location.length() == 0) {
                    throw new IOException("TLS redirect without Location: " + code);
                }
                currentUrl = new URL(new URL(currentUrl), location).toString();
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
                (java.net.HttpURLConnection) new URL(targetUrl).openConnection();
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
        conn.setReadTimeout(FETCH_TIMEOUT_MS);
        conn.setInstanceFollowRedirects(true);
        if (mRequestHeaders != null) {
            for (Map.Entry<String, String> e : mRequestHeaders.entrySet()) {
                conn.setRequestProperty(e.getKey(), e.getValue());
            }
        }
        conn.setRequestProperty("User-Agent", tv.biliclassic.util.NetWorkUtil.USER_AGENT_WEB);
        conn.setRequestProperty("Accept", "*/*");
        conn.connect();
        final java.net.HttpURLConnection c = conn;
        return new RemoteConn() {
            public int getResponseCode() throws IOException { return c.getResponseCode(); }
            public InputStream getInputStream() throws IOException { return c.getInputStream(); }
            public void disconnect() { c.disconnect(); }
        };
    }
}
