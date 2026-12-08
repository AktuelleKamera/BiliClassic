package tv.biliclassic.util;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;

/**
 * 多源镜像抓取器：去中心化基础设施。
 *
 * 设计目标：
 *  - 回声洞/设备信息等 API 不再单点依赖 biliclassic.cn，主源挂了自动切镜像；
 *  - 一个 JSON 契约（纯数组/对象即内容，或 {"v":1,"mirrors":[...],"data":...} 信封），
 *    客户端按 ETag 做条件请求，内容未变时服务器返回 304 空体，流量趋近于零；
 *  - "能检查的时候自动检查"：各功能按自己的 TTL 到期才发起网络（默认 7 天），
 *    TTL 内全部走本地缓存，零流量。
 *
 * 兼容约束：API 1+，Java 7 语法，无第三方库。
 */
public final class MirrorFetcher {

    private static final String TAG = "MirrorFetcher";
    private static final String PREFS = "mirror_fetcher";
    private static final String KEY_ETAG = "etag_";
    private static final String KEY_LAST_FETCH = "last_fetch_";
    private static final String KEY_PREFERRED_HOST = "preferred_host";
    private static final String KEY_MIRRORS = "dynamic_mirrors";
    private static final String KEY_MIRRORS_TIME = "dynamic_mirrors_time";
    /** 镜像注册表最长保留 30 天，过期回退编译期内置表 */
    private static final long MIRRORS_TTL_MS = 30L * 24L * 3600L * 1000L;
    /** 内容默认缓存 7 天；TTL 内点开直接用缓存，零流量 */
    public static final long DEFAULT_TTL_MS = 7L * 24L * 3600L * 1000L;
    public static final long DAY_TTL_MS = 24L * 3600L * 1000L;

    private MirrorFetcher() {
    }

    // ---------- 镜像注册表 ----------

    /**
     * 内置镜像表。条目为「源根」：协议+域名（可带路径前缀），与请求 path 拼接。
     * 备源路径结构与主源不同时用重写条目：<code>源根 ==> 路径前缀映射</code>：
     *   "http://7891vip.top/biliclassic ==> api/version.json=update.php"
     *   表示该源上请求 api/version.json 时实际取 update.php。
     * GitHub 镜像为编译期可选项。
     */
    private static String[] builtinHosts() {
        ArrayList out = new ArrayList();
        out.add("http://www.biliclassic.cn");
        out.add("http://oldpods.cn ==> api/echo.json=biliclassic_echo.php?action=list&json=1");
        out.add("http://110.42.99.9:9000");
        out.add("http://7891vip.top/biliclassic ==> api/version.json=update.php");
        // out.add("https://raw.githubusercontent.com/AktuelleKamera/BiliClassic/mirror");
        return (String[]) out.toArray(new String[0]);
    }

    /** 条目解析：返回 [源根, path重写或null]。 */
    private static String[] parseEntry(String entry) {
        int sep = entry.indexOf("==>");
        if (sep < 0) {
            return new String[]{entry.trim(), null};
        }
        return new String[]{entry.substring(0, sep).trim(),
                entry.substring(sep + 3).trim()};
    }

    /** 源根 + path → 实际 URL（含该源的 path 重写）。 */
    private static String mirrorUrl(String entry, String path) {
        String[] parts = parseEntry(entry);
        String root = parts[0];
        String rewrite = parts[1];
        String p = path;
        if (rewrite != null && rewrite.length() > 0) {
            String[] rules = rewrite.split(";");
            for (int i = 0; i < rules.length; i++) {
                int eq = rules[i].indexOf('=');
                if (eq > 0) {
                    String from = rules[i].substring(0, eq).trim();
                    String to = rules[i].substring(eq + 1).trim();
                    if (p.equals(from)) {
                        p = to;
                        break;
                    }
                }
            }
        }
        while (root.endsWith("/")) {
            root = root.substring(0, root.length() - 1);
        }
        return root + "/" + p;
    }

