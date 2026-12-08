package tv.biliclassic.util;

import android.content.Context;
import android.content.pm.PackageManager;
import android.util.Log;
import android.widget.Toast;

import java.lang.reflect.Method;

import tv.biliclassic.R;

public class DeviceUtil {

    private static final String TAG = "DeviceUtil";

    private static final String KEY_FORCE_TV_MODE = "force_tv_mode";
    public static final String KEY_WATCH_LAYOUT_TEST = "watch_layout_test";
    private static Boolean sAutoTvCache;

    /** 「平板模式」开关 key未写入=按设备尺寸自动判断 */
    private static final String KEY_TABLET_MODE = "tablet_mode";

    /** 返回 null 表示未强制，仍按 values-large/xlarge 自动判断 */
    public static Boolean getTabletModeOverride() {
        if (!SharedPreferencesUtil.contains(KEY_TABLET_MODE)) {
            return null;
        }
        return Boolean.valueOf(SharedPreferencesUtil.getBoolean(KEY_TABLET_MODE, false));
    }

    /** 强制按平板或手机版式渲染 仅在读 is_tablet 时生效 */
    public static void setTabletMode(boolean on) {
        SharedPreferencesUtil.putBoolean(KEY_TABLET_MODE, on);
    }

    /** 当前生效版式 有强制用强制 没有按资源判断 */
    public static boolean isTabletMode(android.content.res.Resources res) {
        Boolean override = getTabletModeOverride();
        if (override != null) {
            return override.booleanValue();
        }
        if (res == null) {
            return false;
        }
        return SdkHelper.getBooleanResource(res, R.bool.is_tablet);
    }

    /** dp 转 px，取系统资源 density，无需 context */
    public static int dpToPx(int dp) {
        float density = android.content.res.Resources.getSystem()
                .getDisplayMetrics().density;
        return (int) (dp * density + 0.5f);
    }

    public static String getCpuAbi() {
        return CpuAbi.getCpuAbi();
    }

    public static boolean isLegacyArm() {
        return CpuAbi.isLegacyArm();
    }

    public static boolean isForceTvModeEnabled() {
        return SharedPreferencesUtil.getBoolean(KEY_FORCE_TV_MODE, false);
    }

    public static boolean isTv(Context context) {
        // 用户显式设置过"TV模式强制开关"时，完全按其意愿：
        //   true  → 强制进入 TV 模式
        //   false → 明确退出 TV 模式（即使设备自动识别为电视也不再进入）
        if (SharedPreferencesUtil.contains(KEY_FORCE_TV_MODE)) {
            boolean force = SharedPreferencesUtil.getBoolean(KEY_FORCE_TV_MODE, false);
            Log.d(TAG, "isTv: 用户已设置强制开关=" + force);
            return force;
        }

        // 首次（未设置）：自动识别电视设备
        // 检测 Android 版本
        if (sAutoTvCache != null) {
            return sAutoTvCache.booleanValue();
        }
        int sdkInt = SdkHelper.getSdkInt();
        Log.d(TAG, "SDK_INT: " + sdkInt);

        // Android 4.0 (API 14) 以下不支持 TV 模式
        if (sdkInt < 14) {
            sAutoTvCache = Boolean.FALSE;
            Log.d(TAG, "isTv: Android 4.0 以下，不支持 TV 模式");
            return false;
        }

        PackageManager pm = context.getPackageManager();

        // 1. 检测 FEATURE_TELEVISION (API 11+)
        boolean hasTV = hasSystemFeature(pm, "android.hardware.type.television");
        Log.d(TAG, "FEATURE_TELEVISION: " + hasTV);
        if (hasTV) {
            sAutoTvCache = Boolean.TRUE;
            Log.d(TAG, "isTv: 检测到 FEATURE_TELEVISION，返回 true");
            return true;
        }

        // 2. 检测 FEATURE_LEANBACK (API 14+)
        boolean hasLeanback = hasSystemFeature(pm, "android.software.leanback");
        Log.d(TAG, "FEATURE_LEANBACK: " + hasLeanback);
        if (hasLeanback) {
            sAutoTvCache = Boolean.TRUE;
            Log.d(TAG, "isTv: 检测到 FEATURE_LEANBACK，返回 true");
            return true;
        }

        // 3. 没有触摸屏 + 有键盘 = 可能是电视
        boolean hasTouch = hasSystemFeature(pm, "android.hardware.touchscreen");
        boolean hasKeyboard = hasSystemFeature(pm, "android.hardware.keyboard");
        Log.d(TAG, "FEATURE_TOUCHSCREEN: " + hasTouch + ", FEATURE_KEYBOARD: " + hasKeyboard);

        if (!hasTouch && hasKeyboard) {
            sAutoTvCache = Boolean.TRUE;
            Log.d(TAG, "isTv: 无触摸屏且有键盘，判定为电视");
            return true;
        }

        Log.d(TAG, "isTv: 判定为非电视设备");
        sAutoTvCache = Boolean.FALSE;
        return false;
    }

