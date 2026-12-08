package master.flame.danmaku.ui.widget;

import android.annotation.TargetApi;
import android.content.Context;
import android.graphics.Rect;
import android.graphics.PixelFormat;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.SurfaceHolder;

import master.flame.danmaku.controller.DrawHandler;
import master.flame.danmaku.danmaku.model.android.DanmakuContext;
import master.flame.danmaku.danmaku.parser.BaseDanmakuParser;
import master.flame.danmaku.danmaku.renderer.IRenderer.RenderingState;

/** DFM layout and cache with an independent GPU-composited transparent overlay. */
@TargetApi(12)
public final class DanmakuGlesSurfaceView extends DanmakuSurfaceView {
    private static final String TAG = "DfmGles";
    private final Object renderLock = new Object();
    private final boolean measure;
    private final DanmakuContext defaultContext = DanmakuContext.create();
    private volatile int version;
    private int generation, activeGeneration;
    private DfmGlesRenderer renderer;
    private long firstNs, lastNs, cpuMs, swapNs, quads, calls, uploads, misses, frames, contentFrames;

    public DanmakuGlesSurfaceView(Context context, int version, boolean measure) {
        super(context);
        if (version != 2 && version != 3) throw new IllegalArgumentException("GLES version");
        this.version = version;
        this.measure = measure;
        getHolder().setFormat(PixelFormat.RGBA_8888);
        if (measure) Log.i(TAG, "mode=\"dfm-gles" + version + "\"");
    }

    @Override public void prepare(BaseDanmakuParser parser) { super.prepare(parser, defaultContext); }

    @Override protected DrawHandler createDrawHandler(Looper looper, boolean visible) {
        return new DrawHandler(looper, this, visible, true);
    }

    @Override public void setDrawingThreadType(int type) {
        super.setDrawingThreadType(type == THREAD_TYPE_MAIN_THREAD ? THREAD_TYPE_NORMAL_PRIORITY : type);
    }

    @Override public boolean isHardwareAccelerated() { return true; }

    @Override protected boolean usesCanvasSurface() { return version == 0; }

    @Override public void surfaceCreated(SurfaceHolder holder) {
        synchronized (renderLock) {
            generation++;
            super.surfaceCreated(holder);
        }
    }

    @Override public void surfaceDestroyed(SurfaceHolder holder) {
        synchronized (renderLock) {
            super.surfaceDestroyed(holder);
            DrawHandler owner = handler;
            if (owner != null) owner.post(new Runnable() {
                @Override public void run() {
                    synchronized (renderLock) {
                        if (!isViewReady()) closeRenderer();
                    }
                }
            });
        }
    }

    @Override public long drawDanmakus() {
        synchronized (renderLock) {
            if (!isViewReady()) return 0;
            if (!isShown()) return -1;
            DrawHandler owner = handler;
            if (owner == null) return 0;
            if (version == 0) return super.drawDanmakus();
            Rect frame = getHolder().getSurfaceFrame();
            int width = frame.width(), height = frame.height();
            if (width <= 0 || height <= 0) return 0;
            long start = SystemClock.uptimeMillis();
            while (version != 0) {
                try {
                    long cpuStart = measure ? SystemClock.currentThreadTimeMillis() : 0;
                    if (renderer == null || activeGeneration != generation) {
                        closeRenderer();
                        renderer = new DfmGlesRenderer(version);
                        renderer.open(getHolder());
                        activeGeneration = generation;
                    }
                    renderer.begin(width, height);
                    RenderingState state = owner.drawBitmaps(renderer, width, height);
                    renderer.post(measure);
                    if (measure) recordFrame(state, cpuStart);
                    return SystemClock.uptimeMillis() - start;
                } catch (RuntimeException e) {
                    fallback(e);
                } catch (LinkageError e) {
                    fallback(e);
                } catch (OutOfMemoryError e) {
                    fallback(e);
                }
            }
            return super.drawDanmakus();
        }
    }

    @Override public void clear() {
        DrawHandler owner = handler;
        if (owner != null && Looper.myLooper() != owner.getLooper()) {
            owner.post(new Runnable() {
                @Override public void run() { clear(); }
            });
            return;
        }
        synchronized (renderLock) {
            if (!isViewReady()) return;
            if (version == 0) {
                super.clear();
                return;
            }
            if (renderer == null) return;
            Rect frame = getHolder().getSurfaceFrame();
            if (frame.width() <= 0 || frame.height() <= 0) return;
            renderer.begin(frame.width(), frame.height());
            renderer.clear();
            renderer.post(false);
        }
    }

    @Override protected void stopDrawHandler(DrawHandler owner) {
        owner.quit(new Runnable() {
            @Override public void run() {
                synchronized (renderLock) {
                    closeRenderer();
                    if (measure) {
                        Log.i(TAG, "dfmBench backend=" + (version == 0 ? "canvas" : "gles" + version)
                                + " frames=" + frames + " contentFrames=" + contentFrames
                                + " spanNs=" + (lastNs - firstNs) + " cpuMs=" + cpuMs + " swapNs=" + swapNs
                                + " quads=" + quads + " drawCalls=" + calls + " uploads=" + uploads
                                + " cacheMisses=" + misses);
                    }
                }
            }
        });
    }

    private void fallback(Throwable reason) {
        int old = version;
        closeRenderer();
        version = old == 3 ? 2 : 0;
        Log.w(TAG, "fallback from GLES" + old + (version == 2 ? " to GLES2" : " to Canvas"), reason);
    }

    private void closeRenderer() {
        if (renderer == null) return;
        try {
            renderer.close();
        } finally {
            renderer = null;
        }
    }

    private void recordFrame(RenderingState state, long cpuStart) {
        lastNs = System.nanoTime();
        if (frames++ == 0) firstNs = lastNs;
        if (!state.nothingRendered && renderer.frameQuads != 0) contentFrames++;
        cpuMs += SystemClock.currentThreadTimeMillis() - cpuStart;
        swapNs += renderer.swapNs;
        quads += renderer.frameQuads;
        calls += renderer.frameCalls;
        uploads += renderer.frameUploads;
        misses += renderer.frameMisses;
    }
}