    /** 读取动态下发并仍新鲜的镜像表；否则回退内置表。 */
    private static String[] mirrors(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String json = sp.getString(KEY_MIRRORS, null);
        if (json != null) {
            long t = sp.getLong(KEY_MIRRORS_TIME, 0L);
            if (System.currentTimeMillis() - t < MIRRORS_TTL_MS) {
                try {
                    JSONArray arr = new JSONArray(json);
                    ArrayList out = new ArrayList();
                    for (int i = 0; i < arr.length(); i++) {
                        String h = arr.optString(i, null);
                        if (h != null && h.length() > 0 && out.indexOf(h) < 0) {
                            out.add(h);
                        }
                    }
                    // 动态表必须包含内置主源（自举兜底）
                    String primary = "http://www.biliclassic.cn";
                    if (out.indexOf(primary) < 0) {
                        out.add(primary);
                    }
                    String echoHost = "http://oldpods.cn ==> api/echo.json=biliclassic_echo.php?action=list&json=1";
                    if (out.indexOf(echoHost) < 0) out.add(0, echoHost);
                    if (out.size() > 0) {
                        return (String[]) out.toArray(new String[0]);
                    }
                } catch (Throwable parseError) {
                }
            }
        }
        return builtinHosts();
    }

    private static String cacheKeyOf(String path) {
        return path.replace('/', '_');
    }

    private static boolean rewritesPath(String entry, String path) {
        String[] parts = parseEntry(entry);
        if (parts[1] == null) return false;
        String[] rules = parts[1].split(";");
        for (int i = 0; i < rules.length; i++) {
            int eq = rules[i].indexOf('=');
            if (eq > 0 && path.equals(rules[i].substring(0, eq).trim())) return true;
        }
        return false;
    }

    // ---------- 公开 API ----------

    /**
     * 抓取 path 对应的内容 JSON 文本（多源回退 + ETag 条件请求 + TTL 缓存）。
     * 必须在后台线程调用（内部做网络 IO）。
     *
     * @param path    如 "api/echo.json"
     * @param ttlMs   缓存有效期；0 用默认 7 天
     * @param force   true 跳过 TTL 强制发起网络（条件请求仍生效，未变时只有 304 头开销）
     * @return 内容文本（信封 JSON 时已剥壳）；全部源失败时返回最后一次的缓存（可过期），无缓存返回 null
     */
    public static String fetchJson(Context ctx, String path, long ttlMs, boolean force) {
        if (ctx == null || path == null || path.length() == 0) return null;
        final Context app = ctx.getApplicationContext();
        if (app == null) return null;
        long ttl = ttlMs > 0 ? ttlMs : DEFAULT_TTL_MS;
        // api/version.json needs the full contract containing "versions";
        // the flat legacy format (backup source update.php) breaks changelog
        // and branch checks, so it is only a last resort and never cached.
        boolean needRich = "api/version.json".equals(path);

        SharedPreferences sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String cacheKey = cacheKeyOf(path);

        // 1) TTL 内且非强制 → 直接用缓存，零流量
        long last = sp.getLong(KEY_LAST_FETCH + cacheKey, 0L);
        String cached = sp.getString(cacheKey, null);
        if (!force && cached != null && last > 0
                && System.currentTimeMillis() - last < ttl
                && (!needRich || hasVersions(cached))) {
            return cached;
        }

        // 2) 声明了该路径重写的源优先（如 oldpods 的回声洞 PHP），再用偏好源
        String[] hosts = mirrors(app);
        String preferred = sp.getString(KEY_PREFERRED_HOST, null);
        ArrayList ordered = new ArrayList();
        for (int i = 0; i < hosts.length; i++) {
            if (rewritesPath(hosts[i], path)) ordered.add(hosts[i]);
        }
        if (preferred != null) {
            for (int i = 0; i < hosts.length; i++) {
                if (hosts[i].equals(preferred) && ordered.indexOf(hosts[i]) < 0) {
                    ordered.add(hosts[i]);
                    break;
                }
            }
        }
        for (int i = 0; i < hosts.length; i++) {
            if (ordered.indexOf(hosts[i]) < 0) {
                ordered.add(hosts[i]);
            }
        }

        // 3) 逐源尝试：条件请求（带 If-None-Match）
        String etag = sp.getString(KEY_ETAG + cacheKey, null);
        String flatFallback = null;
        for (int i = 0; i < ordered.size(); i++) {
            String host = (String) ordered.get(i);
            String url = mirrorUrl(host, path);
            try {
                ArrayList headers = new ArrayList();
                headers.add("X-Skip-Cookie");
                headers.add("1");
                if (etag != null && etag.length() > 0) {
                    headers.add("If-None-Match");
                    headers.add(etag);
                }
                int[] code = new int[1];
                String[] responseEtag = new String[1];
                String body;
                try {
                    body = NetWorkUtil.getWithStatus(url, headers, code, responseEtag);
                } catch (IOException networkError) {
                    continue; // 网络异常：试下一个源
                }
                if (code[0] == 304) {
                    // Not Modified: renew TTL with zero body traffic, but only
                    // if the cached copy still matches this path's contract.
                    if (cached != null && (!needRich || hasVersions(cached))) {
                        sp.edit()
                                .putLong(KEY_LAST_FETCH + cacheKey, System.currentTimeMillis())
                                .commit();
                        return cached;
                    }
                    continue;
                }
                if (body == null || body.length() == 0) {
                    continue;
                }
                String content = stripEnvelope(body, app);
                if (content == null || content.length() == 0) {
                    continue;
                }
                if (needRich && !hasVersions(content)) {
                    // Flat legacy format: keep as last resort, try the real
                    // primary source first and never cache it as primary.
                    if (flatFallback == null) flatFallback = content;
                    continue;
                }
                // 成功：写缓存 + etag + 偏好源
                SharedPreferences.Editor ed = sp.edit();
                ed.putString(cacheKey, content);
                ed.putLong(KEY_LAST_FETCH + cacheKey, System.currentTimeMillis());
                ed.putString(KEY_PREFERRED_HOST, host);
                if (responseEtag[0] != null && responseEtag[0].length() > 0) {
                    ed.putString(KEY_ETAG + cacheKey, responseEtag[0]);
                }
                ed.commit();
                return content;
            } catch (Throwable t) {
                // 试下一个源
            }
        }

        // 4) 全部源失败：有过期缓存就用它（有比无好）
        if (flatFallback != null) {
            return flatFallback;
        }
        return cached;
    }

