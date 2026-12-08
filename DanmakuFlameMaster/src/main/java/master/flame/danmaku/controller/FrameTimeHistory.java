package master.flame.danmaku.controller;

/** Fixed-size history shared by the draw and clock threads. */
final class FrameTimeHistory {
    private final long[] times;
    private int next;
    private int size;

    FrameTimeHistory(int capacity) {
        times = new long[capacity];
    }

    synchronized void add(long time) {
        times[next] = time;
        if (++next == times.length) next = 0;
        if (size < times.length) size++;
    }

    synchronized long average() {
        if (size == 0) return 0;
        int first = size == times.length ? next : 0;
        int last = next == 0 ? times.length - 1 : next - 1;
        // Keep the historical span/count formula used by DFM's clock smoothing.
        return (times[last] - times[first]) / size;
    }

    synchronized void clear() {
        next = size = 0;
    }
}
