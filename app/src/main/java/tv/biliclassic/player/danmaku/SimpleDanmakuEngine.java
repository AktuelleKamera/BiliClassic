package tv.biliclassic.player.danmaku;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

/**
 * BT-5 简易弹幕引擎，逻辑控制器（不再直接是 View）
 *
 * 本类负责解析、排道及绘制缓存的文字位图，显示方式由 {@link Presenter} 决定。
 */
public class SimpleDanmakuEngine {

    private static final String TAG = "BT-5";
    private static final int ROWS_R2L = 8;
    private static final int RENDER_FPS = 20;
    private static final int FRAME_MS = 1000 / RENDER_FPS;
    private static final int BITMAPS_PER_TICK = 4;
    private static final int BITMAP_BUDGET_MS = 4;

    /** 弹幕渲染宿主：提供尺寸并在每帧渲染完成后被通知显示 */
    public interface Presenter {
        int getPresentWidth();
        int getPresentHeight();
        void onFrame();
    }

    interface TimelineTexturePresenter extends Presenter {
        boolean isTimelineTextureReady();
        boolean presentTimelineFrame();
        boolean presentCanvasFrame(boolean direct);
        void releaseStaleTimelineWindow();
        void shutdownTimelineRenderer();
    }

    private final Context mContext;
    private Presenter mPresenter;

    private List<DanmakuItem> mItems;
    private int mItemIndex;
    private boolean mLoaded;
    private volatile boolean mVisible = true;
    private volatile boolean mPaused;
    private volatile boolean mPlaybackAllowed;

    private long mTimeOrigin;
    private long mTimePaused;
    private long mSeekOffset;

    private Paint mPaint;
    private Paint mBitmapPaint;
    private float mTextSize;
    private float mSpeed = 1.0f;
    private volatile float mOpacity = 0.6f; // 0=全透明, 1=不透明
    private int mMaxOnScreen = 50;
    private boolean mBlockTop;
    private boolean mBlockScroll;
    private boolean mBlockBottom;
    private boolean mBlockColorful;

    private float[] mRowBusyUntil = new float[ROWS_R2L + 4 + 8]; // scroll 8 + top 4 + bottom 8

    private Thread mRenderThread;
    private volatile boolean mRunning;
    private volatile boolean mStopped;
    private volatile boolean mRedrawOnce;
    private int mFrameCount;
    private long mVideoPosition; // 由外部同步的视频播放位置

    public interface VideoTimeProvider {
        long getCurrentPosition();
    }
    private VideoTimeProvider mTimeProvider;

    // 生放送（直播）弹幕：无视频时间轴，改用墙钟，收到即显示
    private boolean mLiveMode;
    private long mLiveWallStart;

    private Bitmap mOffscreen;
    private Canvas mOffscreenCanvas;
    // Used only by the render thread: one clear is needed when the last bitmap leaves.
    private boolean mDrewThisFrame;
    private boolean mPresentedDanmaku;
    private boolean mDirectSurface;
    private boolean mTimelineSurface;
    private boolean mCompactTimeline;
    private boolean mSharedTimeline;
    private SurfaceStats mSurfaceStats;
    private int mRenderThreadPriority = Thread.MIN_PRIORITY;
    private int mTimelineWorkerPriority = Thread.MIN_PRIORITY;
    // Reused render-thread scratch. Prepare the draw list before locking the Surface.
    private final ArrayList<Sprite> mSprites = new ArrayList<Sprite>();
    private int mSpriteCount;

    private static final class Sprite {
        Bitmap bitmap;
        float left;
        float top;
    }

    private static final class SurfaceStats {
        long firstFrameMs = -1;
        long lastFrameMs;
        long cpuMs;
        long prepareMs;
        long lockMs;
        long postMs;
        int attempted;
        int posted;
        int bitmaps;
        long tileBuildMs;
        long tileUploadMs;
        long tileDrawMs;
        long tileSwapMs;
        int tileUploads;
        int tileDrawCalls;
        long tileUploadPixels;
        long gpuQuads, gpuDrawCalls, gpuUploads, gpuDrawNs, gpuUploadNs;
        int contentPosts;
        String renderer = "copy";
    }

    // bitmap 缓存：同文案复用，限制总内存
    private Map<String, WeakReference<Bitmap>> mBitmapPool = new HashMap<String, WeakReference<Bitmap>>();
    private int mBitmapMemory;
    private static final int MAX_BITMAP_MEMORY = 4 * 1024 * 1024;
    private static final int MAX_TEXT_BITMAP_WIDTH = 2048;
    private long mBitmapOomUntil;
    private final Object mPoolLock = new Object();
    private final Object mBitmapBuildLock = new Object();

    private static class DanmakuItem {
        float time;
        int type;
        int color;
        String text;
        float row = -1;
        boolean placed;
        boolean hasBitmap;
        boolean timelineVisible = true;
        Bitmap bitmap; // 直接引用，避免 HashMap 查找
    }

    public SimpleDanmakuEngine(Context context) {
        mContext = context;
        float density = context.getResources().getDisplayMetrics().density;
        mTextSize = 14f * density;
        mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        mPaint.setStyle(Paint.Style.FILL);
        mBitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        mBitmapPaint.setFilterBitmap(true);
    }

    public void setPresenter(Presenter presenter) {
        mPresenter = presenter;
    }

    void requestRedraw() { mRedrawOnce = true; }

    static final class TimelineTile {
        final long key;
        final float startSeconds;
        final int left;
        final int top;
        final int contentLeft;
        final int contentRight;
        final Bitmap bitmap;

        TimelineTile(long key, float startSeconds, int left, int top, int contentLeft,
                     int contentRight, Bitmap bitmap) {
            this.key = key;
            this.startSeconds = startSeconds;
            this.left = left;
            this.top = top;
            this.contentLeft = contentLeft;
            this.contentRight = contentRight;
            this.bitmap = bitmap;
        }
    }

    private final LinkedHashMap<Long, TimelineTile> mTimelineTiles =
            new LinkedHashMap<Long, TimelineTile>(8, 0.75f, true);
    private int mTimelineTileCacheLimit = 3;
    private volatile int mTimelineGeneration;
    private boolean mTimelineRowsReady;
    private volatile float mRenderTimeSeconds;
    private volatile boolean mVisibleTimelineTilesReady = true;
    private int mTimelineWidth;
    private int mTimelineHeight;
    private float mTimelineSpeed;
    private volatile boolean mTimelineBuildFailed;
    private volatile String mTimelineBuildFailureReason;
    private final Object mTimelineLock = new Object();
    private final ArrayList<TimelineTile> mRetiredTimelineTiles = new ArrayList<TimelineTile>();
    private boolean mReadingTimelineTiles;
    private boolean mTimelineFrameHasContent;
    private boolean mTimelineFrameSwapped;
    private final ArrayList<TimelineRequest> mTimelineQueue = new ArrayList<TimelineRequest>();
    private final HashSet<Long> mTimelinePending = new HashSet<Long>();
    private volatile boolean mTimelineWorkerStop = true;
    private Thread mTimelineWorker;

