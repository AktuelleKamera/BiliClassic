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
 * 修改时间：2026年6月20日
 *
 * 安卓1也要看B站！
 */
package tv.biliclassic.api;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import tv.biliclassic.model.UserInfo;
import tv.biliclassic.model.VideoCard;
import tv.biliclassic.util.NetWorkUtil;
import tv.biliclassic.util.SharedPreferencesUtil;
import tv.biliclassic.util.StringUtil;

public class UserInfoApi {

    private static final String TAG = "UserInfoApi";


    public static UserInfo getUserInfo(long mid) throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/web-interface/card?mid=" + mid;
        JSONObject all = NetWorkUtil.getJson(url);

        if (all == null) {
            return null;
        }

        int code = all.optInt("code", -1);
        if (code != 0) {
            Log.e(TAG, "getUserInfo 失败: code=" + code);
            return null;
        }

        if (!all.has("data") || all.isNull("data")) {
            return null;
        }

        try {
            JSONObject data = all.getJSONObject("data");
            boolean followed = data.optBoolean("following", false);
            int fans = data.optInt("follower", 0);

            JSONObject card = data.getJSONObject("card");
            String name = card.getString("name");
            String avatar = card.getString("face");
            String sign = card.getString("sign");
            JSONObject levelInfo = card.getJSONObject("level_info");
            int level = levelInfo.getInt("current_level");

            int attention = card.optInt("attention", 0);
            if (attention == 0) {
                attention = card.optInt("friend", 0);
            }

            JSONObject officialData = card.getJSONObject("Official");
            int official = officialData.getInt("role");
            String officialDesc = officialData.getString("title");
            int isSeniorMember = card.optInt("is_senior_member", 0);

            String notice = "";
            try {
                JSONObject noticeAll = NetWorkUtil.getJson("https://api.bilibili.com/x/space/notice?mid=" + mid);
                if (noticeAll != null && noticeAll.has("data") && !noticeAll.isNull("data")) {
                    notice = noticeAll.getString("data");
                }
            } catch (Exception e) {
                notice = "";
            }

            String sysNotice = "";
            try {
                JSONObject spaceInfo = getUserSpaceInfo(mid);
                if (spaceInfo != null && !spaceInfo.isNull("sys_notice")) {
                    sysNotice = spaceInfo.getJSONObject("sys_notice").optString("content", "");
                    if (sysNotice != null) {
                        sysNotice = sysNotice.replace("请点此查看纪念账号相关说明", "");
                    }
                }
            } catch (Exception e) {
                sysNotice = "";
            }

            JSONObject vip = card.getJSONObject("vip");
            if (vip.getInt("status") == 1) {
                UserInfo result = new UserInfo(mid, name, avatar, sign, fans, attention, level, followed, notice, official, officialDesc, vip.getInt("role"), sysNotice, isSeniorMember);
                result.vip_nickname_color = vip.optString("nickname_color", "");
                return result;
            } else {
                return new UserInfo(mid, name, avatar, sign, fans, attention, level, followed, notice, official, officialDesc, sysNotice, isSeniorMember);
            }

        } catch (Exception e) {
            Log.e(TAG, "解析用户信息异常: " + e.getMessage(), e);
            return null;
        }
    }

    public static JSONObject getUserSpaceInfo(long mid) throws JSONException, IOException {
        String url = "https://api.bilibili.com/x/space/wbi/acc/info?mid=" + mid;
        url = ConfInfoApi.signWBI(url);
        JSONObject all = NetWorkUtil.getJson(url);
        if (all != null && all.has("data") && !all.isNull("data")) {
            return all.getJSONObject("data");
        }
        return null;
    }

    public static UserInfo getCurrentUserInfo() throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/space/myinfo";
        JSONObject all = NetWorkUtil.getJson(url);
        if (all == null) {
            return new UserInfo(0, "加载失败", "", "", 0, 0, 0, false, "", 0, "", 0);
        }

        int code = all.optInt("code", -1);
        if (code == 0 && all.has("data") && !all.isNull("data")) {
            JSONObject data = all.getJSONObject("data");
            long mid = data.getLong("mid");
            String name = data.getString("name");
            String avatar = data.getString("face");
            String sign = data.getString("sign");
            int fans = data.getInt("follower");
            int level = data.getInt("level");
            JSONObject officialData = data.getJSONObject("official");
            int official = officialData.getInt("role");
            String officialDesc = officialData.getString("desc");
            JSONObject levelExp = data.getJSONObject("level_exp");
            long currentExp = levelExp.getLong("current_exp");
            long nextExp = levelExp.getLong("next_exp");
            int isSeniorMember = data.optInt("is_senior_member", 0);
            return new UserInfo(mid, name, avatar, sign, fans, 0, level, false, "", official, officialDesc, currentExp, nextExp, isSeniorMember);
        } else {
            return new UserInfo(0, "加载失败", "", "", 0, 0, 0, false, "", 0, "", 0);
        }
    }

    public static int getCurrentUserCoin() {
        try {
            String url = "https://account.bilibili.com/site/getCoin";
            JSONObject all = NetWorkUtil.getJson(url);
            if (all != null && all.has("data") && !all.isNull("data")) {
                JSONObject data = all.getJSONObject("data");
                if (data.has("money")) {
                    return data.getInt("money");
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "获取硬币失败: " + e.getMessage());
        }
        return 0;
    }

    /**
     * 获取用户发布的视频列表（已修复，移除 DmImgParamUtil）
     */
    public static int getUserVideos(long mid, int page, String searchKeyword, List<VideoCard> videoList) throws IOException, JSONException {
        ArrayList headers = new ArrayList();
        headers.add("Referer");
        headers.add("https://space.bilibili.com/" + mid);
        headers.add("Origin");
        headers.add("https://space.bilibili.com");
        headers.add("Accept-Language");
        headers.add(NetWorkUtil.getAcceptLanguage());

        JSONObject all = null;
        int code = -1;
        for (int attempt = 0; attempt < 2; attempt++) {
            String url = "https://api.bilibili.com/x/space/wbi/arc/search?mid=" + mid
                    + "&order_avoided=true&order=pubdate&platform=web&pn=" + page
                    + "&ps=40&tid=0&web_location=333.1387";
            if (searchKeyword != null && searchKeyword.length() > 0) {
                url += "&keyword=" + searchKeyword;
            }

            // 与 0.5.1/PiliPlus 一致：WBI 签名 + 空间页 Referer/Origin
            url = ConfInfoApi.signWBI(url);
            Log.e(TAG, "getUserVideos URL=" + url);

            all = NetWorkUtil.getJson(url, headers);
            code = all != null ? all.optInt("code", -1) : -1;
            Log.e(TAG, "getUserVideos code=" + code);

            if (code != -352 && code != -412) {
                break;
            }
            Log.w(TAG, "getUserVideos 风控 code=" + code + "，刷新 buvid/WBI 后重试");
            try {
                NetWorkUtil.fetchBuvid3();
            } catch (Throwable ignored) {
            }
            NetWorkUtil.refreshHeaders();
            ConfInfoApi.invalidateWbiKey();
        }

        if (all != null) {
            if (code == 0 && all.has("data") && !all.isNull("data")) {
                JSONObject data = all.getJSONObject("data");
                JSONObject list = data.getJSONObject("list");
                if (list.has("vlist") && !list.isNull("vlist")) {
                    JSONArray vlist = list.getJSONArray("vlist");
                    if (vlist.length() == 0) {
                        Log.e(TAG, "没有更多视频");
                        return 1;
                    }
                    for (int i = 0; i < vlist.length(); i++) {
                        JSONObject card = vlist.getJSONObject(i);
                        String cover = card.optString("pic", "");
                        String playRaw = card.optString("play", "").trim();
                        String playStr = playRaw;
                        try {
                            playStr = StringUtil.toWan(Long.parseLong(playRaw)) + "观看";
                        } catch (Exception ignored) {
                            // 已注销/不可见稿件可能返回 "--"，按占位文本显示，不要让整页加载失败。
                        }
                        long aid = card.optLong("aid", 0L);
                        String bvid = card.optString("bvid", "");
                        String upName = card.optString("author", "");
                        String title = card.optString("title", "");
                        videoList.add(new VideoCard(title, upName, playStr, cover, aid, bvid, "video"));
                    }
                    Log.e(TAG, "获取到 " + vlist.length() + " 个视频");
                    return 0;
                } else {
                    Log.e(TAG, "vlist 不存在");
                    return -1;
                }
            } else {
                String message = all != null ? all.optString("message", "") : "null";
                Log.e(TAG, "getUserVideos 失败: " + message);
                return -1;
            }
        } else {
            Log.e(TAG, "getUserVideos 响应为 null");
            return -1;
        }
    }

    /**
     * 获取用户发布的专栏文章列表（WBI 签名）。
     * 接口：x/space/wbi/article，返回 data.articles[]。
     * @return 0=成功；1=没有更多；-1=失败
     */
    public static int getUserArticles(long mid, int page, List<VideoCard> articleList) throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/space/wbi/article?mid=" + mid
                + "&order_avoided=true&order=pubdate&pn=" + page + "&ps=30&tid=0";
        url = ConfInfoApi.signWBI(url);
        Log.e(TAG, "getUserArticles URL=" + url);

        JSONObject all = NetWorkUtil.getJson(url);
        if (all == null) {
            return -1;
        }
        int code = all.optInt("code", -1);
        Log.e(TAG, "getUserArticles code=" + code);
        if (code != 0 || !all.has("data") || all.isNull("data")) {
            return -1;
        }
        JSONObject data = all.getJSONObject("data");
        JSONArray articles = data.optJSONArray("articles");
        if (articles == null || articles.length() == 0) {
            return 1;
        }
        for (int i = 0; i < articles.length(); i++) {
            JSONObject a = articles.optJSONObject(i);
            if (a == null) {
                continue;
            }
            long id = a.optLong("id", 0);
            if (id == 0) {
                continue;
            }
            String title = a.optString("title", "");
            String cover = a.optString("banner_url", "");
            if (cover == null || cover.length() == 0) {
                JSONArray imgs = a.optJSONArray("image_urls");
                if (imgs != null && imgs.length() > 0) {
                    cover = imgs.optString(0, "");
                }
            }
            cover = normalizeUrl(cover);
            JSONObject stats = a.optJSONObject("stats");
            long view = stats != null ? stats.optLong("view", 0) : 0;
            VideoCard card = new VideoCard(title, "", StringUtil.toWan(view) + "阅读",
                    cover, 0, null, "article");
            card.articleId = id;
            articleList.add(card);
        }
        return 0;
    }

    private static String normalizeUrl(String url) {
        if (url == null || url.length() == 0) {
            return "";
        }
        if (url.startsWith("//")) {
            return "https:" + url;
        }
        if (url.startsWith("http://")) {
            return "https://" + url.substring(7);
        }
        if (!url.startsWith("https://")) {
            return "https://" + url;
        }
        return url;
    }

    /**
     * 获取我关注的人（UP主）列表。
     * 接口：x/relation/followings，返回 data.list[]（mid/uname/face/sign）。
     * @return 0=成功；1=没有更多；-1=失败/未登录
     */
    public static int getFollowingList(long mid, int page, List<UserInfo> userList) throws IOException, JSONException {
        if (mid == 0) {
            return -1;
        }
        String url = "https://api.bilibili.com/x/relation/followings?vmid=" + mid
                + "&pn=" + page + "&ps=20&order=desc&order_type=attention";
        JSONObject all = NetWorkUtil.getJson(url);
        if (all == null) {
            return -1;
        }
        int code = all.optInt("code", -1);
        if (code != 0) {
            Log.e(TAG, "getFollowingList code=" + code);
            return -1;
        }
        if (!all.has("data") || all.isNull("data")) {
            return -1;
        }
        JSONObject data = all.getJSONObject("data");
        if (!data.has("list") || data.isNull("list")) {
            return 1;
        }
        JSONArray list = data.getJSONArray("list");
        if (list.length() == 0) {
            return 1;
        }
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.getJSONObject(i);
            long fmid = item.optLong("mid", 0);
            String uname = item.optString("uname", "");
            String face = item.optString("face", "");
            String sign = item.optString("sign", "");
            long mtime = item.optLong("mtime", 0);
            userList.add(new UserInfo(fmid, uname, face, sign, 0, 0, 0, true, "", 0, "", mtime, 0));
        }
        return 0;
    }

    public static int followUser(long mid, boolean isFollow) throws IOException, JSONException {        String url = "https://api.bilibili.com/x/relation/modify?";
        String csrf = NetWorkUtil.getInfoFromCookie("bili_jct", SharedPreferencesUtil.getString("cookies", ""));
        String arg = "fid=" + mid + "&csrf=" + csrf;
        if (isFollow) {
            arg += "&act=1";
        } else {
            arg += "&act=2";
        }
        Log.e(TAG, "followUser: mid=" + mid + ", isFollow=" + isFollow + ", csrf=" + csrf);
        JSONObject all = new JSONObject(NetWorkUtil.post(url, arg));
        int code = all.optInt("code", -1);
        Log.e(TAG, "followUser code=" + code);
        return code;
    }

    /** 拉黑/取消拉黑：act=5 拉黑，act=6 取消拉黑。 */
    public static int blockUser(long mid, boolean block) throws IOException, JSONException {
        String url = "https://api.bilibili.com/x/relation/modify";
        String csrf = NetWorkUtil.getInfoFromCookie("bili_jct", SharedPreferencesUtil.getString("cookies", ""));
        String arg = "fid=" + mid + "&act=" + (block ? 5 : 6) + "&re_src=11&csrf=" + csrf;
        JSONObject all = new JSONObject(NetWorkUtil.post(url, arg, NetWorkUtil.webHeaders));
        return all.optInt("code", -1);
    }

    /** 关系状态：attribute bit 2=已关注, 128=已拉黑。失败返回 -1。 */
    public static int getRelationAttribute(long mid) {
        try {
            JSONObject all = NetWorkUtil.getJson("https://api.bilibili.com/x/space/acc/relation?mid=" + mid);
            if (all == null || all.optInt("code", -1) != 0) return -1;
            JSONObject data = all.optJSONObject("data");
            if (data == null) return -1;
            JSONObject relation = data.optJSONObject("relation");
            if (relation == null) relation = data.optJSONObject("be_relation");
            if (relation == null) return -1;
            return relation.optInt("attribute", -1);
        } catch (Exception e) {
            return -1;
        }
    }

    public static void exitLogin() {
        try {
            String url = "https://passport.bilibili.com/login/exit/v2";
            NetWorkUtil.get(url);
            Log.e(TAG, "退出登录成功");
        } catch (Exception e) {
            Log.e(TAG, "退出登录失败: " + e.getMessage());
        }
    }
}
