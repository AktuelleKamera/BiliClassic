package master.flame.danmaku.controller;

/** Limits the amount of upcoming View bitmap work admitted per draw notification. */
final class CacheBuildPacer {
    private static final int MAX_LEAD_MS = 3000;
    private static final int MAX_ITEMS = 4;
    private static final long BUDGET_MS = 3;

    private long batchStart;
    private int items;

    void reset() {
        items = 0;
    }

    boolean canBuildNow(long now, long leadMs) {
        return items > 0 && items < MAX_ITEMS && now - batchStart < BUDGET_MS
                && leadMs > 0 && leadMs <= MAX_LEAD_MS;
    }

    void beginBatch(long now) {
        batchStart = now;
        items = 0;
    }

    void onBuildStarted() {
        items++;
    }
}
