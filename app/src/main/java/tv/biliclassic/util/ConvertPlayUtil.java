package tv.biliclassic.util;

import android.util.Log;

import org.json.JSONObject;

/**
 * 转码播放取地址工具：把原始视频地址转成H.264 Baseline，
 *
 * 注意：转码是同步长耗时（几百秒），必须在后台线程调用。
 */
public class ConvertPlayUtil {
    private static final String TAG = "ConvertPlay";

    private static final String KEY_INSTALL_ID = "convert_install_id";
    private static final String KEY_TOKEN = "convert_token";

    // 每台服务器各自的 token（新/旧服务器注册表不保证共享）
    private static final java.util.HashMap<String, String> sTokenCache =
            new java.util.HashMap<String, String>();
    private static boolean sTooLarge;

    // 转码服务器探测：只保留 /health 可用的服务器，按响应耗时从快到慢排序。
    // 结果缓存 5 分钟；某次转码全部失败时立即失效，下次重新探测。
    private static final long SERVER_PROBE_TTL_MS = 5 * 60 * 1000L;
    private static final Object sServerLock = new Object();
    private static String[] sOrderedBases;
    private static long sOrderedBasesAt;

    /** AUTH_MASKED 逐字符 XOR 0x5A，
        避免密钥明文直接出现在 dex 字符串里（其实根本没有任何用，因为这是GPLv3开源的，目前防护主要是在服务端，这只能防君子不防小人233） */
    private static final int[] AUTH_MASKED = {
        62,59,104,63,106,63,60,62,111,107,57,105,62,108,106,107,60,108,104,99,63,99,63,98,
        109,98,59,59,111,57,105,104,107,98,110,107,99,62,111,59,63,56,110,111,99,57,108,105,
        111,111,57,110,60,107,108,109,110,56,105,56,56,104,62,63
    };

    private static String sAuthSecret;

    private static String getAuthSecret() {
        if (sAuthSecret == null) {
            char[] c = new char[AUTH_MASKED.length];
            for (int i = 0; i < AUTH_MASKED.length; i++) {
                c[i] = (char) (AUTH_MASKED[i] ^ 0x5A);
            }
            sAuthSecret = new String(c);
        }
        return sAuthSecret;
    }

