package master.flame.danmaku.controller;

import master.flame.danmaku.danmaku.model.android.DanmakuContext;
import master.flame.danmaku.danmaku.parser.BaseDanmakuParser;

/**
 * Additive modern API for DFM views that accept per-view runtime configuration.
 * It extends (rather than changes) {@link IDanmakuView}, preserving compatibility
 * with existing third-party implementations of the legacy interface.
 */
public interface IDanmakuViewContext extends IDanmakuView {

    void prepare(BaseDanmakuParser parser, DanmakuContext context);

    DanmakuContext getDanmakuContext();
}