    private static final class TimelineRequest {
        final long key;
        final int generation;
        final long tileIndex;
        final float tileSeconds;
        final float speedPx;
        final int width;
        final int height;
        final int maxTextureSize;

        TimelineRequest(long key, int generation, long tileIndex, float tileSeconds,
                        float speedPx, int width, int height, int maxTextureSize) {
            this.key = key;
            this.generation = generation;
            this.tileIndex = tileIndex;
            this.tileSeconds = tileSeconds;
            this.speedPx = speedPx;
            this.width = width;
            this.height = height;
            this.maxTextureSize = maxTextureSize;
        }
    }

    void configureSurface(boolean direct, boolean timeline, boolean measure, int renderThreadPriority) {
        mDirectSurface = direct;
        mTimelineSurface = timeline;
        if (measure) mSurfaceStats = new SurfaceStats();
        if (renderThreadPriority >= Thread.MIN_PRIORITY && renderThreadPriority <= Thread.MAX_PRIORITY) {
            mRenderThreadPriority = renderThreadPriority;
        }
        mTimelineWorkerPriority = renderThreadPriority;
    }

    void setTimelineWorkerPriority(int priority) {
        if (priority >= Thread.MIN_PRIORITY && priority <= Thread.MAX_PRIORITY) {
            mTimelineWorkerPriority = priority;
        }
    }

    boolean isMeasuringSurface() { return mSurfaceStats != null; }
    boolean isTimelineSurface() { return mTimelineSurface; }
    boolean isCompactTimeline() { return mCompactTimeline; }
    void setCompactTimeline(boolean compact) { mCompactTimeline = compact; }
    void enableSharedTimeline() {
        mSharedTimeline = true;
        mTimelineSurface = true;
        mDirectSurface = true;
        mCompactTimeline = true;
    }

    void recordSurfaceTiming(long lockMs, long postMs) {
        mSurfaceStats.lockMs += lockMs;
        mSurfaceStats.postMs += postMs;
    }

    void setSurfaceRenderer(String renderer) {
        if (mSurfaceStats != null) mSurfaceStats.renderer = renderer;
    }

    void recordGpuSubmission(int quads, int calls, int uploads, long drawNs, long uploadNs) {
        SurfaceStats stats = mSurfaceStats;
        if (stats == null) return;
        stats.gpuQuads += quads;
        stats.gpuDrawCalls += calls;
        stats.gpuUploads += uploads;
        stats.gpuDrawNs += drawNs;
        stats.gpuUploadNs += uploadNs;
    }

    void disableTimelineSurface() {
        mTimelineSurface = false;
        mDirectSurface = true;
        mRenderThreadPriority = Thread.MIN_PRIORITY;
        if (mRenderThread != null) mRenderThread.setPriority(Thread.MIN_PRIORITY);
        synchronized (mTimelineLock) {
            mTimelineWorkerStop = true;
            mTimelineQueue.clear();
            mTimelineLock.notifyAll();
        }
        clearTimelineTiles();
    }

    void recordTimelineRendererStats(long uploadMs, long drawMs, long swapMs,
                                     int uploads, int drawCalls, long uploadPixels) {
        SurfaceStats stats = mSurfaceStats;
        if (stats == null) return;
        stats.tileUploadMs += uploadMs;
        stats.tileDrawMs += drawMs;
        stats.tileSwapMs += swapMs;
        stats.tileUploads += uploads;
        stats.tileDrawCalls += drawCalls;
        stats.tileUploadPixels += uploadPixels;
    }

    private void recordTimelineBuildTime(long elapsedMs) {
        synchronized (mTimelineLock) {
            if (mSurfaceStats != null) mSurfaceStats.tileBuildMs += elapsedMs;
        }
    }

    int getSpriteCount() { return mSpriteCount; }
    Bitmap getSpriteBitmap(int index) { return mSprites.get(index).bitmap; }
    float getSpriteLeft(int index) { return mSprites.get(index).left; }
    float getSpriteTop(int index) { return mSprites.get(index).top; }
    float getOpacity() { return mOpacity; }

    float getRenderTimeSeconds() { return mRenderTimeSeconds; }
    float getScrollSpeedPx(int width) { return (width + 200) / 6f * mSpeed; }
    boolean shouldDrawTimelineContent() { return mDrewThisFrame; }

    void setTimelineFrameResult(boolean swapped, boolean hasContent) {
        mTimelineFrameSwapped = swapped;
        mTimelineFrameHasContent = hasContent;
    }

    ArrayList<TimelineTile> getVisibleTimelineTiles(int width, int height,
                                                     float tileSeconds, int maxTextureSize) {
        ArrayList<TimelineTile> visible = new ArrayList<TimelineTile>();
        mTimelineBuildFailed = false;
        mTimelineBuildFailureReason = null;
        if (!mTimelineSurface || mItems == null || width <= 0 || height <= 0
                || tileSeconds <= 0) return visible;
        synchronized (mTimelineLock) {
            mReadingTimelineTiles = true;
        }
        if (mTimelineWidth != width || mTimelineHeight != height || mTimelineSpeed != mSpeed) {
            clearTimelineTiles();
            mTimelineWidth = width;
            mTimelineHeight = height;
            mTimelineSpeed = mSpeed;
        }
        ensureTimelineRows();
        float speedPx = (width + 200) / 6f * mSpeed;
        float firstTime = Math.max(0f, mRenderTimeSeconds - (6f / mSpeed + 1.5f));
        float lastTime = mRenderTimeSeconds + 0.3f;
        long firstTile = (long) Math.floor(firstTime / tileSeconds);
        long currentTile = (long) Math.floor(mRenderTimeSeconds / tileSeconds);
        long lastTile = Math.max((long) Math.floor(lastTime / tileSeconds), currentTile + 1);
        mVisibleTimelineTilesReady = true;
        synchronized (mTimelineLock) {
            // A scrolling comment remains on screen for roughly 6/speed seconds.
            // Keep every time slice in that visible window; a fixed three-tile
            // LRU evicts still-visible comments and makes them blink as tiles rebuild.
            mTimelineTileCacheLimit = Math.max(3, (int) Math.min(Integer.MAX_VALUE,
                    lastTile - firstTile + 1));
            trimTimelineTiles();
        }
        trimTimelineRequests(mSharedTimeline ? firstTile : currentTile - 1,
                mSharedTimeline ? lastTile : currentTile + 2);
        // Queue the tile currently entering the viewport and its successor before
        // older tail tiles so the prefetch worker never spends its budget on stale art.
        for (long tileIndex = currentTile; tileIndex <= lastTile; tileIndex++) {
            TimelineTile tile = requestTimelineTile(tileIndex, tileSeconds, speedPx,
                    width, height, maxTextureSize, !mSharedTimeline && tileIndex == currentTile);
            if (mTimelineBuildFailed) break;
            if (tile == null) mVisibleTimelineTilesReady = false;
            if (tile != null && tile.bitmap != null) visible.add(tile);
        }
        for (long tileIndex = currentTile - 1; tileIndex >= firstTile; tileIndex--) {
            TimelineTile tile = requestTimelineTile(tileIndex, tileSeconds, speedPx,
                    width, height, maxTextureSize, false);
            if (mTimelineBuildFailed) break;
            if (tile == null) mVisibleTimelineTilesReady = false;
            if (tile != null && tile.bitmap != null) visible.add(tile);
        }
        return visible;
    }

