package tv.biliclassic.player.danmaku;

import android.content.Context;

import master.flame.danmaku.controller.IDanmakuView;
import master.flame.danmaku.ui.widget.DanmakuGlesSurfaceView;

/** Isolates the newer GL and Bitmap APIs from the legacy player classes. */
public final class DanmakuGlesViewFactory {
    private DanmakuGlesViewFactory() {}

    public static IDanmakuView create(Context context, int version, boolean measure) {
        return new DanmakuGlesSurfaceView(context, version, measure);
    }

    public static IDanmakuView createTexture(Context context, int version, boolean measure) {
        return Api14.create(context, version, measure);
    }

    @android.annotation.TargetApi(14)
    private static final class Api14 {
        static IDanmakuView create(Context context, int version, boolean measure) {
            return new master.flame.danmaku.ui.widget.DanmakuGlesTextureView(context, version, measure);
        }
    }
}
