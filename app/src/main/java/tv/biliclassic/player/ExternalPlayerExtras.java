package tv.biliclassic.player;

import android.content.Intent;

import java.util.Map;

public final class ExternalPlayerExtras {

    public static final String RETRO_PACKAGE =
            "com.android.oldbili.retro.externalplayer";
    public static final String RETRO_ACTIVITY =
            RETRO_PACKAGE + ".MainActivity";

    private ExternalPlayerExtras() {
    }

    public static boolean isRetro(String packageName) {
        return RETRO_PACKAGE.equals(packageName);
    }

    public static Intent newRetroIntent() {
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setClassName(RETRO_PACKAGE, RETRO_ACTIVITY);
        return intent;
    }

    public static void putForLocal(Intent intent, String title, long cid,
                                   int resumePosition, String danmakuPath) {
        putForLocal(intent, title, cid, resumePosition, danmakuPath, null);
    }

    public static void putForLocal(Intent intent, String title, long cid,
                                   int resumePosition, String danmakuPath,
                                   String sourcePath) {
        if (sourcePath != null && sourcePath.length() > 0) {
            intent.putExtra("path", sourcePath);
        }
        if (resumePosition > 0) {
            intent.putExtra("progress", resumePosition);
            intent.putExtra("seek_ms", (long) resumePosition);
        }
        if (title != null) intent.putExtra("name", title);
        if (danmakuPath != null && danmakuPath.length() > 0) {
            intent.putExtra("danmaku", danmakuPath);
        } else if (cid > 0) {
            intent.putExtra("danmaku", "https://comment.bilibili.com/" + cid + ".xml");
        }
        intent.putExtra("live_mode", false);
    }

    public static void putForOnline(Intent intent, String title, long cid,
                                    int resumePosition) {
        putForOnline(intent, title, cid, resumePosition, null);
    }

    public static void putForOnline(Intent intent, String title, long cid,
                                    int resumePosition, String sourceUrl) {
        Map<String, String> headers = PlayerNetworkHeaders.build();
        if (sourceUrl != null && sourceUrl.length() > 0) {
            intent.putExtra("url", sourceUrl);
        }
        String cookie = headers.get("Cookie");
        String referer = headers.get("Referer");
        if (cookie != null && cookie.length() > 0) {
            intent.putExtra("cookie", cookie);
            intent.putExtra("referer", referer);
        }
        String headerString = buildHeaderString(headers);
        if (headerString.length() > 0) {
            intent.putExtra("headers", headerString);
        }
        intent.putExtra("agent", headers.get("User-Agent"));
        if (title != null) intent.putExtra("name", title);
        if (cid > 0) {
            intent.putExtra("danmaku", "https://comment.bilibili.com/" + cid + ".xml");
        }
        intent.putExtra("progress", resumePosition);
        intent.putExtra("seek_ms", (long) resumePosition);
        intent.putExtra("live_mode", false);
    }

    private static String buildHeaderString(Map<String, String> headers) {
        if (headers == null || headers.size() == 0) return "";
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (key != null && key.length() > 0 && value != null && value.length() > 0) {
                sb.append(key).append(": ").append(value).append("\r\n");
            }
        }
        return sb.toString();
    }
}