    /**
     * 设备信息上报的多源版本：逐源 POST，首个 2xx 即成功。
     * body 已是表单编码文本；失败尝试下一源。
     * @return true 表示至少一个源接受
     */
    public static boolean postToMirrors(Context ctx, String path, String body) {
        if (ctx == null || path == null || body == null) return false;
        final Context app = ctx.getApplicationContext();
        if (app == null) return false;

        SharedPreferences sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String[] hosts = mirrors(app);
        String preferred = sp.getString(KEY_PREFERRED_HOST, null);
        ArrayList ordered = new ArrayList();
        if (preferred != null) {
            for (int i = 0; i < hosts.length; i++) {
                if (hosts[i].equals(preferred)) {
                    ordered.add(hosts[i]);
                    break;
                }
            }
        }
        for (int i = 0; i < hosts.length; i++) {
            if (ordered.indexOf(hosts[i]) < 0) {
                ordered.add(hosts[i]);
            }
        }

        for (int i = 0; i < ordered.size(); i++) {
            String host = (String) ordered.get(i);
            try {
                ArrayList headers = new ArrayList();
                headers.add("X-Skip-Cookie");
                headers.add("1");
                int code = NetWorkUtil.postNoReply(mirrorUrl(host, path), body, headers,
                        "application/x-www-form-urlencoded");
                if (code >= 200 && code < 300) {
                    sp.edit().putString(KEY_PREFERRED_HOST, host).commit();
                    return true;
                }
            } catch (Throwable t) {
                // 试下一个源
            }
        }
        return false;
    }

    // ---------- 信封处理 ----------

    /** 是否为含 versions 分支的完整 version.json 契约 */
    private static boolean hasVersions(String json) {
        if (json == null || json.length() == 0) return false;
        try {
            return new JSONObject(json).optJSONObject("versions") != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 剥信封：{"v":1,"mirrors":[...],"data":...} 时返回 data 文本并保存 mirrors 下发；
     * 纯数组/对象原样返回。
     */
    private static String stripEnvelope(String body, Context app) {
        String s = NetWorkUtil.sanitizeJson(body);
        if (s == null) return null;
        s = s.trim();
        if (s.length() == 0) return null;
        char c0 = s.charAt(0);
        if (c0 == '[') {
            return s; // 纯数组内容
        }
        if (c0 == '{') {
            try {
                JSONObject obj = new JSONObject(s);
                if (obj.has("data")) {
                    JSONArray mirrors = obj.optJSONArray("mirrors");
                    if (mirrors != null && mirrors.length() > 0) {
                        saveMirrors(app, mirrors);
                    }
                    Object data = obj.get("data");
                    if (data instanceof String) {
                        return (String) data;
                    }
                    return data.toString();
                }
            } catch (Throwable t) {
                // 无 data 键的对象：按原样处理
            }
        }
        return s;
    }

    private static void saveMirrors(Context app, JSONArray mirrors) {
        try {
            SharedPreferences sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            sp.edit().putString(KEY_MIRRORS, mirrors.toString())
                    .putLong(KEY_MIRRORS_TIME, System.currentTimeMillis())
                    .commit();
        } catch (Throwable t) {
        }
    }
}