    boolean areVisibleTimelineTilesReady() { return mVisibleTimelineTilesReady; }

    int getTimelineTileCacheLimit() {
        synchronized (mTimelineLock) {
            return mTimelineTileCacheLimit;
        }
    }

    private void trimTimelineRequests(long firstTile, long lastTile) {
        synchronized (mTimelineLock) {
            for (int i = mTimelineQueue.size() - 1; i >= 0; i--) {
                TimelineRequest request = mTimelineQueue.get(i);
                if (request.tileIndex < firstTile || request.tileIndex > lastTile) {
                    mTimelineQueue.remove(i);
                    mTimelinePending.remove(request.key);
                }
            }
        }
    }

    boolean didTimelineTileBuildFail() { return mTimelineBuildFailed; }
    String getTimelineBuildFailureReason() { return mTimelineBuildFailureReason; }

    /** Draw cached-text fallbacks for active time slices whose raster tile is still being built. */
    void appendMissingTimelineSprites(int width, int height, float tileSeconds) {
        if (!mTimelineSurface || mItems == null || width <= 0 || height <= 0 || tileSeconds <= 0) return;
        ensureTimelineRows();
        float time = mRenderTimeSeconds;
        float speed = mSpeed;
        float speedPx = (width + 200) / 6f * speed;
        float screenSeconds = 6f / speed + 1f;
        int rowH = (int) (mTextSize * 1.6f);
        int rowBaseY = height / 12;
        int count = 0;
        for (int i = mItemIndex; i < mItems.size(); i++) {
            DanmakuItem item = mItems.get(i);
            if (item.time > time + 0.3f) break;
            if (count++ >= mMaxOnScreen) break;
            if (item.type != 1 || !item.timelineVisible || item.row < 0
                    || item.time < time - screenSeconds - 0.5f
                    || (mBlockScroll && item.type == 1)) continue;
            long tileIndex = (long) Math.floor(item.time / tileSeconds);
            long key = (((long) mTimelineGeneration) << 32) ^ tileIndex;
            synchronized (mTimelineLock) {
                if (mTimelineTiles.containsKey(key)) continue;
            }
            if (mBlockColorful && (item.color & 0xFFFFFF) != 0xFFFFFF) item.color = Color.WHITE;
            Bitmap bitmap = getTextBitmap(item);
            // This runs from the video callback: never rasterize text here.
            // The background tile worker owns creation; cached glyphs only bridge
            // the short interval before a tile becomes available.
            if (bitmap == null) continue;
            float x = width - (time - item.time) * speedPx;
            float y = rowBaseY + item.row * rowH + mTextSize;
            if (x >= -bitmap.getWidth() && x <= width + bitmap.getWidth())
                drawDanmaku(bitmap, x, y, width, height);
        }
    }

    private TimelineTile requestTimelineTile(long tileIndex, float tileSeconds, float speedPx,
                                              int width, int height, int maxTextureSize,
                                              boolean buildOnRenderThread) {
        final int generation;
        final long key;
        synchronized (mTimelineLock) {
            generation = mTimelineGeneration;
            key = (((long) generation) << 32) ^ tileIndex;
            TimelineTile cached = mTimelineTiles.get(key);
            if (cached != null) return cached;
            if (!mTimelinePending.add(key)) return null;
            if (!buildOnRenderThread) {
                mTimelineQueue.add(new TimelineRequest(key, generation, tileIndex, tileSeconds,
                        speedPx, width, height, maxTextureSize));
                mTimelineLock.notifyAll();
                return null;
            }
        }
        long buildStart = SystemClock.uptimeMillis();
        TimelineTile built = buildTimelineTile(key, tileIndex, tileSeconds, speedPx,
                width, height, maxTextureSize, true);
        recordTimelineBuildTime(SystemClock.uptimeMillis() - buildStart);
        synchronized (mTimelineLock) {
            mTimelinePending.remove(key);
            if (built != null && generation == mTimelineGeneration && !mStopped) {
                mTimelineTiles.put(key, built);
                trimTimelineTiles();
                return built;
            }
        }
        recycleTimelineTile(built);
        return null;
    }

    private void startTimelineWorker() {
        if (!mTimelineSurface) return;
        synchronized (mTimelineLock) {
            if (mTimelineWorker != null && mTimelineWorker.isAlive()) return;
            mTimelineWorkerStop = false;
            mTimelineWorker = new Thread(new Runnable() {
                public void run() {
                    while (true) {
                        TimelineRequest request;
                        synchronized (mTimelineLock) {
                            while (mTimelineQueue.isEmpty() && !mTimelineWorkerStop) {
                                try { mTimelineLock.wait(); } catch (InterruptedException ignored) {}
                            }
                            if (mTimelineWorkerStop) return;
                            request = mTimelineQueue.remove(0);
                        }
                        long buildStart = SystemClock.uptimeMillis();
                        TimelineTile built = null;
                        try {
                            built = buildTimelineTile(request.key, request.tileIndex,
                                    request.tileSeconds, request.speedPx, request.width,
                                    request.height, request.maxTextureSize, false);
                        } catch (Throwable t) {
                            Log.w(TAG, "Background timeline tile build failed", t);
                        }
                        recordTimelineBuildTime(SystemClock.uptimeMillis() - buildStart);
                        synchronized (mTimelineLock) {
                            mTimelinePending.remove(request.key);
                            if (built != null && request.generation == mTimelineGeneration
                                    && !mTimelineWorkerStop && !mStopped) {
                                mTimelineTiles.put(request.key, built);
                                trimTimelineTiles();
                            } else {
                                recycleTimelineTile(built);
                            }
                        }
                    }
                }
            }, "DanmakuTilePrefetch");
            mTimelineWorker.setPriority(mTimelineWorkerPriority);
            mTimelineWorker.start();
        }
    }

    private void stopTimelineWorker() {
        Thread worker;
        synchronized (mTimelineLock) {
            mTimelineWorkerStop = true;
            mTimelineQueue.clear();
            mTimelinePending.clear();
            mTimelineLock.notifyAll();
            worker = mTimelineWorker;
            mTimelineWorker = null;
        }
        if (worker != null && worker != Thread.currentThread()) {
            worker.interrupt();
            try { worker.join(500); } catch (InterruptedException ignored) {}
        }
    }

    private static void recycleTimelineTile(TimelineTile tile) {
        if (tile != null && tile.bitmap != null && !tile.bitmap.isRecycled()) tile.bitmap.recycle();
    }

