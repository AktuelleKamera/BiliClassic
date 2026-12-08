package master.flame.danmaku.util;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.Choreographer;
import android.view.View;

/**
 * 弹幕完整引擎（DanmakuFlameMaster）的高版本 API 辅助类。
 *
 * Dalvik/ART 按类懒验证：只有类真正被加载/验证时，其方法体内引用的高版本 API 才会被检查。
 * 因此把调用高版本 API 的方法拆到带版本后缀的独立类，主类按 SDK_INT 判断只在对应版本
 * 加载调用：
 *  - 低版本设备永不加载这些类 → 不触发 VerifyError
 *  - 高版本设备加载后是普通静态直接调用 → 无反射开销（不卡顿）
 */
public final class DanmakuCompat {

    private DanmakuCompat() {
    }

    // ===== API 4: Bitmap.setDensity() / Canvas.setDensity() =====

    public static final class V4 {
        public static void setBitmapDensity(Bitmap b, int density) {
            b.setDensity(density);
        }

        public static void setCanvasDensity(Canvas c, int density) {
            c.setDensity(density);
        }
    }

    // ===== API 14: Canvas.getMaximumBitmapWidth/Height() =====

    public static final class V14 {
        public static int getMaximumBitmapWidth(Canvas c) {
            return c.getMaximumBitmapWidth();
        }

        public static int getMaximumBitmapHeight(Canvas c) {
            return c.getMaximumBitmapHeight();
        }
    }

    // ===== API 16: View.postInvalidateOnAnimation() =====

    public static final class V16 {
        public static void postInvalidateOnAnimation(View v) {
            v.postInvalidateOnAnimation();
        }
    }

    /**
     * vsync 帧回调监听接口。刻意放在 DanmakuCompat 顶层（本类无任何高版本 API 引用，
     * 任意 API 可安全加载/实现），避免 DrawHandler 直接实现 FrameTick.Listener
     * 在低版本设备上触发 FrameTick 类解析。
     */
    public interface FrameListener {
        /** 每个 vsync 帧回调一次，frameTimeNanos 为该帧 vsync 时间（纳秒）。 */
        void onFrame(long frameTimeNanos);
    }

    // ===== API 16: Choreographer vsync 帧驱动 =====
    //
    // DrawHandler 的 Choreographer 驱动模式（高刷屏 120fps 适配）依赖
    // Choreographer.FrameCallback / postFrameCallback / removeFrameCallback，
    // 全部为 API 16 新增。与 V16 同理：低版本设备永不加载 FrameTick，
    // 避免 VerifyError；高版本设备走静态直接调用，无反射开销。

    public static final class FrameTick {
        // Choreographer 是 per-thread 的：getInstance() 返回当前线程 Looper 对应的实例，
        // 且在无 Looper 的线程上调用会抛异常。因此 FrameTick 必须由使用方（DrawHandler 的
        // HandlerThread）在自己的线程上构造，不做进程级单例——多个 DanmakuView 各有
        // 独立 HandlerThread，各自持有独立 FrameTick。

        private final Choreographer mChoreographer = Choreographer.getInstance();

        private final FrameListener mListener;

        private final Choreographer.FrameCallback mCallback = new Choreographer.FrameCallback() {
            @Override
            public void doFrame(long frameTimeNanos) {
                mListener.onFrame(frameTimeNanos);
            }
        };

        /** 须在带 Looper 的线程（DrawHandler 线程）上构造。 */
        public FrameTick(FrameListener listener) {
            mListener = listener;
        }

        /**
         * 注册下一帧 vsync 回调。注意 Choreographer 帧回调为一次性（触发后自动注销），
         * 每帧都需重新注册——与上游 DrawHandler.updateInChoreographer 一致。
         */
        public void post() {
            mChoreographer.postFrameCallback(mCallback);
        }

        /** 注销尚未触发的 vsync 回调（已触发的无需也无法注销）。 */
        public void remove() {
            mChoreographer.removeFrameCallback(mCallback);
        }
    }

    // ===== API 17: Bitmap.isPremultiplied()/setPremultiplied() =====

    public static final class V17 {
        public static boolean isPremultiplied(Bitmap b) {
            return b.isPremultiplied();
        }

        public static void setPremultiplied(Bitmap b, boolean premultiplied) {
            b.setPremultiplied(premultiplied);
        }
    }
}