    // 检测系统特征（兼容 Android 2.2）。featureName 传真实 feature 字符串
    //（如 "android.hardware.touchscreen"），不要传常量名——FEATURE_KEYBOARD 等
    // 在 PackageManager 里没有同名常量字段，反射常量名会误报"字段不存在"。
    private static boolean hasSystemFeature(PackageManager pm, String feature) {
        try {
            Method method = PackageManager.class.getMethod("hasSystemFeature", String.class);
            Boolean result = (Boolean) method.invoke(pm, feature);
            return result != null && result.booleanValue();
        } catch (NoSuchMethodException e) {
            Log.d(TAG, "hasSystemFeature: hasSystemFeature 方法不存在 (Android 2.2 及以下)");
            return false;
        } catch (Exception e) {
            Log.d(TAG, "hasSystemFeature: " + feature + " 检测异常 - " + e.getMessage());
            return false;
        }
    }

    // 显示 Toast
    private static void showToast(Context context, String msg) {
        try {
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Log.e(TAG, "showToast 失败: " + e.getMessage());
        }
    }

    public static boolean isLeanbackSupported(Context context) {
        PackageManager pm = context.getPackageManager();
        return hasSystemFeature(pm, "android.software.leanback");
    }

    public static boolean isTouchScreen(Context context) {
        PackageManager pm = context.getPackageManager();
        return hasSystemFeature(pm, "android.hardware.touchscreen");
    }

    /** Watch feed layout is automatic on Wear/round devices and can be forced for phone previews. */
    public static boolean isWatchLayout(Context context, android.view.View attachedView) {
        if (SharedPreferencesUtil.getBoolean(KEY_WATCH_LAYOUT_TEST, false)) {
            return true;
        }
        if (context != null && hasSystemFeature(context.getPackageManager(), "android.hardware.type.watch")) {
            return true;
        }
        return attachedView != null && isRoundScreen(attachedView);
    }

    /**
     * 设备是否有物理按键（硬件键盘 / 方向键）。用于判断是否需要引导按键绑定：
     * 纯触屏机（无键盘、无方向键）直接跳过绑定流程。
     */
    public static boolean hasHardwareKeys(android.content.Context context) {
        try {
            android.content.res.Configuration cfg = context.getResources().getConfiguration();
            if (cfg.keyboard != android.content.res.Configuration.KEYBOARD_NOKEYS) {
                return true;
            }
            if (cfg.navigation == android.content.res.Configuration.NAVIGATION_DPAD
                    || cfg.navigation == android.content.res.Configuration.NAVIGATION_WHEEL) {
                return true;
            }
        } catch (Throwable t) {
        }
        return false;
    }

    /**
     * 是否为圆形屏幕（手表等），仅真圆屏返回 true，方形手表保持 false。
     * Wear 标准信号是 WindowInsets.isRound()（API 23+），需在 insets 传递完成后调用
     * （即 View 已 attach/布局后）；Configuration.isScreenRound() 作为辅助信号。
     * 均反射调用避免 minSdk 3 平台 VerifyError。
     *
     * @param view 已 attach 的任意视图（getRootWindowInsets 要求已附加）
     */
    public static boolean isRoundScreen(android.view.View view) {
        // 1. WindowInsets.isRound()（Wear 标准信号）
        try {
            java.lang.reflect.Method gm = android.view.View.class.getMethod("getRootWindowInsets");
            Object insets = gm.invoke(view);
            if (insets != null) {
                java.lang.reflect.Method im = insets.getClass().getMethod("isRound");
                Object r = im.invoke(insets);
                Log.d(TAG, "isRound: WindowInsets.isRound()=" + r);
                if (Boolean.TRUE.equals(r)) {
                    return true;
                }
            }
        } catch (Throwable t) {
            Log.d(TAG, "isRound: WindowInsets error=" + t);
        }
        // 2. Configuration.isScreenRound() 辅助信号
        try {
            java.lang.reflect.Method m =
                    android.content.res.Configuration.class.getMethod("isScreenRound");
            Object cfg = view.getResources().getConfiguration();
            Object r = m.invoke(cfg);
            Log.d(TAG, "isRound: Configuration.isScreenRound()=" + r);
            return Boolean.TRUE.equals(r);
        } catch (Throwable t) {
            Log.d(TAG, "isRound: Configuration error=" + t);
        }
        return false;
    }

