package dev.forma.launcher;

import android.app.Activity;
import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Picture;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import android.util.SizeF;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/**
 * Widgets that other apps offer. The real views live behind the page, which shows their picture inside a tile and
 * sends touches back. That way they follow the tile's shape, swipes, and panels like any other content.
 */
final class Widgets {
    static final int BIND = 11, CONFIGURE = 12;
    private static final String TAG = "Forma";
    private static final int HOST = 0x464F;
    private static final long REST = 400;
    private final Set<Integer> seen = new HashSet<>();

    interface Page {
        void call(String js);
    }

    private final Activity activity;
    private final Page page;
    private final FrameLayout layer;
    private final AppWidgetManager manager;
    private final AppWidgetHost host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService encoder = Executors.newSingleThreadExecutor();
    private final Map<Integer, Live> views = new HashMap<>();
    private final Map<Integer, byte[]> pictures = new ConcurrentHashMap<>();
    /** The list crosses processes with images attached, so it is asked for once and shared. */
    private volatile List<AppWidgetProviderInfo> known = Collections.emptyList();
    private int pending = AppWidgetManager.INVALID_APPWIDGET_ID;

    Widgets(Activity activity, FrameLayout layer, Page page) {
        this.activity = activity;
        this.layer = layer;
        this.page = page;
        manager = AppWidgetManager.getInstance(activity);
        host = new AppWidgetHost(activity.getApplicationContext(), HOST) {
            @Override
            protected AppWidgetHostView onCreateView(Context context, int id, AppWidgetProviderInfo info) {
                return new Live(context, id);
            }
        };
    }

    void start() {
        try {
            host.startListening();
        } catch (RuntimeException e) {
            Log.w(TAG, "Widgets cannot update now", e); // One faulty widget must not take the home screen down.
        }
    }

    void stop() {
        try {
            host.stopListening();
        } catch (RuntimeException e) {
            Log.w(TAG, "Widgets did not stop cleanly", e);
        }
    }

    void close() {
        encoder.shutdown();
    }

    byte[] picture(int id) {
        return pictures.get(id);
    }

    /** Every widget the user can add, for the page's viewer. */
    String offered() throws JSONException {
        JSONArray list = new JSONArray();
        known = manager.getInstalledProvidersForProfile(Process.myUserHandle());
        for (AppWidgetProviderInfo info : known) {
            if ((info.widgetCategory & AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN) == 0) continue;
            if ((info.widgetFeatures & AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER) != 0) continue;
            CharSequence about = info.loadDescription(activity);
            list.put(new JSONObject().put("id", info.provider.flattenToString()).put("app", info.provider.getPackageName())
                    .put("name", String.valueOf(info.loadLabel(activity.getPackageManager()))).put("about", about == null ? "" : about.toString())
                    .put("w", across(info)).put("h", down(info)));
        }
        return list.toString();
    }

    /** Size in the four-column cells that widget makers design for. */
    private int across(AppWidgetProviderInfo info) {
        return info.targetCellWidth > 0 ? info.targetCellWidth : Math.max(1, Math.round(info.minWidth / activity.getResources().getDisplayMetrics().density / 80));
    }

    private int down(AppWidgetProviderInfo info) {
        return info.targetCellHeight > 0 ? info.targetCellHeight : Math.max(1, Math.round(info.minHeight / activity.getResources().getDisplayMetrics().density / 90));
    }

    private AppWidgetProviderInfo find(String provider) {
        ComponentName name = ComponentName.unflattenFromString(provider);
        try {
            if (known.isEmpty()) known = manager.getInstalledProvidersForProfile(Process.myUserHandle());
        } catch (RuntimeException e) { // a long widget list can overflow Android's transfer; a missing preview is enough
            Log.w("Forma", "Cannot list widgets", e);
        }
        for (AppWidgetProviderInfo info : known) {
            if (info.provider.equals(name)) return info;
        }
        return null;
    }

