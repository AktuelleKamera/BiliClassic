package master.flame.danmaku.ui.widget;

import android.annotation.TargetApi;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.util.Log;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Iterator;
import java.util.LinkedHashMap;

import javax.microedition.khronos.egl.EGL10;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.egl.EGLContext;
import javax.microedition.khronos.egl.EGLDisplay;
import javax.microedition.khronos.egl.EGLSurface;

import master.flame.danmaku.danmaku.model.android.AndroidDisplayer;

/** Independent DFM Surface. One owner Looper for all EGL/GL operations. */
@TargetApi(12) // Bitmap.getGenerationId
final class DfmGlesRenderer implements AndroidDisplayer.BitmapTarget {
    private static final String TAG = "DfmGles";
    private static final int STRIDE = 8 * 4;
    private static final int MAX_QUADS = 64;
    private static final int MAX_TEXTURES = 256;
    private static final long MAX_BYTES = 8L * 1024 * 1024;
    private final FloatBuffer vertices = ByteBuffer.allocateDirect(MAX_QUADS * 6 * STRIDE)
            .order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final int[] units = new int[8];
    private final int[] name = new int[1];
    private final float[] matrix = new float[9];
    private final LinkedHashMap<Bitmap, Texture> textures =
            new LinkedHashMap<Bitmap, Texture>(32, .75f, true);
    private final int version;
    private EGL10 egl;
    private EGLDisplay display;
    private EGLContext context;
    private EGLSurface surface;
    private int program, width, height, maxTexture, unitCount, quads, scratchName;
    private long textureBytes;
    private Bitmap scratch;
    private Canvas scratchCanvas;
    private Bitmap tileBitmap;
    private Canvas tileCanvas;
    private int tileEdge;
    private boolean cleared;
    int frameQuads, frameCalls, frameUploads, frameMisses;
    long swapNs;

    private static final class Texture {
        final int name, generation;
        final long bytes;
        Texture(int name, int generation, long bytes) {
            this.name = name;
            this.generation = generation;
            this.bytes = bytes;
        }
    }

    DfmGlesRenderer(int version) { this.version = version; }