    private void ensureTimelineRows() {
        if (mTimelineRowsReady || mItems == null) return;
        float visibleWindow = 6f / mSpeed + 1.5f;
        int firstActive = 0;
        int activeScroll = 0;
        int peakActive = 0;
        for (int i = 0; i < mItems.size(); i++) {
            DanmakuItem item = mItems.get(i);
            while (firstActive < i && mItems.get(firstActive).time < item.time - visibleWindow) {
                if (mItems.get(firstActive).type == 1) activeScroll--;
                firstActive++;
            }
            if (item.type == 1) {
                activeScroll++;
                peakActive = Math.max(peakActive, activeScroll);
            }
        }
        double keepRatio = mMaxOnScreen > 0 && peakActive > mMaxOnScreen
                ? mMaxOnScreen / (double) peakActive : 1.0;
        int scrollOrdinal = 0;
        float[] busyUntil = new float[ROWS_R2L];
        for (int i = 0; i < mItems.size(); i++) {
            DanmakuItem item = mItems.get(i);
            if (item.type != 1) continue;
            if (keepRatio >= 1.0) {
                item.timelineVisible = true;
            } else {
                double before = scrollOrdinal * keepRatio + 0.5;
                double after = (scrollOrdinal + 1) * keepRatio + 0.5;
                item.timelineVisible = Math.floor(after) > Math.floor(before);
            }
            scrollOrdinal++;
            if (!item.timelineVisible || mBlockScroll) continue;
            int row = 0;
            for (int r = 0; r < ROWS_R2L; r++) {
                if (busyUntil[r] < item.time) {
                    row = r;
                    break;
                }
                if (busyUntil[r] < busyUntil[row]) row = r;
            }
            busyUntil[row] = Math.max(busyUntil[row], item.time) + 6f;
            item.row = row;
            item.placed = true;
        }
        mTimelineRowsReady = true;
    }

    private TimelineTile buildTimelineTile(long key, long tileIndex, float tileSeconds,
                                            float speedPx, int width, int height,
                                            int maxTextureSize, boolean reportFailure) {
        float start = tileIndex * tileSeconds;
        float end = start + tileSeconds;
        int left = Integer.MAX_VALUE, top = height, right = Integer.MIN_VALUE, bottom = 0;
        int maxTextWidth = 0;
        int rowH = (int) (mTextSize * 1.6f);
        float baseY = height / 12 + mTextSize;
        ArrayList<Sprite> sprites = new ArrayList<Sprite>();
        int first = lowerBoundDanmakuTime(start);
        for (int i = first; i < mItems.size() && mItems.get(i).time < end; i++) {
            DanmakuItem item = mItems.get(i);
            if (mSharedTimeline && (item.type == 4 || item.type == 5)) {
                ensureBitmap(item);
                continue;
            }
            if (item.type != 1 || !item.timelineVisible
                    || (mBlockScroll && item.type == 1)) continue;
            if (mBlockColorful && (item.color & 0xFFFFFF) != 0xFFFFFF) item.color = Color.WHITE;
            Bitmap text = getTextBitmap(item);
            if (text == null) {
                ensureBitmap(item);
                text = getTextBitmap(item);
            }
            if (text == null) {
                if (reportFailure) {
                    mTimelineBuildFailed = true;
                    mTimelineBuildFailureReason = "missing text bitmap at item " + i;
                }
                return null;
            }
            Sprite sprite = new Sprite();
            sprite.bitmap = text;
            sprite.left = width + (item.time - start) * speedPx - text.getWidth() * 0.5f;
            sprite.top = baseY + item.row * rowH - text.getHeight();
            if (sprite.top >= height || sprite.top + text.getHeight() <= 0) continue;
            sprites.add(sprite);
            maxTextWidth = Math.max(maxTextWidth, text.getWidth());
            left = Math.min(left, (int) Math.floor(sprite.left) - 1);
            right = Math.max(right, (int) Math.ceil(sprite.left + text.getWidth()) + 1);
            top = Math.min(top, Math.max(0, (int) Math.floor(sprite.top) - 1));
            bottom = Math.max(bottom, Math.min(height, (int) Math.ceil(sprite.top + text.getHeight()) + 1));
        }
        if (sprites.isEmpty()) return new TimelineTile(key, start, 0, 0, 0, 0, null);
        int contentLeft = left;
        int contentRight = right;
        if (!mCompactTimeline) {
            left = 0;
            top = 0;
            right = width + (int) Math.ceil(speedPx * tileSeconds) + maxTextWidth + 4;
            bottom = height;
            contentLeft = Math.max(0, contentLeft);
            contentRight = Math.min(right, contentRight);
        }
        int tileWidth = right - left;
        int tileHeight = bottom - top;
        if (tileWidth > maxTextureSize || tileHeight > maxTextureSize) {
            if (reportFailure) {
                mTimelineBuildFailed = true;
                mTimelineBuildFailureReason = "tile " + tileWidth + "x" + tileHeight
                        + " exceeds GLES limit " + maxTextureSize;
            }
            return null;
        }

        Bitmap tileBitmap;
        try {
            tileBitmap = Bitmap.createBitmap(tileWidth, tileHeight, Bitmap.Config.ARGB_4444);
        } catch (OutOfMemoryError oom) {
            if (reportFailure) {
                mTimelineBuildFailed = true;
                mTimelineBuildFailureReason = "out of memory allocating " + tileWidth + "x" + tileHeight;
            }
            return null;
        }
        Canvas tileCanvas = new Canvas(tileBitmap);
        Paint tilePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        // Store each scrolling comment at its position at tileStart. GLES pans the
        // tile by speedPx * (videoTime - tileStart), reproducing the live x position.
        try {
            for (Sprite sprite : sprites) {
                tileCanvas.drawBitmap(sprite.bitmap, sprite.left - left, sprite.top - top, tilePaint);
            }
        } catch (Throwable t) {
            if (reportFailure) {
                mTimelineBuildFailed = true;
                mTimelineBuildFailureReason = "Canvas raster failed: " + t.getClass().getSimpleName();
            }
            if (!tileBitmap.isRecycled()) tileBitmap.recycle();
            return null;
        }
        return new TimelineTile(key, start, left, top, contentLeft, contentRight, tileBitmap);
    }

