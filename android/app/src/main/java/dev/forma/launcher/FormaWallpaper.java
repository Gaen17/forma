package dev.forma.launcher;

import android.app.WallpaperColors;
import android.app.WallpaperInfo;
import android.app.WallpaperManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.service.wallpaper.WallpaperService;
import android.util.Log;
import android.view.PixelCopy;
import android.view.Surface;
import android.view.SurfaceHolder;

import java.io.File;
import java.io.IOException;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Forma's wallpaper for the rest of the phone: Recents, app transitions, and the lock screen. It plays the same video or
 * shows the same image as the home screen, from where the home screen left off, and only works while it is visible.
 */
public class FormaWallpaper extends WallpaperService {
    private static final Set<Show> shown = new CopyOnWriteArraySet<>();
    private static volatile int position;
    private static volatile Watcher watcher;
    private static final int GLANCE = 78, EVERY = 200;

    /** Receives a tiny, square picture of the whole wallpaper a few times a second, for the glass on the home screen. */
    interface Watcher {
        void seen(Bitmap picture);
    }

    static void watch(Watcher who) {
        watcher = who;
        for (Show show : shown) show.glance();
    }

    static File still(Context c) {
        return new File(c.getFilesDir(), "wallpaper.jpg");
    }

    static File film(Context c) {
        return new File(c.getFilesDir(), "wallpaper.film");
    }

    private static volatile Runnable changed;

    /** Calls who, on the main thread, whenever Android starts or drops the wallpaper. */
    static void follow(Runnable who) {
        changed = who;
    }

    private static void tell() {
        Runnable who = changed;
        if (who != null) who.run();
    }

    /** Chosen and really running: after an update Android may keep the choice without starting it, and show another one. */
    static boolean active(Context c) {
        boolean running = false;
        for (Show show : shown) running |= !show.isPreview();
        return running && chosen(c);
    }

    static boolean chosen(Context c) {
        WallpaperInfo info = WallpaperManager.getInstance(c).getWallpaperInfo();
        return info != null && info.getPackageName().equals(c.getPackageName());
    }

    static void at(float seconds) {
        position = Math.round(seconds * 1000);
    }

    /** The files changed. Call on the main thread. */
    static void refresh() {
        for (Show show : shown) show.reload();
    }

    @Override
    public Engine onCreateEngine() {
        return new Show();
    }

    private final class Show extends Engine {
        private MediaPlayer player;
        private Projector projector;
        private boolean ready, drawn, surface, looking;
        private final Handler main = new Handler(Looper.getMainLooper());
        private final Runnable again = this::glance;
        private final Bitmap glance = Bitmap.createBitmap(GLANCE, GLANCE, Bitmap.Config.ARGB_8888);

        @Override
        public void onCreate(SurfaceHolder holder) {
            super.onCreate(holder);
            shown.add(this);
            tell();
        }

        @Override
        public void onDestroy() {
            shown.remove(this);
            release();
            tell();
            super.onDestroy();
        }

        @Override
        public void onSurfaceCreated(SurfaceHolder holder) {
            super.onSurfaceCreated(holder);
            surface = true;
            drawn = false;
            open();
        }

        @Override
        public void onSurfaceDestroyed(SurfaceHolder holder) {
            surface = false;
            release();
            super.onSurfaceDestroyed(holder);
        }

        @Override
        public void onSurfaceChanged(SurfaceHolder holder, int format, int width, int height) {
            super.onSurfaceChanged(holder, format, width, height);
            if (player == null) draw();
        }

        @Override
        public void onVisibilityChanged(boolean visible) {
            super.onVisibilityChanged(visible);
            if (!ready) return;
            if (visible) {
                if (Math.abs(position - player.getCurrentPosition()) > EVERY) player.seekTo(position, MediaPlayer.SEEK_CLOSEST);
                player.start();
                glance();
            } else {
                player.pause();
                position = player.getCurrentPosition(); // continue from here, not from the page's last video
            }
        }

        @Override
        public WallpaperColors onComputeColors() {
            Bitmap image = BitmapFactory.decodeFile(still(FormaWallpaper.this).getPath());
            return image == null ? null : WallpaperColors.fromBitmap(image);
        }

        /** Copies the current frame, scaled down by the graphics chip, while someone is watching. */
        private void glance() {
            main.removeCallbacks(again); // never two rounds at once
            if (looking || watcher == null || !ready || !isVisible() || isPreview()) return;
            looking = true;
            Surface from = getSurfaceHolder().getSurface();
            if (!from.isValid()) {
                looking = false;
                return;
            }
            try {
                PixelCopy.request(from, glance, result -> {
                    looking = false;
                    Watcher who = watcher;
                    if (who == null || !ready) return;
                    if (result == PixelCopy.SUCCESS) who.seen(glance);
                    main.postDelayed(again, EVERY);
                }, main);
            } catch (IllegalArgumentException e) {
                looking = false; // The surface went away between the check and the copy; the next video starts it again.
            }
        }

        private void reload() {
            release();
            notifyColorsChanged();
            if (!surface) return;
            // A surface used by a canvas cannot take a video, or the other way round: changing the format makes a new one.
            if (drawn == film(FormaWallpaper.this).exists()) getSurfaceHolder().setFormat(drawn ? PixelFormat.RGBX_8888 : PixelFormat.RGBA_8888);
            else open();
        }

        private void open() {
            if (!film(FormaWallpaper.this).exists()) {
                draw();
                return;
            }
            MediaPlayer next = new MediaPlayer();
            Projector wall = new Projector(getSurfaceHolder().getSurface(), () -> main.post(() -> {
                if (player == next) fall();
            }));
            player = next;
            projector = wall;
            try {
                next.setDataSource(film(FormaWallpaper.this).getPath());
                next.setSurface(wall.input);
                next.setLooping(true);
                next.setVolume(0, 0);
                next.setOnPreparedListener(p -> {
                    ready = true;
                    wall.shape(p.getVideoWidth(), p.getVideoHeight());
                    p.seekTo(position, MediaPlayer.SEEK_CLOSEST);
                    if (isVisible()) p.start();
                    glance();
                });
                next.setOnVideoSizeChangedListener((p, w, h) -> wall.shape(w, h));
                next.setOnErrorListener((p, what, extra) -> {
                    Log.w("Forma", "Wallpaper video failed: " + what + " " + extra);
                    if (player == p) fall();
                    return true;
                });
                next.prepareAsync();
            } catch (IOException | IllegalStateException | IllegalArgumentException e) {
                Log.w("Forma", "Cannot play wallpaper", e);
                fall();
            }
        }

        /** The video cannot be shown: its still picture takes its place. */
        private void fall() {
            release();
            draw();
        }

        private void draw() {
            Bitmap image = BitmapFactory.decodeFile(still(FormaWallpaper.this).getPath());
            SurfaceHolder holder = getSurfaceHolder();
            Canvas canvas = image == null ? null : holder.lockCanvas();
            if (canvas == null) return;
            drawn = true;
            float k = Math.max(canvas.getWidth() / (float) image.getWidth(), canvas.getHeight() / (float) image.getHeight());
            int w = Math.round(image.getWidth() * k), h = Math.round(image.getHeight() * k), x = (canvas.getWidth() - w) / 2, y = (canvas.getHeight() - h) / 2;
            canvas.drawBitmap(image, null, new Rect(x, y, x + w, y + h), new Paint(Paint.FILTER_BITMAP_FLAG));
            holder.unlockCanvasAndPost(canvas);
        }

        private void release() {
            ready = false;
            if (player != null) player.release();
            player = null;
            if (projector != null) projector.release();
            projector = null;
        }
    }
}
