package tv.biliclassic.player.danmaku;

import android.graphics.Bitmap;
import android.os.SystemClock;
import android.util.Log;

import tv.danmaku.ijk.media.player.IjkMediaPlayer;

/** Draws BT-5 into the current IJK back buffer, before IJK's sole swap. */
public final class SimpleDanmakuSharedRenderer implements IjkMediaPlayer.SharedDanmaku {
    private final SimpleDanmakuEngine mEngine;
    private final SimpleDanmakuTimelineGlesRenderer mRenderer = new SimpleDanmakuTimelineGlesRenderer();
    private int mGeneration = -1;
    private int mMaxTextureSize;
    private boolean mFailed;
    private long mLastUploadPosition = Long.MIN_VALUE;

    public SimpleDanmakuSharedRenderer(SimpleDanmakuEngine engine) {
        mEngine = engine;
    }

    public boolean drawFrame(long positionMs, int width, int height, int contextGeneration) {
        if (width <= 0 || height <= 0) return false;
        boolean measure = mEngine.isMeasuringSurface();
        long started = measure ? SystemClock.uptimeMillis() : 0;
        boolean touched = false;
        boolean drew = false;
        boolean bound = false;
        try {
            if (!mEngine.beginSharedFrame(positionMs, width, height)) return false;
            if (mGeneration != contextGeneration) {
                mGeneration = contextGeneration;
                mFailed = false;
                touched = true;
                mMaxTextureSize = mRenderer.initSharedContext();
                mLastUploadPosition = Long.MIN_VALUE;
                if (mMaxTextureSize <= 0) throw new IllegalStateException("BT-5 shader unavailable");
                Log.i("BT-5", "shared canvas=" + width + "x" + height);
            }
            float time = mEngine.getRenderTimeSeconds();
            float speedPx = mEngine.getScrollSpeedPx(width);
            float tileSeconds = Math.min(2f, Math.max(.25f, (mMaxTextureSize - 450f) / Math.max(1f, speedPx)));
            boolean mayUpload = mLastUploadPosition != positionMs;
            for (SimpleDanmakuEngine.TimelineTile tile :
                    mEngine.getVisibleTimelineTiles(width, height, tileSeconds, mMaxTextureSize)) {
                float left = tile.left - speedPx * (time - tile.startSeconds);
                boolean visible = tile.startSeconds <= time && left < width
                        && left + tile.bitmap.getWidth() > 0f;
                boolean cached = mRenderer.hasTileTexture(tile);
                // Upload at most one new strip per video timestamp. Warm the next strip
                // just ahead of its entry, rather than blocking an entire tile boundary.
                if (!visible && (tile.startSeconds < time || tile.startSeconds > time + .45f || cached)) continue;
                if (!cached && !mayUpload) continue;
                if (!bound) mRenderer.bindSharedState(mEngine.getOpacity());
                bound = true;
                touched = true;
                int texture = mRenderer.tileTexture(tile);
                if (!cached) {
                    mayUpload = false;
                    mLastUploadPosition = positionMs;
                }
                if (texture == 0 || !visible) continue;
                mRenderer.drawTexture(texture, left, tile.top, tile.bitmap, width, height);
                drew = true;
            }
            // If a look-ahead raster is not ready yet, draw its cached glyphs directly
            // for this video frame. This avoids a blank interval at tile boundaries.
            mEngine.appendMissingTimelineSprites(width, height, tileSeconds);
            for (int i = 0; i < mEngine.getSpriteCount(); i++) {
                Bitmap bitmap = mEngine.getSpriteBitmap(i);
                if (bitmap == null) continue;
                touched = true;
                if (!bound) mRenderer.bindSharedState(mEngine.getOpacity());
                bound = true;
                int texture = mRenderer.spriteTexture(bitmap);
                if (texture == 0) continue;
                mRenderer.drawTexture(texture, mEngine.getSpriteLeft(i), mEngine.getSpriteTop(i),
                        bitmap, width, height);
                drew = true;
            }
        } catch (RuntimeException e) {
            mFailed = true;
            Log.w("BT-5", "Shared GLES2 overlay disabled", e);
        } finally {
            mEngine.endSharedFrame(drew);
            if (measure && touched) mEngine.recordSurfaceTiming(0, SystemClock.uptimeMillis() - started);
        }
        return touched;
    }
}
