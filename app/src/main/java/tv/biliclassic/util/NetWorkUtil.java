/*
 * 本软件基于以下项目修改，致谢前辈：
 *   - 哔哩终端 (BiliTerminal) by RobinNotBad
 *   - 腕上哔哩 (WristBilibili) by luern0313
 *
 * 本程序是自由软件，遵循 GNU 通用公共许可证第 3 版（或更高版本）发布。
 * 你可以重新分发或修改它，希望它能为你带来快乐。
 *
 * 详情请参阅 GNU 通用公共许可证：
 * <https://www.gnu.org/licenses/>
 *
 * 修改者：一只毛子球 (BiliClassic)
 * 修改时间：2026年6月19日
 *
 * 安卓1也要看B站！
 */
package tv.biliclassic.util;

import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.X509TrustManager;

public class NetWorkUtil {

    public static final String USER_AGENT_WEB = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.6261.95 Safari/537.36";

    // 默认请求头，用于各API调用
    public static ArrayList webHeaders = new ArrayList();

    private static final int CONNECT_TIMEOUT = 15000;
    private static final int READ_TIMEOUT = 15000;
    private static final int MAX_REDIRECT_COUNT = 5;
    // 请求自动重试
    private static final int MAX_RETRY_COUNT = 2;

    // 根据当前语言设置返回 Accept-Language 值
    public static String getAcceptLanguage() {
        String locale = LocaleHelper.getCurrentLocale();
        if ("zh_TW".equals(locale)) {
            return "zh-TW,zh;q=0.9,en;q=0.8";
        }
        return "zh-CN,zh;q=0.9,en;q=0.8";
    }

    // 线程安全的 Cookie 存储
    private static String sCookieString = "";

    // 强制携带登录 Cookie 标志（用于 无痕模式 下仍需登录才能使用的功能，如播放历史）
    private static boolean sForceLogin = false;

    public static void setForceLogin(boolean force) {
        sForceLogin = force;
    }

    public static synchronized String getCookieString() {
        return sCookieString;
    }

    public static synchronized void setCookieString(String cookie) {
        if (cookie == null) cookie = "";
        sCookieString = mergeCookies(sCookieString, cookie);
    }

    public static synchronized void ensureBrowserCookies() {
        Map cookieMap = parseCookieMap(SharedPreferencesUtil.getString("cookies", ""));

        // b_nut
        if (!cookieMap.containsKey("b_nut")) {
            cookieMap.put("b_nut", String.valueOf(System.currentTimeMillis() / 1000));
        }

        // b_lsid: 8位大写hex + "_" + 当前时间hex
        if (!cookieMap.containsKey("b_lsid")) {
            java.util.Random rnd = new java.util.Random();
            String hex = "0123456789ABCDEF";
            StringBuffer sb = new StringBuffer();
            for (int i = 0; i < 8; i++) sb.append(hex.charAt(rnd.nextInt(16)));
            sb.append("_");
            sb.append(Long.toHexString(System.currentTimeMillis()).toUpperCase());
            cookieMap.put("b_lsid", sb.toString());
        }

        // _uuid: 8-4-4-4-12 + 5位time%100000 + infoc
        if (!cookieMap.containsKey("_uuid")) {
            java.util.Random rnd = new java.util.Random();
            String hex = "0123456789ABCDEF";
            StringBuffer sb = new StringBuffer();
            int[] groups = {8, 4, 4, 4, 12};
            for (int g = 0; g < groups.length; g++) {
                for (int i = 0; i < groups[g]; i++) sb.append(hex.charAt(rnd.nextInt(16)));
                if (g < groups.length - 1) sb.append("-");
            }
            sb.append(String.format("%05d", System.currentTimeMillis() % 100000));
            sb.append("infoc");
            cookieMap.put("_uuid", sb.toString());
        }

        // LIVE_BUVID
        if (!cookieMap.containsKey("LIVE_BUVID")) {
            long min = 1000000000000000L;
            long max = 9999999999999999L;
            cookieMap.put("LIVE_BUVID", "AUTO" + (min + (long)(new java.util.Random().nextDouble() * (max - min))));
        }

        // browser_resolution (默认1280x720)
        if (!cookieMap.containsKey("browser_resolution")) {
            cookieMap.put("browser_resolution", "1280-720");
        }

        // buvid_fp (随机32位hex)
        if (!cookieMap.containsKey("buvid_fp")) {
            java.util.Random rnd = new java.util.Random();
            String hex = "0123456789abcdef";
            StringBuffer sb = new StringBuffer();
            for (int i = 0; i < 32; i++) sb.append(hex.charAt(rnd.nextInt(16)));
            cookieMap.put("buvid_fp", sb.toString());
        }

        // 其他静态cookie
        if (!cookieMap.containsKey("enable_web_push")) cookieMap.put("enable_web_push", "DISABLE");
        if (!cookieMap.containsKey("home_feed_column")) cookieMap.put("home_feed_column", "4");
        if (!cookieMap.containsKey("PVID")) cookieMap.put("PVID", "1");

        String newCookie = boundCookie(mapToCookieString(cookieMap));
        SharedPreferencesUtil.putString("cookies", newCookie);
        setCookieString(newCookie);
    }

    public static synchronized void refreshHeaders() {
        ensureBrowserCookies();
        String cookie = boundCookie(cleanCookieString(SharedPreferencesUtil.getString("cookies", "")));
        if (cookie == null) cookie = "";
        SharedPreferencesUtil.putString("cookies", cookie);
        sCookieString = mergeCookies(sCookieString, cookie);
    }

    /**
     * 登录凭证写入后同步本地会话 key：csrf(bili_jct，点赞/评论/收藏 POST 用) 与 mid，
     * 避免新登录的 SESSDATA 与旧 csrf 不匹配导致“csrf 校验失败”。
     */
    public static synchronized void syncLoginState() {
        try {
            String cookie = getCookieString();
            if (cookie == null || cookie.length() == 0) {
                cookie = SharedPreferencesUtil.getString("cookies", "");
            }
            if (cookie == null || cookie.length() == 0) {
                return;
            }
            String csrf = getCsrfFromCookie(cookie);
            if (csrf != null && csrf.length() > 0) {
                SharedPreferencesUtil.putString(SharedPreferencesUtil.csrf, csrf);
            }
            String mid = getInfoFromCookie("DedeUserID", cookie);
            if (mid != null && mid.length() > 0) {
                try {
                    SharedPreferencesUtil.putLong(SharedPreferencesUtil.mid, Long.parseLong(mid));
                } catch (NumberFormatException e) {
                }
            }
        } catch (Throwable ignored) {
        }
    }

