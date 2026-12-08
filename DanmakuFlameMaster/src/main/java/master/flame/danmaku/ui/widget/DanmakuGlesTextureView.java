package master.flame.danmaku.ui.widget;

import android.annotation.TargetApi;
import android.content.Context;
import android.graphics.SurfaceTexture;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import master.flame.danmaku.controller.DrawHandler;
import master.flame.danmaku.controller.IDanmakuView;
import master.flame.danmaku.danmaku.model.android.DanmakuContext;
import master.flame.danmaku.danmaku.parser.BaseDanmakuParser;
import master.flame.danmaku.danmaku.renderer.IRenderer.RenderingState;

/** A transparent GLES producer for the TextureView's own SurfaceTexture. */
@TargetApi(14)
public final class DanmakuGlesTextureView extends DanmakuTextureView implements IDanmakuView.OpeningFrame {
    private static final String TAG = "DfmGles";
    private final DanmakuContext defaultContext = DanmakuContext.create();
    private final boolean measure;
    private volatile int version;
    private volatile Window window;
    private volatile Opening opening;
    // EGL and frame counters are used only on the DrawHandler's Looper.
    private SurfaceTexture activeTexture;
    private DfmGlesRenderer renderer;
    private volatile int textureUpdates;
    private long firstNs, lastNs, frames, contentFrames, cpuMs, swapNs, quads, calls, uploads, misses;

    private static final class Opening {
        final long position;
        final Runnable onPresented;
        Window target;
        long previousTimestamp;
        volatile Window submittedTarget;
        boolean hasContent;

        Opening(long position, Runnable onPresented) {
            this.position = position;
            this.onPresented = onPresented;
        }
    }

    private static final class Window {
        final SurfaceTexture texture;
        final int width, height;

        Window(SurfaceTexture texture, int width, int height) {
            this.texture = texture;
            this.width = width;
            this.height = height;
        }
    }

    public DanmakuGlesTextureView(Context context, int version, boolean measure) {
        super(context);
        if (version != 2 && version != 3) throw new IllegalArgumentException("GLES version");
        this.version = version;
        this.measure = measure;
        if (measure) Log.i(TAG, "mode=\"dfm-gles" + version + "\" host=texture");
    }

    @Override public void prepare(BaseDanmakuParser parser) { super.prepare(parser, defaultContext); }

    @Override protected DrawHandler createDrawHandler(Looper looper, boolean visible) {
        return new DrawHandler(looper, this, visible, true);
    }

    @Override public void setDrawingThreadType(int type) {
        super.setDrawingThreadType(type == THREAD_TYPE_MAIN_THREAD ? THREAD_TYPE_NORMAL_PRIORITY : type);
    }

