package dev.forma.launcher;

import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * Draws a video over a whole surface, cropped instead of stretched. Android ignores MediaPlayer's own cropping on
 * wallpaper surfaces. It only works when the player delivers a frame, so a paused video costs nothing.
 */
final class Projector {
    private static final String VERTEX = "attribute vec2 at;uniform mat4 turn;uniform vec2 part;varying vec2 from;"
            + "void main(){gl_Position=vec4(at,0.,1.);from=(turn*vec4(.5+at*.5*part,0.,1.)).xy;}";
    private static final String FRAGMENT = "#extension GL_OES_EGL_image_external:require\n"
            + "precision mediump float;uniform samplerExternalOES film;varying vec2 from;void main(){gl_FragColor=texture2D(film,from);}";

    /** Receives the colors of every frame, 9 by 19, and its time. */
    interface Frame {
        void drawn(int[] colors, long nanos);
    }

    private static final int CELL = 16, SMALL_W = Scenes.ACROSS * CELL, SMALL_H = Scenes.DOWN * CELL;
    private final Frame each;
    private final ByteBuffer small = ByteBuffer.allocateDirect(SMALL_W * SMALL_H * 4).order(ByteOrder.nativeOrder());
    private int smallFrame;

    /** Where the player draws. */
    final Surface input;
    private final SurfaceTexture film = new SurfaceTexture(false);
    private final HandlerThread thread = new HandlerThread("Projector");
    private final float[] turn = new float[16];
    private volatile float shape = 1;
    private EGLDisplay display = EGL14.EGL_NO_DISPLAY;
    private EGLContext context = EGL14.EGL_NO_CONTEXT;
    private EGLSurface screen = EGL14.EGL_NO_SURFACE;
    private int turnAt, partAt;
    private boolean ready;

    /** Calls failed, on its own thread, when this phone cannot draw the video. */
    Projector(Surface out, Runnable failed) {
        this(out, failed, null);
    }

    /** With each, the surface belongs to an encoder: frames carry their time and none is skipped. */
    Projector(Surface out, Runnable failed, Frame each) {
        this.each = each;
        input = new Surface(film);
        thread.start();
        Handler handler = new Handler(thread.getLooper());
        handler.post(() -> {
            try {
                start(out);
                ready = true;
            } catch (RuntimeException e) {
                Log.w("Forma", "Cannot draw the wallpaper video", e);
                failed.run();
            }
        });
        film.setOnFrameAvailableListener(f -> draw(), handler);
    }

    /** Width divided by height of the video. */
    void shape(int width, int height) {
        if (width > 0 && height > 0) shape = width / (float) height;
    }

    /** Lets go of the surface before returning, so that something else can draw on it. Release the player first. */
    void release() {
        film.setOnFrameAvailableListener(null);
        new Handler(thread.getLooper()).post(this::stop);
        thread.quitSafely();
        try {
            thread.join(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void start(Surface out) {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] version = new int[2], found = new int[1];
        check(EGL14.eglInitialize(display, version, 0, version, 1), "display");
        EGLConfig[] config = new EGLConfig[1];
        int[] want = {EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, each == null ? EGL14.EGL_NONE : EGLExt.EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE};
        check(EGL14.eglChooseConfig(display, want, 0, config, 0, 1, found, 0) && found[0] > 0, "config");
        context = EGL14.eglCreateContext(display, config[0], EGL14.EGL_NO_CONTEXT, new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        check(context != EGL14.EGL_NO_CONTEXT, "context");
        screen = EGL14.eglCreateWindowSurface(display, config[0], out, new int[]{EGL14.EGL_NONE}, 0);
        check(screen != null && screen != EGL14.EGL_NO_SURFACE, "surface");
        check(EGL14.eglMakeCurrent(display, screen, screen, context), "current");

        int program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER, VERTEX));
        GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT));
        GLES20.glLinkProgram(program);
        int[] linked = new int[1];
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linked, 0);
        check(linked[0] != 0, "program");
        GLES20.glUseProgram(program);
        turnAt = GLES20.glGetUniformLocation(program, "turn");
        partAt = GLES20.glGetUniformLocation(program, "part");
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

        int[] texture = new int[1];
        GLES20.glGenTextures(1, texture, 0);
        film.attachToGLContext(texture[0]);
        for (int side : new int[]{GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T}) GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, side, GLES20.GL_CLAMP_TO_EDGE);
        if (each != null) makeSmall(texture[0]);
        for (int size : new int[]{GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER}) GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, size, GLES20.GL_LINEAR);
    }

    private void draw() {
        if (!ready) return;
        try {
            film.updateTexImage();
        } catch (RuntimeException e) { // the player went away with this frame
            Log.w("Forma", "Lost a wallpaper frame", e);
            return;
        }
        film.getTransformMatrix(turn);
        int[] size = new int[2];
        EGL14.eglQuerySurface(display, screen, EGL14.EGL_WIDTH, size, 0);
        EGL14.eglQuerySurface(display, screen, EGL14.EGL_HEIGHT, size, 1);
        if (size[0] < 1 || size[1] < 1) return;
        float want = size[0] / (float) size[1], have = shape;
        GLES20.glViewport(0, 0, size[0], size[1]);
        GLES20.glUniformMatrix4fv(turnAt, 1, false, turn, 0);
        GLES20.glUniform2f(partAt, have > want ? want / have : 1, have > want ? 1 : have / want);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        if (each == null) {
            EGL14.eglSwapBuffers(display, screen);
            return;
        }
        int[] colors = colors();
        EGLExt.eglPresentationTimeANDROID(display, screen, film.getTimestamp());
        EGL14.eglSwapBuffers(display, screen);
        each.drawn(colors, film.getTimestamp());
    }

    /** A small picture to read colors from. */
    private void makeSmall(int film) {
        int[] made = new int[1];
        GLES20.glGenTextures(1, made, 0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, made[0]);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, SMALL_W, SMALL_H, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
        int[] frame = new int[1];
        GLES20.glGenFramebuffers(1, frame, 0);
        smallFrame = frame[0];
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, smallFrame);
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, made[0], 0);
        check(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE, "frame");
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, film);
    }

    /** Draws the frame once more, small, and averages it into cells from the top left. */
    private int[] colors() {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, smallFrame);
        GLES20.glViewport(0, 0, SMALL_W, SMALL_H);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        small.position(0);
        GLES20.glReadPixels(0, 0, SMALL_W, SMALL_H, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, small);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
        int[] colors = new int[Scenes.ACROSS * Scenes.DOWN];
        for (int cell = 0; cell < colors.length; cell++) {
            int left = cell % Scenes.ACROSS * CELL, bottom = (Scenes.DOWN - 1 - cell / Scenes.ACROSS) * CELL, color = 255;
            for (int part = 0; part < 3; part++) {
                int sum = 0;
                for (int y = 0; y < CELL; y++) for (int x = 0; x < CELL; x++) sum += small.get(((bottom + y) * SMALL_W + left + x) * 4 + part) & 255;
                color = color << 8 | sum / (CELL * CELL);
            }
            colors[cell] = color;
        }
        return colors;
    }

    private void stop() {
        ready = false;
        if (display != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            if (screen != null && screen != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, screen);
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context);
            EGL14.eglReleaseThread(); // the display itself is shared with the rest of the app
        }
        input.release();
        film.release();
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

    private static void check(boolean fine, String what) {
        if (!fine) throw new IllegalStateException(what + ", EGL " + EGL14.eglGetError());
    }
}
