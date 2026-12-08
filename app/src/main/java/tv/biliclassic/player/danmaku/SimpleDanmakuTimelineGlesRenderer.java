package tv.biliclassic.player.danmaku;

import android.graphics.Bitmap;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.os.SystemClock;
import android.util.Log;
import android.view.SurfaceHolder;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.microedition.khronos.egl.EGL10;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.egl.EGLContext;
import javax.microedition.khronos.egl.EGLDisplay;
import javax.microedition.khronos.egl.EGLSurface;

/**
 * Experimental BT-5 timeline compositor. Each short interval is rasterized once
 * into a horizontal texture; playback pans a viewport across cached interval textures.
 */
public final class SimpleDanmakuTimelineGlesRenderer {
    private static final String TAG = "BT-5";
    private static final float MAX_TILE_SECONDS = 2.0f;
    private static final int MIN_TILE_TEXTURES = 4;
    private static final int MAX_SPRITE_TEXTURES = 16;
    private static final int EGL_OPENGL_ES3_BIT_KHR = 0x40;
    private static final float[] POSITIONS = {
            -1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f
    };
    private static final float[] TEX_COORDS = {
            0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f
    };

    private final LinkedHashMap<Long, Integer> mTileTextures =
            new LinkedHashMap<Long, Integer>(12, 0.75f, true);
    private final LinkedHashMap<Bitmap, Integer> mSpriteTextures =
            new LinkedHashMap<Bitmap, Integer>(16, 0.75f, true);
    private final FloatBuffer mPositions = buffer(POSITIONS);
    private final FloatBuffer mTexCoords = buffer(TEX_COORDS);

    private EGL10 mEgl;
    private EGLDisplay mDisplay;
    private EGLConfig mConfig;
    private EGLContext mContext;
    private EGLSurface mSurface;
    private int mSurfaceGeneration = -1;
    private int mProgram;
    private int mPositionLocation;
    private int mTexCoordLocation;
    private int mRectLocation;
    private int mUvLocation;
    private int mAlphaLocation;
    private int mSamplerLocation;
    private int mMaxTextureSize;
    private int mTileTextureLimit = MIN_TILE_TEXTURES;
    private boolean mFailed;
    private boolean mHasPosted;
    private boolean mLastFrameHasContent;
    private long mLastEmptyFrameLogMs;
    private long mTileUploadMs;
    private long mTileDrawMs;
    private long mTileSwapMs;
    private int mTileUploads;
    private int mTileDrawCalls;
    private long mTileUploadPixels;
    private boolean mTryEs3;
    private DanmakuGles3Batch mBatch;
    private boolean mMeasureGpu;
    private long mGpuDrawNs, mGpuUploadNs;
    private int mGpuQuads, mGpuUploads;

    public SimpleDanmakuTimelineGlesRenderer() {}

    public void setEs3Requested(boolean requested) {
        mTryEs3 = requested && tv.biliclassic.util.SdkHelper.getSdkInt() >= 18;
    }

    private String getRendererName() {
        return mBatch != null ? "timeline-gles3" : "timeline-gles2";
    }

    public boolean present(SimpleDanmakuEngine engine, SurfaceHolder holder, int generation,
                           int width, int height) {
        return presentWindow(engine, holder, generation, width, height);
    }

    boolean presentWindow(SimpleDanmakuEngine engine, Object nativeWindow, int generation,
                                  int width, int height) {
        if (mFailed || width <= 0 || height <= 0) return false;
        if (presentFrame(engine, nativeWindow, generation, width, height)) return true;
        if (!mFailed || !mTryEs3) return false;
        // fail() has released the failed EGL context. Retry with ES2 before Canvas fallback.
        Log.w(TAG, "Timeline GLES3 fallback to GLES2");
        mTryEs3 = false;
        mFailed = false;
        return presentFrame(engine, nativeWindow, generation, width, height);
    }

