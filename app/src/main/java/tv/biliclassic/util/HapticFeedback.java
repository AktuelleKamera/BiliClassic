package tv.biliclassic.util;

import android.content.Context;
import android.os.Build;
import android.os.Vibrator;

/**
 * 统一触感（振动）反馈入口。
 *
 * 用户反馈：复制等触感反馈没有关闭的地方。所有振动统一走这里，
 * 受「触感反馈」设置开关（SharedPreferencesUtil.HAPTIC_FEEDBACK）控制，
 * 默认开启。
 */
public final class HapticFeedback {

    private static final String TAG = "HapticFeedback";

    private HapticFeedback() {
    }

    /** 检查设置开关；开关关闭时返回 false，调用方应跳过振动。 */
    public static boolean isEnabled() {
        return SharedPreferencesUtil.getBoolean(SharedPreferencesUtil.HAPTIC_FEEDBACK, true);
    }

    /**
     * 振动 durationMs 毫秒（老平台只有 duration API）。
     * 开关关闭、无振动器、或系统异常时静默忽略。
     */
    public static void vibrate(Context context, long durationMs) {
        if (!isEnabled()) return;
        if (context == null || durationMs <= 0) return;
        try {
            Object svc = context.getSystemService(Context.VIBRATOR_SERVICE);
            if (!(svc instanceof Vibrator)) return;
            Vibrator vibrator = (Vibrator) svc;
            if (!vibrator.hasVibrator()) return;
            vibrator.vibrate(durationMs);
        } catch (Throwable t) {
            // 个别 ROM 的 Vibrator 实现会抛运行时异常，触感反馈失败不应影响功能
        }
    }

    /** 便捷封装：长按触发（40ms）。 */
    public static void vibrateLongPress(Context context) {
        vibrate(context, 40);
    }

    /** 便捷封装：菜单弹出（50ms）。 */
    public static void vibrateMenu(Context context) {
        vibrate(context, 50);
    }

    /** 便捷封装：轻触感（30ms）。 */
    public static void vibrateLight(Context context) {
        vibrate(context, 30);
    }

    /** 便捷封装：时长加倍等更强反馈（60ms）。 */
    public static void vibrateStrong(Context context) {
        vibrate(context, 60);
    }
}