    /** HmacSHA1(secret, message) 的十六进制串；失败返回 null（上层回退原地址）。 */
    private static String hmacSha1Hex(String message) {
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA1");
            mac.init(new javax.crypto.spec.SecretKeySpec(
                    getAuthSecret().getBytes("UTF-8"), "HmacSHA1"));
            byte[] raw = mac.doFinal(message.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder(raw.length * 2);
            for (byte b : raw) {
                int v = b & 0xff;
                if (v < 16) sb.append('0');
                sb.append(Integer.toHexString(v));
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    /** 转码播放是否开启且设备符合条件（安卓 5.0 以下且无 NEON：NEON 能硬解/软解原画质，不需要转码） */
    public static boolean isConvertEnabled() {
        return tv.biliclassic.SettingsActivity.isConvertPlayEnabled()
                && tv.biliclassic.util.SdkHelper.getSdkInt() < 21
                && tv.biliclassic.util.DeviceUtils.isTranscodePlaySupported();
    }

    /**
     * 转码播放：开启且系统<5.0 时把地址转成240P；失败则回退原地址。
     * 必须在后台线程调用。
     */
    public static String convertPlayUrl(String rawUrl, String name) {
        if (rawUrl == null || rawUrl.length() == 0) return rawUrl;
        if (!isConvertEnabled()) return rawUrl;
        String conv = fetchTranscodedUrl(rawUrl, name);
        return (conv != null && conv.length() > 0) ? conv : rawUrl;
    }

    /**
     * 调 /transcode 转码，返回可播放的 http 地址；失败返回 null。
     * 第一次会先 /register 换每设备 token（缓存在 SharedPreferences）。
     * 必须在后台线程调用。
     */
    public static String fetchTranscodedUrl(String srcUrl, String name) {
        sTooLarge = false;
        String[] bases = orderedBases();
        // 先试探测出来最快的可用服务器；失败再按顺序回退
        for (int i = 0; i < bases.length; i++) {
            String url = tryBase(bases[i], srcUrl);
            if (url != null) {
                if (isHostResolvable(url)) {
                    Log.i(TAG, "using transcoder " + bases[i]);
                    return url;
                }
                Log.e(TAG, "transcoded host unresolved: " + url);
            }
            // Դ��Ƶ���󣺻�������Ҳû�ã�ֱ�ӻ���ԭ����
            if (sTooLarge) return null;
        }
        synchronized (sServerLock) {
            sOrderedBasesAt = 0; // 下次调用重新探测
        }
        return null;
    }

    private static String[] collectBases() {
        String[] raw = new String[]{
                tv.biliclassic.SettingsActivity.getConvertPlayApiBase(),
                tv.biliclassic.SettingsActivity.getConvertPlayApiBaseFallback(),
                tv.biliclassic.SettingsActivity.getConvertPlayApiBaseFallback2()};
        java.util.ArrayList list = new java.util.ArrayList();
        for (int i = 0; i < raw.length; i++) {
            String base = raw[i];
            if (base == null) continue;
            base = base.trim();
            while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
            if (base.length() == 0) continue;
            if (!list.contains(base)) list.add(base);
        }
        return (String[]) list.toArray(new String[0]);
    }

    /** GET /health；200 且带 video-transcode 标记才算可用，outMs[0] 记录耗时。 */
    private static boolean probeBase(String base, long[] outMs) {
        java.net.HttpURLConnection conn = null;
        long start = android.os.SystemClock.elapsedRealtime();
        try {
            java.net.URL u = new java.net.URL(base + "/health");
            conn = (java.net.HttpURLConnection) u.openConnection();
            conn.setRequestProperty("User-Agent", "BiliClassic");
            conn.setUseCaches(false);
            conn.setRequestProperty("Cache-Control", "no-cache");
            conn.setConnectTimeout(1500);
            conn.setReadTimeout(2500);
            int code = conn.getResponseCode();
            if (code != 200) {
                Log.i(TAG, "probe " + base + " -> HTTP " + code);
                return false;
            }
            java.io.InputStream is = conn.getInputStream();
            java.io.BufferedReader reader = new java.io.BufferedReader(
                    new java.io.InputStreamReader(is, "UTF-8"));
            StringBuilder body = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) body.append(line);
            reader.close();
            JSONObject health = new JSONObject(body.toString());
            boolean ok = health.optBoolean("ok", false)
                    && "video-transcode".equals(health.optString("service"))
                    && health.optBoolean("ffmpeg", false);
            Log.i(TAG, "probe " + base + " -> " + (ok ? "ok" : "unexpected body"));
            return ok;
        } catch (Exception e) {
            Log.i(TAG, "probe " + base + " -> " + e);
            return false;
        } finally {
            outMs[0] = android.os.SystemClock.elapsedRealtime() - start;
            try {
                if (conn != null) conn.disconnect();
            } catch (Throwable t) {
            }
        }
    }

    private static String[] orderedBases() {
        synchronized (sServerLock) {
            long now = android.os.SystemClock.elapsedRealtime();
            if (sOrderedBases != null && now - sOrderedBasesAt < SERVER_PROBE_TTL_MS)
                return sOrderedBases;

            String[] all = collectBases();
            long[] ms = new long[all.length];
            boolean[] ok = new boolean[all.length];
            for (int i = 0; i < all.length; i++) {
                long[] t = new long[1];
                ok[i] = probeBase(all[i], t);
                ms[i] = t[0];
            }

            java.util.ArrayList list = new java.util.ArrayList();
            while (true) {
                int best = -1;
                for (int i = 0; i < all.length; i++) {
                    if (!ok[i]) continue;
                    if (best < 0 || ms[i] < ms[best]) best = i;
                }
                if (best < 0) break;
                list.add(all[best]);
                ok[best] = false;
            }
            if (list.size() == 0) {
                // 探测全部失败（离线/超时）：退回原配置顺序，交给真实请求判断。
                for (int i = 0; i < all.length; i++) list.add(all[i]);
            }
            sOrderedBases = (String[]) list.toArray(new String[0]);
            sOrderedBasesAt = now;
            StringBuilder log = new StringBuilder("transcoder order:");
            for (int i = 0; i < sOrderedBases.length; i++) log.append(' ').append(sOrderedBases[i]);
            Log.i(TAG, log.toString());
            return sOrderedBases;
        }
    }

    private static boolean isHostResolvable(String url) {
        try {
            String host = new java.net.URL(url).getHost();
            if (host == null || host.length() == 0) return false;
            java.net.InetAddress.getByName(host);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 针对某台服务器：注册/复用 token，转码；token 失效则重注册重试一次。 */
    private static String tryBase(String base, String srcUrl) {
        String api = base + "/transcode";
        String token = getCachedToken(base);
        if (token == null) token = registerToken(base);
        if (token == null) return null;
        String url = doTranscode(api, srcUrl, token);
        if (url != null) return url;
        if (sTooLarge) return null;
        // token 可能已被服务端作废：清掉重新注册再试一次
        clearToken(base);
        String token2 = registerToken(base);
        if (token2 == null) return null;
        return doTranscode(api, srcUrl, token2);
    }

    private static String tokenKey(String base) {
        // 三台服务器各有注册表，token 槽按 base 的主机+端口区分
        String hostPart = "";
        try {
            hostPart = new java.net.URL(base).getHost()
                    + ":" + new java.net.URL(base).getPort();
        } catch (Throwable t) {
            hostPart = base;
        }
        return KEY_TOKEN + "_" + hostPart.replaceAll("[^A-Za-z0-9]", "");
    }

    private static String getCachedToken(String base) {
        String k = tokenKey(base);
        if (!sTokenCache.containsKey(k)) {
            sTokenCache.put(k, SharedPreferencesUtil.getString(k, ""));
        }
        String t = sTokenCache.get(k);
        return (t != null && t.length() > 0) ? t : null;
    }

    private static void saveToken(String base, String token) {
        String k = tokenKey(base);
        sTokenCache.put(k, token);
        SharedPreferencesUtil.putString(k, token);
    }

    private static void clearToken(String base) {
        String k = tokenKey(base);
        sTokenCache.put(k, "");
        SharedPreferencesUtil.putString(k, "");
    }

    private static String doTranscode(String api, String srcUrl, String token) {
        try {
            JSONObject body = new JSONObject();
            body.put("bucket", tv.biliclassic.SettingsActivity.getConvertPlayBucket());
            body.put("region", tv.biliclassic.SettingsActivity.getConvertPlayRegion());
            body.put("src_url", srcUrl);
            body.put("token", token);
            // 转码输出格式（设置页可选）：h264/mpeg4/3gp/mpeg1/wmv，服务端不认时按 h264
            body.put("format", tv.biliclassic.SettingsActivity.getConvertFormat());
            // 不传 name：让服务端按 src_url 文件名(含 cid)生成唯一 out_key，
            // 避免不同视频都叫 video.mp4 互相覆盖
            String[] resp = httpPostJson(api, body);
            int code = Integer.parseInt(resp[0]);
            if (code >= 200 && code < 300) {
                JSONObject res = new JSONObject(resp[1]);
                String url = res.optString("url", "");
                if (url.length() > 0) {
                    // 老设备无法校验 HTTPS 证书，COS 输出地址强制转成 http 才能在线流播
                    if (url.startsWith("https://")) {
                        url = "http://" + url.substring("https://".length());
                    }
                    Log.e(TAG, "转码成功: " + url);
                    return url;
                }
            } else {
                Log.e(TAG, "转码失败 code=" + code + " body=" + resp[1]);
                // 源视频超过 100MB：服务端拒收，提示用户并直接回退原画质
                if (resp[1] != null && resp[1].contains("过长")) {
                    sTooLarge = true;
                    String hint = resp[1];
                    try {
                        hint = new JSONObject(resp[1]).optString("error", resp[1]);
                    } catch (Exception e) {
                    }
                    showToast(hint);
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "转码异常", e);
        }
        return null;
    }

    /** /register 用全局密钥签名换每设备 token；同一设备返回同一 token。失败返回 null。 */
    private static String registerToken(String base) {
        String installId = getInstallId();
        // 老设备系统时钟可能严重错误（如时钟回到 1970/1980），
        // 直接用本机时间签名会被服务端判为“签名过期”。先取服务器时钟算 ts。
        String ts = getServerTs(base);
        if (ts == null) {
            ts = Long.toString(System.currentTimeMillis() / 1000L);
        }
        String sig = hmacSha1Hex(ts + "|" + installId);
        try {
            JSONObject body = new JSONObject();
            body.put("bucket", tv.biliclassic.SettingsActivity.getConvertPlayBucket());
            body.put("region", tv.biliclassic.SettingsActivity.getConvertPlayRegion());
            body.put("install_id", installId);
            body.put("ts", ts);
            if (sig != null) body.put("sig", sig);
            String[] resp = httpPostJson(base + "/register", body);
            int code = Integer.parseInt(resp[0]);
            if (code >= 200 && code < 300) {
                JSONObject res = new JSONObject(resp[1]);
                String token = res.optString("token", "");
                if (token.length() > 0) {
                    saveToken(base, token);
                    Log.e(TAG, "注册成功 install=" + installId + " base=" + base);
                    return token;
                }
            } else {
                Log.e(TAG, "注册失败 base=" + base + " code=" + code + " body=" + resp[1]);
            }
        } catch (Exception e) {
            Log.e(TAG, "注册异常 base=" + base, e);
        }
        return null;
    }

    /** GET /health 取服务器秒级时间戳，用于老设备时钟错误时签名。失败返回 null。 */
    private static String getServerTs(String base) {
        java.net.HttpURLConnection conn = null;
        try {
            java.net.URL u = new java.net.URL(base + "/health");
            conn = (java.net.HttpURLConnection) u.openConnection();
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);
            int code = conn.getResponseCode();
            if (code == 200) {
                java.io.InputStream is = conn.getInputStream();
                StringBuilder sb = new StringBuilder();
                java.io.BufferedReader br = new java.io.BufferedReader(
                        new java.io.InputStreamReader(is, "UTF-8"));
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                br.close();
                JSONObject o = new JSONObject(sb.toString());
                long ts = o.optLong("ts", 0);
                if (ts > 0) return Long.toString(ts);
            }
        } catch (Exception e) {
            Log.e(TAG, "获取服务器时间失败", e);
        } finally {
            try {
                if (conn != null) conn.disconnect();
            } catch (Throwable t) {
            }
        }
        return null;
    }

    /** POST JSON，返回 [状态码, 响应体]。转码读超时按函数最长耗时放宽。 */
    private static String[] httpPostJson(String url, JSONObject body) throws Exception {
        java.net.URL u = new java.net.URL(url);
        java.net.HttpURLConnection conn = (java.net.HttpURLConnection) u.openConnection();
        conn.setRequestMethod("POST");
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        conn.setDoOutput(true);
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(900000);
        java.io.OutputStream os = conn.getOutputStream();
        os.write(body.toString().getBytes("UTF-8"));
        os.close();
        int code = conn.getResponseCode();
        java.io.InputStream is = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
        StringBuilder sb = new StringBuilder();
        if (is != null) {
            java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(is, "UTF-8"));
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
        }
        conn.disconnect();
        return new String[]{Integer.toString(code), sb.toString()};
    }

    /** 主线程弹提示（供后台线程调用）。 */
    private static void showToast(final String msg) {
        try {
            final android.content.Context ctx = tv.biliclassic.util.SharedPreferencesUtil.getAppContext();
            if (ctx == null) return;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                public void run() {
                    try {
                        android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_LONG).show();
                    } catch (Throwable t) {
                    }
                }
            });
        } catch (Throwable t) {
        }
    }

    private static String getInstallId() {
        String id = SharedPreferencesUtil.getString(KEY_INSTALL_ID, "");
        if (id.length() == 0) {
            id = randomHex(16);
            SharedPreferencesUtil.putString(KEY_INSTALL_ID, id);
        }
        return id;
    }

    private static String randomHex(int bytes) {
        try {
            java.security.SecureRandom r = java.security.SecureRandom.getInstance("SHA1PRNG");
            byte[] b = new byte[bytes];
            r.nextBytes(b);
            StringBuilder sb = new StringBuilder(bytes * 2);
            for (byte x : b) {
                int v = x & 0xff;
                if (v < 16) sb.append('0');
                sb.append(Integer.toHexString(v));
            }
            return sb.toString();
        } catch (Exception e) {
            return Long.toHexString(System.currentTimeMillis()) + Long.toHexString(System.nanoTime());
        }
    }
}
