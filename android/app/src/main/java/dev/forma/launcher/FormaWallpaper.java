package dev.forma.launcher;

import android.app.WallpaperColors;
import android.app.WallpaperInfo;
import android.app.WallpaperManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.wallpaper.WallpaperService;
import android.util.Log;
import android.view.PixelCopy;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.WindowManager;

import java.io.File;
import java.io.IOException;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Forma's wallpaper for the rest of the phone: Recents, app transitions, and the lock screen. It plays the same video or
 * shows the same image as the home screen, from where the home screen left off, and only works while it is visible.
 */
public class FormaWallpaper extends WallpaperService {
    private static final Set<Show> shown = new CopyOnWriteArraySet<>();
    private static volatile int position;
    private static volatile Watcher watcher;
    private static final int GLANCE = 78, EVERY = 200;

    /** Receives the colors of the wallpaper, 9 by 19, when they change, for the glass on the home screen. */
    interface Watcher {
        void seen(int[] colors);
    }

    static void watch(Watcher who) {
        watcher = who;
        for (Show show : shown) show.look();
    }

    static File still(Context c) {
        return new File(c.getFilesDir(), "wallpaper.jpg");
    }

    static File film(Context c) {
        return new File(c.getFilesDir(), "wallpaper.film");
    }

    /** What the preparation learned about the video. Empty when it could not be prepared, so it is not tried again. */
    private static File scenes(Context c) {
        return new File(c.getFilesDir(), "wallpaper.colors");
    }

    private static final ExecutorService lab = Executors.newSingleThreadExecutor();

    /** Counts the videos chosen, or left, so that work on an earlier one can tell it is late. Changes only under the lock. */
    private static volatile int choice;

    /** A new picture or video takes the place of the old one. */
    static synchronized boolean replace(Context c, File part, boolean video) {
        if (!video) return part.renameTo(still(c));
        choice++;
        if (scenes(c).exists() && !scenes(c).delete()) return false;
        return part.renameTo(film(c));
    }

    /** From now on the wallpaper is the still picture. False when the old video could not be deleted. */
    static synchronized boolean dropFilm(Context c) {
        choice++;
        for (File file : new File[]{film(c), scenes(c)}) if (file.exists() && !file.delete()) Log.w("Forma", "Cannot delete " + file.getName());
        return !film(c).exists();
    }

