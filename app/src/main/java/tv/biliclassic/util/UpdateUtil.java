package tv.biliclassic.util;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import tv.biliclassic.R;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;

/**
 * 应用更新检查工具类
 * 支持多分支版本管理 (0.3.x, 0.4.x, 0.5.x, 1.x ...)
 * 支持 enabled 字段控制分支是否开放
 * 兼容 Android 1.5 (API 3) 及以上
 */
public class UpdateUtil {

    // version.json 仅进程内缓存：同一次启动里更新检查拉过一次后复用，
    // 让 MetroSetupActivity 的"更新日志"正文赶在转场前渲染好。
    // 不做持久化——该页面一辈子只看一次，落盘会让下个版本升级时读到旧日志。
    private static String sCachedVersionJson = null;

    public interface UpdateCallback {
        void onCheckStart();
        void onCheckComplete(boolean hasUpdate, String message);
        void onCheckFailed(String error);
    }

    public static void checkUpdate(final Context context,
                                   final int currentVersionCode,
                                   final String currentVersionName,
                                   final UpdateCallback callback) {
        if (callback != null) {
            callback.onCheckStart();
        }

        new Thread(new Runnable() {
            public void run() {
                // 多源镜像抓取：biliclassic.cn → 7891vip.top → 下发镜像，
                // ETag 条件请求 + 7 天缓存。手检/定时检查共用此路径；
                // UpdateCheckService 每 24h 醒来时若缓存仍新鲜则零流量返回。
                String versionJson = tv.biliclassic.util.MirrorFetcher.fetchJson(
                        context.getApplicationContext(), "api/version.json", 0, false);
                boolean success = versionJson != null && versionJson.length() > 0;
                if (success) {
                    sCachedVersionJson = versionJson;
                }

                final String finalJson = versionJson;
                final boolean finalSuccess = success;

                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    public void run() {
                        if (!finalSuccess || finalJson == null) {
                            if (callback != null) {
                                callback.onCheckFailed(context.getString(R.string.update_toast_fail));
                            } else {
                                Toast.makeText(context, context.getString(R.string.update_toast_fail), Toast.LENGTH_SHORT).show();
                            }
                            return;
                        }
                        handleResult(context, finalJson, currentVersionCode,
                                currentVersionName, callback);
                    }
                });
            }
        }).start();
    }

    public static String fetchVersionJson(String urlString) throws Exception {
        ArrayList headers = new ArrayList();
        headers.add("User-Agent");
        headers.add("BiliClassic");
        // 非 200/非 JSON 会抛异常，调用方按失败处理
        String json = NetWorkUtil.getJson(urlString, headers).toString();
        if (json != null && json.length() > 0) {
            sCachedVersionJson = json;
        }
        return json;
    }

    /** 外部（如 MainActivity 自动检查走 MirrorFetcher）拿到版本 JSON 后写入进程内缓存 */
    public static void cacheVersionJson(String json) {
        if (json != null && json.length() > 0) {
            sCachedVersionJson = json;
        }
    }

    /** 取本次进程内上次成功拉到的 version.json，没有则返回 null */
    public static String getCachedVersionJson() {
        return sCachedVersionJson;
    }

    /** 从缓存里取 0.4 分支的更新日志，取不到返回 null */
    public static JSONArray getCachedChangelog() {
        String json = getCachedVersionJson();
        if (json == null || json.length() == 0) {
            return null;
        }
        try {
            JSONObject root = new JSONObject(json);
            JSONObject versions = root.optJSONObject("versions");
            if (versions == null) {
                // Flat legacy format (backup source): fall back to top-level changelog
                JSONArray flat = root.optJSONArray("changelog");
                return flat != null && flat.length() > 0 ? flat : null;
            }
            JSONObject branch = versions.optJSONObject(getCurrentMajor());
            JSONArray arr = branch != null ? branch.optJSONArray("changelog") : null;
            if (arr == null || arr.length() == 0) {
                // 当前大版本服务端可能还没有独立分支（如 app 0.5、服务端只到 0.4），回退顶层 changelog
                arr = root.optJSONArray("changelog");
            }
            if (arr != null && arr.length() > 0) {
                return arr;
            }
        } catch (Throwable e) {
        }
        return null;
    }

    private static void handleResult(Context context,
                                     String versionJson,
                                     int currentCode,
                                     String currentName,
                                     UpdateCallback callback) {
        try {
            JSONObject json = new JSONObject(versionJson);
            JSONObject versions = json.optJSONObject("versions");
            int minSdk = json.optInt("min_sdk", 0);

            if (minSdk > 0 && SdkHelper.getSdkInt() < minSdk) {
                String msg = context.getString(R.string.update_msg_min_sdk);
                if (callback != null) {
                    callback.onCheckComplete(false, msg);
                } else {
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show();
                }
                return;
            }

            if (versions == null) {
                // 兼容旧版单版本格式（顶层 version/version_code/download_url，
                // 如备用源 7891vip.top）：不能当成"无更新"，否则会误报已是最新版
                handleLegacyFlatResult(context, json, currentCode, currentName, callback);
                return;
            }

            String currentMajor = parseMajorVersion(currentName);

            List branches = getBranches(versions);
            if (branches.size() == 0) {
                showNoUpdate(context, currentName, callback);
                return;
            }

            int currentIdx = findBranchIndex(branches, currentMajor);
            if (currentIdx < 0) {
                BranchInfo first = (BranchInfo) branches.get(0);
                if (first.versionCode > currentCode) {
                    String msg = context.getString(R.string.update_msg_current, currentName) + "\n" +
                            context.getString(R.string.update_msg_latest, first.latest) + "\n\n" + first.changelog;
                    showUpdateDialog(context, first.latest, msg, first.updatePackage, first.forceUpdate);
                    if (callback != null) callback.onCheckComplete(true, context.getString(R.string.update_dialog_title, first.latest));
                } else {
                    showNoUpdate(context, currentName, callback);
                }
                return;
            }

            BranchInfo currentBranch = (BranchInfo) branches.get(currentIdx);
            boolean hasCurrentUpdate = (currentBranch.versionCode > currentCode);

            List higherBranches = new ArrayList();
            for (int i = currentIdx + 1; i < branches.size(); i++) {
                BranchInfo bi = (BranchInfo) branches.get(i);
                if (bi.versionCode > currentCode && bi.enabled) {
                    higherBranches.add(bi);
                }
            }

            // 情况1: 当前分支有更新，且有更高分支 → 三按钮
            if (hasCurrentUpdate && higherBranches.size() > 0) {
                showMultiUpdateDialog(context, currentName, currentBranch, higherBranches, callback);
                return;
            }

            // 情况2: 当前分支有更新，无更高分支 → 两按钮
            if (hasCurrentUpdate) {
                String msg = context.getString(R.string.update_msg_current, currentName) + "\n" +
                        context.getString(R.string.update_msg_latest, currentBranch.latest) + "\n\n" + currentBranch.changelog;
                showUpdateDialog(context, currentBranch.latest, msg,
                        currentBranch.updatePackage, currentBranch.forceUpdate);
                if (callback != null) callback.onCheckComplete(true, context.getString(R.string.update_dialog_title, currentBranch.latest));
                return;
            }

            // 情况3: 当前分支无更新，但有更高分支 → 直接跳到最新版
            if (higherBranches.size() > 0) {
                BranchInfo latest = (BranchInfo) higherBranches.get(higherBranches.size() - 1);
                String msg = context.getString(R.string.update_msg_current, currentName) + "\n" +
                        context.getString(R.string.update_msg_latest, latest.latest) + "\n\n" +
                        context.getString(R.string.update_msg_skip_branches, higherBranches.size()) + "\n\n" + latest.changelog;
                showUpdateDialog(context, latest.latest, msg, latest.updatePackage, latest.forceUpdate);
                if (callback != null) callback.onCheckComplete(true, context.getString(R.string.update_dialog_title, latest.latest));
                return;
            }

            // 情况4: 没有更新
            showNoUpdate(context, currentName, callback);

        } catch (Exception e) {
            String msg = context.getString(R.string.update_toast_parse_fail, e.getMessage());
            if (callback != null) {
                callback.onCheckFailed(msg);
            } else {
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show();
            }
        }
    }

    /**
     * 旧版扁平格式（无 versions 分支对象）：
     * 顶层 version_code 优先比较，缺失时退化为版本名数值比较。
     */
    private static void handleLegacyFlatResult(Context context, JSONObject json,
                                               int currentCode, String currentName,
                                               UpdateCallback callback) {
        int latestCode = json.optInt("version_code", 0);
        String latestName = json.optString("version", "");

        boolean hasUpdate;
        if (latestCode > 0) {
            hasUpdate = latestCode > currentCode;
        } else {
            hasUpdate = latestName.length() > 0 && latestName.equals(currentName) == false
                    && compareVersionNames(currentName, latestName) < 0;
        }

        if (!hasUpdate) {
            showNoUpdate(context, currentName, callback);
            return;
        }

        String msg = context.getString(R.string.update_msg_current, currentName) + "\n" +
                context.getString(R.string.update_msg_latest, latestName) + "\n\n" + getChangelog(json);
        showUpdateDialog(context, latestName, msg,
                UpdatePackage.select(json), json.optBoolean("force_update", false));
        if (callback != null) {
            callback.onCheckComplete(true, context.getString(R.string.update_dialog_title, latestName));
        }
    }

    /** 按数值逐段比较版本名，忽略无法解析的段。 */
    private static int compareVersionNames(String a, String b) {
        String[] pa = a.split("\\.");
        String[] pb = b.split("\\.");
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int na = 0, nb = 0;
            try {
                if (i < pa.length) na = Integer.parseInt(pa[i]);
            } catch (NumberFormatException e) {}
            try {
                if (i < pb.length) nb = Integer.parseInt(pb[i]);
            } catch (NumberFormatException e) {}
            if (na != nb) return na - nb;
        }
        return 0;
    }

    private static String parseMajorVersion(String version) {
        if (version == null || version.length() == 0) return "";
        String[] parts = version.split("\\.");
        if (parts.length >= 2) {
            return parts[0] + "." + parts[1];
        }
        return version;
    }

    /** 当前软件版本前缀（如 0.5），用于取对应分支的更新日志 */
    public static String getCurrentMajor() {
        return parseMajorVersion(tv.biliclassic.BuildConfig.VERSION_NAME);
    }

    private static List getBranches(JSONObject versions) {
        List result = new ArrayList();
        try {
            Iterator keys = versions.keys();
            while (keys.hasNext()) {
                String key = (String) keys.next();
                JSONObject branch = versions.getJSONObject(key);
                BranchInfo info = new BranchInfo();
                info.major = key;
                info.latest = branch.optString("latest", "");
                info.versionCode = branch.optInt("version_code", 0);
                info.updatePackage = UpdatePackage.select(branch);
                info.forceUpdate = branch.optBoolean("force_update", false);
                info.enabled = branch.optBoolean("enabled", true);
                info.changelog = getChangelog(branch);
                result.add(info);
            }
        } catch (Exception e) {}
        Collections.sort(result, new Comparator() {
            public int compare(Object a, Object b) {
                return compareMajor(((BranchInfo) a).major, ((BranchInfo) b).major);
            }
        });
        return result;
    }

    private static int compareMajor(String a, String b) {
        if (a == null && b == null) return 0;
        if (a == null) return -1;
        if (b == null) return 1;
        String[] pa = a.split("\\.");
        String[] pb = b.split("\\.");
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int na = 0, nb = 0;
            try {
                if (i < pa.length) na = Integer.parseInt(pa[i]);
            } catch (NumberFormatException e) {}
            try {
                if (i < pb.length) nb = Integer.parseInt(pb[i]);
            } catch (NumberFormatException e) {}
            if (na != nb) return na - nb;
        }
        return 0;
    }

    private static int findBranchIndex(List branches, String major) {
        for (int i = 0; i < branches.size(); i++) {
            BranchInfo bi = (BranchInfo) branches.get(i);
            if (bi.major.equals(major)) {
                return i;
            }
        }
        return -1;
    }

    private static String getChangelog(JSONObject json) {
        try {
            JSONArray arr = json.optJSONArray("changelog");
            if (arr != null && arr.length() > 0) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < arr.length(); i++) {
                    String line = arr.getString(i);
                    if (line != null && line.length() > 0) {
                        if (sb.length() > 0) sb.append("\n");
                        sb.append("  ").append(line);
                    }
                }
                return sb.toString();
            }
        } catch (Exception e) {}
        return json.optString("changelog", "");
    }

    private static void showNoUpdate(Context context, String currentName, UpdateCallback callback) {
        String msg = context.getString(R.string.update_toast_latest, currentName);
        if (callback != null) {
            callback.onCheckComplete(false, msg);
        } else {
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show();
        }
    }

    // 两按钮：立即更新 / 稍后
    private static void showUpdateDialog(final Context context,
                                         String versionName,
                                         String message,
                                         final UpdatePackage updatePackage,
                                         boolean forceUpdate) {
        AlertDialog.Builder builder = new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(context)));
        builder.setTitle(context.getString(R.string.update_dialog_title, versionName));
        builder.setMessage(message);

        builder.setPositiveButton(context.getString(R.string.update_btn_now), new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface dialog, int which) {
                openDownload(context, updatePackage);
            }
        });

        builder.setNegativeButton(context.getString(R.string.update_btn_later), null);

        builder.setCancelable(!forceUpdate);
        builder.show();
    }

    // 三按钮：升级到当前分支 / 升级到最新版 / 稍后
    private static void showMultiUpdateDialog(final Context context,
                                              String currentName,
                                              final BranchInfo currentBranch,
                                              final List higherBranches,
                                              final UpdateCallback callback) {
        // 取最后一个（最高版本）
        final BranchInfo latest = (BranchInfo) higherBranches.get(higherBranches.size() - 1);

        StringBuilder msg = new StringBuilder();
        msg.append(context.getString(R.string.update_msg_current_version, currentName)).append("\n\n");

        msg.append(context.getString(R.string.update_msg_recommend, currentBranch.latest)).append("\n");
        msg.append(currentBranch.changelog).append("\n\n");

        msg.append(context.getString(R.string.update_msg_latest_version, latest.latest)).append("\n");
        msg.append(latest.changelog);

        AlertDialog.Builder builder = new AlertDialog.Builder(tv.biliclassic.util.SdkHelper.dialogContext(DialogUtil.wrap(context)));
        builder.setTitle(context.getString(R.string.update_notify_found_title));
        builder.setMessage(msg.toString());

        // 按钮1：升级到当前分支（左）
        builder.setPositiveButton(context.getString(R.string.update_btn_upgrade, currentBranch.latest),
                new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        openDownload(context, currentBranch.updatePackage);
                        if (callback != null) {
                            callback.onCheckComplete(true, context.getString(R.string.update_toast_start_download, currentBranch.latest));
                        }
                    }
                });

        // 按钮2：升级到最新版（中）
        builder.setNeutralButton(context.getString(R.string.update_btn_upgrade, latest.latest),
                new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        openDownload(context, latest.updatePackage);
                        if (callback != null) {
                            callback.onCheckComplete(true, context.getString(R.string.update_toast_start_download, latest.latest));
                        }
                    }
                });

        // 按钮3：稍后（右）
        builder.setNegativeButton(context.getString(R.string.update_btn_later), new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface dialog, int which) {
            }
        });

        builder.setCancelable(true);
        builder.show();
    }

    private static void openDownload(Context context, UpdatePackage updatePackage) {
        if (updatePackage != null) {
            UpdateDownloadService.start(context, updatePackage);
        } else {
            Toast.makeText(context, context.getString(R.string.invalid_download_url), Toast.LENGTH_SHORT).show();
        }
    }

    private static class BranchInfo {
        String major;
        String latest;
        int versionCode;
        UpdatePackage updatePackage;
        boolean forceUpdate;
        boolean enabled;
        String changelog;
    }
}
