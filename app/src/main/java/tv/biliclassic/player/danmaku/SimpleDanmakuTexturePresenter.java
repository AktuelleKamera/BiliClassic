package tv.biliclassic.player.danmaku;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.SurfaceTexture;
import android.view.TextureView;

/**
 * BT-5 弹幕的 TextureView 宿主（API 14+）
 *
 * 本类单独存在并通过工厂实例化：TextureView 是 API 14+，若被老平台 verifier
 * 解析会拒载整个类，故与老平台隔离
 */
@SuppressLint("NewApi")
public class SimpleDanmakuTexturePresenter extends TextureView implements
        TextureView.SurfaceTextureListener, SimpleDanmakuEngine.TimelineTexturePresenter {

    private final SimpleDanmakuEngine mEngine;
    private final SimpleDanmakuTimelineGlesRenderer mTimelineRenderer;
    private final boolean mEs3Requested;
    private volatile Window mWindow;
    // The EGL context belongs to DanmakuRender, never to the UI callbacks.
    private SurfaceTexture mEglTexture;
    private int mGeneration;

    private static final class Window {
        final SurfaceTexture texture;
        final int width, height, generation;

        Window(SurfaceTexture texture, int width, int height, int generation) {
            this.texture = texture;
            this.width = width;
            this.height = height;
            this.generation = generation;
        }
    }

    public SimpleDanmakuTexturePresenter(Context context, SimpleDanmakuEngine engine, int gles) {
        super(context);
        mEngine = engine;
        setOpaque(false);
        setSurfaceTextureListener(this);
        mTimelineRenderer = gles != 0 ? new SimpleDanmakuTimelineGlesRenderer() : null;
        mEs3Requested = gles == 3;
    }

    @Override
    public int getPresentWidth() {
        Window window = mWindow;
        return window != null ? window.width : 0;
    }

    @Override
    public int getPresentHeight() {
        Window window = mWindow;
        return window != null ? window.height : 0;
    }

    @Override
    public void onFrame() {
        presentCanvasFrame(false);
    }

    @Override
    public boolean presentCanvasFrame(boolean direct) {
        mEngine.setSurfaceRenderer("canvas-texture");
        Canvas canvas;
        try {
            canvas = lockCanvas();
        } catch (RuntimeException e) {
            return false;
        }
        if (canvas == null) return false;
        boolean posted = false;
        try {
            canvas.drawColor(0, android.graphics.PorterDuff.Mode.CLEAR);
            if (direct) {
                mEngine.drawSurfaceSprites(canvas);
            } else {
                Bitmap bmp = mEngine.getOffscreen();
                if (bmp != null) canvas.drawBitmap(bmp, 0, 0, null);
            }
        } finally {
            try {
                unlockCanvasAndPost(canvas);
                posted = true;
            } catch (RuntimeException ignored) {}
        }
        return posted;
    }

    @Override
    public boolean isTimelineTextureReady() {
        return mWindow != null;
    }

    @Override
    public boolean presentTimelineFrame() {
        Window window = mWindow;
        if (window == null) return true;
        if (mTimelineRenderer == null) return false;
        if (window.width <= 0 || window.height <= 0) return true;
        if (mEglTexture != window.texture) {
            shutdownTimelineRenderer();
            mTimelineRenderer.setEs3Requested(mEs3Requested);
            mEglTexture = window.texture;
        }
        boolean posted = mTimelineRenderer.presentWindow(mEngine, window.texture, window.generation,
                window.width, window.height);
        Window current = mWindow;
        if (!posted && (current == null || current.texture != window.texture)) {
            shutdownTimelineRenderer();
            return true;
        }
        return posted;
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
        mWindow = new Window(surface, width, height, ++mGeneration);
        mEngine.requestRedraw();
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
        Window window = mWindow;
        if (window != null && window.texture == surface) {
            mWindow = new Window(surface, width, height, window.generation);
            mEngine.requestRedraw();
        }
    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
        Window window = mWindow;
        if (window != null && window.texture == surface) mWindow = null;
        return true;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture surface) {
    }

    @Override
    public void releaseStaleTimelineWindow() {
        Window window = mWindow;
        if (mEglTexture != null && (window == null || mEglTexture != window.texture)) {
            shutdownTimelineRenderer();
        }
    }

    @Override
    public void shutdownTimelineRenderer() {
        if (mEglTexture == null) return;
        mEglTexture = null;
        mTimelineRenderer.shutdown();
    }
}
