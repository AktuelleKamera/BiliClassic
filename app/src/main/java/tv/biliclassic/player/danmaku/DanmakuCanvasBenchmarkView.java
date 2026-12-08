package tv.biliclassic.player.danmaku;

import android.content.Context;

import master.flame.danmaku.danmaku.renderer.IRenderer.RenderingState;
import master.flame.danmaku.ui.widget.DanmakuView;

/** Canvas/View reference path used only by the isolated DFM renderer benchmark. */
final class DanmakuCanvasBenchmarkView extends DanmakuView {
    private static final String TAG = "DfmGles";
    private long firstNs, lastNs, lastThreadTimeMs, cpuMs, frames, contentFrames, cacheMisses;
    private long lastContentStartNs, gapsOver34ms, maxGapNs, maxDrawNs;
    private final boolean legacyPacing;
    private final boolean cacheCatchUp;
    private volatile boolean cacheCatchUpSelected;
    private final boolean exactCache;
    private volatile boolean exactCacheSelected;
    private final boolean drawAck;
    private final boolean backgroundCacheThread;
    private final boolean displayPriority;
    private final boolean cacheScheduleLegacy;
    private final boolean offscreenCanvas;
    private final boolean displayUpdatePriority;
    private volatile boolean batchViewCacheSelected;
    private final int[] gapHistogram = new int[201];
    private final int[] drawHistogram = new int[201];
    private final int[] secondFrames = new int[10];
    private final int[] secondAdvancedFrames = new int[10];
    private final long[] secondMaxGapNs = new long[10], secondMaxDrawNs = new long[10];
    private long windowLastStartNs, windowFirstStartNs;
    private int windowFrames, windowGapsOver34ms, windowGapsOver50ms, windowPeakItems;
    private long windowFirstCacheMisses, windowLastCacheMisses, windowTotalItems;
    private long windowClockDriftMs;
    private long lastWindowMediaTimeMs = -1;
    private volatile boolean offscreenSelected;
    private long lastPresentedSequence, lastPresentedNs, maxPresentedGapNs;
    private int presentedGapOver34, presentedGapOver50, presentedAt48;

    DanmakuCanvasBenchmarkView(Context context, boolean legacyPacing, boolean cacheCatchUp,
                               boolean exactCache, boolean drawAck, boolean backgroundCacheThread,
                               boolean displayPriority, boolean cacheScheduleLegacy,
                               boolean displayUpdatePriority, boolean offscreenCanvas) {
        super(context);
        this.legacyPacing = legacyPacing;
        this.cacheCatchUp = cacheCatchUp;
        this.exactCache = exactCache;
        this.drawAck = drawAck;
        this.backgroundCacheThread = backgroundCacheThread;
        this.displayPriority = displayPriority;
        this.cacheScheduleLegacy = cacheScheduleLegacy;
        this.displayUpdatePriority = displayUpdatePriority;
        this.offscreenCanvas = offscreenCanvas;
        if (displayPriority) setDrawingThreadType(THREAD_TYPE_HIGH_PRIORITY);
        android.util.Log.i(TAG, "mode=\"dfm-view\" legacyPacing=" + legacyPacing);
    }

    @Override protected boolean shouldMeasureDanmakuFrames() { return true; }

    @Override public boolean usesVideoClockFramePacing() { return !legacyPacing; }

    @Override public boolean usesCacheCatchUp() {
        cacheCatchUpSelected = cacheCatchUp;
        return cacheCatchUp;
    }

    @Override public boolean usesExactCacheIndex() {
        exactCacheSelected = exactCache;
        return exactCache;
    }

    @Override public boolean usesDrawAcknowledgement() { return drawAck; }

    @Override public boolean usesBackgroundCacheThread() { return backgroundCacheThread; }

    @Override public boolean usesBatchedViewCache() {
        batchViewCacheSelected = !cacheScheduleLegacy;
        return !cacheScheduleLegacy;
    }

    @Override public boolean usesDisplayPriorityUpdateThread() { return displayUpdatePriority; }

    @Override public boolean usesOffscreenCanvasDrawing() {
        offscreenSelected = offscreenCanvas;
        return offscreenCanvas;
    }

    @Override protected void onOffscreenFramePresented(long sequence, long frameNs, long sourceTimeMs) {
        if (sequence == 0 || sequence == lastPresentedSequence) return;
        if (lastPresentedNs > 0) {
            long gap = frameNs - lastPresentedNs;
            maxPresentedGapNs = Math.max(maxPresentedGapNs, gap);
            if (gap >= 34000000L) presentedGapOver34++;
            if (gap >= 50000000L) presentedGapOver50++;
        }
        lastPresentedSequence = sequence;
        lastPresentedNs = frameNs;
        if (sourceTimeMs >= 48000 && sourceTimeMs < 49000) presentedAt48++;
    }

