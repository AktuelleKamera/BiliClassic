package tv.biliclassic.player;

import java.util.List;

/** Indexed CC cues, in stable start-time order. Overlaps keep the earliest active cue. */
final class SubtitleTimeline {
    static final class Cue {
        final long from;
        final long to;
        final String text;

        Cue(long from, long to, String text) {
            this.from = from;
            this.to = to;
            this.text = text;
        }
    }

    private final Cue[] cues;
    private final long[] maxEnd;

    SubtitleTimeline(List<Cue> sorted) {
        cues = sorted.toArray(new Cue[sorted.size()]);
        maxEnd = new long[cues.length];
        long end = Long.MIN_VALUE;
        for (int i = 0; i < cues.length; i++) {
            end = Math.max(end, cues[i].to);
            maxEnd[i] = end;
        }
    }

    int size() { return cues.length; }

    Cue get(int index) { return cues[index]; }

    // Returns the first cue whose end is after position; its start may still be in the future.
    int find(long position, int cursor) {
        if (containsIndex(position, cursor)) return cursor;
        if (containsIndex(position, cursor + 1)) return cursor + 1;

        int low = 0;
        int high = cues.length;
        while (low < high) {
            int mid = low + ((high - low) >>> 1);
            if (maxEnd[mid] <= position) low = mid + 1;
            else high = mid;
        }
        return low;
    }

    private boolean containsIndex(long position, int index) {
        return index >= 0 && index <= cues.length
                && (index == 0 || maxEnd[index - 1] <= position)
                && (index == cues.length || maxEnd[index] > position);
    }

    static long nextDelay(long position, long boundary, float speed) {
        if (!(speed > 0f) || Float.isInfinite(speed)) speed = 1f;
        // Recheck the actual clock during long cues/gaps, without a per-frame poll.
        return Math.max(10L, Math.min(250L, (long) Math.ceil((boundary - position) / (double) speed)));
    }
}