    /** What the widget looks like, as its app presents it. Called off the main thread. */
    synchronized byte[] preview(String provider) {
        AppWidgetProviderInfo info = find(provider);
        if (info == null) return null;
        FutureTask<Bitmap> draw = new FutureTask<>(() -> {
            float d = activity.getResources().getDisplayMetrics().density;
            Drawable image = info.loadPreviewImage(activity, 0);
            if (image != null && image.getIntrinsicWidth() > 0) {
                float k = Math.min(1, 700f / Math.max(image.getIntrinsicWidth(), image.getIntrinsicHeight()));
                int w = Math.max(1, Math.round(image.getIntrinsicWidth() * k)), h = Math.max(1, Math.round(image.getIntrinsicHeight() * k));
                Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                image.setBounds(0, 0, w, h);
                image.draw(new Canvas(b));
                return b;
            }
            if (info.previewLayout == 0) return null;
            AppWidgetProviderInfo sample = info.clone();
            sample.initialLayout = info.previewLayout;
            AppWidgetHostView view = new AppWidgetHostView(activity);
            view.setAppWidget(-1, sample);
            view.updateAppWidget(null);
            int w = Math.round(Math.max(info.minWidth, 150 * d)), h = Math.round(Math.max(info.minHeight, 90 * d));
            view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
            view.layout(0, 0, w, h);
            return shoot(view);
        });
        main.post(draw);
        try {
            Bitmap b = draw.get(4, TimeUnit.SECONDS);
            return b == null ? null : png(b);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
            Log.w(TAG, "No preview for " + provider, e);
            return null;
        }
    }

    // ---------- Adding: Android asks the user the first time, and some widgets have their own setup screen