    @Override protected void onDanmakuFrameRendered(RenderingState state, long frameNs,
                                                     long threadTimeMs, long drawStartNs,
                                                     long frameTimeMs, long sourceTimeMs) {
        if (frames++ == 0) firstNs = frameNs;
        lastNs = frameNs;
        if (lastThreadTimeMs > 0 && threadTimeMs >= lastThreadTimeMs)
            cpuMs += threadTimeMs - lastThreadTimeMs;
        lastThreadTimeMs = threadTimeMs;
        if (state != null) {
            maxDrawNs = Math.max(maxDrawNs, frameNs - drawStartNs);
            if (!state.nothingRendered) {
                contentFrames++;
                if (lastContentStartNs > 0) {
                    long gap = drawStartNs - lastContentStartNs;
                    if (gap >= 34000000L) gapsOver34ms++;
                    maxGapNs = Math.max(maxGapNs, gap);
                }
                lastContentStartNs = drawStartNs;
            } else {
                lastContentStartNs = 0;
            }
            cacheMisses = state.cacheMissCount;
            if (sourceTimeMs >= 42000 && sourceTimeMs < 52000) {
                int second = (int) (sourceTimeMs / 1000) - 42;
                windowClockDriftMs = Math.max(windowClockDriftMs, Math.abs(frameTimeMs - sourceTimeMs));
                secondFrames[second]++;
                if (frameTimeMs > lastWindowMediaTimeMs) {
                    secondAdvancedFrames[second]++;
                    lastWindowMediaTimeMs = frameTimeMs;
                }
                if (windowFrames++ == 0) {
                    windowFirstStartNs = drawStartNs;
                    windowFirstCacheMisses = windowLastCacheMisses;
                } else {
                    long gap = drawStartNs - windowLastStartNs;
                    gapHistogram[histogramIndex(gap)]++;
                    secondMaxGapNs[second] = Math.max(secondMaxGapNs[second], gap);
                    if (gap >= 34000000L) windowGapsOver34ms++;
                    if (gap >= 50000000L) windowGapsOver50ms++;
                }
                windowLastStartNs = drawStartNs;
                drawHistogram[histogramIndex(frameNs - drawStartNs)]++;
                secondMaxDrawNs[second] = Math.max(secondMaxDrawNs[second], frameNs - drawStartNs);
                windowPeakItems = Math.max(windowPeakItems, state.totalDanmakuCount);
                windowTotalItems += state.totalDanmakuCount;
                windowLastCacheMisses = state.cacheMissCount;
            } else if (windowFrames == 0) {
                windowLastCacheMisses = state.cacheMissCount;
            }
        }
    }

    void logBenchmarkSummary() {
        if (windowFrames > 1 && windowLastStartNs > windowFirstStartNs) {
            android.util.Log.i(TAG, "dfmViewWindow=42-52 legacy=" + legacyPacing + " cacheCatchUp=" + cacheCatchUpSelected
                    + " exactCache=" + exactCacheSelected + " drawAck=" + drawAck
                    + " backgroundCacheThread=" + backgroundCacheThread + " displayPriority=" + displayPriority
                    + " updatePriority=" + displayUpdatePriority
                    + " batchViewCache=" + batchViewCacheSelected
                    + " frames=" + windowFrames + " spanNs=" + (windowLastStartNs - windowFirstStartNs)
                    + " gapP95ms=" + percentile95(gapHistogram, windowFrames - 1)
                    + " drawP95ms=" + percentile95(drawHistogram, windowFrames)
                    + " gaps34=" + windowGapsOver34ms + " gaps50=" + windowGapsOver50ms
                    + " cacheMisses=" + (windowLastCacheMisses - windowFirstCacheMisses)
                    + " totalItems=" + windowTotalItems + " peakItems=" + windowPeakItems
                    + " clockDriftMs=" + windowClockDriftMs);
            android.util.Log.i(TAG, "dfmViewPresented offscreen=" + offscreenSelected
                    + " maxGapNs=" + maxPresentedGapNs + " gaps34=" + presentedGapOver34
                    + " gaps50=" + presentedGapOver50 + " framesAt48=" + presentedAt48);
            for (int i = 0; i < secondFrames.length; i++) {
                android.util.Log.i(TAG, "dfmViewSecond=" + (42 + i) + " frames=" + secondFrames[i]
                        + " advancedFrames=" + secondAdvancedFrames[i]
                        + " maxGapNs=" + secondMaxGapNs[i] + " maxDrawNs=" + secondMaxDrawNs[i]);
            }
        }
        android.util.Log.i(TAG, "dfmCanvasBench frames=" + frames + " contentFrames=" + contentFrames
                + " spanNs=" + (lastNs - firstNs) + " cpuMs=" + cpuMs
                + " cacheMisses=" + cacheMisses + " gapsOver34ms=" + gapsOver34ms
                + " maxGapNs=" + maxGapNs + " maxDrawNs=" + maxDrawNs);
    }

    private static int histogramIndex(long ns) { return (int) Math.min(200, ns / 1000000L); }

    private static int percentile95(int[] counts, int samples) {
        int rank = (samples * 95 + 99) / 100;
        int sum = 0;
        for (int i = 0; i < counts.length; i++) {
            sum += counts[i];
            if (sum >= rank) return i;
        }
        return counts.length - 1;
    }
}