    @Override public boolean isHardwareAccelerated() { return version != 0; }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture texture, int width, int height) {
        super.onSurfaceTextureAvailable(texture, width, height);
        updateWindow(texture, width, height);
    }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int width, int height) {
        Window current = window;
        if (current != null && current.texture == texture) updateWindow(texture, width, height);
    }

    private void updateWindow(SurfaceTexture texture, int width, int height) {
        final Window next = new Window(texture, width, height);
        window = next;
        final DrawHandler owner = handler;
        if (owner != null) owner.post(new Runnable() {
            @Override public void run() {
                if (handler != owner || window != next) return;
                owner.notifyDispSizeChanged(next.width, next.height);
                if (owner.isPrepared() && owner.isStop() && opening == null) drawDanmakus();
            }
        });
        queueOpeningFrame();
    }

    @Override public boolean isViewReady() {
        Window current = window;
        return current != null && current.width > 0 && current.height > 0;
    }

    @Override public boolean onSurfaceTextureDestroyed(final SurfaceTexture texture) {
        Window current = window;
        if (current != null && current.texture == texture) window = null;
        final DrawHandler owner = handler;
        if (owner != null) owner.post(new Runnable() {
            @Override public void run() {
                if (activeTexture == texture) closeRenderer();
            }
        });
        return super.onSurfaceTextureDestroyed(texture);
    }

    @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) {
        if (measure) textureUpdates++;
        completeOpeningFrame(texture);
    }

    @Override public void prepareOpeningFrame(long position, Runnable onPresented) {
        opening = new Opening(position, onPresented);
        queueOpeningFrame();
    }

    @Override public void cancelOpeningFrame() { opening = null; }

    private void queueOpeningFrame() {
        final Opening request = opening;
        final Window target = window;
        final DrawHandler owner = handler;
        if (request == null || target == null || owner == null || !isViewReady() || request.target == target) return;
        request.target = target;
        request.previousTimestamp = target.texture.getTimestamp();
        owner.post(new Runnable() {
            @Override public void run() {
                if (opening == request && window == target && handler == owner && owner.isStop()) {
                    render(false, request);
                }
            }
        });
    }

    private void completeOpeningFrame(SurfaceTexture texture) {
        Opening request = opening;
        Window target = window;
        if (request == null || target == null || request.submittedTarget != target
                || target.texture != texture) return;
        long timestamp = texture.getTimestamp();
        if (timestamp == 0 || timestamp == request.previousTimestamp) return;
        opening = null;
        if (measure) Log.i(TAG, "opening danmaku latched content=" + request.hasContent);
        request.onPresented.run();
    }

    @Override public long drawDanmakus() { return render(false); }

    @Override public void clear() {
        final DrawHandler owner = handler;
        if (owner == null) return;
        if (Looper.myLooper() == owner.getLooper()) render(true);
        else owner.post(new Runnable() {
            @Override public void run() { if (handler == owner) clear(); }
        });
    }

    private long render(boolean clearOnly) {
        return render(clearOnly, null);
    }

    private long render(boolean clearOnly, final Opening request) {
        DrawHandler owner = handler;
        final Window target = window;
        if (owner == null || Looper.myLooper() != owner.getLooper()
                || target == null || target.width <= 0 || target.height <= 0) return 0;
        if (!clearOnly && !isShown()) return -1;
        long start = SystemClock.uptimeMillis();
        while (version != 0) {
            try {
                long cpuStart = measure ? SystemClock.currentThreadTimeMillis() : 0;
                if (renderer == null || activeTexture != target.texture) {
                    if (clearOnly) return 0;
                    closeRenderer();
                    renderer = new DfmGlesRenderer(version);
                    renderer.open(target.texture);
                    activeTexture = target.texture;
                    Log.i(TAG, "host=texture backend=gles" + version);
                }
                renderer.begin(target.width, target.height);
                RenderingState state = clearOnly ? null : request != null
                        ? owner.drawOpeningBitmaps(renderer, target.width, target.height, request.position)
                        : owner.drawBitmaps(renderer, target.width, target.height);
                Window current = window;
                if (current == null || current.texture != target.texture) return 0;
                if (request != null && (opening != request || current != target)) return 0;
                renderer.post(measure && !clearOnly && request == null);
                if (request != null) {
                    request.hasContent = !state.nothingRendered && renderer.frameQuads > 0;
                    request.submittedTarget = target;
                    // A frame-available callback can race with eglSwapBuffers returning.
                    postDelayed(new Runnable() {
                        private int checksRemaining = 4;

                        @Override public void run() {
                            if (opening != request || window != target) return;
                            completeOpeningFrame(target.texture);
                            if (opening == request && --checksRemaining > 0) postDelayed(this, 16);
                        }
                    }, 16);
                } else if (measure && !clearOnly) {
                    lastNs = System.nanoTime();
                    if (frames++ == 0) firstNs = lastNs;
                    if (!state.nothingRendered && renderer.frameQuads > 0 && contentFrames++ == 0) {
                        Log.i(TAG, "first danmaku content posted host=texture backend=gles" + version);
                    }
                    cpuMs += SystemClock.currentThreadTimeMillis() - cpuStart;
                    swapNs += renderer.swapNs;
                    quads += renderer.frameQuads;
                    calls += renderer.frameCalls;
                    uploads += renderer.frameUploads;
                    misses += renderer.frameMisses;
                }
                return SystemClock.uptimeMillis() - start;
            } catch (RuntimeException | LinkageError | OutOfMemoryError e) {
                closeRenderer();
                Window current = window;
                if (current == null || current.texture != target.texture) return 0;
                int old = version;
                version = old == 3 ? 2 : 0;
                Log.w(TAG, "TextureView fallback from GLES" + old
                        + (version == 2 ? " to GLES2" : " to Canvas"), e);
            }
        }
        if (request != null) return 0;
        if (!clearOnly) return super.drawDanmakus();
        super.clear();
        return 0;
    }

    @Override protected void stopDrawHandler(DrawHandler owner) {
        cancelOpeningFrame();
        owner.quit(new Runnable() {
            @Override public void run() {
                closeRenderer();
                if (measure && frames > 0) Log.i(TAG, "dfmBench backend="
                        + (version == 0 ? "canvas" : "gles" + version)
                        + " frames=" + frames + " contentFrames=" + contentFrames
                        + " spanNs=" + (lastNs - firstNs) + " cpuMs=" + cpuMs + " swapNs=" + swapNs
                        + " quads=" + quads + " drawCalls=" + calls + " uploads=" + uploads
                            + " cacheMisses=" + misses + " host=texture textureUpdates=" + textureUpdates);
                firstNs = lastNs = frames = contentFrames = cpuMs = swapNs = quads = calls = uploads = misses = 0;
            }
        });
    }

    private void closeRenderer() {
        if (renderer == null) return;
        try {
            renderer.close();
        } finally {
            renderer = null;
            activeTexture = null;
        }
    }
}