    /** Prepares the video in the background, unless it was done before. The original plays until then. */
    static void prepare(Context any) {
        Context c = any.getApplicationContext();
        lab.execute(() -> {
            File film = film(c), scenes = scenes(c), out = new File(film.getPath() + ".new"), notes = new File(scenes.getPath() + ".new");
            int mine;
            synchronized (FormaWallpaper.class) {
                if (!film.exists() || scenes.exists()) return;
                mine = choice;
            }
            long began = SystemClock.elapsedRealtime();
            Rect screen = c.getSystemService(WindowManager.class).getMaximumWindowMetrics().getBounds();
            boolean fine = false;
            try {
                FilmPrep.run(film, out, Math.min(screen.width(), screen.height()), Math.max(screen.width(), screen.height()), () -> choice != mine).write(notes);
                fine = true;
            } catch (IOException e) {
                Log.w("Forma", "The video stays as it is", e);
            }
            synchronized (FormaWallpaper.class) {
                try {
                    if (choice != mine) fine = false; // something else was chosen meanwhile; a new video has its own turn
                    else if (fine) fine = out.renameTo(film) && notes.renameTo(scenes);
                    else if (!scenes.createNewFile()) Log.w("Forma", "Already noted");
                } catch (IOException e) {
                    Log.w("Forma", "Cannot note the video", e);
                }
                for (File file : new File[]{out, notes}) if (file.exists() && !file.delete()) Log.w("Forma", "Cannot delete " + file.getName());
            }
            Log.i("Forma", "Video prepared: " + fine + " in " + (SystemClock.elapsedRealtime() - began) + " ms");
            if (fine) new Handler(Looper.getMainLooper()).post(FormaWallpaper::refresh);
        });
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
        private boolean ready, surface, looking;
        private final Handler main = new Handler(Looper.getMainLooper());
        private Scenes scenes;
        private int scene;
        private int[] glass;
        private long glassAt;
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
            if (film(FormaWallpaper.this).exists()) open(); // a still picture waits for the size, which comes next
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
                look();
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

        /** Tells the watcher the colors on screen, now and at each change. */
        private void look() {
            main.removeCallbacks(next); // never two rounds at once
            scene = -1;
            glass = null;
            follow();
        }

        private void follow() {
            Watcher who = watcher;
            if (who == null || !ready || !isVisible() || isPreview()) return;
            if (scenes == null) {
                glance();
                return;
            }
            int at = player.getCurrentPosition(), now = scenes.at(at);
            if (now != scene) who.seen(scenes.colors(now));
            scene = now;
            // The position is only right to a few milliseconds, so it looks just after the change.
            main.postDelayed(next, Math.max(20, scenes.wait(now, at, player.getDuration()) + 8));
        }

        private final Runnable next = this::follow;

        /** Without notes, copies the current frame, scaled down by the graphics chip. */
        private void glance() {
            if (looking) return;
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
                    if (result == PixelCopy.SUCCESS) {
                        // Halving step by step averages every pixel; one big jump would take thin moving lines for changes.
                        Bitmap small = Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(glance, 39, 39, true), 18, 19, true), Scenes.ACROSS, Scenes.DOWN, true);
                        int[] now = new int[Scenes.ACROSS * Scenes.DOWN];
                        small.getPixels(now, 0, Scenes.ACROSS, 0, 0, Scenes.ACROSS, Scenes.DOWN);
                        if (Scenes.turned(now, glass, SystemClock.uptimeMillis() - glassAt)) {
                            glass = now;
                            glassAt = SystemClock.uptimeMillis();
                            who.seen(now);
                        }
                    }
                    main.postDelayed(next, EVERY);
                }, main);
            } catch (IllegalArgumentException e) {
                looking = false; // The surface went away between the check and the copy; the next video starts it again.
            }
        }

        private void reload() {
            release();
            notifyColorsChanged();
            if (surface) open();
        }

        private void open() {
            if (!film(FormaWallpaper.this).exists()) {
                draw();
                return;
            }
            MediaPlayer next = new MediaPlayer();
            Rect frame = getSurfaceHolder().getSurfaceFrame();
            scenes = Scenes.read(scenes(FormaWallpaper.this));
            // A prepared video already has the shape of the screen, so Android can play it with no drawing in between.
            boolean fits = scenes != null && Math.abs(scenes.width * (float) frame.height() / (scenes.height * (float) frame.width()) - 1) < .02f;
            Projector wall = fits ? null : new Projector(getSurfaceHolder().getSurface(), () -> main.post(() -> {
                if (player == next) fall();
            }));
            player = next;
            projector = wall;
            try {
                next.setDataSource(film(FormaWallpaper.this).getPath());
                next.setSurface(wall == null ? getSurfaceHolder().getSurface() : wall.input);
                next.setLooping(true);
                next.setVolume(0, 0);
                next.setOnPreparedListener(p -> {
                    ready = true;
                    if (wall != null) wall.shape(p.getVideoWidth(), p.getVideoHeight());
                    p.seekTo(position, MediaPlayer.SEEK_CLOSEST);
                    if (isVisible()) p.start();
                    look();
                });
                if (wall != null) next.setOnVideoSizeChangedListener((p, w, h) -> wall.shape(w, h));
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

        private Thread pen;

        /** Draws the still picture without holding the main thread. Whoever needs the surface next waits in release. */
        private void draw() {
            letGo();
            Surface out = getSurfaceHolder().getSurface();
            if (out.isValid()) pen = Ink.picture(out, still(FormaWallpaper.this));
        }

        private void letGo() {
            try {
                if (pen != null) pen.join(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            pen = null;
        }

        private void release() {
            ready = false;
            letGo();
            main.removeCallbacks(this.next);
            if (player != null) player.release();
            player = null;
            if (projector != null) projector.release();
            projector = null;
        }
    }
}