    // Cookie 工具方法

    /**
     * Cookie 头长度上限。Cookie 异常膨胀时（老设备上曾导致 createRequest 拼超大字符串、
     * GC spin on suspend 整个 VM 卡死）按项裁剪，丢弃异常超长的单条。
     */
    private static final int MAX_COOKIE_HEADER_LEN = 8192;
    private static final int MAX_COOKIE_PAIR_LEN = 2048;

    public static String boundCookie(String cookie) {
        if (cookie == null || cookie.length() <= MAX_COOKIE_HEADER_LEN) {
            return cookie;
        }
        StringBuffer sb = new StringBuffer(MAX_COOKIE_HEADER_LEN + 16);
        String[] pairs = cookie.split("; ");
        for (int i = 0; i < pairs.length; i++) {
            String p = pairs[i];
            if (p.length() > MAX_COOKIE_PAIR_LEN) {
                continue;
            }
            if (sb.length() + p.length() + 2 > MAX_COOKIE_HEADER_LEN) {
                break;
            }
            if (sb.length() > 0) {
                sb.append("; ");
            }
            sb.append(p);
        }
        return sb.toString();
    }

    /**
     * 合并 Cookie：按名称去重，后面的覆盖前面的
     */
    private static String mergeCookies(String existing, String newCookie) {
        if (newCookie == null || newCookie.length() == 0) {
            return existing == null ? "" : existing;
        }
        if (existing == null || existing.length() == 0) {
            return newCookie;
        }

        Map cookieMap = parseCookieMap(existing);
        Map newMap = parseCookieMap(newCookie);

        for (Iterator it = newMap.keySet().iterator(); it.hasNext(); ) {
            String key = (String) it.next();
            cookieMap.put(key, newMap.get(key));
        }

        return mapToCookieString(cookieMap);
    }

    /**
     * 解析 Cookie 字符串为 Map
     */
    private static Map parseCookieMap(String cookie) {
        Map map = new HashMap();
        if (cookie == null || cookie.length() == 0) {
            return map;
        }
        String[] pairs = cookie.split("; ");
        for (int i = 0; i < pairs.length; i++) {
            String pair = pairs[i];
            int eq = pair.indexOf("=");
            if (eq > 0) {
                String key = pair.substring(0, eq);
                String value = pair.substring(eq + 1);
                map.put(key, value);
            }
        }
        return map;
    }

    /**
     * Map 转 Cookie 字符串
     */
    private static String mapToCookieString(Map map) {
        StringBuffer sb = new StringBuffer();
        for (Iterator it = map.keySet().iterator(); it.hasNext(); ) {
            String key = (String) it.next();
            String value = (String) map.get(key);
            if (sb.length() > 0) {
                sb.append("; ");
            }
            sb.append(key).append("=").append(value);
        }
        return sb.toString();
    }

    /**
     * 从 Cookie 字符串中获取指定名称的值（自动 URL 解码）
     * 修复：使用正则提取，避免 JSON 污染
     */
    public static synchronized String getInfoFromCookie(String name, String cookie) {
        if (cookie == null || cookie.length() == 0) {
            return "";
        }

        // 直接用正则提取，避免 parseCookieMap 解析 JSON 污染
        java.util.regex.Pattern p = java.util.regex.Pattern.compile(name + "=([^;\\s]+)");
        java.util.regex.Matcher m = p.matcher(cookie);
        if (m.find()) {
            String value = m.group(1);
            // 如果提取的值包含引号或逗号，说明被污染了，尝试用 URL 解码
            if (value != null && value.length() > 0) {
                try {
                    return URLDecoder.decode(value, "UTF-8");
                } catch (UnsupportedEncodingException e) {
                    return value;
                }
            }
        }
        return "";
    }

    /**
     * 从 Cookie 提取 bili_jct（专门方法，用正则）
     */
    public static synchronized String getCsrfFromCookie(String cookie) {
        if (cookie == null || cookie.length() == 0) {
            return null;
        }
        java.util.regex.Pattern p = java.util.regex.Pattern.compile("bili_jct=([a-f0-9]+)");
        java.util.regex.Matcher m = p.matcher(cookie);
        if (m.find()) {
            return m.group(1);
        }
        return null;
    }

    /**
     * 获取当前 csrf（bili_jct），供点赞/评论/关注/投币等 POST 使用。
     * 优先已保存的 csrf key；为空时再从当前 Cookie 取 bili_jct，
     * 兼容扫码登录凭证来自跨域 Set-Cookie（URL 里只有 ticket）的情况。
     */
    public static synchronized String getCsrf() {
        String csrf = SharedPreferencesUtil.getString("csrf", "");
        if (csrf != null && csrf.length() > 0) {
            return csrf;
        }
        String cookie = getCookieString();
        if (cookie == null || cookie.length() == 0) {
            cookie = SharedPreferencesUtil.getString("cookies", "");
        }
        String fromCookie = getInfoFromCookie("bili_jct", cookie);
        return fromCookie != null ? fromCookie : "";
    }

    // SSL 相关

    private static final X509TrustManager TRUST_ALL_CERTS = new X509TrustManager() {
        public void checkClientTrusted(X509Certificate[] chain, String authType) {}
        public void checkServerTrusted(X509Certificate[] chain, String authType) {}
        public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
    };

    public static final HostnameVerifier TRUST_ALL_HOSTNAMES = new HostnameVerifier() {
        public boolean verify(String hostname, SSLSession session) { return true; }
    };