    private int lowerBoundDanmakuTime(float time) {
        int low = 0;
        int high = mItems != null ? mItems.size() : 0;
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (mItems.get(mid).time < time) low = mid + 1; else high = mid;
        }
        return low;
    }

    private void trimTimelineTiles() {
        // Scrolling comments outlive the raster tile; retain the active timeline
        // window and its look-ahead on the renderer instead of cycling a tiny LRU.
        int limit = Math.max(3, mTimelineTileCacheLimit);
        while (mTimelineTiles.size() > limit) {
            Map.Entry<Long, TimelineTile> oldest = mTimelineTiles.entrySet().iterator().next();
            mTimelineTiles.remove(oldest.getKey());
            retireTimelineTile(oldest.getValue());
        }
    }

    // Called under mTimelineLock: the GL thread may still be uploading an evicted bitmap.
    private void retireTimelineTile(TimelineTile tile) {
        if (tile.bitmap == null) return;
        if (mReadingTimelineTiles) mRetiredTimelineTiles.add(tile);
        else recycleTimelineTile(tile);
    }

    private void finishReadingTimelineTiles() {
        synchronized (mTimelineLock) {
            mReadingTimelineTiles = false;
            for (TimelineTile tile : mRetiredTimelineTiles) recycleTimelineTile(tile);
            mRetiredTimelineTiles.clear();
        }
    }

    private void clearTimelineTiles() {
        synchronized (mTimelineLock) {
            mTimelineGeneration++;
            for (TimelineTile tile : mTimelineTiles.values()) retireTimelineTile(tile);
            mTimelineTiles.clear();
            mTimelineQueue.clear();
            mTimelinePending.clear();
            mTimelineLock.notifyAll();
        }
        mTimelineRowsReady = false;
    }

    public Bitmap getOffscreen() {
        return mOffscreen;
    }

    private boolean mDataReady; // 数据已加载，等待 provider 后启动

    public void setDanmakuData(File xmlFile) {
        try {
            FileInputStream fis = new FileInputStream(xmlFile);
            InputStreamReader reader = new InputStreamReader(fis, "UTF-8");
            mItems = parseXml(reader);
            reader.close();
            fis.close();
            Collections.sort(mItems, new Comparator<DanmakuItem>() {
                public int compare(DanmakuItem a, DanmakuItem b) {
                    return Float.compare(a.time, b.time);
                }
            });
            mDataReady = true;
            Log.e(TAG, "parsed " + mItems.size() + " items, dataReady=" + mDataReady
                    + " providerSet=" + (mTimeProvider != null));
            tryStartIfReady();
        } catch (Exception e) {
            Log.e(TAG, "parse error: " + e.getMessage());
            mItems = new ArrayList<DanmakuItem>();
        }
    }

    public void start() {
        if (mItems == null || mItems.size() == 0 || mLoaded) return;
        mLoaded = true;
        mVisible = true;
        mRunning = !mSharedTimeline;
        mStopped = false;
        mPaused = false;
        mItemIndex = 0;
        mFrameCount = 0;
        mPresentedDanmaku = false;
        mSeekOffset = 0;
        mVideoPosition = 0;
        // 直播模式下使用墙钟，视频模式下拉取首帧位置跳过已错过的弹幕
        if (mLiveMode) {
            if (mLiveWallStart == 0) mLiveWallStart = System.currentTimeMillis();
        } else if (mTimeProvider != null) {
            mVideoPosition = Math.max(0, mTimeProvider.getCurrentPosition());
        }
        float startT = mLiveMode ? getLiveClock() : mVideoPosition / 1000f;
        while (mItemIndex < mItems.size() && mItems.get(mItemIndex).time < startT) {
            mItemIndex++;
        }
        resetRows();
        mTimeOrigin = System.currentTimeMillis();
        if (mSharedTimeline) {
            startTimelineWorker();
            mRunning = true;
            return;
        }

        mRenderThread = new Thread(new Runnable() {
            public void run() {
                Log.e(TAG, "render thread started");
                TimelineTexturePresenter texture = mPresenter instanceof TimelineTexturePresenter
                        ? (TimelineTexturePresenter) mPresenter : null;
                try {
                    while (!mStopped) {
                        if (texture != null) texture.releaseStaleTimelineWindow();
                        long frameStart = SystemClock.uptimeMillis();
                        if (mRedrawOnce || (mRunning && mVisible && !mPaused)) {
                            SurfaceStats stats = mSurfaceStats;
                            long cpuStart = stats != null ? SystemClock.currentThreadTimeMillis() : 0;
                            mRedrawOnce = false;
                            renderFrame();
                            if (mVisible && !mPaused && mOpacity > 0 && !mTimelineSurface) {
                                long prepareStart = stats != null ? SystemClock.uptimeMillis() : 0;
                                prepareBitmaps();
                                if (stats != null) stats.prepareMs += SystemClock.uptimeMillis() - prepareStart;
                            }
                            if (stats != null) stats.cpuMs += SystemClock.currentThreadTimeMillis() - cpuStart;
                        }
                        // Include drawing and prefetch time in the 20 Hz interval, but yield
                        // even on an over-budget tick so the video decoder can run.
                        // 功耗优化：暂停/隐藏/透明时降频到 5 Hz 轮询，仍保证恢复与
                        // 重绘请求（seek/设置变更）在 250ms 内响应。
                        boolean active = mRunning && mVisible && !mPaused && mOpacity > 0;
                        long idleMs = Math.max(FRAME_MS, 250L);
                        long sleepMs = Math.max(5L, (active ? FRAME_MS : idleMs) - (SystemClock.uptimeMillis() - frameStart));
                        try { Thread.sleep(sleepMs); } catch (InterruptedException e) { break; }
                    }
                } finally {
                    if (texture != null) texture.shutdownTimelineRenderer();
                    if (mPresenter instanceof SimpleDanmakuSurfacePresenter) {
                        ((SimpleDanmakuSurfacePresenter) mPresenter).shutdownTimelineRenderer();
                    }
                }
                if (mSurfaceStats != null) logSurfaceStats();
                Log.e(TAG, "render thread stopped, frames=" + mFrameCount);
            }
        }, "DanmakuRender");
        mRenderThread.setPriority(mRenderThreadPriority);
        startTimelineWorker();
        mRenderThread.start();
    }

    public void pauseDanmaku() {
        if (mPaused) return;
        mTimePaused = System.currentTimeMillis();
        mPaused = true;
    }

    public void resumeDanmaku() {
        if (!mPaused) return;
        long delta = System.currentTimeMillis() - mTimePaused;
        mTimeOrigin += delta;
        if (mLiveMode) mLiveWallStart += delta;
        mPaused = false;
        mRunning = true;
    }

    public void seekTo(long positionMs) {
        mSeekOffset = -positionMs;
        if (mLoaded) {
            mTimeOrigin = System.currentTimeMillis() + mSeekOffset;
            mItemIndex = 0;
            resetRows();
            clearBitmaps();
            mRedrawOnce = true;
        }
    }

    public void toggleVisibility() {
        mVisible = !mVisible;
        mRedrawOnce = true;
    }

    public boolean isEnabled() { return mVisible; }
    public boolean isLoaded() { return mLoaded; }

    public void setScaleTextSize(float scale) {
        float density = mContext.getResources().getDisplayMetrics().density;
        mTextSize = 14f * density * scale;
        clearBitmaps();
    }

    public void setScrollSpeedFactor(float factor) {
        mSpeed = factor;
        mTimelineRowsReady = false;
        clearTimelineTiles();
    }

    public void setDanmakuOpacity(float opacity) {
        mOpacity = opacity;
    }

    public void setMaximumVisibleSizeInScreen(int max) {
        mMaxOnScreen = max;
        mTimelineRowsReady = false;
        clearTimelineTiles();
    }

    public void setTimeProvider(VideoTimeProvider provider) {
        mTimeProvider = provider;
        Log.e(TAG, "timeProvider set, dataReady=" + mDataReady);
        tryStartIfReady();
    }

    public void setPlaybackAllowed(boolean allowed) {
        mPlaybackAllowed = allowed;
        if (allowed) tryStartIfReady();
    }

    private void tryStartIfReady() {
        if (mPlaybackAllowed && mDataReady && (mTimeProvider != null || mLiveMode) && !mLoaded) {
            start();
        }
    }

    public void updateVideoPosition(long positionMs) {
        mVideoPosition = positionMs;
    }

    public void setLiveMode(boolean live) {
        mLiveMode = live;
        if (live && mLiveWallStart == 0) mLiveWallStart = System.currentTimeMillis();
    }

    public boolean isLiveMode() {
        return mLiveMode;
    }

    private float getLiveClock() {
        if (mLiveWallStart == 0) mLiveWallStart = System.currentTimeMillis();
        return (System.currentTimeMillis() - mLiveWallStart) / 1000f;
    }

    /**
     * 追加一条直播弹幕并立即显示（不受视频时间轴影响）。
     *
     * @param type 弹幕类型（1 滚动 / 4 底部 / 5 顶部）
     */
    public void addLiveDanmaku(String text, int color, int type) {
        if (text == null || text.length() == 0) return;
        if (mLiveWallStart == 0) mLiveWallStart = System.currentTimeMillis();
        if (mItems == null) mItems = new ArrayList<DanmakuItem>();
        DanmakuItem item = new DanmakuItem();
        item.text = text;
        item.color = color;
        item.type = type;
        item.time = getLiveClock();
        synchronized (this) {
            mItems.add(item);
            // 长时间直播时截断历史，避免内存无限增长
            if (mItems.size() > 1200) {
                int drop = mItems.size() - 900;
                for (int i = 0; i < drop; i++) mItems.remove(0);
                if (mItemIndex >= drop) mItemIndex -= drop; else mItemIndex = 0;
            }
        }
        if (!mLoaded) {
            mDataReady = true;
            tryStartIfReady();
        }
        mRedrawOnce = true;
    }

    public void setBlockTop(boolean block) { mBlockTop = block; clearTimelineTiles(); }
    public void setBlockScroll(boolean block) {
        if (mBlockScroll != block) mTimelineRowsReady = false;
        mBlockScroll = block;
        clearTimelineTiles();
    }
    public void setBlockBottom(boolean block) { mBlockBottom = block; clearTimelineTiles(); }
    public void setBlockColorful(boolean block) {
        if (mBlockColorful != block) clearBitmaps();
        mBlockColorful = block;
    }

    public void releaseDanmaku() {
        mStopped = true;
        mRunning = false;
        stopTimelineWorker();
        if (mRenderThread != null) {
            mRenderThread.interrupt();
            try { mRenderThread.join(500); } catch (Exception e) {}
            mRenderThread = null;
        }
        clearBitmaps();
        if (mItems != null) mItems.clear();
        if (mOffscreen != null) { mOffscreen.recycle(); mOffscreen = null; mOffscreenCanvas = null; }
        mLoaded = false;
        if (mSharedTimeline && mSurfaceStats != null) logSurfaceStats();
    }

    boolean beginSharedFrame(long positionMs, int width, int height) {
        if (!mRunning || mStopped || !mVisible || mPaused || mOpacity <= 0) return false;
        mDrewThisFrame = false;
        mVideoPosition = positionMs;
        drawDanmakus(width, height);
        if (mSurfaceStats != null && mDrewThisFrame) {
            long now = SystemClock.uptimeMillis();
            if (mSurfaceStats.firstFrameMs < 0) mSurfaceStats.firstFrameMs = now;
            mSurfaceStats.lastFrameMs = now;
            mSurfaceStats.attempted++;
        }
        return true;
    }

    void endSharedFrame(boolean content) {
        finishReadingTimelineTiles();
        for (int i = 0; i < mSpriteCount; i++) mSprites.get(i).bitmap = null;
        mSpriteCount = 0;
        if (mSurfaceStats != null && content) {
            mSurfaceStats.posted++;
            mSurfaceStats.contentPosts++;
        }
    }

    private void renderFrame() {
        Presenter presenter = mPresenter;
        if (presenter == null) return;
        int w = presenter.getPresentWidth();
        int h = presenter.getPresentHeight();
        if (w <= 0 || h <= 0) return;

        try {
            mDrewThisFrame = false;
            drawDanmakus(w, h);
            if (!mDrewThisFrame && !mPresentedDanmaku) return;
            if (!mDirectSurface && !mDrewThisFrame) {
                mOffscreenCanvas.drawColor(0, PorterDuff.Mode.CLEAR);
            }
            boolean posted = true;
            if (presenter instanceof SimpleDanmakuSurfacePresenter
                    || presenter instanceof TimelineTexturePresenter) {
                SurfaceStats stats = mSurfaceStats;
                if (stats != null && mDrewThisFrame) {
                    long now = SystemClock.uptimeMillis();
                    if (stats.firstFrameMs < 0) stats.firstFrameMs = now;
                    stats.lastFrameMs = now;
                    stats.attempted++;
                }
                SimpleDanmakuSurfacePresenter surface = presenter instanceof SimpleDanmakuSurfacePresenter
                        ? (SimpleDanmakuSurfacePresenter) presenter : null;
                TimelineTexturePresenter texture = presenter instanceof TimelineTexturePresenter
                        ? (TimelineTexturePresenter) presenter : null;
                boolean hasContent = mDrewThisFrame;
                boolean didSwap = true;
                if (mTimelineSurface) {
                    setTimelineFrameResult(false, false);
                    boolean hostReady = surface != null ? surface.isSurfaceReady()
                            : texture != null && texture.isTimelineTextureReady();
                    if (!hostReady) {
                        // Surface creation is asynchronous; wait for the callback instead of
                        // permanently disabling GLES on the first pre-surface frame.
                        posted = false;
                    } else {
                        try {
                            posted = surface != null ? surface.presentTimelineFrame()
                                    : texture.presentTimelineFrame();
                        } finally {
                            finishReadingTimelineTiles();
                        }
                    }
                    hasContent = mTimelineFrameHasContent;
                    didSwap = mTimelineFrameSwapped;
                    if (hostReady && !posted && (surface == null || surface.isSurfaceReady())) {
                        // Keep API/driver failures harmless: fall back to the existing sprite Canvas path.
                        if (surface != null) surface.shutdownTimelineRenderer();
                        else texture.shutdownTimelineRenderer();
                        disableTimelineSurface();
                        mRedrawOnce = true;
                    }
                } else {
                    if (surface != null) {
                        posted = surface.presentFrame(mDirectSurface);
                    } else {
                        posted = texture.presentCanvasFrame(mDirectSurface);
                    }
                }
                if (stats != null && mDrewThisFrame && posted && didSwap) stats.posted++;
                if (posted && didSwap && hasContent && stats != null) stats.contentPosts++;
                if (posted && didSwap) mPresentedDanmaku = hasContent;
            } else {
                presenter.onFrame();
                mPresentedDanmaku = mDrewThisFrame;
            }
            if (posted) {
                mFrameCount++;
            } else if (!mDrewThisFrame) {
                // Retry a pending clear if the Surface was temporarily unavailable.
                mRedrawOnce = true;
            }
        } finally {
            for (int i = 0; i < mSpriteCount; i++) mSprites.get(i).bitmap = null;
            mSpriteCount = 0;
        }
    }

    private void logSurfaceStats() {
        SurfaceStats s = mSurfaceStats;
        long spanMs = s.firstFrameMs >= 0 ? s.lastFrameMs - s.firstFrameMs : 0;
        float fps = spanMs > 0 ? Math.max(0, s.contentPosts - 1) * 1000f / spanMs : 0;
        float cpuPercent = spanMs > 0 ? s.cpuMs * 100f / spanMs : 0;
        Log.i(TAG, "surfaceBench direct=" + mDirectSurface + " spanMs=" + spanMs
                + " attempted=" + s.attempted + " posted=" + s.posted + " fps=" + fps
                + " cpuMs=" + s.cpuMs + " cpuPercent=" + cpuPercent
                + " renderer=" + s.renderer
                + " prepareMs=" + s.prepareMs + " bitmaps=" + s.bitmaps
                + " tileBuildMs=" + s.tileBuildMs + " tileUploadMs=" + s.tileUploadMs
                + " tileDrawMs=" + s.tileDrawMs + " tileSwapMs=" + s.tileSwapMs
                + " tileUploads=" + s.tileUploads + " tileDrawCalls=" + s.tileDrawCalls
                + " lockMs=" + s.lockMs + " postMs=" + s.postMs
                + " contentPosts=" + s.contentPosts + " tileUploadPixels=" + s.tileUploadPixels
                + " gpuQuads=" + s.gpuQuads + " gpuDrawCalls=" + s.gpuDrawCalls
                + " gpuUploads=" + s.gpuUploads + " gpuDrawNs=" + s.gpuDrawNs
                + " gpuUploadNs=" + s.gpuUploadNs);
    }

    private void prepareCanvas(int w, int h) {
        if (mOffscreen == null || mOffscreen.getWidth() != w || mOffscreen.getHeight() != h) {
            if (mOffscreen != null) mOffscreen.recycle();
            mOffscreen = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            mOffscreenCanvas = new Canvas(mOffscreen);
        }
        mOffscreenCanvas.drawColor(0, PorterDuff.Mode.CLEAR);
    }

    void drawSurfaceSprites(Canvas canvas) {
        for (int i = 0; i < mSpriteCount; i++) {
            Sprite sprite = mSprites.get(i);
            canvas.drawBitmap(sprite.bitmap, sprite.left, sprite.top, mBitmapPaint);
        }
    }

    private void drawDanmakus(int w, int h) {
        if (!mVisible || mItems == null || mItems.size() == 0 || mPaused || mOpacity <= 0) {
            return;
        }

        final float t;
        if (mLiveMode) {
            t = getLiveClock();
            mVideoPosition = (long) (t * 1000f);
        } else {
            if (!mSharedTimeline && mTimeProvider != null) mVideoPosition = mTimeProvider.getCurrentPosition();
            t = mVideoPosition / 1000f;
        }
        mRenderTimeSeconds = t;
        if (mTimelineSurface) ensureTimelineRows();
        float speed = mSpeed;
        float screenSeconds = 6f / speed + 1f;
        float speedPx = (w + 200) / 6f * speed;

        while (mItemIndex < mItems.size()
                && mItems.get(mItemIndex).time < t - screenSeconds - 0.5f) {
            mItemIndex++;
        }

        int rowH = (int) (mTextSize * 1.6f);
        int rowBaseY = h / 12;
        int count = 0;

        for (int i = mItemIndex; i < mItems.size(); i++) {
            DanmakuItem item = mItems.get(i);
            if (item.time > t + 0.3f) break;
            if (count >= mMaxOnScreen) break;
            count++;
            if (mBlockScroll && item.type == 1) continue;
            if (mBlockTop && item.type == 5) continue;
            if (mBlockBottom && item.type == 4) continue;
            if (mBlockColorful && (item.color & 0xFFFFFF) != 0xFFFFFF) {
                item.color = Color.WHITE;
            }
            if (mTimelineSurface && item.type == 1 && !item.timelineVisible) continue;

            float dt = t - item.time;
            if (mTimelineSurface && item.type == 1) {
                float x = w - dt * speedPx;
                if (x >= -600 && x <= w + 600) mDrewThisFrame = true;
                continue;
            }
            Bitmap bitmap = getTextBitmap(item);
            if (bitmap == null && (!mSharedTimeline || item.type == 4 || item.type == 5)) {
                // A visible item takes priority over speculative prefetch so it never
                // spends seconds waiting for the cache walker to reach it.
                ensureBitmap(item);
                bitmap = getTextBitmap(item);
            }
            if (bitmap == null) continue;

            if (item.type == 4) {
                if (!item.placed) { item.placed = true; item.row = findTopRow(ROWS_R2L + 4, 8, t); }
                if (item.row < 0 || dt > 5f) continue;
                drawDanmaku(bitmap, w / 2f, h - rowBaseY - item.row * rowH, w, h);
            } else if (item.type == 5) {
                if (!item.placed) { item.placed = true; item.row = findTopRow(ROWS_R2L, 4, t); }
                if (item.row < 0 || dt > 5f) continue;
                drawDanmaku(bitmap, w / 2f, rowBaseY + item.row * rowH + mTextSize, w, h);
            } else {
                if (!item.placed) { item.placed = true; item.row = findScrollRow(t); }
                if (item.row < 0) continue;
                float x = w - dt * speedPx;
                if (x < -600) continue;
                drawDanmaku(bitmap, x, rowBaseY + item.row * rowH + mTextSize, w, h);
            }
        }
    }

    private void drawDanmaku(Bitmap bmp, float x, float y, int w, int h) {
        if (bmp == null) return;
        float left = x - bmp.getWidth() / 2f;
        float top = y - bmp.getHeight();
        if (left >= w || top >= h || left + bmp.getWidth() <= 0 || y <= 0) return;
        if (!mDrewThisFrame) {
            if (!mDirectSurface) prepareCanvas(w, h);
            mBitmapPaint.setAlpha((int) (255 * mOpacity));
            mDrewThisFrame = true;
        }
        if (mDirectSurface) {
            if (mSpriteCount == mSprites.size()) mSprites.add(new Sprite());
            Sprite sprite = mSprites.get(mSpriteCount++);
            sprite.bitmap = bmp;
            sprite.left = left;
            sprite.top = top;
        } else {
            mOffscreenCanvas.drawBitmap(bmp, left, top, mBitmapPaint);
        }
    }

    private void prepareBitmaps() {
        if (mItems == null || mItems.size() == 0) return;
        float t = mVideoPosition / 1000f;
        int start = mItemIndex;
        int end = Math.min(start + 80, mItems.size());
        float limit = t + 8f;
        long deadline = SystemClock.uptimeMillis() + BITMAP_BUDGET_MS;
        int prepared = 0;
        for (int i = start; i < end && prepared < BITMAPS_PER_TICK; i++) {
            if (i >= mItems.size()) break;
            DanmakuItem item = mItems.get(i);
            if (item.time > limit) break;
            if (item.bitmap == null) {
                ensureBitmap(item);
                prepared++;
                if (SystemClock.uptimeMillis() >= deadline) break;
            }
        }
    }

    private Bitmap getTextBitmap(DanmakuItem item) {
        if (item.bitmap != null) return item.bitmap;
        synchronized (mPoolLock) {
            WeakReference<Bitmap> ref = mBitmapPool.get(item.text);
            if (ref != null) {
                Bitmap bmp = ref.get();
                if (bmp != null) {
                    item.bitmap = bmp;
                    return bmp;
                }
            }
        }
        return null;
    }

    private void ensureBitmap(DanmakuItem item) {
        synchronized (mBitmapBuildLock) {
            ensureBitmapLocked(item);
        }
    }

    private void ensureBitmapLocked(DanmakuItem item) {
        if (item.bitmap != null) return;
        if (System.currentTimeMillis() < mBitmapOomUntil) return;
        synchronized (mPoolLock) {
            WeakReference<Bitmap> ref = mBitmapPool.get(item.text);
            if (ref != null && ref.get() != null) {
                item.bitmap = ref.get();
                return;
            }
        }
        if (mBitmapMemory >= MAX_BITMAP_MEMORY) {
            evictOldBitmaps();
        }
        synchronized (mPoolLock) {
            if (mBitmapMemory >= MAX_BITMAP_MEMORY) return;
        }
        Bitmap bmp = createTextBitmap(item);
        if (bmp != null) {
            if (mSurfaceStats != null) mSurfaceStats.bitmaps++;
            item.bitmap = bmp;
            synchronized (mPoolLock) {
                mBitmapPool.put(item.text, new WeakReference<Bitmap>(bmp));
                mBitmapMemory += bmp.getRowBytes() * bmp.getHeight();
            }
        }
    }

    private void evictOldBitmaps() {
        List<String> toRemove = new ArrayList<String>();
        synchronized (mPoolLock) {
            for (Map.Entry<String, WeakReference<Bitmap>> e : mBitmapPool.entrySet()) {
                Bitmap bmp = e.getValue().get();
                if (bmp == null) {
                    toRemove.add(e.getKey());
                }
            }
            for (String key : toRemove) {
                mBitmapPool.remove(key);
            }
            if (mBitmapMemory >= MAX_BITMAP_MEMORY) {
                Log.e(TAG, "evicting all bitmaps, memory=" + mBitmapMemory);
                mBitmapPool.clear();
                mBitmapMemory = 0;
            }
        }
        if (mBitmapMemory == 0 && mItems != null) {
            for (DanmakuItem item : mItems) {
                item.bitmap = null;
                item.hasBitmap = false;
            }
        }
    }

    private Bitmap createTextBitmap(DanmakuItem item) {
        try {
            mPaint.setTextSize(mTextSize);
            float w = mPaint.measureText(item.text) + 12;
            float h = mTextSize * 1.4f + 6;
            int iw = (int) Math.ceil(w);
            int ih = (int) Math.ceil(h);
            if (iw <= 0 || ih <= 0) return null;
            if (iw > MAX_TEXT_BITMAP_WIDTH) iw = MAX_TEXT_BITMAP_WIDTH;

            Bitmap bmp;
            try {
                bmp = Bitmap.createBitmap(iw, ih, Bitmap.Config.ARGB_4444);
            } catch (Exception e) {
                bmp = Bitmap.createBitmap(iw, ih, Bitmap.Config.ARGB_8888);
            }
            Canvas bc = new Canvas(bmp);
            // One outline pass replaces four offset shadow text passes on the software Canvas.
            mPaint.setStyle(Paint.Style.STROKE);
            mPaint.setStrokeWidth(Math.max(1f, mTextSize / 10f));
            mPaint.setColor(0x80000000);
            bc.drawText(item.text, 7, mTextSize + 3, mPaint);
            mPaint.setStyle(Paint.Style.FILL);
            mPaint.setColor(item.color);
            bc.drawText(item.text, 7, mTextSize + 3, mPaint);
            return bmp;
        } catch (OutOfMemoryError e) {
            mBitmapOomUntil = System.currentTimeMillis() + 5000L;
            clearBitmaps();
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    private float findScrollRow(float t) {
        for (int i = 0; i < ROWS_R2L; i++) {
            if (mRowBusyUntil[i] < t) {
                mRowBusyUntil[i] = t + 6f;
                return i;
            }
        }
        int best = 0;
        for (int i = 1; i < ROWS_R2L; i++) {
            if (mRowBusyUntil[i] < mRowBusyUntil[best]) best = i;
        }
        mRowBusyUntil[best] = Math.max(mRowBusyUntil[best], t) + 6f;
        return best;
    }

    private float findTopRow(int start, int count, float t) {
        for (int i = start; i < start + count; i++) {
            if (mRowBusyUntil[i] < t) {
                mRowBusyUntil[i] = t + 5f;
                return i - start;
            }
        }
        int best = start;
        for (int i = start + 1; i < start + count; i++) {
            if (mRowBusyUntil[i] < mRowBusyUntil[best]) best = i;
        }
        mRowBusyUntil[best] = Math.max(mRowBusyUntil[best], t) + 5f;
        return best - start;
    }

    private void resetRows() {
        for (int i = 0; i < mRowBusyUntil.length; i++) mRowBusyUntil[i] = 0;
    }

    private void clearBitmaps() {
        clearTimelineTiles();
        synchronized (mBitmapBuildLock) {
            synchronized (mPoolLock) {
                mBitmapPool.clear();
                mBitmapMemory = 0;
            }
            if (mItems != null) {
                for (DanmakuItem item : mItems) {
                    item.placed = false;
                    item.row = -1;
                    item.bitmap = null;
                    item.hasBitmap = false;
                }
            }
        }
    }

    private List<DanmakuItem> parseXml(java.io.Reader input) {
        List<DanmakuItem> list = new ArrayList<DanmakuItem>();
        try {
            XmlPullParserFactory f = XmlPullParserFactory.newInstance();
            XmlPullParser p = f.newPullParser();
            p.setInput(input);
            int ev = p.getEventType();
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG && "d".equals(p.getName())) {
                    try {
                        String a = p.getAttributeValue(null, "p");
                        if (a == null) { ev = p.next(); continue; }
                        String[] parts = a.split(",");
                        if (parts.length < 5) { ev = p.next(); continue; }
                        DanmakuItem item = new DanmakuItem();
                        item.time = safeFloat(parts[0], -1f);
                        if (item.time < 0f) { ev = p.next(); continue; }
                        item.type = safeInt(parts[1], 1);
                        item.color = safeColor(parts[3]);
                        item.text = p.nextText();
                        if (item.text != null && item.text.length() > 0) list.add(item);
                    } catch (Exception e) {
                        // 单条弹幕解析失败，跳过继续
                    }
                }
                ev = p.next();
            }
        } catch (Exception e) {
            Log.e(TAG, "XML error: " + e.getMessage());
        }
        return list;
    }

    private static float safeFloat(String s, float def) {
        try { return Float.parseFloat(s.trim()); } catch (Exception e) { return def; }
    }

    private static int safeInt(String s, int def) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return def; }
    }

    private static int safeColor(String s) {
        try {
            int c = Integer.parseInt(s.trim());
            if ((c & 0xFF000000) == 0) c |= 0xFF000000;
            return c;
        } catch (Exception e) {
            return Color.WHITE;
        }
    }
}
