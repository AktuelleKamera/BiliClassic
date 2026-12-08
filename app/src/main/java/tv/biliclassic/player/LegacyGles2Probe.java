package tv.biliclassic.player;

import javax.microedition.khronos.egl.EGL10;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.egl.EGLContext;
import javax.microedition.khronos.egl.EGLDisplay;

public final class LegacyGles2Probe {
    private static final int EGL_OPENGL_ES2_BIT = 4;
    private static final int EGL_CONTEXT_CLIENT_VERSION = 0x3098;
    private static Boolean available;

    private LegacyGles2Probe() {}

    public static synchronized boolean isAvailable() {
        if (available == null) {
            try {
                available = Boolean.valueOf(probe());
            } catch (RuntimeException e) {
                available = Boolean.FALSE;
            } catch (LinkageError e) {
                available = Boolean.FALSE;
            }
        }
        return available.booleanValue();
    }

    private static boolean probe() {
        EGL10 egl = (EGL10) EGLContext.getEGL();
        EGLDisplay display = egl.eglGetDisplay(EGL10.EGL_DEFAULT_DISPLAY);
        if (display == null || display == EGL10.EGL_NO_DISPLAY || !egl.eglInitialize(display, new int[2])) {
            return false;
        }
        try {
            EGLConfig[] config = new EGLConfig[1];
            int[] count = new int[1];
            int[] attributes = {
                    EGL10.EGL_SURFACE_TYPE, EGL10.EGL_WINDOW_BIT,
                    EGL10.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
                    EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8,
                    EGL10.EGL_NONE
            };
            if (!egl.eglChooseConfig(display, attributes, config, config.length, count) || count[0] == 0) {
                return false;
            }
            EGLContext context = egl.eglCreateContext(display, config[0], EGL10.EGL_NO_CONTEXT,
                    new int[] { EGL_CONTEXT_CLIENT_VERSION, 2, EGL10.EGL_NONE });
            if (context == null || context == EGL10.EGL_NO_CONTEXT) {
                return false;
            }
            egl.eglDestroyContext(display, context);
            return true;
        } finally {
            egl.eglTerminate(display);
        }
    }
}