    public static SSLSocketFactory getTrustAllSSLSocketFactory() {
        // 使用 SSLSocketFactoryCompat 显式启用现代 TLS 协议与加密套件：
        // Android 2.x-4.x 系统默认不会自动协商 TLS 1.2/现代套件，导致握手慢或失败，
        // 而 "部分设备能用、部分设备网络极慢" 正是这个原因。
        try {
            return new SSLSocketFactoryCompat(TRUST_ALL_CERTS);
        } catch (Exception e) {
            Log.e("NetWorkUtil", "创建 SSLSocketFactoryCompat 失败，回退默认: " + e.getMessage());
            try {
                SSLContext sc = SSLContext.getInstance("TLS");
                sc.init(null, new X509TrustManager[]{TRUST_ALL_CERTS}, new java.security.SecureRandom());
                return sc.getSocketFactory();
            } catch (Exception e2) {
                return null;
            }
        }
    }

    /**
     * 为任意 HttpURLConnection 应用兼容 TLS 设置（用于各处直接 openConnection 的 HTTPS 请求）。
     * 若连接不是 HTTPS 则不做任何事。
     */
    public static void applySSLCompat(HttpURLConnection conn, String url) {
        if (conn == null || url == null || !url.startsWith("https")) return;
        if (!(conn instanceof HttpsURLConnection)) return;
        try {
            SSLSocketFactory sslFactory = getTrustAllSSLSocketFactory();
            if (sslFactory != null) {
                ((HttpsURLConnection) conn).setSSLSocketFactory(sslFactory);
            }
            ((HttpsURLConnection) conn).setHostnameVerifier(TRUST_ALL_HOSTNAMES);
        } catch (Exception e) {
        }
    }

    // JSON 请求

    public static JSONObject getJson(String url) throws IOException, JSONException {
        String response = get(url);
        if (response == null || response.length() == 0) {
            throw new JSONException("在访问 " + url + " 时返回数据为空");
        }
        try {
            return new JSONObject(sanitizeJson(response));
        } catch (OutOfMemoryError e) {
            throw new IOException("响应数据过大，内存不足");
        }
    }