    /**
     * 圆形屏幕适配：自动定位标题栏（含 btn_back 的容器）、返回按钮、标题文字，
     * 再把返回按钮+标题整组居中。标题 = 容器内第一个非返回按钮的 TextView。
     *
     * @param activity 页面 Activity
     */
    public static void centerTitleBarForRoundScreen(android.app.Activity activity) {
        if (activity == null) {
            return;
        }
        try {
            android.view.View back = activity.findViewById(R.id.btn_back);
            if (back == null) {
                return;
            }
            android.view.ViewGroup titleBar = (android.view.ViewGroup) back.getParent();
            if (titleBar == null) {
                return;
            }
            android.view.View title = null;
            int n = titleBar.getChildCount();
            for (int i = 0; i < n; i++) {
                android.view.View v = titleBar.getChildAt(i);
                if (v == back) {
                    continue;
                }
                if (v instanceof android.widget.TextView) {
                    title = v;
                    break;
                }
            }
            if (title == null) {
                return;
            }
            centerTitleBarForRoundScreen(titleBar, back, title);
        } catch (Throwable t) {
        }
    }

    /**
     * 圆形屏幕（手表）适配：把"返回按钮 + 标题"作为一组整体居中。
     * 原布局返回按钮靠左、标题居中；圆屏时改为返回按钮紧贴标题左侧，整组水平居中。
     * 用不可见锚点 view 占屏幕中心，返回按钮在其左侧、标题在其右侧。
     *
     * @param titleBar 标题栏 RelativeLayout
     * @param backBtn  返回按钮（ImageButton/ImageView）
     * @param title    标题 TextView
     */
    public static void centerTitleBarForRoundScreen(android.view.ViewGroup titleBar,
                                                    android.view.View backBtn,
                                                    android.view.View title) {
        if (titleBar == null || backBtn == null || title == null) {
            return;
        }
        try {
            // 锚点（不可见，占屏幕中心）
            android.view.View anchor = titleBar.findViewById(R.id.round_bar_anchor);
            if (anchor == null) {
                anchor = new android.view.View(titleBar.getContext());
                anchor.setId(R.id.round_bar_anchor);
                anchor.setVisibility(android.view.View.INVISIBLE);
                android.widget.RelativeLayout.LayoutParams ap =
                        new android.widget.RelativeLayout.LayoutParams(1, 1);
                ap.addRule(android.widget.RelativeLayout.CENTER_HORIZONTAL);
                ap.addRule(android.widget.RelativeLayout.CENTER_VERTICAL);
                anchor.setLayoutParams(ap);
                titleBar.addView(anchor);
            }

            int gap = (int) (titleBar.getContext().getResources()
                    .getDisplayMetrics().density * 6 + 0.5f);

            android.widget.RelativeLayout.LayoutParams blp =
                    (android.widget.RelativeLayout.LayoutParams) backBtn.getLayoutParams();
            blp.addRule(android.widget.RelativeLayout.ALIGN_PARENT_LEFT, 0);
            blp.addRule(android.widget.RelativeLayout.CENTER_HORIZONTAL, 0);
            blp.addRule(android.widget.RelativeLayout.CENTER_IN_PARENT, 0);
            blp.addRule(android.widget.RelativeLayout.LEFT_OF, R.id.round_bar_anchor);
            blp.addRule(android.widget.RelativeLayout.CENTER_VERTICAL);
            blp.rightMargin = gap;
            backBtn.setLayoutParams(blp);

            android.widget.RelativeLayout.LayoutParams tlp =
                    (android.widget.RelativeLayout.LayoutParams) title.getLayoutParams();
            tlp.addRule(android.widget.RelativeLayout.ALIGN_PARENT_LEFT, 0);
            tlp.addRule(android.widget.RelativeLayout.ALIGN_PARENT_RIGHT, 0);
            tlp.addRule(android.widget.RelativeLayout.CENTER_IN_PARENT, 0);
            tlp.addRule(android.widget.RelativeLayout.CENTER_HORIZONTAL, 0);
            tlp.addRule(android.widget.RelativeLayout.RIGHT_OF, R.id.round_bar_anchor);
            tlp.addRule(android.widget.RelativeLayout.CENTER_VERTICAL);
            tlp.leftMargin = gap;
            title.setLayoutParams(tlp);
        } catch (Throwable t) {
        }
    }
}