    private boolean presentFrame(SimpleDanmakuEngine engine, Object nativeWindow, int generation,
                                 int width, int height) {
        try {
            long uploadMsBefore = mTileUploadMs;
            long drawMsBefore = mTileDrawMs;
            long swapMsBefore = mTileSwapMs;
            int uploadsBefore = mTileUploads;
            int drawCallsBefore = mTileDrawCalls;
            long uploadPixelsBefore = mTileUploadPixels;
            if (mSurface == null || generation != mSurfaceGeneration) {
                releaseEgl();
                if (!createEgl(nativeWindow, generation, mTryEs3 ? 3 : 2)) {
                    return fail("EGL initialization failed: " + eglError());
                }
            }
            mMeasureGpu = engine.isMeasuringSurface();
            mGpuDrawNs = mGpuUploadNs = 0;
            mGpuQuads = mGpuUploads = 0;
            GLES20.glViewport(0, 0, width, height);
            if (mBatch == null) GLES20.glUniform1f(mAlphaLocation, engine.getOpacity());
            else mBatch.begin(engine.getOpacity());

            float time = engine.getRenderTimeSeconds();
            float speedPx = engine.getScrollSpeedPx(width);
            boolean compact = engine.isCompactTimeline();
            float availableWidth = mMaxTextureSize - 450f - (compact ? 0 : width);
            float tileSeconds = Math.min(MAX_TILE_SECONDS,
                    Math.max(0.25f, availableWidth / Math.max(1f, speedPx)));
            java.util.ArrayList<SimpleDanmakuEngine.TimelineTile> tiles = engine.shouldDrawTimelineContent()
                    ? engine.getVisibleTimelineTiles(width, height, tileSeconds, mMaxTextureSize) : null;
            mTileTextureLimit = Math.max(MIN_TILE_TEXTURES, engine.getTimelineTileCacheLimit());
            if (engine.didTimelineTileBuildFail()) {
                Log.w(TAG, "timeline tile build failed: " + engine.getTimelineBuildFailureReason());
                return false;
            }
            if (tiles != null && !engine.areVisibleTimelineTilesReady() && mHasPosted) {
                // Do not replace a complete overlay with a partial one while the
                // background worker is rasterizing an active time slice. With no
                // EGL buffer swap, Surface keeps presenting the last complete frame.
                engine.setTimelineFrameResult(false, mLastFrameHasContent);
                return true;
            }
            boolean hasContent = false;
            if (tiles != null) {
                for (SimpleDanmakuEngine.TimelineTile tile : tiles) {
                    float shift = speedPx * (time - tile.startSeconds);
                    if (tile.contentRight <= shift) continue;
                    if (tile.startSeconds > time) {
                        if (compact && tileTexture(tile) == 0) return fail("look-ahead texture upload");
                        continue;
                    }
                    if (tile.contentLeft - shift >= width) continue;
                    int texture = tileTexture(tile);
                    if (texture == 0) return fail("timeline texture upload");
                    if (!hasContent) GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
                    long drawStart = engine.isMeasuringSurface() ? SystemClock.uptimeMillis() : 0;
                    if (compact) {
                        drawTexture(texture, tile.left - shift, tile.top, tile.bitmap, width, height);
                    } else {
                        float left = Math.max(0f, tile.contentLeft - shift);
                        float right = Math.min(width, tile.contentRight - shift);
                        float invTextureWidth = 1f / tile.bitmap.getWidth();
                        drawQuad(texture, left * 2f / width - 1f, -1f,
                                (right - left) * 2f / width, 2f,
                                (left + shift) * invTextureWidth, (right - left) * invTextureWidth, true);
                    }
                    if (engine.isMeasuringSurface()) mTileDrawMs += SystemClock.uptimeMillis() - drawStart;
                    mTileDrawCalls++;
                    hasContent = true;
                }
            }

            // Top/bottom comments remain a small independent sprite overlay.
            if (mBatch == null && !compact && engine.getSpriteCount() != 0) {
                GLES20.glUniform4f(mUvLocation, 0f, 0f, 1f, 1f);
            }
            for (int i = 0; i < engine.getSpriteCount(); i++) {
                Bitmap bitmap = engine.getSpriteBitmap(i);
                if (bitmap == null || bitmap.isRecycled()) continue;
                int texture = spriteTexture(bitmap);
                if (texture == 0) return fail("fixed comment texture upload");
                if (!hasContent) GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
                drawTexture(texture, engine.getSpriteLeft(i), engine.getSpriteTop(i), bitmap, width, height);
                hasContent = true;
            }
            if (!hasContent && mLastFrameHasContent && engine.shouldDrawTimelineContent()
                    && mHasPosted) {
                long now = SystemClock.uptimeMillis();
                if (now - mLastEmptyFrameLogMs >= 5000) {
                    Log.w(TAG, "suppressing empty timeline frame with active danmaku"
                            + " time=" + time + " ready=" + engine.areVisibleTimelineTilesReady()
                            + " tiles=" + (tiles != null ? tiles.size() : 0)
                            + " textures=" + mTileTextures.size());
                    mLastEmptyFrameLogMs = now;
                }
                // Preserve the last visible overlay instead of swapping a transient
                // transparent frame over the video.
                engine.setTimelineFrameResult(false, true);
                return true;
            }
            int drawCalls = mGpuQuads;
            if (mBatch != null) {
                long start = mMeasureGpu ? System.nanoTime() : 0;
                drawCalls = mBatch.finish();
                if (mMeasureGpu) mGpuDrawNs += System.nanoTime() - start;
            }
            boolean swapped = true;
            boolean needsSwap = hasContent || mLastFrameHasContent || !mHasPosted;
            if (needsSwap) {
                if (!hasContent) GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
                long swapStart = engine.isMeasuringSurface() ? SystemClock.uptimeMillis() : 0;
                swapped = mEgl.eglSwapBuffers(mDisplay, mSurface);
                if (engine.isMeasuringSurface()) mTileSwapMs += SystemClock.uptimeMillis() - swapStart;
                mHasPosted = swapped;
                mLastFrameHasContent = hasContent;
            }
            engine.recordTimelineRendererStats(mTileUploadMs - uploadMsBefore,
                    mTileDrawMs - drawMsBefore, mTileSwapMs - swapMsBefore,
                    mTileUploads - uploadsBefore, mTileDrawCalls - drawCallsBefore,
                    mTileUploadPixels - uploadPixelsBefore);
            if (!swapped) {
                return fail("eglSwapBuffers: " + eglError());
            }
            if (mMeasureGpu) {
                engine.recordGpuSubmission(mGpuQuads, drawCalls, mGpuUploads, mGpuDrawNs, mGpuUploadNs);
                engine.setSurfaceRenderer(getRendererName());
            }
            engine.setTimelineFrameResult(needsSwap, hasContent);
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "Timeline GL frame failed", t);
            return fail("Timeline GL runtime exception");
        }
    }

    void drawTexture(int texture, float left, float top, Bitmap bitmap, int width, int height) {
        drawQuad(texture, left * 2f / width - 1f,
                1f - (top + bitmap.getHeight()) * 2f / height,
                bitmap.getWidth() * 2f / width, bitmap.getHeight() * 2f / height, 0f, 1f, false);
    }

    private void drawQuad(int texture, float x, float y, float w, float h, float u, float du,
                          boolean cropped) {
        long start = mMeasureGpu ? System.nanoTime() : 0;
        if (mBatch != null) {
            mBatch.add(texture, x, y, w, h, u, du);
        } else {
            if (cropped) GLES20.glUniform4f(mUvLocation, u, 0f, du, 1f);
            GLES20.glUniform4f(mRectLocation, x, y, w, h);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        }
        if (mMeasureGpu) {
            mGpuDrawNs += System.nanoTime() - start;
            mGpuQuads++;
        }
    }

    public void shutdown() {
        releaseEgl();
        mFailed = false;
    }

    private boolean createEgl(Object nativeWindow, int generation, int clientVersion) {
        mEgl = (EGL10) EGLContext.getEGL();
        mDisplay = mEgl.eglGetDisplay(EGL10.EGL_DEFAULT_DISPLAY);
        if (mDisplay == EGL10.EGL_NO_DISPLAY) return false;
        int[] version = new int[2];
        if (!mEgl.eglInitialize(mDisplay, version)) return false;
        int[] alphaSizes = {8, 4};
        for (int alphaSize : alphaSizes) {
            int[] attrs = {
                    EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8,
                    EGL10.EGL_BLUE_SIZE, 8, EGL10.EGL_ALPHA_SIZE, alphaSize,
                    EGL10.EGL_DEPTH_SIZE, 0, EGL10.EGL_STENCIL_SIZE, 0,
                    EGL10.EGL_SURFACE_TYPE, EGL10.EGL_WINDOW_BIT,
                    0x3040, clientVersion == 3 ? EGL_OPENGL_ES3_BIT_KHR : 4, EGL10.EGL_NONE
            };
            EGLConfig[] configs = new EGLConfig[1];
            int[] count = new int[1];
            if (mEgl.eglChooseConfig(mDisplay, attrs, configs, 1, count) && count[0] > 0) {
                mConfig = configs[0];
                break;
            }
        }
        if (mConfig == null) return false;
        mContext = mEgl.eglCreateContext(mDisplay, mConfig, EGL10.EGL_NO_CONTEXT,
                new int[] {0x3098, clientVersion, EGL10.EGL_NONE});
        if (mContext == null || mContext == EGL10.EGL_NO_CONTEXT) return false;
        mSurface = mEgl.eglCreateWindowSurface(mDisplay, mConfig, nativeWindow, null);
        if (mSurface == null || mSurface == EGL10.EGL_NO_SURFACE) return false;
        if (!mEgl.eglMakeCurrent(mDisplay, mSurface, mSurface, mContext)) return false;
        String glRenderer = GLES20.glGetString(GLES20.GL_RENDERER);
        if (glRenderer == null || isSoftwareRenderer(glRenderer)) {
            Log.i(TAG, "GLES hardware renderer unavailable: " + glRenderer);
            return false;
        }
        if (clientVersion == 3) {
            int[] max = new int[1];
            GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, max, 0);
            mMaxTextureSize = max[0];
            mBatch = new DanmakuGles3Batch();
            bindBlendState();
        } else {
            if (!initProgram()) return false;
            bindState(1f, 0);
        }
        GLES20.glClearColor(0f, 0f, 0f, 0f);
        Log.i(TAG, "timelineGL backend=" + getRendererName() + " version="
                + GLES20.glGetString(GLES20.GL_VERSION) + " renderer=" + glRenderer);
        mSurfaceGeneration = generation;
        return true;
    }

    int initSharedContext() {
        // The previous IJK EGL context is gone; its texture names are no longer valid.
        mTileTextures.clear();
        mSpriteTextures.clear();
        return initProgram() ? mMaxTextureSize : 0;
    }

    private boolean initProgram() {
        mProgram = createProgram();
        if (mProgram == 0) return false;
        int[] max = new int[1];
        GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, max, 0);
        mMaxTextureSize = max[0];
        mPositionLocation = GLES20.glGetAttribLocation(mProgram, "aPosition");
        mTexCoordLocation = GLES20.glGetAttribLocation(mProgram, "aTexCoord");
        mRectLocation = GLES20.glGetUniformLocation(mProgram, "uRect");
        mUvLocation = GLES20.glGetUniformLocation(mProgram, "uUvRect");
        mAlphaLocation = GLES20.glGetUniformLocation(mProgram, "uAlpha");
        mSamplerLocation = GLES20.glGetUniformLocation(mProgram, "uTexture");
        return true;
    }

    void bindSharedState(float opacity) {
        // IJK retains its YUV bindings on units 0–2 between frames.
        bindState(opacity, 3);
    }

    private void bindState(float opacity, int textureUnit) {
        GLES20.glUseProgram(mProgram);
        GLES20.glVertexAttribPointer(mPositionLocation, 2, GLES20.GL_FLOAT, false, 0, mPositions);
        GLES20.glEnableVertexAttribArray(mPositionLocation);
        GLES20.glVertexAttribPointer(mTexCoordLocation, 2, GLES20.GL_FLOAT, false, 0, mTexCoords);
        GLES20.glEnableVertexAttribArray(mTexCoordLocation);
        GLES20.glUniform1i(mSamplerLocation, textureUnit);
        GLES20.glUniform1f(mAlphaLocation, opacity);
        GLES20.glUniform4f(mUvLocation, 0f, 0f, 1f, 1f);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + textureUnit);
        bindBlendState();
    }

    private static void bindBlendState() {
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
    }

    private static boolean isSoftwareRenderer(String renderer) {
        String value = renderer.toLowerCase(java.util.Locale.US);
        return value.contains("software") || value.contains("swiftshader")
                || value.contains("llvmpipe") || value.contains("softpipe");
    }

    int tileTexture(SimpleDanmakuEngine.TimelineTile tile) {
        Integer texture = mTileTextures.get(tile.key);
        if (texture != null) return texture;
        long start = SystemClock.uptimeMillis();
        int created = upload(tile.bitmap);
        mTileUploadMs += SystemClock.uptimeMillis() - start;
        mTileUploads++;
        if (created == 0) return 0;
        mTileUploadPixels += (long) tile.bitmap.getWidth() * tile.bitmap.getHeight();
        mTileTextures.put(tile.key, created);
        trimTextures(mTileTextures, mTileTextureLimit);
        return created;
    }

    boolean hasTileTexture(SimpleDanmakuEngine.TimelineTile tile) {
        return mTileTextures.containsKey(tile.key);
    }

    int spriteTexture(Bitmap bitmap) {
        Integer texture = mSpriteTextures.get(bitmap);
        if (texture != null) return texture;
        int created = upload(bitmap);
        if (created == 0) return 0;
        mSpriteTextures.put(bitmap, created);
        trimTextures(mSpriteTextures, MAX_SPRITE_TEXTURES);
        return created;
    }

    private int upload(Bitmap bitmap) {
        long start = mMeasureGpu ? System.nanoTime() : 0;
        int[] names = new int[1];
        GLES20.glGenTextures(1, names, 0);
        if (names[0] == 0) return 0;
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, names[0]);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0);
        if (mMeasureGpu) {
            mGpuUploadNs += System.nanoTime() - start;
            mGpuUploads++;
        }
        if (GLES20.glGetError() != GLES20.GL_NO_ERROR) {
            GLES20.glDeleteTextures(1, names, 0);
            return 0;
        }
        return names[0];
    }

    private void trimTextures(LinkedHashMap<?, Integer> textures, int max) {
        if (textures.size() > max && mBatch != null) {
            // Queued quads may still reference the texture about to be evicted.
            long start = mMeasureGpu ? System.nanoTime() : 0;
            mBatch.flush();
            if (mMeasureGpu) mGpuDrawNs += System.nanoTime() - start;
        }
        while (textures.size() > max) {
            Map.Entry<?, Integer> oldest = textures.entrySet().iterator().next();
            GLES20.glDeleteTextures(1, new int[] {oldest.getValue()}, 0);
            textures.remove(oldest.getKey());
        }
    }

    private int createProgram() {
        String vertex = "attribute vec2 aPosition; attribute vec2 aTexCoord;"
                + "uniform vec4 uRect; uniform vec4 uUvRect; varying vec2 vTexCoord;"
                + "void main(){ vec2 p=(aPosition+1.0)*0.5;"
                + "gl_Position=vec4(uRect.xy+p*uRect.zw,0.0,1.0);"
                + "vTexCoord=uUvRect.xy+aTexCoord*uUvRect.zw;}";
        String fragment = "precision mediump float; uniform sampler2D uTexture;"
                + "uniform float uAlpha; varying vec2 vTexCoord;"
                + "void main(){gl_FragColor=texture2D(uTexture,vTexCoord)*uAlpha;}";
        return linkProgram(vertex, fragment);
    }

    static int linkProgram(String vertex, String fragment) {
        int vs = compileShader(GLES20.GL_VERTEX_SHADER, vertex);
        int fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragment);
        if (vs == 0 || fs == 0) {
            if (vs != 0) GLES20.glDeleteShader(vs);
            if (fs != 0) GLES20.glDeleteShader(fs);
            return 0;
        }
        int program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, vs);
        GLES20.glAttachShader(program, fs);
        GLES20.glLinkProgram(program);
        int[] status = new int[1];
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0);
        GLES20.glDeleteShader(vs);
        GLES20.glDeleteShader(fs);
        if (status[0] == 0) {
            Log.e(TAG, "Timeline shader link failed: " + GLES20.glGetProgramInfoLog(program));
            GLES20.glDeleteProgram(program);
            return 0;
        }
        return program;
    }

    private static int compileShader(int type, String source) {
        int shader = GLES20.glCreateShader(type);
        GLES20.glShaderSource(shader, source);
        GLES20.glCompileShader(shader);
        int[] status = new int[1];
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0);
        if (status[0] == 0) {
            Log.e(TAG, "Timeline shader compile failed: " + GLES20.glGetShaderInfoLog(shader));
            GLES20.glDeleteShader(shader);
            return 0;
        }
        return shader;
    }

    private boolean fail(String message) {
        Log.w(TAG, "Timeline " + (mTryEs3 ? "GLES3" : "GLES2") + " disabled: " + message);
        mFailed = true;
        releaseEgl();
        return false;
    }

    private String eglError() {
        return "0x" + Integer.toHexString(mEgl != null ? mEgl.eglGetError() : 0);
    }

    private void releaseEgl() {
        if (mEgl != null && mDisplay != null && mDisplay != EGL10.EGL_NO_DISPLAY) {
            // All textures, programs and VBOs belong to this unshared context.
            if (mSurface != null && mSurface != EGL10.EGL_NO_SURFACE) {
                mEgl.eglMakeCurrent(mDisplay, EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_SURFACE,
                        EGL10.EGL_NO_CONTEXT);
                mEgl.eglDestroySurface(mDisplay, mSurface);
            }
            if (mContext != null && mContext != EGL10.EGL_NO_CONTEXT) {
                mEgl.eglDestroyContext(mDisplay, mContext);
            }
            mEgl.eglTerminate(mDisplay);
        }
        mTileTextures.clear();
        mSpriteTextures.clear();
        mEgl = null;
        mDisplay = null;
        mConfig = null;
        mContext = null;
        mSurface = null;
        mProgram = 0;
        mBatch = null;
        mSurfaceGeneration = -1;
        mHasPosted = false;
        mLastFrameHasContent = false;
    }

    private static FloatBuffer buffer(float[] values) {
        FloatBuffer result = ByteBuffer.allocateDirect(values.length * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        result.put(values).position(0);
        return result;
    }
}