    void add(String provider) {
        AppWidgetProviderInfo info = find(provider);
        if (info == null) {
            page.call("widgetFailed()");
            return;
        }
        pending = host.allocateAppWidgetId();
        if (manager.bindAppWidgetIdIfAllowed(pending, info.getProfile(), info.provider, null)) {
            configure();
            return;
        }
        try {
            activity.startActivityForResult(new Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pending)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider).putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.getProfile()), BIND);
        } catch (ActivityNotFoundException e) {
            cancel();
        }
    }

    boolean result(int request, int result) {
        if (request != BIND && request != CONFIGURE) return false;
        if (pending == AppWidgetManager.INVALID_APPWIDGET_ID) return true;
        if (result != Activity.RESULT_OK) cancel();
        else if (request == BIND) configure();
        else ready();
        return true;
    }

    private void configure() {
        AppWidgetProviderInfo info = manager.getAppWidgetInfo(pending);
        if (info == null) {
            cancel();
            return;
        }
        boolean optional = (info.widgetFeatures & AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL) != 0;
        if (info.configure == null || optional) {
            ready();
            return;
        }
        try {
            host.startAppWidgetConfigureActivityForResult(activity, pending, 0, CONFIGURE, null);
        } catch (ActivityNotFoundException | SecurityException e) {
            Log.w(TAG, "Widget has no usable setup screen", e);
            ready();
        }
    }

    private void ready() {
        AppWidgetProviderInfo info = manager.getAppWidgetInfo(pending);
        String name = info == null ? "" : String.valueOf(info.loadLabel(activity.getPackageManager()));
        page.call("widgetReady(" + pending + "," + JSONObject.quote(name) + (info == null ? "" : "," + across(info) + "," + down(info)) + ")");
        pending = AppWidgetManager.INVALID_APPWIDGET_ID;
    }

    private void cancel() {
        host.deleteAppWidgetId(pending);
        pending = AppWidgetManager.INVALID_APPWIDGET_ID;
        page.call("widgetFailed()");
    }

    /** Ids whose app is still installed. */
    String ids() {
        JSONArray list = new JSONArray();
        // Every allocated one: an app that is updating has no info for a moment, and dropping its tile would delete the widget.
        for (int id : host.getAppWidgetIds()) list.put(id);
        return list.toString();
    }

    /** Lets go of widgets that no tile shows anymore. */
    void keep(String wanted) throws JSONException {
        Set<Integer> keep = new HashSet<>();
        JSONArray list = new JSONArray(wanted);
        for (int i = 0; i < list.length(); i++) keep.add(list.getInt(i));
        for (int id : host.getAppWidgetIds()) {
            if (keep.contains(id) || id == pending) continue;
            Live view = views.remove(id);
            if (view != null) layer.removeView(view);
            pictures.remove(id);
            host.deleteAppWidgetId(id);
        }
    }

    // ---------- Showing

    void size(int id, float w, float h) {
        AppWidgetProviderInfo info = manager.getAppWidgetInfo(id);
        if (info == null || w < 1 || h < 1) return;
        float d = activity.getResources().getDisplayMetrics().density;
        Live view = views.get(id);
        FrameLayout.LayoutParams size = new FrameLayout.LayoutParams(Math.round(w * d), Math.round(h * d));
        if (view == null) {
            view = (Live) host.createView(activity, id, info);
            view.setPadding(0, 0, 0, 0);
            views.put(id, view);
            layer.addView(view, size);
        } else {
            view.setLayoutParams(size);
        }
        view.updateAppWidgetSize(new Bundle(), Collections.singletonList(new SizeF(w, h)));
        view.changed();
    }

    /** The widgets in sight. The others keep their last picture. */
    void seen(String ids) throws JSONException {
        seen.clear();
        JSONArray list = new JSONArray(ids);
        for (int i = 0; i < list.length(); i++) {
            seen.add(list.getInt(i));
            Live view = views.get(list.getInt(i));
            if (view == null || !view.late) continue;
            view.late = false;
            view.changed();
        }
    }

    void touch(int id, int action, float x, float y) {
        Live view = views.get(id);
        if (view == null) return;
        float d = activity.getResources().getDisplayMetrics().density;
        long now = SystemClock.uptimeMillis();
        if (action == MotionEvent.ACTION_DOWN) view.downAt = now;
        MotionEvent event = MotionEvent.obtain(view.downAt, now, action, x * d, y * d, 0);
        view.dispatchTouchEvent(event);
        event.recycle();
    }

    private static Bitmap shoot(View view) {
        // A Picture also accepts the hardware bitmaps that widgets often carry.
        Picture picture = new Picture();
        view.draw(picture.beginRecording(view.getWidth(), view.getHeight()));
        picture.endRecording();
        Bitmap fast = Bitmap.createBitmap(picture, view.getWidth(), view.getHeight(), Bitmap.Config.HARDWARE);
        return fast.copy(Bitmap.Config.ARGB_8888, false);
    }

    private static byte[] png(Bitmap b) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.PNG, 100, bytes);
        return bytes.toByteArray();
    }

    private static boolean scrolls(View view) {
        if (view.getVisibility() != View.VISIBLE) return false;
        if (view.canScrollVertically(1) || view.canScrollVertically(-1)) return true;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) if (scrolls(group.getChildAt(i))) return true;
        }
        return false;
    }

    /** The real widget. Whenever it draws something new, the page gets a fresh picture. */
    private final class Live extends AppWidgetHostView {
        private final int id;
        private final Runnable shot = this::take;
        private long downAt, takenAt;
        private int look;
        private volatile int version;
        private boolean taking, late;

        Live(Context context, int id) {
            super(context);
            this.id = id;
        }

        @Override
        public void onDescendantInvalidated(View child, View target) {
            super.onDescendantInvalidated(child, target);
            if (!taking) changed();
        }

        @Override
        protected void onLayout(boolean moved, int l, int t, int r, int b) {
            super.onLayout(moved, l, t, r, b);
            changed();
        }

        void changed() {
            if (version > 0 && !seen.contains(id)) {
                late = true; // its picture can wait until someone looks
                return;
            }
            if (main.hasCallbacks(shot)) return;
            main.postDelayed(shot, Math.max(60, takenAt + REST - SystemClock.uptimeMillis()));
        }

        private void take() {
            if (getWidth() == 0 || getHeight() == 0 || !isAttachedToWindow() || encoder.isShutdown()) return;
            takenAt = SystemClock.uptimeMillis();
            Bitmap now;
            taking = true;
            try {
                now = shoot(this);
            } catch (RuntimeException e) {
                Log.w(TAG, "Cannot draw widget " + id, e);
                return;
            } finally {
                taking = false;
            }
            boolean list = scrolls(this);
            encoder.execute(() -> {
                try {
                int[] px = new int[now.getWidth() * now.getHeight()];
                now.getPixels(px, 0, now.getWidth(), 0, 0, now.getWidth(), now.getHeight());
                int hash = java.util.Arrays.hashCode(px) * 31 + now.getWidth();
                if (hash == look && version > 0) return;
                look = hash;
                version++;
                pictures.put(id, png(now));
                int shown = version;
                main.post(() -> page.call("widgetChanged(" + id + "," + shown + "," + list + ")"));
                } catch (RuntimeException | OutOfMemoryError e) { // one widget without a picture, not a closed launcher
                    Log.w(TAG, "Cannot picture widget " + id, e);
                }
            });
        }
    }
}
