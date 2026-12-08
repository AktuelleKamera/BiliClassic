/*
 * Copyright (C) 2013 Chen Hui <calmer91@gmail.com>
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package master.flame.danmaku.danmaku.util;

import java.util.Arrays;

import master.flame.danmaku.danmaku.model.BaseDanmaku;
import master.flame.danmaku.danmaku.model.IDisplayer;
import master.flame.danmaku.danmaku.model.L2RDanmaku;
import master.flame.danmaku.danmaku.model.R2LDanmaku;
import master.flame.danmaku.danmaku.model.android.AndroidDisplayer;
import master.flame.danmaku.danmaku.model.android.DrawingCache;
import master.flame.danmaku.danmaku.model.android.DrawingCacheHolder;

public class DanmakuUtils {

    /**
     * 检测两个弹幕是否会碰撞
     * 允许不同类型弹幕的碰撞
     */
    public static boolean willHitInDuration(IDisplayer disp, BaseDanmaku d1, BaseDanmaku d2,
                                            long duration, long currTime) {
        // 快速失败检查
        if (d1 == null || d2 == null || d1.isOutside() || d2.isOutside()) {
            return false;
        }

        final int type1 = d1.getType();
        final int type2 = d2.getType();

        // 不同类型不碰撞（提前返回）
        if (type1 != type2) {
            return false;
        }

        long dTime = d2.time - d1.time;
        if (dTime < 0) {
            return true;
        }

        if (type1 == BaseDanmaku.TYPE_FIX_TOP || type1 == BaseDanmaku.TYPE_FIX_BOTTOM) {
            // 固定弹幕（顶/底）：只要旧弹幕还没超时消失就视为占用该行。
            // 不能走 dTime >= duration 的"不碰撞"分支——大屏高密度时多条底部弹幕
            // 时间差 >= duration 但旧弹幕仍在屏上，会误判不碰撞而叠在同一行。
            if (d1.isTimeOut() || d2.isTimeOut()) {
                return false;
            }
            return true;
        }

        // 时间差超过持续时间或已超时则不碰撞
        if (dTime >= duration || d1.isTimeOut() || d2.isTimeOut()) {
            return false;
        }

        // Only the built-in scroll types have the rectangle implementation below
        // reduced to projected horizontal edges. Preserve custom layout overrides.
        boolean rightToLeft = type1 == BaseDanmaku.TYPE_SCROLL_RL;
        Class<?> scrollClass = rightToLeft ? R2LDanmaku.class : L2RDanmaku.class;
        if (d1.getClass() == scrollClass && d2.getClass() == scrollClass) {
            return R2LDanmaku.willCrossEdge((R2LDanmaku) d1, (R2LDanmaku) d2, disp, currTime, rightToLeft);
        }

        // 检查当前时间点是否碰撞
        if (checkHitAtTime(disp, d1, d2, currTime)) {
            return true;
        }

        // 检查结束时间点是否碰撞
        return checkHitAtTime(disp, d1, d2, d1.time + d1.getDuration());
    }

    private static boolean checkHitAtTime(IDisplayer disp, BaseDanmaku d1, BaseDanmaku d2, long time) {
        // 注意：这里不使用 static 共享缓存（sCachedRect1/2）。多弹幕布局时多次调用
        // willHitInDuration 传入不同弹幕对，static 缓存按 time 命中会返回错误矩形，
        // 导致布局错乱/反复。直接计算，正确性优先（layout 量小，性能影响可忽略）。
        float[] rect1 = d1.getRectAtTime(disp, time);
        if (rect1 == null) {
            return false;
        }
        float[] rect2 = d2.getRectAtTime(disp, time);
        if (rect2 == null) {
            return false;
        }
        return checkHit(d1.getType(), d2.getType(), rect1, rect2);
    }

    private static boolean checkHit(int type1, int type2, float[] rectArr1, float[] rectArr2) {
        if (type1 != type2) {
            return false;
        }

        if (type1 == BaseDanmaku.TYPE_SCROLL_RL) {
            // 从左到右：如果左边界小于右边界则碰撞
            return rectArr2[0] < rectArr1[2];
        }

        if (type1 == BaseDanmaku.TYPE_SCROLL_LR) {
            // 从右到左：如果右边界大于左边界则碰撞
            return rectArr2[2] > rectArr1[0];
        }

        return false;
    }

    public static DrawingCache buildDanmakuDrawingCache(BaseDanmaku danmaku, IDisplayer disp,
                                                        DrawingCache cache) {
        if (cache == null) {
            cache = new DrawingCache();
        }

        synchronized (cache) {
            cache.build((int) Math.ceil(danmaku.paintWidth), (int) Math.ceil(danmaku.paintHeight),
                    disp.getDensityDpi(), false);
            DrawingCacheHolder holder = cache.get();
            if (holder != null) {
                AndroidDisplayer.drawDanmaku(danmaku, holder.canvas, 0, 0, false);
                if (disp.isHardwareAccelerated()) {
                    holder.splitWith(disp.getWidth(), disp.getHeight(),
                            disp.getMaximumCacheWidth(), disp.getMaximumCacheHeight());
                }
            }
        }
        return cache;
    }

    public static int getCacheSize(int w, int h) {
        return w * h * 4;
    }

    /** A bitmap may be shared only when the per-item raster inputs match. */
    public static boolean isExactDrawingCacheMatch(BaseDanmaku cached, BaseDanmaku requested) {
        return cached.paintWidth == requested.paintWidth
                && cached.paintHeight == requested.paintHeight
                && cached.textSize == requested.textSize
                && cached.padding == requested.padding
                && cached.textColor == requested.textColor
                && cached.textShadowColor == requested.textShadowColor
                && cached.underlineColor == requested.underlineColor
                && cached.borderColor == requested.borderColor
                && cached.text != null && cached.text.equals(requested.text)
                && Arrays.equals(cached.lines, requested.lines);
    }

    private static boolean textEquals(CharSequence a, CharSequence b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        int length = a.length();
        if (length != b.length()) return false;
        for (int i = 0; i < length; i++) {
            if (a.charAt(i) != b.charAt(i)) return false;
        }
        return true;
    }

    private static int compareText(CharSequence a, CharSequence b) {
        if (a == b) return 0;
        if (a == null) return -1;
        if (b == null) return 1;
        int length = Math.min(a.length(), b.length());
        for (int i = 0; i < length; i++) {
            char ca = a.charAt(i);
            char cb = b.charAt(i);
            if (ca != cb) return ca < cb ? -1 : 1;
        }
        int la = a.length();
        int lb = b.length();
        if (la == lb) return 0;
        return la < lb ? -1 : 1;
    }

    public static final boolean isDuplicate(BaseDanmaku obj1, BaseDanmaku obj2) {
        if (obj1 == null || obj2 == null || obj1 == obj2) {
            return false;
        }

        if (obj1.text == null && obj2.text == null) {
            return true;
        }

        if (obj1.text == null || obj2.text == null) {
            return false;
        }

        return textEquals(obj1.text, obj2.text);
    }

    public static final int compare(BaseDanmaku obj1, BaseDanmaku obj2) {
        if (obj1 == obj2) {
            return 0;
        }

        if (obj1 == null) {
            return -1;
        }

        if (obj2 == null) {
            return 1;
        }

        // 按时间排序
        long val = obj1.time - obj2.time;
        if (val > 0) {
            return 1;
        } else if (val < 0) {
            return -1;
        }

        // 时间相同，按索引排序
        int result = obj1.index - obj2.index;
        if (result > 0) {
            return 1;
        } else if (result < 0) {
            return -1;
        }

        // 索引相同，按类型排序
        result = obj1.getType() - obj2.getType();
        if (result > 0) {
            return 1;
        } else if (result < 0) {
            return -1;
        }

        // 类型相同，按文本排序
        if (obj1.text == null && obj2.text == null) {
            return 0;
        }
        if (obj1.text == null) {
            return -1;
        }
        if (obj2.text == null) {
            return 1;
        }

        int r = compareText(obj1.text, obj2.text);
        if (r != 0) {
            return r;
        }

        // 文本相同，按颜色排序
        r = obj1.textColor - obj2.textColor;
        if (r != 0) {
            return r < 0 ? -1 : 1;
        }

        // 颜色相同，按索引排序
        r = obj1.index - obj2.index;
        if (r != 0) {
            return r < 0 ? -1 : 1;
        }

        // 最终兼容
        return 0;
    }

    public static final boolean isOverSize(IDisplayer disp, BaseDanmaku item) {
        return disp.isHardwareAccelerated() &&
                (item.paintWidth > disp.getMaximumCacheWidth() ||
                        item.paintHeight > disp.getMaximumCacheHeight());
    }
}
