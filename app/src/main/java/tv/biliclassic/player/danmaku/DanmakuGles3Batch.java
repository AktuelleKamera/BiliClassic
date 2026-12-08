package tv.biliclassic.player.danmaku;

import android.opengl.GLES20;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/** Transient, ordered batches for the independent ES3 overlay context. */
final class DanmakuGles3Batch {
    private static final int UNITS = 8;
    private static final int QUADS = 64;
    private static final int FLOATS_PER_VERTEX = 5;
    private static final int STRIDE = FLOATS_PER_VERTEX * 4;
    private static final String VERTEX = "#version 300 es\n"
            + "layout(location=0) in vec2 pos; layout(location=1) in vec2 uv;"
            + "layout(location=2) in float slot; out highp vec2 vUv; flat out int vSlot;"
            + "void main(){gl_Position=vec4(pos,0.0,1.0);vUv=uv;vSlot=int(slot);}";

    private final FloatBuffer mVertices = ByteBuffer.allocateDirect(QUADS * 6 * STRIDE)
            .order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final int[] mTextures = new int[UNITS];
    private int mProgram;
    private int mBuffer;
    private int mOpacity;
    private int mTextureCount;
    private int mQuads;
    private int mDrawCalls;

    DanmakuGles3Batch() {
        StringBuilder source = new StringBuilder("#version 300 es\n"
                + "precision mediump float; precision highp int; in highp vec2 vUv;"
                + "flat in int vSlot; uniform float opacity; out vec4 color;");
        for (int i = 0; i < UNITS; i++) source.append("uniform sampler2D t").append(i).append(';');
        // GLES 3.0 requires constant sampler indices. Use explicit branches and a fixed LOD
        // (these textures are LINEAR with no mipmaps), so divergent branches need no derivatives.
        source.append("void main(){vec4 texel;switch(vSlot){");
        for (int i = 0; i < UNITS - 1; i++) {
            source.append("case ").append(i).append(":texel=textureLod(t").append(i)
                    .append(",vUv,0.0);break;");
        }
        source.append("default:texel=textureLod(t7,vUv,0.0);break;}color=texel*opacity;}");
        mProgram = SimpleDanmakuTimelineGlesRenderer.linkProgram(VERTEX, source.toString());
        if (mProgram == 0) throw new IllegalStateException("ES3 batch shader");
        GLES20.glUseProgram(mProgram);
        for (int i = 0; i < UNITS; i++) {
            GLES20.glUniform1i(GLES20.glGetUniformLocation(mProgram, "t" + i), i);
        }
        mOpacity = GLES20.glGetUniformLocation(mProgram, "opacity");
        int[] name = new int[1];
        GLES20.glGenBuffers(1, name, 0);
        mBuffer = name[0];
        if (mBuffer == 0) throw new IllegalStateException("ES3 vertex buffer");
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, mBuffer);
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, STRIDE, 0);
        GLES20.glVertexAttribPointer(1, 2, GLES20.GL_FLOAT, false, STRIDE, 8);
        GLES20.glVertexAttribPointer(2, 1, GLES20.GL_FLOAT, false, STRIDE, 16);
        for (int i = 0; i < 3; i++) GLES20.glEnableVertexAttribArray(i);
        checkError();
    }

    void begin(float opacity) {
        mDrawCalls = 0;
        GLES20.glUniform1f(mOpacity, opacity);
    }

    void add(int texture, float x, float y, float w, float h, float u, float du) {
        if (mQuads == QUADS) flush();
        int slot = 0;
        while (slot < mTextureCount && mTextures[slot] != texture) slot++;
        if (slot == UNITS) {
            flush();
            slot = 0;
        }
        if (slot == mTextureCount) mTextures[mTextureCount++] = texture;
        vertex(x, y, u, 1f, slot);
        vertex(x + w, y, u + du, 1f, slot);
        vertex(x, y + h, u, 0f, slot);
        vertex(x, y + h, u, 0f, slot);
        vertex(x + w, y, u + du, 1f, slot);
        vertex(x + w, y + h, u + du, 0f, slot);
        mQuads++;
    }

    private void vertex(float x, float y, float u, float v, int slot) {
        mVertices.put(x).put(y).put(u).put(v).put(slot);
    }

    void flush() {
        if (mQuads == 0) return;
        int bytes = mVertices.position() * 4;
        mVertices.flip();
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, bytes, mVertices, GLES20.GL_STREAM_DRAW);
        for (int i = 0; i < mTextureCount; i++) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + i);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mTextures[i]);
        }
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, mQuads * 6);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        mDrawCalls++;
        mVertices.clear();
        mQuads = 0;
        mTextureCount = 0;
    }

    int finish() {
        flush();
        checkError();
        return mDrawCalls;
    }

    private static void checkError() {
        int error = GLES20.glGetError();
        if (error != GLES20.GL_NO_ERROR) {
            throw new IllegalStateException("ES3 batch GL error 0x" + Integer.toHexString(error));
        }
    }
}
