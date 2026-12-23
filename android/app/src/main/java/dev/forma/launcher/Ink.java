package dev.forma.launcher;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.util.Log;
import android.view.Surface;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/** OpenGL on one surface, drawing one rectangle that fills it. Everything happens on the thread that opened it. */
final class Ink {
    private EGLDisplay display = EGL14.EGL_NO_DISPLAY;
    private EGLContext context = EGL14.EGL_NO_CONTEXT;
    private EGLSurface screen = EGL14.EGL_NO_SURFACE;
    private final int[] size = new int[2];
    int program;

    /** Throws when this phone cannot do it; close still has to be called. The vertex shader gets each corner in "at". */
    void open(Surface out, boolean clear, boolean forEncoder, String vertex, String fragment) {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] version = new int[2], found = new int[1];
        check(EGL14.eglInitialize(display, version, 0, version, 1), "display");
        EGLConfig[] config = new EGLConfig[1];
        int[] want = {EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, clear ? 8 : 0, forEncoder ? EGLExt.EGL_RECORDABLE_ANDROID : EGL14.EGL_NONE, 1, EGL14.EGL_NONE};
        check(EGL14.eglChooseConfig(display, want, 0, config, 0, 1, found, 0) && found[0] > 0, "config");
        context = EGL14.eglCreateContext(display, config[0], EGL14.EGL_NO_CONTEXT, new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE}, 0);
        check(context != EGL14.EGL_NO_CONTEXT, "context");
        screen = EGL14.eglCreateWindowSurface(display, config[0], out, new int[]{EGL14.EGL_NONE}, 0);
        check(screen != null && screen != EGL14.EGL_NO_SURFACE, "surface");
        check(EGL14.eglMakeCurrent(display, screen, screen, context), "current");

        program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER, vertex));
        GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER, fragment));
        GLES20.glLinkProgram(program);
        int[] linked = new int[1];
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linked, 0);
        check(linked[0] != 0, "program " + GLES20.glGetProgramInfoLog(program));
        GLES20.glUseProgram(program);

        FloatBuffer corners = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer();
        corners.put(new float[]{-1, -1, 1, -1, -1, 1, 1, 1}).position(0);
        // Kept by the graphics chip: it would go on reading a Java buffer after Android had freed it.
        int[] kept = new int[1];
        GLES20.glGenBuffers(1, kept, 0);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, kept[0]);
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, 32, corners, GLES20.GL_STATIC_DRAW);
        int at = GLES20.glGetAttribLocation(program, "at");
        GLES20.glEnableVertexAttribArray(at);
        GLES20.glVertexAttribPointer(at, 2, GLES20.GL_FLOAT, false, 0, 0);
    }

    int uniform(String name) {
        return GLES20.glGetUniformLocation(program, name);
    }

    /** Width and height of the surface now. */
    int[] size() {
        EGL14.eglQuerySurface(display, screen, EGL14.EGL_WIDTH, size, 0);
        EGL14.eglQuerySurface(display, screen, EGL14.EGL_HEIGHT, size, 1);
        return size;
    }

    void fill() {
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
    }

    /** False when the surface is gone. */
    boolean show() {
        return EGL14.eglSwapBuffers(display, screen);
    }

    boolean show(long nanos) {
        EGLExt.eglPresentationTimeANDROID(display, screen, nanos);
        return show();
    }

    void close() {
        if (display == EGL14.EGL_NO_DISPLAY) return;
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
        if (screen != null && screen != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, screen);
        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context);
        EGL14.eglReleaseThread(); // the display itself is shared with the rest of the app
        display = EGL14.EGL_NO_DISPLAY;
    }

    /**
     * Draws a picture over a whole surface, cropped, on its own thread, and lets go of it, so that a video can use the same surface later.
     * A canvas would keep it for good, and Android does not always make a new one.
     */
    static Thread picture(Surface out, File file) {
        Thread pen = new Thread(() -> {
            Bitmap image = BitmapFactory.decodeFile(file.getPath());
            if (image == null) return;
            Ink ink = new Ink();
            try {
                ink.open(out, false, false, "#version 300 es\nin vec2 at;uniform vec2 part;out vec2 from;void main(){gl_Position=vec4(at,0.,1.);from=.5+vec2(at.x,-at.y)*.5*part;}",
                        "#version 300 es\nprecision mediump float;uniform sampler2D image;in vec2 from;out vec4 color;void main(){color=vec4(texture(image,from).rgb,1.);}");
                int[] size = ink.size(), texture = new int[1];
                float want = size[0] / (float) Math.max(1, size[1]), have = image.getWidth() / (float) image.getHeight();
                GLES20.glGenTextures(1, texture, 0);
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture[0]);
                for (int filter : new int[]{GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER}) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, filter, GLES20.GL_LINEAR);
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, image, 0);
                GLES20.glViewport(0, 0, size[0], size[1]);
                GLES20.glUniform2f(ink.uniform("part"), Math.min(1, want / have), Math.min(1, have / want));
                ink.fill();
                ink.show();
            } catch (RuntimeException e) {
                Log.w("Forma", "Cannot draw the wallpaper", e);
            } finally {
                ink.close();
            }
        }, "Picture");
        pen.start();
        return pen;
    }

    private static int shader(int kind, String code) {
        int shader = GLES20.glCreateShader(kind);
        GLES20.glShaderSource(shader, code);
        GLES20.glCompileShader(shader);
        int[] done = new int[1];
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, done, 0);
        check(done[0] != 0, "shader " + GLES20.glGetShaderInfoLog(shader));
        return shader;
    }

    static void check(boolean fine, String what) {
        if (!fine) throw new IllegalStateException(what + ", EGL " + EGL14.eglGetError());
    }
}