    void open(Object window) {
        egl = (EGL10) EGLContext.getEGL();
        display = egl.eglGetDisplay(EGL10.EGL_DEFAULT_DISPLAY);
        if (display == EGL10.EGL_NO_DISPLAY || !egl.eglInitialize(display, new int[2])) fail("initialize");
        EGLConfig[] configs = new EGLConfig[1];
        int[] found = new int[1];
        int[] attrs = {EGL10.EGL_SURFACE_TYPE, EGL10.EGL_WINDOW_BIT, EGL10.EGL_RENDERABLE_TYPE,
                version == 3 ? 0x40 : 4, EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8,
                EGL10.EGL_BLUE_SIZE, 8, EGL10.EGL_ALPHA_SIZE, 8, EGL10.EGL_NONE};
        if (!egl.eglChooseConfig(display, attrs, configs, 1, found) || found[0] == 0) fail("config");
        context = egl.eglCreateContext(display, configs[0], EGL10.EGL_NO_CONTEXT,
                new int[] {0x3098, version, EGL10.EGL_NONE});
        if (context == null || context == EGL10.EGL_NO_CONTEXT) fail("context");
        surface = egl.eglCreateWindowSurface(display, configs[0], window, null);
        if (surface == null || surface == EGL10.EGL_NO_SURFACE
                || !egl.eglMakeCurrent(display, surface, surface, context)) fail("window surface");
        String actual = GLES20.glGetString(GLES20.GL_VERSION);
        if (actual == null || (version == 3 && !actual.startsWith("OpenGL ES 3"))) fail("GL version");
        String glRenderer = GLES20.glGetString(GLES20.GL_RENDERER);
        String lower = glRenderer == null ? "software" : glRenderer.toLowerCase(java.util.Locale.US);
        if (lower.contains("swiftshader") || lower.contains("software")
                || lower.contains("llvmpipe") || lower.contains("softpipe")) fail("software GLES");
        GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, name, 0);
        maxTexture = name[0];
        program = link(version);
        GLES20.glUseProgram(program);
        for (int i = 0; i < units.length; i++) {
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "t" + i), i);
        }
        // Use the same interleaved layout on both backends. In particular, do not
        // rely on Android's client-array binding honoring a shifted Buffer.position().
        GLES20.glGenBuffers(1, name, 0);
        if (name[0] == 0) throw new IllegalStateException("DFM vertex buffer allocation");
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, name[0]);
        GLES20.glVertexAttribPointer(0, 4, GLES20.GL_FLOAT, false, STRIDE, 0);
        GLES20.glVertexAttribPointer(1, 4, GLES20.GL_FLOAT, false, STRIDE, 16);
        GLES20.glEnableVertexAttribArray(0);
        GLES20.glEnableVertexAttribArray(1);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        GLES20.glClearColor(0, 0, 0, 0);
        checkGl();
        Log.i(TAG, "backend=gles" + version + " version=" + actual + " renderer=" + glRenderer);
    }

    void begin(int w, int h) {
        width = w;
        height = h;
        frameQuads = frameCalls = frameUploads = frameMisses = 0;
        cleared = false;
        GLES20.glViewport(0, 0, w, h);
        clear();
    }

    @Override public void clear() {
        if (!cleared) GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        cleared = true;
    }

    @Override public Canvas rasterCanvas(int w, int h) {
        if (w <= 0 || h <= 0 || w > 32768 || h > 32768 || (long) w * h * 4 > 64L * 1024 * 1024) {
            throw new IllegalArgumentException("DFM raster exceeds bitmap budget: " + w + "x" + h);
        }
        if (scratch == null || scratch.getWidth() != w || scratch.getHeight() != h) {
            if (scratch != null) scratch.recycle();
            scratch = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            scratchCanvas = new Canvas(scratch);
        } else scratch.eraseColor(0);
        return scratchCanvas;
    }

    @Override public Bitmap rasterBitmap() { return scratch; }

    @Override public void draw(Bitmap bitmap, float x, float y, float alpha, Matrix transform, boolean cached) {
        int w = bitmap.getWidth(), h = bitmap.getHeight();
        if (transform == null && (x >= width || x + w <= 0 || y >= height || y + h <= 0)) return;
        if (w > maxTexture || h > maxTexture || (long) w * h * 4 > MAX_BYTES) {
            drawTiled(bitmap, x, y, alpha, transform);
            return;
        }
        int texture = texture(bitmap, cached);
        drawQuad(texture, x, y, w, h, alpha, transform, 1, 1);
    }

    private void drawQuad(int texture, float x, float y, int w, int h, float alpha, Matrix transform,
                          float uMax, float vMax) {
        if (quads == MAX_QUADS) flush();
        int slot = 0;
        while (slot < unitCount && units[slot] != texture) slot++;
        if (slot == units.length) {
            flush();
            slot = 0;
        }
        if (slot == unitCount) units[unitCount++] = texture;
        if (transform != null) transform.getValues(matrix);
        vertex(x, y + h, 0, vMax, alpha, slot, transform != null);
        vertex(x + w, y + h, uMax, vMax, alpha, slot, transform != null);
        vertex(x, y, 0, 0, alpha, slot, transform != null);
        vertex(x, y, 0, 0, alpha, slot, transform != null);
        vertex(x + w, y + h, uMax, vMax, alpha, slot, transform != null);
        vertex(x + w, y, uMax, 0, alpha, slot, transform != null);
        quads++;
        frameQuads++;
    }

    private void drawTiled(Bitmap bitmap, float x, float y, float alpha, Matrix transform) {
        if (tileBitmap == null) {
            tileEdge = Math.min(1024, maxTexture);
            if (tileEdge <= 0) throw new IllegalStateException("Invalid GLES texture limit: " + maxTexture);
            tileBitmap = Bitmap.createBitmap(tileEdge, tileEdge, Bitmap.Config.ARGB_8888);
            tileCanvas = new Canvas(tileBitmap);
        }
        int bitmapWidth = bitmap.getWidth(), bitmapHeight = bitmap.getHeight();
        Rect source = new Rect();
        Rect destination = new Rect();
        for (int top = 0; top < bitmapHeight; top += tileEdge) {
            int tileHeight = Math.min(tileEdge, bitmapHeight - top);
            for (int left = 0; left < bitmapWidth; left += tileEdge) {
                int tileWidth = Math.min(tileEdge, bitmapWidth - left);
                source.set(left, top, left + tileWidth, top + tileHeight);
                destination.set(0, 0, tileWidth, tileHeight);
                tileBitmap.eraseColor(0);
                tileCanvas.drawBitmap(bitmap, source, destination, null);
                flush();
                if (scratchName == 0) scratchName = newTexture();
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, scratchName);
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, tileBitmap, 0);
                frameUploads++;
                frameMisses++;
                drawQuad(scratchName, x + left, y + top, tileWidth, tileHeight, alpha, transform,
                        (float) tileWidth / tileEdge, (float) tileHeight / tileEdge);
            }
        }
    }

    private void vertex(float x, float y, float u, float v, float alpha, int slot, boolean rotated) {
        // Keep the homogeneous w from Camera so perspective-correct texture interpolation
        // matches the Canvas matrix on rotated special danmaku.
        float px = x, py = y, w = 1;
        if (rotated) {
            px = matrix[0] * x + matrix[1] * y + matrix[2];
            py = matrix[3] * x + matrix[4] * y + matrix[5];
            w = matrix[6] * x + matrix[7] * y + matrix[8];
        }
        vertices.put(2f * px / width - w).put(w - 2f * py / height).put(0).put(w);
        vertices.put(u).put(v).put(alpha).put(slot);
    }

    private int texture(Bitmap bitmap, boolean cached) {
        int generation = bitmap.getGenerationId();
        Texture entry = cached ? textures.get(bitmap) : null;
        if (entry != null && entry.generation == generation) return entry.name;
        checkSize(bitmap.getWidth(), bitmap.getHeight());
        long bytes = (long) bitmap.getWidth() * bitmap.getHeight() * 4;
        int texture;
        if (!cached) {
            flush(); // The temporary texture may still be referenced by the previous quad.
            if (scratchName == 0) scratchName = newTexture();
            texture = scratchName;
            frameMisses++;
        } else if (entry != null) {
            flush(); // Reused DFM bitmap changed after its earlier quad was queued.
            texture = entry.name;
            textureBytes -= entry.bytes;
            textures.remove(bitmap);
        } else texture = newTexture();
        if (cached) {
            if (!textures.isEmpty() && (textures.size() >= MAX_TEXTURES || textureBytes + bytes > MAX_BYTES)) {
                flush();
                Iterator<Texture> it = textures.values().iterator();
                while (it.hasNext() && (textures.size() >= MAX_TEXTURES || textureBytes + bytes > MAX_BYTES)) {
                    Texture oldest = it.next();
                    name[0] = oldest.name;
                    GLES20.glDeleteTextures(1, name, 0);
                    textureBytes -= oldest.bytes;
                    it.remove();
                }
            }
            textures.put(bitmap, new Texture(texture, generation, bytes));
            textureBytes += bytes;
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture);
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0);
        frameUploads++;
        return texture;
    }

    private int newTexture() {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glGenTextures(1, name, 0);
        if (name[0] == 0) throw new IllegalStateException("DFM texture allocation");
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, name[0]);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        return name[0];
    }

    private void checkSize(int w, int h) {
        if (w > maxTexture || h > maxTexture || (long) w * h * 4 > MAX_BYTES) {
            throw new IllegalArgumentException("DFM bitmap exceeds texture budget: " + w + "x" + h);
        }
    }

    private void flush() {
        if (quads == 0) return;
        int bytes = vertices.position() * 4;
        vertices.flip();
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, bytes, vertices, GLES20.GL_STREAM_DRAW);
        for (int i = 0; i < unitCount; i++) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + i);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, units[i]);
        }
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, quads * 6);
        vertices.clear();
        quads = unitCount = 0;
        frameCalls++;
    }

    void post(boolean measure) {
        flush();
        checkGl();
        long start = measure ? System.nanoTime() : 0;
        if (!egl.eglSwapBuffers(display, surface)) fail("swap");
        swapNs = measure ? System.nanoTime() - start : 0;
    }

    void close() {
        if (scratch != null) scratch.recycle();
        scratch = null;
        scratchCanvas = null;
        if (tileBitmap != null) tileBitmap.recycle();
        tileBitmap = null;
        tileCanvas = null;
        textures.clear();
        if (egl == null || display == null || display == EGL10.EGL_NO_DISPLAY) return;
        if (context != null && context != EGL10.EGL_NO_CONTEXT) {
            if (context.equals(egl.eglGetCurrentContext())) {
                egl.eglMakeCurrent(display, EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_SURFACE, EGL10.EGL_NO_CONTEXT);
            }
            egl.eglDestroyContext(display, context);
        }
        if (surface != null && surface != EGL10.EGL_NO_SURFACE) egl.eglDestroySurface(display, surface);
        egl.eglTerminate(display);
        egl = null;
    }

    private void fail(String operation) {
        throw new IllegalStateException(operation + ": EGL 0x" + Integer.toHexString(egl.eglGetError()));
    }

    private static void checkGl() {
        int error = GLES20.glGetError();
        if (error != GLES20.GL_NO_ERROR) throw new IllegalStateException("GL 0x" + Integer.toHexString(error));
    }

    private static int link(int version) {
        String vertex, fragment;
        if (version == 3) {
            vertex = "#version 300 es\nlayout(location=0) in vec4 p; layout(location=1) in vec4 s;"
                    + "out highp vec2 uv; out mediump float alpha; out mediump float slot;"
                    + "void main(){gl_Position=p;uv=s.xy;alpha=s.z;slot=s.w;}";
            StringBuilder source = new StringBuilder("#version 300 es\nprecision mediump float;"
                    + "in highp vec2 uv;in mediump float alpha;in mediump float slot;out vec4 color;");
            for (int i = 0; i < 8; i++) source.append("uniform sampler2D t").append(i).append(';');
            source.append("void main(){vec4 texel;");
            for (int i = 0; i < 7; i++) {
                source.append(i == 0 ? "if" : "else if").append("(slot<")
                        .append(i).append(".5)texel=texture(t").append(i).append(",uv);");
            }
            fragment = source.append("else texel=texture(t7,uv);color=texel*alpha;}").toString();
        } else {
            vertex = "attribute vec4 p;attribute vec4 s;varying vec2 uv;varying float alpha;varying float slot;"
                    + "void main(){gl_Position=p;uv=s.xy;alpha=s.z;slot=s.w;}";
            StringBuilder source = new StringBuilder("precision mediump float;varying vec2 uv;"
                    + "varying float alpha;varying float slot;");
            for (int i = 0; i < 8; i++) source.append("uniform sampler2D t").append(i).append(';');
            source.append("void main(){vec4 texel;");
            for (int i = 0; i < 7; i++) {
                source.append(i == 0 ? "if" : "else if").append("(slot<")
                        .append(i).append(".5)texel=texture2D(t").append(i).append(",uv);");
            }
            fragment = source.append("else texel=texture2D(t7,uv);gl_FragColor=texel*alpha;}").toString();
        }
        int program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER, vertex));
        GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER, fragment));
        GLES20.glBindAttribLocation(program, 0, "p");
        GLES20.glBindAttribLocation(program, 1, "s");
        GLES20.glLinkProgram(program);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException(GLES20.glGetProgramInfoLog(program));
        return program;
    }

    private static int shader(int type, String source) {
        int shader = GLES20.glCreateShader(type);
        GLES20.glShaderSource(shader, source);
        GLES20.glCompileShader(shader);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) throw new IllegalStateException(GLES20.glGetShaderInfoLog(shader));
        return shader;
    }
}
