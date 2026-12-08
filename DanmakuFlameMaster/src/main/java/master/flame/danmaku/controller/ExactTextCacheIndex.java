package master.flame.danmaku.controller;

import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

import master.flame.danmaku.danmaku.model.BaseDanmaku;

/** Cache-worker-owned index. It never acquires a bitmap reference of its own. */
final class ExactTextCacheIndex<T> {
    static final class Key {
        final String text;
        final int width, height, size, color, shadow, underline, border, padding;

        static Key of(BaseDanmaku item) {
            if (!(item.text instanceof String) || item.lines != null) return null;
            return new Key(item);
        }

        private Key(BaseDanmaku item) {
            text = (String) item.text;
            width = Float.floatToIntBits(item.paintWidth);
            height = Float.floatToIntBits(item.paintHeight);
            size = Float.floatToIntBits(item.textSize);
            color = item.textColor;
            shadow = item.textShadowColor;
            underline = item.underlineColor;
            border = item.borderColor;
            padding = item.padding;
        }

        @Override public boolean equals(Object other) {
            if (!(other instanceof Key)) return false;
            Key key = (Key) other;
            return width == key.width && height == key.height && size == key.size && color == key.color
                    && shadow == key.shadow && underline == key.underline && border == key.border
                    && padding == key.padding && text.equals(key.text);
        }

        @Override public int hashCode() {
            int h = 31 * text.hashCode() + width;
            h = 31 * h + height;
            h = 31 * h + size;
            h = 31 * h + color;
            h = 31 * h + shadow;
            h = 31 * h + underline;
            h = 31 * h + border;
            return 31 * h + padding;
        }
    }

    private final int limit;
    private final LinkedHashMap<Key, T> byKey = new LinkedHashMap<Key, T>(16, .75f, true);
    private final IdentityHashMap<T, Key> byCache = new IdentityHashMap<T, Key>();

    ExactTextCacheIndex(int limit) { this.limit = limit; }

    T get(Key key) { return byKey.get(key); }

    void put(Key key, T cache) {
        remove(cache);
        T replaced = byKey.put(key, cache);
        if (replaced != null) byCache.remove(replaced);
        byCache.put(cache, key);
        if (byKey.size() > limit) {
            Iterator<Map.Entry<Key, T>> it = byKey.entrySet().iterator();
            byCache.remove(it.next().getValue());
            it.remove();
        }
    }

    void remove(T cache) {
        Key key = byCache.remove(cache);
        if (key != null) byKey.remove(key);
    }

    void clear() {
        byKey.clear();
        byCache.clear();
    }
}
