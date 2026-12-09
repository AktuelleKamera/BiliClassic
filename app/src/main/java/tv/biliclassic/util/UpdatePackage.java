package tv.biliclassic.util;

import org.json.JSONObject;
import java.net.URL;

/** One installable APK, not a split APK. */
public final class UpdatePackage {
    public final String url;
    public final String sha256;
    public final long size;
    public final int version;

    UpdatePackage(String url, String sha256, long size, int version) {
        this.url = url;
        this.sha256 = sha256;
        this.size = size;
        this.version = version;
    }

    public static UpdatePackage select(JSONObject release) {
        return select(release, CpuAbi.getSupportedAbis(), CpuAbi.getCpuAbi(),
                CpuAbi.getCpuAbi2(), SdkHelper.getSdkInt());
    }

    static UpdatePackage select(JSONObject release, String[] abis, String primary, String secondary, int sdk) {
        if (release == null || release.optInt("min_sdk", 0) > sdk) return null;
        int version = release.optInt("version_code", 0);
        JSONObject downloads = release.optJSONObject("downloads");
        if (downloads == null) downloads = release.optJSONObject("download_urls");
        if (downloads != null) {
            if (abis != null) {
                for (String abi : abis) {
                    UpdatePackage candidate = entry(downloads, abi, sdk, version);
                    if (candidate != null) return candidate;
                }
            } else {
                UpdatePackage candidate = entry(downloads, primary, sdk, version);
                if (candidate == null) candidate = entry(downloads, secondary, sdk, version);
                if (candidate != null) return candidate;
            }
            UpdatePackage candidate = entry(downloads, "universal", sdk, version);
            if (candidate != null) return candidate;
        }
        String url = release.optString("download_url", "");
        return isHttpUrl(url) ? new UpdatePackage(url, "", 0, version) : null;
    }

    private static UpdatePackage entry(JSONObject downloads, String abi, int sdk, int version) {
        if (abi == null || abi.length() == 0 || "unknown".equals(abi)) return null;
        JSONObject entry = downloads.optJSONObject(abi);
        if (entry == null) {
            String simpleUrl = downloads.optString(abi, "");
            return isHttpUrl(simpleUrl) ? new UpdatePackage(simpleUrl, "", 0, version) : null;
        }
        if (entry.optInt("min_sdk", 0) > sdk) return null;
        String url = entry.optString("url", "");
        String hash = entry.optString("sha256", "");
        if (!isHttpUrl(url) || (hash.length() > 0 && !hash.matches("[a-fA-F0-9]{64}"))) return null;
        return new UpdatePackage(url, hash, entry.optLong("size", 0), version);
    }

    static boolean isHttpUrl(String value) {
        if (value == null || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) return false;
        try {
            URL url = new URL(value);
            return ("http".equals(url.getProtocol()) || "https".equals(url.getProtocol()))
                    && url.getHost().length() > 0 && url.getUserInfo() == null;
        } catch (Exception e) {
            return false;
        }
    }
}
