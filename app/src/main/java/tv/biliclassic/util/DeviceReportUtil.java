package tv.biliclassic.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.util.DisplayMetrics;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.UUID;

import tv.biliclassic.R;

public final class DeviceReportUtil {

    private static final String PREFS = "device_report";
    private static final String KEY_LAST = "last_report";
    private static final String KEY_INSTALL = "install_id";
    /** 上报最小间隔：24h 基础 + 0~6h 随机抖动（降低同时上报峰值，也更省流量） */
    private static final long MIN_INTERVAL_MS = 24L * 60L * 60L * 1000L;
    private static final long JITTER_MS = 6L * 60L * 60L * 1000L;
    /** 设备上报接口路径（多源镜像，见 MirrorFetcher） */
    private static final String REPORT_PATH = "device_report.php";

    private DeviceReportUtil() {
    }

    public static void reportIfNeeded(Context context) {
        if (context == null) {
            return;
        }
        final Context app = context.getApplicationContext();
        if (app == null) {
            return;
        }

        synchronized (DeviceReportUtil.class) {
            SharedPreferences sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            long now = System.currentTimeMillis();
            long last = sp.getLong(KEY_LAST, 0L);
            long interval = MIN_INTERVAL_MS
                    + (long) (Math.random() * JITTER_MS);
            if (last > 0L && now - last < interval) {
                return;
            }
            sp.edit().putLong(KEY_LAST, now).commit();
        }

        new Thread(new Runnable() {
            @Override
            public void run() {
                if (!send(app)) {
                    SharedPreferences sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                    sp.edit().remove(KEY_LAST).commit();
                }
            }
        }).start();
    }

    private static boolean send(Context context) {
        try {
            String key = deviceKey(context);
            if (key.length() == 0) {
                return false;
            }
            String body = buildBody(context, key);
            // 多源镜像上报：biliclassic.cn → 7891vip.top → …，任一源接受即成功。
            // 镜像表可由主源 JSON 下发（MirrorFetcher 自举）。
            return MirrorFetcher.postToMirrors(context, REPORT_PATH, body);
        } catch (Throwable t) {
            return false;
        }
    }

    private static String buildBody(Context context, String key) {
        StringBuilder body = new StringBuilder();
        add(body, "device_key", key);
        add(body, "platform", "android");
        String brand = DeviceUtils.getDeviceBrand();
        String manufacturer = DeviceUtils.getDeviceManufacturer();
        if (manufacturer.length() == 0) manufacturer = brand;
        String model = DeviceUtils.getDeviceModel();
        String osVersion = DeviceUtils.getAndroidVersion();
        add(body, "brand", brand);
        add(body, "manufacturer", manufacturer);
        add(body, "model", model);
        add(body, "os_version", osVersion);
        add(body, "sdk_int", String.valueOf(DeviceUtils.getSdkInt()));
        add(body, "locale", Locale.getDefault().toString());

        String versionName = "";
        String versionCode = "0";
        try {
            PackageManager pm = context.getPackageManager();
            PackageInfo info = pm.getPackageInfo(context.getPackageName(), 0);
            versionName = info.versionName == null ? "" : info.versionName;
            versionCode = String.valueOf(info.versionCode);
        } catch (Throwable t) {
        }
        add(body, "app_version", versionName + "/" + versionCode);

        try {
            DisplayMetrics metrics = context.getResources().getDisplayMetrics();
            add(body, "screen_width", String.valueOf(metrics.widthPixels));
            add(body, "screen_height", String.valueOf(metrics.heightPixels));
        } catch (Throwable t) {
        }
        return body.toString();
    }

    private static void add(StringBuilder body, String name, String value) {
        try {
            if (body.length() > 0) {
                body.append('&');
            }
            body.append(URLEncoder.encode(name, "UTF-8"));
            body.append('=');
            body.append(URLEncoder.encode(value == null ? "" : value, "UTF-8"));
        } catch (Throwable t) {
        }
    }

    private static String deviceKey(Context context) {
        String raw = "";
        if (SdkHelper.getSdkInt() >= 3) {
            try {
                Class<?> secure = Class.forName("android.provider.Settings$Secure");
                java.lang.reflect.Method getString = secure.getMethod(
                        "getString", android.content.ContentResolver.class, String.class);
                Object value = getString.invoke(null,
                        context.getContentResolver(), "android_id");
                if (value instanceof String) {
                    raw = (String) value;
                }
            } catch (Throwable t) {
            }
        }
        if (raw == null || raw.length() == 0 || "9774d56d682e549c".equals(raw)) {
            SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            raw = sp.getString(KEY_INSTALL, "");
            if (raw == null || raw.length() == 0) {
                raw = UUID.randomUUID().toString();
                sp.edit().putString(KEY_INSTALL, raw).commit();
            }
        }
        return sha256("biliclassic-device-v1|" + raw);
    }

    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(value.getBytes("UTF-8"));
            StringBuilder out = new StringBuilder(bytes.length * 2);
            for (int i = 0; i < bytes.length; i++) {
                int b = bytes[i] & 0xFF;
                if (b < 16) {
                    out.append('0');
                }
                out.append(Integer.toHexString(b));
            }
            return out.toString();
        } catch (Throwable t) {
            return "";
        }
    }
}