    /**
     * 带响应码的 GET（MirrorFetcher 条件请求用）。
     * 与 get() 的区别：304 等非 200 不抛异常，而是通过 codeHolder 返回：
     *  - codeHolder[0]=304 时返回值无意义（应为 null 或缓存值），调用方看码行事；
     *  - 200 时返回响应体；
     *  - 其他 4xx/5xx 返回 null 且码透传。
     * 不做自动重试（调用方是逐源回退，重试反而放大流量）。
     */
    public static String getWithStatus(String url, ArrayList headers, int[] codeHolder,
                                       String[] etagHolder) throws IOException {
        HttpURLConnection conn = null;
        try {
            conn = createConnection(url, "GET", headers);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(10000);
            // API<9 keep-alive 连接池 chunked 解析 bug（见 doGetOnce 内注释）：
            // 老平台强制 Connection: close，避免 chunk 长度行与正文粘连。
            if (SdkHelper.getSdkInt() < 9) {
                conn.setRequestProperty("Connection", "close");
            }
            conn.connect();
            int code = conn.getResponseCode();
            codeHolder[0] = code;
            if (isRedirectCode(code)) {
                String location = conn.getHeaderField("Location");
                if (location != null && location.length() > 0) {
                    // 跟随一次重定向（镜像源常 301 到规范域名）
                    return getWithStatus(location, headers, codeHolder, etagHolder);
                }
                return null;
            }
            if (code != 200) {
                return null; // 304/404/5xx：码已透传，调用方决定
            }
            if (etagHolder != null && etagHolder.length > 0) {
                etagHolder[0] = conn.getHeaderField("ETag");
            }
            return readResponse(conn, code);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    public static JSONObject getJson(String url, ArrayList headers) throws IOException, JSONException {
        // API < 10 无 JSONTokener(Reader) 构造器，因此低版本直接走单次 get()
        if (SdkHelper.getSdkInt() < 10) {
            String response = get(url, headers);
            if (response == null || response.length() == 0) {
                throw new JSONException("在访问 " + url + " 时返回数据为空");
            }
            return new JSONObject(sanitizeJson(response));
        }
        return getJsonStream(url, headers);
    }

    /**
     * 清掉 BOM/前置杂字符并截取 JSON 主体，兼容老 org.json 的严格解析
     * （PHP 输出 BOM、响应前有空白/警告文字等都会导致 syntaxError）
     */
    public static String sanitizeJson(String s) {
        if (s == null) {
            return null;
        }
        if (s.charAt(0) == '\uFEFF') {
            s = s.substring(1);
        }
        s = s.trim();
        int obj = s.indexOf('{');
        int arr = s.indexOf('[');
        int start;
        if (obj < 0) {
            start = arr;
        } else if (arr < 0) {
            start = obj;
        } else {
            start = obj < arr ? obj : arr;
        }
        if (start > 0) {
            s = s.substring(start);
        }
        int end = s.lastIndexOf('}');
        int endArr = s.lastIndexOf(']');
        if (endArr > end) {
            end = endArr;
        }
        if (end >= 0 && end < s.length() - 1) {
            s = s.substring(0, end + 1);
        }
        return s;
    }

    public static boolean isNetworkAvailable(android.content.Context context) {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                    context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            android.net.NetworkInfo info = cm.getActiveNetworkInfo();
            return info != null && info.isConnected();
        } catch (Exception e) {
            return true;
        }
    }

    // GET 请求

    public static String get(String url) throws IOException {
        return get(url, null);
    }

    public static String get(String url, ArrayList headers) throws IOException {
        return getInternal(url, headers, 0);
    }

    private static String getInternal(String url, ArrayList headers, int retryCount) throws IOException {
        IOException lastException = null;
        for (int attempt = 0; attempt <= MAX_RETRY_COUNT; attempt++) {
            if (attempt > 0) {
                sleepBeforeRetry(attempt);
            }
            try {
                String result = doGetOnce(url, headers, retryCount);
                if (result == null || result.length() == 0) {
                    // 空响应：非最终次则重试（可能是代理/连接池残留问题）
                    if (attempt < MAX_RETRY_COUNT) {
                        continue;
                    }
                }
                return result;
            } catch (IOException e) {
                lastException = e;
                if (attempt < MAX_RETRY_COUNT && isRetryable(e)) {
                    continue;
                }
                throw e;
            }
        }
        throw lastException != null ? lastException : new IOException("请求失败");
    }

    private static String doGetOnce(String url, ArrayList headers, int retryCount) throws IOException {
        HttpURLConnection conn = null;
        BufferedReader reader = null;
        java.io.CharArrayWriter caw = null;
        try {
            long t0 = System.currentTimeMillis();
            conn = createConnection(url, "GET", headers);
            // API<9 的 HttpURLConnection keep-alive 连接池有 chunked 解析 bug：
            // chunk 长度行和正文会粘连（如 "931{" 被当作一个 token 去 parseInt，
            // 抛 NumberFormatException），Cloudflare chunked 响应必现。
            // 与 downloadToFileInternal 同理，老平台强制 Connection: close。
            if (SdkHelper.getSdkInt() < 9) {
                conn.setRequestProperty("Connection", "close");
            }
            conn.connect();

            int responseCode = conn.getResponseCode();

            if (isRedirectCode(responseCode)) {
                return handleRedirect(conn, url, headers, "GET", null, null, responseCode, retryCount + 1);
            }

            return readResponse(conn, responseCode);

        } catch (IOException e) {
            Log.e("NetDiag", "GET 异常 " + hostOf(url) + " " + e.getClass().getName() + ": " + e.getMessage());
            throw e;
        } catch (Exception e) {
            Log.e("NetDiag", "GET 异常(非IO) " + hostOf(url) + " " + e.getClass().getName() + ": " + e.getMessage());
            throw new IOException("请求异常: " + e.toString());
        } finally {
            closeQuietly(reader);
            closeQuietly(caw);
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    /**
     * 带重试/重定向的二进制下载到文件（彩蛋音频等，走和 get() 同一套重试与 Connection 配置）。
     * 成功返回 true。
     */
    public static boolean downloadToFile(String url, java.io.File out) {
        if (url == null || out == null) return false;
        return downloadToFileInternal(url, out, 0);
    }

    private static boolean downloadToFileInternal(String url, java.io.File out, int redirectCount) {
        for (int attempt = 0; attempt <= MAX_RETRY_COUNT; attempt++) {
            if (attempt > 0) {
                sleepBeforeRetry(attempt);
            }
            HttpURLConnection conn = null;
            InputStream in = null;
            java.io.FileOutputStream fos = null;
            try {
                long t0 = System.currentTimeMillis();
                conn = createConnection(url, "GET", null);
                // 二进制下载：不要 json 的 Accept，也避免 keep-alive 被老 HttpURLConnection 误处理正文
                conn.setRequestProperty("Accept", "*/*");
                conn.setRequestProperty("Connection", "close");
                conn.connect();
                int responseCode = conn.getResponseCode();

                if (isRedirectCode(responseCode)) {
                    if (redirectCount >= MAX_REDIRECT_COUNT) {
                        throw new IOException("重定向次数超过上限");
                    }
                    String location = resolveRedirect(conn, url);
                    return downloadToFileInternal(location, out, redirectCount + 1);
                }
                if (responseCode != 200) {
                    throw new IOException("HTTP " + responseCode);
                }

                in = conn.getInputStream();
                fos = new java.io.FileOutputStream(out);
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    fos.write(buf, 0, n);
                }
                fos.flush();
                long cl = conn.getContentLength();
                if (cl > 0 && out.length() != cl) {
                    throw new IOException("下载长度不符: " + out.length() + " != " + cl);
                }
                return out.length() > 0;
            } catch (IOException e) {
                Log.e("NetDiag", "下载异常 " + hostOf(url) + " " + e.getClass().getName() + ": " + e.getMessage());
                if (attempt >= MAX_RETRY_COUNT || !isRetryable(e)) {
                    return false;
                }
            } finally {
                try {
                    if (in != null) in.close();
                } catch (Throwable t) {
                }
                try {
                    if (fos != null) fos.close();
                } catch (Throwable t) {
                }
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }
        return false;
    }

    // POST 请求

    public static String post(String url, String data, List headers) throws IOException {
        return post(url, data, headers, "application/x-www-form-urlencoded");
    }

    public static int postNoReply(String url, String data, List headers, String contentType) throws IOException {
        HttpURLConnection conn = null;
        try {
            conn = createConnection(url, "POST", headers);
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);
            conn.setRequestProperty("Content-Type", contentType + "; charset=utf-8");
            OutputStream os = conn.getOutputStream();
            os.write(data.getBytes("UTF-8"));
            os.flush();
            os.close();
            int responseCode = conn.getResponseCode();
            InputStream is = responseCode >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (is != null) {
                is.close();
            }
            return responseCode;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    public static String postJson(String url, String data, List headers) throws IOException {
        return post(url, data, headers, "application/json");
    }

    public static String post(String url, String data) throws IOException {
        return post(url, data, null);
    }

    public static String post(String url, String data, List headers, String contentType) throws IOException {
        return postInternal(url, data, headers, contentType, 0);
    }

    private static String postInternal(String url, String data, List headers, String contentType, int retryCount) throws IOException {
        IOException lastException = null;
        for (int attempt = 0; attempt <= MAX_RETRY_COUNT; attempt++) {
            if (attempt > 0) {
                sleepBeforeRetry(attempt);
            }
            try {
                String result = doPostOnce(url, data, headers, contentType, retryCount);
                if (result == null || result.length() == 0) {
                    if (attempt < MAX_RETRY_COUNT) {
                        continue;
                    }
                }
                return result;
            } catch (IOException e) {
                lastException = e;
                if (attempt < MAX_RETRY_COUNT && isRetryable(e)) {
                    continue;
                }
                throw e;
            }
        }
        throw lastException != null ? lastException : new IOException("请求失败");
    }

    private static String doPostOnce(String url, String data, List headers, String contentType, int retryCount) throws IOException {
        HttpURLConnection conn = null;
        BufferedReader reader = null;
        java.io.CharArrayWriter caw = null;
        try {
            long t0 = System.currentTimeMillis();
            conn = createConnection(url, "POST", headers);
            conn.setRequestProperty("Content-Type", contentType + "; charset=utf-8");

            OutputStream os = conn.getOutputStream();
            os.write(data.getBytes("UTF-8"));
            os.flush();
            os.close();

            int responseCode = conn.getResponseCode();

            if (isRedirectCode(responseCode)) {
                return handleRedirect(conn, url, headers, "POST", data, contentType, responseCode, retryCount + 1);
            }

            return readResponse(conn, responseCode);

        } catch (IOException e) {
            Log.e("NetDiag", "POST 异常 " + hostOf(url) + " " + e.getClass().getName() + ": " + e.getMessage());
            throw e;
        } catch (Exception e) {
            Log.e("NetDiag", "POST 异常(非IO) " + hostOf(url) + " " + e.getClass().getName() + ": " + e.getMessage());
            throw new IOException("请求异常: " + e.toString());
        } finally {
            closeQuietly(reader);
            closeQuietly(caw);
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    // 核心方法

    private static HttpURLConnection createConnection(String url, String method, List headers) throws IOException {
        URL requestUrl = new URL(url);
        HttpURLConnection conn = (HttpURLConnection) requestUrl.openConnection();

        if (url.startsWith("https") && conn instanceof HttpsURLConnection) {
            SSLSocketFactory sslFactory = getTrustAllSSLSocketFactory();
            if (sslFactory != null) {
                ((HttpsURLConnection) conn).setSSLSocketFactory(sslFactory);
                ((HttpsURLConnection) conn).setHostnameVerifier(TRUST_ALL_HOSTNAMES);
            } else {
                Log.e("NetDiag", "SSL工厂为null, 将使用系统默认 for " + hostOf(url));
            }
        }

        conn.setRequestMethod(method);
        conn.setConnectTimeout(CONNECT_TIMEOUT);
        conn.setReadTimeout(READ_TIMEOUT);
        conn.setUseCaches(false);
        conn.setDoInput(true);
        conn.setDoOutput("POST".equals(method) || "PUT".equals(method));
        conn.setInstanceFollowRedirects(false);

        conn.setRequestProperty("Connection", "keep-alive");

        conn.setRequestProperty("User-Agent", USER_AGENT_WEB);
        conn.setRequestProperty("Accept", "application/json, text/plain, */*");
        conn.setRequestProperty("Referer", "https://www.bilibili.com/");
        conn.setRequestProperty("Origin", "https://www.bilibili.com");

        // 应用传入的 headers
        boolean hasCookieInHeaders = false;
        boolean skipCookie = false;
        if (headers != null) {
            Map headerMap = listToMap(headers);
            for (Iterator it = headerMap.keySet().iterator(); it.hasNext(); ) {
                String key = (String) it.next();
                String value = (String) headerMap.get(key);
                // 调用方声明本次不发 Cookie（未登录搜索：合成指纹 Cookie 会被判风控）
                if ("X-Skip-Cookie".equalsIgnoreCase(key)) {
                    skipCookie = true;
                    continue;
                }
                if (key != null && value != null) {
                    conn.setRequestProperty(key, value);
                    if ("Cookie".equalsIgnoreCase(key)) {
                        hasCookieInHeaders = true;
                    }
                }
            }
        }

        // Cookie 处理 - 如果调用方没有自带 Cookie，再自动合并
        if (!hasCookieInHeaders && !skipCookie) {
            String cookie = buildCookieHeader();
            if (cookie != null && cookie.length() > 0) {
                conn.setRequestProperty("Cookie", cookie);
            }
        }

        return conn;
    }

    /**
     * 组装本次请求的 Cookie 头（无痕/强制登录/登录态合并）。
     * 调用方自带 Cookie 时可跳过，供需显式请求头的接口复用。
     */
    public static String buildCookieHeader() {
        CookieGenerator.ensureCookies();
        boolean incognitoMode = SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.INCOGNITO_MODE, false);
        // 只对一次性标志加锁，避免长耗时的 Cookie 生成占住类锁
        boolean forceLogin;
        synchronized (NetWorkUtil.class) {
            forceLogin = sForceLogin;
            sForceLogin = false;
        }
        if (forceLogin) {
            incognitoMode = false;
        }
        String cookie = CookieGenerator.getCookieString(!incognitoMode);
        if (!incognitoMode) {
            String loggedCookie = getCookieString();
            if (loggedCookie == null || loggedCookie.length() == 0) {
                loggedCookie = SharedPreferencesUtil.getString("cookies", "");
                if (loggedCookie != null && loggedCookie.length() > 0) {
                    setCookieString(loggedCookie);
                }
            }
            if (loggedCookie != null && loggedCookie.length() > 0) {
                cookie = mergeCookies(cookie, loggedCookie);
            }
        }
        return boundCookie(cookie);
    }

    /**
     * ArrayList 转 Map（解决 ArrayList 当 Map 用的问题）
     */
    private static Map listToMap(List list) {
        Map map = new HashMap();
        if (list == null) {
            return map;
        }
        for (int i = 0; i < list.size() - 1; i += 2) {
            Object key = list.get(i);
            Object value = list.get(i + 1);
            if (key != null && value != null) {
                map.put(key, value);
            }
        }
        return map;
    }

    private static String hostOf(String url) {
        try {
            java.net.URI uri = new java.net.URI(url);
            return uri.getHost();
        } catch (Exception e) {
            try {
                int start = url.indexOf("://") + 3;
                int end = url.indexOf('/', start);
                if (end < 0) end = url.length();
                return url.substring(start, end);
            } catch (Exception e2) {
                return url;
            }
        }
    }

    /**
     * 读取 Location 并断开当前连接，返回解析后的绝对地址（GET/POST/JSON 三条路径共用）。
     */
    private static String resolveRedirect(HttpURLConnection conn, String originalUrl) throws IOException {
        String location = conn.getHeaderField("Location");
        String setCookie = collectSetCookies(conn);
        if (setCookie != null && setCookie.length() > 0) {
            saveCookieFromHeader(setCookie);
        }

        conn.disconnect();

        if (location == null || location.length() == 0) {
            throw new IOException("重定向响应缺少 Location 头");
        }

        location = location.trim();
        if (!location.startsWith("http://") && !location.startsWith("https://")) {
            try {
                // 用 URL 构造器做相对解析，不再手拼前缀（原写法会得到 //path 双斜杠）
                location = new URL(new URL(originalUrl), location).toString();
            } catch (Exception e) {
                throw new IOException("重定向 Location 无法解析: " + location);
            }
        }
        return location;
    }

    private static String handleRedirect(HttpURLConnection conn, String originalUrl, List headers, String method, String postData, String contentType, int responseCode, int retryCount) throws IOException {
        // 检查重试次数是否超过上限
        if (retryCount > MAX_REDIRECT_COUNT) {
            throw new IOException("重定向次数超过上限 (" + MAX_REDIRECT_COUNT + " 次)，可能陷入循环重定向。URL: " + originalUrl);
        }

        String location = resolveRedirect(conn, originalUrl);

        // 303 一律转 GET；其余保留原方法，Content-Type 必须跟着走（JSON 接口不能被改写）
        if ("POST".equals(method) && postData != null && responseCode != 303) {
            if (contentType == null || contentType.length() == 0) {
                contentType = "application/x-www-form-urlencoded";
            }
            return postInternal(location, postData, headers, contentType, retryCount + 1);
        }
        return getInternal(location, (ArrayList) headers, retryCount + 1);
    }

    /**
     * 需要跟随的 3xx 状态码。304 无 Location 不跟随，305/306 已废弃。
     */
    private static boolean isRedirectCode(int code) {
        return code == 301 || code == 302 || code == 303 || code == 307 || code == 308;
    }

    /**
     * 跟随 3xx 返回最终地址，供短链解析使用。不回写 Cookie，避免跨域污染。
     */
    public static String resolveFinalUrl(String url) throws IOException {
        String current = url;
        for (int i = 0; i <= MAX_REDIRECT_COUNT; i++) {
            HttpURLConnection conn = null;
            try {
                conn = createConnection(current, "GET", null);
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(8000);
                int code = conn.getResponseCode();
                if (!isRedirectCode(code)) {
                    break;
                }
                String location = conn.getHeaderField("Location");
                if (location == null || location.length() == 0) {
                    break;
                }
                location = location.trim();
                if (!location.startsWith("http://") && !location.startsWith("https://")) {
                    location = new URL(new URL(current), location).toString();
                }
                current = location;
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }
        return current;
    }

    /** 响应体字节上限：老/低内存设备按 Java 堆大小收紧，避免读大 JSON 直接 OOM */
    private static int maxResponseBytes() {
        long max = Runtime.getRuntime().maxMemory();
        long cap = max / 8;
        if (cap < 512 * 1024) cap = 512 * 1024;
        if (cap > 8 * 1024 * 1024) cap = 8 * 1024 * 1024;
        return (int) cap;
    }

    private static String readResponse(HttpURLConnection conn, int responseCode) throws IOException {
        InputStream is;
        if (responseCode >= 400) {
            is = conn.getErrorStream();
        } else {
            is = conn.getInputStream();
        }

        if (is == null) {
            return "";
        }

        // 定长块列表，避免 ByteArrayOutputStream 翻倍分配的堆碎片 OOM
        java.util.ArrayList chunks = new java.util.ArrayList();
        byte[] buffer = new byte[4096];
        int total = 0;
            int maxBytes = maxResponseBytes();
        int len;
        try {
            while ((len = is.read(buffer, 0, buffer.length)) != -1) {
                total += len;
                if (total > maxBytes) {
                    throw new java.io.IOException("响应数据过大 (" + total + " 字节)");
                }
                byte[] chunk = new byte[len];
                System.arraycopy(buffer, 0, chunk, 0, len);
                chunks.add(chunk);
            }
        } finally {
            is.close();
        }

        String result;
        try {
            byte[] allBytes = new byte[total];
            int offset = 0;
            for (int i = 0; i < chunks.size(); i++) {
                byte[] chunk = (byte[]) chunks.get(i);
                System.arraycopy(chunk, 0, allBytes, offset, chunk.length);
                offset += chunk.length;
            }
            chunks.clear();
            result = new String(allBytes, "UTF-8");
        } catch (OutOfMemoryError e) {
            chunks.clear();
            throw new java.io.IOException("响应数据过大，内存不足");
        }

        // 收集所有 Set-Cookie（登录响应可能有多个）
        String setCookie = collectSetCookies(conn);
        if (setCookie != null && setCookie.length() > 0) {
            saveCookieFromHeader(setCookie);
        }

        return result;
    }

    // 重试前退避等待（简单递增，避免瞬时抖动连续失败）
    private static void sleepBeforeRetry(int attempt) {
        try {
            Thread.sleep(300L * attempt);
        } catch (InterruptedException e) {
        }
    }

    // 可重试的异常：网络层/超时/服务器 5xx 等瞬时问题
    private static boolean isRetryable(IOException e) {
        if (e == null) {
            return true;
        }
        String cls = e.getClass().getName();
        String msg = e.getMessage();
        if (msg != null) {
            String low = msg.toLowerCase();
            if (low.contains("timed out") || low.contains("timeout")
                    || low.contains("refused") || low.contains("reset")
                    || low.contains("broken pipe") || low.contains("unreachable")
                    // keep-alive 复用被服务端掐断的 socket，弱网/后台唤醒最常见
                    || low.contains("unexpected end of stream")
                    || low.contains("unexpected end of file")
                    || low.contains("premature end")
                    || low.contains("connection closed")
                    || low.contains("closed by peer")
                    || low.contains("stream was reset")
                    || low.contains("connection reset")
                    || low.contains("handshake")
                    || low.contains("ssl")
                    || low.contains("malformed response")) {
                return true;
            }
        }
        if (cls.contains("SocketTimeout") || cls.contains("ConnectException")
                || cls.contains("UnknownHost") || cls.contains("SSL")
                || cls.contains("EOF") || cls.contains("ProtocolException")
                || cls.contains("CorruptedException")) {
            return true;
        }
        return false;
    }

    // 流式解析 JSON，避免大响应构造 String（byte[]+char[] 双倍内存）
    /** 鏃犺嚜瀹氫箟澶寸増鏈紝UA/Referer/Cookie 鐢辨湰绫荤粺涓€澶勭悊 */
    public static JSONObject getJsonStream(String url) throws IOException, JSONException {
        return getJsonStream(url, null);
    }

    public static JSONObject getJsonStream(String url, ArrayList headers) throws IOException, JSONException {
        IOException lastException = null;
        for (int attempt = 0; attempt <= MAX_RETRY_COUNT; attempt++) {
            if (attempt > 0) {
                sleepBeforeRetry(attempt);
            }
            try {
                return doGetJsonStreamOnce(url, headers);
            } catch (JSONException e) {
                if (attempt < MAX_RETRY_COUNT) {
                    continue;
                }
                throw e;
            } catch (IOException e) {
                lastException = e;
                if (attempt < MAX_RETRY_COUNT && isRetryable(e)) {
                    continue;
                }
                throw e;
            }
        }
        throw lastException != null ? lastException : new IOException("请求失败");
    }

    private static JSONObject doGetJsonStreamOnce(String url, ArrayList headers) throws IOException, JSONException {
        return doGetJsonStreamOnce(url, headers, 0);
    }

    private static JSONObject doGetJsonStreamOnce(String url, ArrayList headers, int redirectCount) throws IOException, JSONException {
        HttpURLConnection conn = null;
        InputStream is = null;
        try {
            conn = createConnection(url, "GET", headers);
            conn.connect();
            int responseCode = conn.getResponseCode();
            if (isRedirectCode(responseCode)) {
                // 原实现忽略 3xx，读到空 body 必然 JSONException；这里跟随重定向
                if (redirectCount >= MAX_REDIRECT_COUNT) {
                    throw new IOException("重定向次数超过上限 (" + MAX_REDIRECT_COUNT + " 次)，可能陷入循环重定向。URL: " + url);
                }
                String next = resolveRedirect(conn, url);
                conn = null;
                return doGetJsonStreamOnce(next, headers, redirectCount + 1);
            }
            is = responseCode >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (is == null) {
                throw new JSONException("在访问 " + url + " 时返回数据为空");
            }

            // 反射调用 JSONTokener(Reader)（API 10+），无 String 分配
            java.io.Reader reader = new java.io.InputStreamReader(is, "UTF-8");
            try {
                java.lang.reflect.Constructor c = JSONTokener.class.getConstructor(java.io.Reader.class);
                JSONTokener tokener = (JSONTokener) c.newInstance(reader);
                reader.close(); is.close(); is = null;
                String setCookie = collectSetCookies(conn);
                if (setCookie != null && setCookie.length() > 0) saveCookieFromHeader(setCookie);
                try {
                    return new JSONObject(tokener);
                } catch (OutOfMemoryError oom) {
                    throw new java.io.IOException("响应数据过大，内存不足");
                }
            } catch (java.io.IOException e) {
                throw e; // OOM 转的 IOException 必须抛出，不能被下面的泛 catch 吞掉
            } catch (Exception ignored) {
                // JSONTokener(Reader) 不存在：从已打开的连接直接读完整个响应体，
                // 绝不重新发起请求（Android 1.6 上重连会 Read timed out）
            }
            String text = readStreamRemaining(is);
            try { reader.close(); } catch (Exception ignored) {}
            try { is.close(); } catch (Exception ignored) {}
            is = null;
            String setCookie = collectSetCookies(conn);
            if (setCookie != null && setCookie.length() > 0) saveCookieFromHeader(setCookie);
            try {
                return new JSONObject(sanitizeJson(text));
            } catch (OutOfMemoryError oom) {
                throw new java.io.IOException("响应数据过大，内存不足");
            }
        } finally {
            if (is != null) try { is.close(); } catch (Exception ignored) {}
            if (conn != null) conn.disconnect();
        }
    }

    private static String readStreamRemaining(InputStream is) throws IOException {
        java.util.ArrayList chunks = new java.util.ArrayList();
        byte[] buffer = new byte[4096];
        int total = 0;
            int maxBytes = maxResponseBytes();
        int len;
        while ((len = is.read(buffer, 0, buffer.length)) != -1) {
            total += len;
            if (total > maxBytes) {
                throw new java.io.IOException("响应数据过大 (" + total + " 字节)");
            }
            byte[] chunk = new byte[len];
            System.arraycopy(buffer, 0, chunk, 0, len);
            chunks.add(chunk);
        }
        byte[] allBytes = new byte[total];
        int offset = 0;
        for (int i = 0; i < chunks.size(); i++) {
            byte[] chunk = (byte[]) chunks.get(i);
            System.arraycopy(chunk, 0, allBytes, offset, chunk.length);
            offset += chunk.length;
        }
        chunks.clear();
        return new String(allBytes, "UTF-8");
    }

    private static String collectSetCookies(HttpURLConnection conn) {
        try {
            Map<String, List<String>> headerFields = conn.getHeaderFields();
            if (headerFields == null) return null;
            // getHeaderFields() 的 key 大小写不保证，需大小写不敏感匹配，
            // 否则服务器返回 "set-cookie"（小写）时会漏收集，导致登录 Cookie 不完整
            List<String> setCookies = null;
            for (Iterator it = headerFields.keySet().iterator(); it.hasNext(); ) {
                String key = (String) it.next();
                if (key != null && key.equalsIgnoreCase("Set-Cookie")) {
                    setCookies = headerFields.get(key);
                    break;
                }
            }
            if (setCookies == null) return null;
            StringBuffer sb = new StringBuffer();
            for (int i = 0; i < setCookies.size(); i++) {
                String sc = setCookies.get(i);
                if (sc == null) continue;
                String clean = extractCookiePairs(sc);
                if (clean != null && clean.length() > 0) {
                    if (sb.length() > 0) sb.append("; ");
                    sb.append(clean);
                }
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private static synchronized void saveCookieFromHeader(String setCookie) {
        String cookiePure = extractCookiePairs(setCookie);
        if (cookiePure == null || cookiePure.length() == 0) {
            return;
        }

        String merged = boundCookie(mergeCookies(sCookieString, cookiePure));
        sCookieString = merged;
        SharedPreferencesUtil.putString("cookies", merged);

        String mid = getInfoFromCookie("DedeUserID", merged);
        if (mid != null && mid.length() > 0) {
            try {
                SharedPreferencesUtil.putLong(SharedPreferencesUtil.mid, Long.parseLong(mid));
            } catch (NumberFormatException e) {}
        }

        // 现在的扫码登录凭证来自跨域 Set-Cookie（URL 里只有 ticket/gourl），
        // 必须把 bili_jct 同步到 csrf key，否则点赞/评论/关注等 POST 用的 csrf 为空 → 操作失败
        String csrf = getInfoFromCookie("bili_jct", merged);
        if (csrf != null && csrf.length() > 0) {
            SharedPreferencesUtil.putString("csrf", csrf);
        }
    }

    private static String extractCookiePairs(String setCookie) {
        if (setCookie == null) return "";
        StringBuffer sb = new StringBuffer();
        String[] parts = setCookie.split(";");
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i].trim();
            if (part.indexOf("=") != -1 &&
                    !part.startsWith("Path") &&
                    !part.startsWith("Domain") &&
                    !part.startsWith("Expires") &&
                    !part.startsWith("Secure") &&
                    !part.startsWith("HttpOnly") &&
                    !part.startsWith("SameSite")) {
                if (sb.length() > 0) sb.append("; ");
                sb.append(part);
            }
        }
        return sb.toString();
    }

    private static String cleanCookieString(String cookie) {
        if (cookie == null || cookie.length() == 0) return "";
        StringBuffer sb = new StringBuffer();
        String[] pairs = cookie.split("; ");
        for (int i = 0; i < pairs.length; i++) {
            String pair = pairs[i].trim();
            if (pair.indexOf("=") != -1 && !isSetCookieAttribute(pair)) {
                if (sb.length() > 0) sb.append("; ");
                sb.append(pair);
            }
        }
        return sb.toString();
    }

    private static boolean isSetCookieAttribute(String part) {
        if (part == null) return false;
        String lower = part.toLowerCase();
        return lower.startsWith("path") ||
                lower.startsWith("domain") ||
                lower.startsWith("expires") ||
                lower.startsWith("secure") ||
                lower.startsWith("httponly") ||
                lower.startsWith("samesite") ||
                lower.startsWith("max-age") ||
                lower.startsWith("comment") ||
                lower.startsWith("discard");
    }

    /**
     * 获取 buvid3（设备标识）
     * 需要先请求 B站 首页，从 Set-Cookie 中提取
     */

    public static synchronized String fetchBuvid3() {
        try {
            String url = "https://www.bilibili.com";
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            if (url.startsWith("https") && conn instanceof HttpsURLConnection) {
                SSLSocketFactory sslFactory = getTrustAllSSLSocketFactory();
                if (sslFactory != null) {
                    ((HttpsURLConnection) conn).setSSLSocketFactory(sslFactory);
                    ((HttpsURLConnection) conn).setHostnameVerifier(TRUST_ALL_HOSTNAMES);
                }
            }
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", USER_AGENT_WEB);
            conn.setRequestProperty("Accept-Language", getAcceptLanguage());
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(12000);
            conn.setInstanceFollowRedirects(false);
            conn.connect();

            Map<String, List<String>> headerFields = conn.getHeaderFields();
            List<String> setCookies = headerFields.get("Set-Cookie");
            conn.disconnect();

            if (setCookies != null) {
                StringBuffer allCookies = new StringBuffer();
                for (int i = 0; i < setCookies.size(); i++) {
                    String sc = (String) setCookies.get(i);
                    if (sc != null) {
                        String clean = extractCookiePairs(sc);
                        if (clean != null && clean.length() > 0) {
                            if (allCookies.length() > 0) allCookies.append("; ");
                            allCookies.append(clean);
                        }
                        if (sc.contains("bili_ticket") || sc.contains("sid=") || sc.contains("DedeUserID__ckMd5")) {
                        }
                    }
                }
                String merged = allCookies.toString();
                if (merged.length() > 0) {
                    String existing = SharedPreferencesUtil.getString("cookies", "");
                    String newCookie = mergeCookies(existing, merged);
                    SharedPreferencesUtil.putString("cookies", newCookie);
                    setCookieString(newCookie);
                    // 补充浏览器必备 cookie
                    ensureBrowserCookies();
                    String buvid3 = getInfoFromCookie("buvid3", merged);
                    if (buvid3 != null && buvid3.length() > 0) {
                        return buvid3;
                    }
                }
            }
        } catch (Exception e) {
            Log.e("NetWorkUtil", "获取 buvid3 失败: " + e.getMessage());
        }
        return null;
    }

    private static void closeQuietly(java.io.Closeable c) {
        if (c != null) {
            try {
                c.close();
            } catch (Exception e) {}
        }
    }

    // 工具方法

    public static byte[] readStream(InputStream inStream) throws IOException {
        ByteArrayOutputStream outStream = new ByteArrayOutputStream();
        byte[] buffer = new byte[1024];
        int len;
        while ((len = inStream.read(buffer)) != -1) {
            outStream.write(buffer, 0, len);
        }
        outStream.close();
        inStream.close();
        return outStream.toByteArray();
    }

    public static class FormData {
        private final Map data;
        private boolean isUrlParam;

        public FormData() {
            data = new HashMap();
        }

        public FormData remove(String key) {
            data.remove(key);
            return this;
        }

        public FormData put(String key, Object value) {
            data.put(key, String.valueOf(value));
            return this;
        }

        public FormData setUrlParam(boolean isUrlParam) {
            this.isUrlParam = isUrlParam;
            return this;
        }

        public String toString() {
            StringBuffer sb = new StringBuffer();
            if (isUrlParam) {
                sb.append("?");
            }
            try {
                for (Object o : data.keySet()) {
                    String key = (String) o;
                    if (sb.length() > (isUrlParam ? 1 : 0)) {
                        sb.append("&");
                    }
                    sb.append(URLEncoder.encode(key, "UTF-8"));
                    sb.append("=");
                    sb.append(URLEncoder.encode((String) data.get(key), "UTF-8"));
                }
            } catch (UnsupportedEncodingException e) {
                throw new RuntimeException(e.getMessage());
            }
            return sb.toString();
        }
    }
}
