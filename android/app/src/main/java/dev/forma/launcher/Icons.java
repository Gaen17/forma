package dev.forma.launcher;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;

import java.io.ByteArrayOutputStream;
import java.util.HashMap;
import java.util.Map;

/** Turns app icons into white glyphs that the page tints with the wallpaper color. */
final class Icons {
    /** Change it when the drawing changes, so kept icons are made again. */
    static final String VERSION = "1";
    private static final int SIZE = 144;

    private Icons() {
    }

    static byte[] png(Drawable icon, boolean glyph) {
        Bitmap out = glyph ? glyph(icon) : draw(icon, 0);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        out.compress(Bitmap.CompressFormat.PNG, 100, bytes);
        return bytes.toByteArray();
    }

    private static Bitmap draw(Drawable d, int bleed) {
        Bitmap b = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        Rect old = d.copyBounds();
        d.setBounds(-bleed, -bleed, SIZE + bleed, SIZE + bleed);
        d.draw(new Canvas(b));
        d.setBounds(old);
        return b;
    }

    /** Tries the cleanest source first and moves on when it gives an empty or solid shape. */
    private static Bitmap glyph(Drawable icon) {
        // Adaptive layers are 108dp for a visible 72dp, so a quarter of the size bleeds out on each side.
        if (icon instanceof AdaptiveIconDrawable) {
            AdaptiveIconDrawable adaptive = (AdaptiveIconDrawable) icon;
            Drawable mono = adaptive.getMonochrome(), front = adaptive.getForeground(), back = adaptive.getBackground();
            if (mono != null) {
                Bitmap shape = fit(pixels(mono, SIZE / 4));
                if (readable(shape)) return shape;
            }
            if (front != null && back != null) {
                int[] px = pixels(front, SIZE / 4);
                if (coverage(px) < .8f) {
                    keepContrast(px, common(pixels(back, SIZE / 4)));
                    Bitmap shape = fit(px);
                    if (readable(shape)) return shape;
                }
            }
        }
        int[] px = pixels(icon, 0);
        keepContrast(px, common(px));
        Bitmap shape = fit(px);
        return readable(shape) ? shape : fit(pixels(icon, 0));
    }

    private static int[] pixels(Drawable d, int bleed) {
        int[] px = new int[SIZE * SIZE];
        draw(d, bleed).getPixels(px, 0, SIZE, 0, 0, SIZE, SIZE);
        return px;
    }

    private static boolean readable(Bitmap shape) {
        int[] px = new int[SIZE * SIZE];
        shape.getPixels(px, 0, SIZE, 0, 0, SIZE, SIZE);
        float filled = coverage(px);
        return filled > .03f && filled < .93f;
    }

    private static float coverage(int[] px) {
        int n = 0;
        for (int p : px) if (Color.alpha(p) > 128) n++;
        return n / (float) px.length;
    }

    /** Most frequent opaque color, in coarse steps. */
    private static int common(int[] px) {
        Map<Integer, Integer> count = new HashMap<>();
        int best = Color.WHITE, most = 0;
        for (int p : px) {
            if (Color.alpha(p) < 200) continue;
            int n = count.merge(p & 0xF0F0F0, 1, Integer::sum);
            if (n > most) {
                most = n;
                best = p;
            }
        }
        return best;
    }

    /** What stands out from the icon's own background becomes opaque; the background disappears. */
    private static void keepContrast(int[] px, int plate) {
        double[] far = new double[px.length];
        double max = 0;
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            if (Color.alpha(p) < 40) continue;
            far[i] = Math.hypot(Math.hypot(Color.red(p) - Color.red(plate), Color.green(p) - Color.green(plate)), Color.blue(p) - Color.blue(plate));
            max = Math.max(max, far[i]);
        }
        if (max < 24) return; // Single-color icon: its shape alone is the glyph.
        for (int i = 0; i < px.length; i++) {
            px[i] = Color.argb((int) (Color.alpha(px[i]) * Math.max(0, Math.min(1, (far[i] / max - .16) * 2.6))), 255, 255, 255);
        }
    }

    /** Crops to the visible shape so every glyph has the same optical size. */
    private static Bitmap fit(int[] px) {
        int left = SIZE, top = SIZE, right = -1, bottom = -1;
        for (int i = 0; i < px.length; i++) {
            int a = Color.alpha(px[i]), x = i % SIZE, y = i / SIZE;
            px[i] = Color.argb(a, 255, 255, 255);
            if (a < 60) continue;
            left = Math.min(left, x);
            right = Math.max(right, x);
            top = Math.min(top, y);
            bottom = Math.max(bottom, y);
        }
        Bitmap shape = Bitmap.createBitmap(px, SIZE, SIZE, Bitmap.Config.ARGB_8888);
        if (right < left) return shape;
        int side = Math.max(right - left, bottom - top) + 1;
        Bitmap out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        float k = (float) SIZE / side, w = (right - left + 1) * k, h = (bottom - top + 1) * k;
        Rect to = new Rect(Math.round((SIZE - w) / 2), Math.round((SIZE - h) / 2), Math.round((SIZE + w) / 2), Math.round((SIZE + h) / 2));
        android.graphics.Paint smooth = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG);
        new Canvas(out).drawBitmap(shape, new Rect(left, top, right + 1, bottom + 1), to, smooth);
        return out;
    }
}
