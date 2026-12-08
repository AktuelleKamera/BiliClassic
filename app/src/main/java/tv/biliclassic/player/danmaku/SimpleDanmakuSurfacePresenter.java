package tv.biliclassic.player.danmaku;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.os.SystemClock;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

/**
 * BT-5 弹幕的独立 SurfaceView 宿主。
 */
public class SimpleDanmakuSurfacePresenter extends SurfaceView
        implements SimpleDanmakuEngine.Presenter, SurfaceHolder.Callback {

    private final SimpleDanmakuEngine mEngine;
    private final SurfaceHolder mHolder;
    private volatile boolean mSurfaceReady;
    private int mSurfaceW;
    private int mSurfaceH;
    private volatile int mSurfaceGeneration;
    private boolean mNeedOverlayWindow;
    private boolean mOverlayWindowApplied;
    private Object mTimelineRenderer;
    private java.lang.reflect.Method mTimelinePresent;
    private java.lang.reflect.Method mTimelineShutdown;

    public SimpleDanmakuSurfacePresenter(Context context, SimpleDanmakuEngine engine) {
        this(context, engine, false);
    }

    SimpleDanmakuSurfacePresenter(Context context, SimpleDanmakuEngine engine, boolean es3) {
        super(context);
        mEngine = engine;
        mHolder = getHolder();
        // setZOrderMediaOverlay 是 API 5+，反射调用兼容硬失败校验的老平台
        try {
            getClass().getMethod("setZOrderMediaOverlay", boolean.class)
                    .invoke(this, Boolean.TRUE);
            android.util.Log.e("SurfaceLayer", "mediaOverlay ok SimpleDanmakuSurfacePresenter");
        } catch (Throwable t) {
            android.util.Log.e("SurfaceLayer", "mediaOverlay failed SimpleDanmakuSurfacePresenter", t);
            mNeedOverlayWindow = true;
        }
        mHolder.addCallback(this);
        mHolder.setFormat(PixelFormat.TRANSPARENT);
        setWillNotDraw(true);
        if (tv.biliclassic.util.SdkHelper.getSdkInt() >= 8) {
            try {
                Class<?> rendererClass = Class.forName(
                        "tv.biliclassic.player.danmaku.SimpleDanmakuTimelineGlesRenderer");
                mTimelineRenderer = rendererClass.getConstructor().newInstance();
                mTimelinePresent = rendererClass.getMethod("present", SimpleDanmakuEngine.class,
                        SurfaceHolder.class, int.class, int.class, int.class);
                mTimelineShutdown = rendererClass.getMethod("shutdown");
                if (es3) rendererClass.getMethod("setEs3Requested", Boolean.TYPE)
                        .invoke(mTimelineRenderer, Boolean.TRUE);
            } catch (Throwable t) {
                android.util.Log.e("BT-5", "Unable to load timeline GLES2 renderer", t);
                mTimelineRenderer = null;
            }
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        applyOverlayWindowAfterAttach();
    }

    private void applyOverlayWindowAfterAttach() {
        if (!mNeedOverlayWindow || mOverlayWindowApplied) return;
        try {
            java.lang.reflect.Field wf = SurfaceView.class.getDeclaredField("mWindow");
            wf.setAccessible(true);
            if (wf.get(this) == null) {
                android.util.Log.e("SurfaceLayer", "overlay window mWindow=null SimpleDanmakuSurfacePresenter");
                return;
            }
            java.lang.reflect.Field sf = SurfaceView.class.getDeclaredField("mSession");
            sf.setAccessible(true);
            Object session = sf.get(this);
            java.lang.reflect.Field lf = SurfaceView.class.getDeclaredField("mLayout");
            lf.setAccessible(true);
            Object layout = lf.get(this);
            java.lang.reflect.Field tf = layout.getClass().getField("type");
            tf.setInt(layout, 1003);
            java.lang.reflect.Field vf = SurfaceView.class.getDeclaredField("mVisible");
            vf.setAccessible(true);
            boolean visible = vf.getBoolean(this);
            java.lang.reflect.Field cf = SurfaceView.class.getDeclaredField("mContentInsets");
            cf.setAccessible(true);
            Object insets = cf.get(this);

            Class<?> iw = Class.forName("android.view.IWindow");
            Class<?> lp = Class.forName("android.view.WindowManager$LayoutParams");
            Class<?> rect = Class.forName("android.graphics.Rect");
            Class<?> myWindow = Class.forName("android.view.SurfaceView$MyWindow");
            java.lang.reflect.Constructor<?> ctor = myWindow.getDeclaredConstructor(SurfaceView.class);
            ctor.setAccessible(true);
            Object newWindow = ctor.newInstance(this);

            session.getClass().getMethod("remove", iw).invoke(session, wf.get(this));
            wf.set(this, null);
            session.getClass().getMethod("add", iw, lp, int.class, rect)
                    .invoke(session, newWindow, layout, Integer.valueOf(visible ? 0 : 8), insets);
            wf.set(this, newWindow);
            java.lang.reflect.Method update = SurfaceView.class
                    .getDeclaredMethod("updateWindow", boolean.class);
            update.setAccessible(true);
            update.invoke(this, Boolean.TRUE);
            mOverlayWindowApplied = true;
            android.util.Log.e("SurfaceLayer", "overlay window re-added SimpleDanmakuSurfacePresenter");
        } catch (Throwable t) {
            android.util.Log.e("SurfaceLayer", "overlay window re-add failed SimpleDanmakuSurfacePresenter", t);
        }
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        mSurfaceGeneration++;
        mSurfaceReady = true;
        // lockCanvas connects a CPU producer. Leave the Surface to EGL in timeline mode.
        if (!mEngine.isTimelineSurface()) clearSurface(holder);
        post(new Runnable() {
            public void run() {
                applyOverlayWindowAfterAttach();
                if (!mEngine.isTimelineSurface()) clearSurface(mHolder);
            }
        });
    }

    private void clearSurface(SurfaceHolder holder) {
        Canvas canvas = null;
        try {
            canvas = holder.lockCanvas();
            if (canvas != null) {
                canvas.drawColor(0, android.graphics.PorterDuff.Mode.CLEAR);
            }
        } catch (Throwable ignored) {
        } finally {
            if (canvas != null) {
                try { holder.unlockCanvasAndPost(canvas); } catch (Throwable ignored) {}
            }
        }
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        mSurfaceW = width;
        mSurfaceH = height;
        if (!mEngine.isTimelineSurface()) clearSurface(holder);
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        mSurfaceReady = false;
        mSurfaceGeneration++;
    }

    @Override
    public int getPresentWidth() {
        return mSurfaceW > 0 ? mSurfaceW : getWidth();
    }

    @Override
    public int getPresentHeight() {
        return mSurfaceH > 0 ? mSurfaceH : getHeight();
    }

    @Override
    public void onFrame() {
        presentFrame(false);
    }

    boolean isSurfaceReady() { return mSurfaceReady; }

    boolean presentFrame(boolean direct) {
        if (!mSurfaceReady) return false;
        mEngine.setSurfaceRenderer(direct ? "canvas-direct" : "canvas-copy");
        boolean measure = mEngine.isMeasuringSurface();
        long lockStart = measure ? SystemClock.uptimeMillis() : 0;
        Canvas canvas;
        try {
            canvas = mHolder.lockCanvas();
        } catch (RuntimeException e) {
            canvas = null;
        }
        long lockMs = measure ? SystemClock.uptimeMillis() - lockStart : 0;
        if (canvas == null) {
            if (measure) mEngine.recordSurfaceTiming(lockMs, 0);
            return false;
        }
        boolean posted = false;
        try {
            canvas.drawColor(0, PorterDuff.Mode.CLEAR);
            if (direct) {
                mEngine.drawSurfaceSprites(canvas);
            } else {
                Bitmap bmp = mEngine.getOffscreen();
                if (bmp != null) canvas.drawBitmap(bmp, 0, 0, null);
            }
        } finally {
            long postStart = measure ? SystemClock.uptimeMillis() : 0;
            try {
                mHolder.unlockCanvasAndPost(canvas);
                posted = true;
            } catch (RuntimeException ignored) {
            } finally {
                if (measure) mEngine.recordSurfaceTiming(lockMs, SystemClock.uptimeMillis() - postStart);
            }
        }
        return posted;
    }

    boolean presentTimelineFrame() {
        if (!mSurfaceReady || mTimelineRenderer == null || mTimelinePresent == null) return false;
        boolean measure = mEngine.isMeasuringSurface();
        long start = measure ? SystemClock.uptimeMillis() : 0;
        try {
            Boolean posted = (Boolean) mTimelinePresent.invoke(mTimelineRenderer, mEngine, mHolder,
                    Integer.valueOf(mSurfaceGeneration), Integer.valueOf(getPresentWidth()),
                    Integer.valueOf(getPresentHeight()));
            boolean result = posted != null && posted.booleanValue();
            if (result) {
                if (measure) mEngine.recordSurfaceTiming(0, SystemClock.uptimeMillis() - start);
            }
            return result;
        } catch (Throwable t) {
            android.util.Log.e("BT-5", "Timeline GLES2 renderer failed", t);
            return false;
        }
    }

    void shutdownTimelineRenderer() {
        if (mTimelineRenderer == null || mTimelineShutdown == null) return;
        try {
            mTimelineShutdown.invoke(mTimelineRenderer);
        } catch (Throwable t) {
            android.util.Log.e("BT-5", "Timeline GLES2 shutdown failed", t);
        }
    }
}
