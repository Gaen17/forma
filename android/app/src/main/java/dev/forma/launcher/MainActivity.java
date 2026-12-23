package dev.forma.launcher;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.ActivityOptions;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.WallpaperManager;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.audiofx.Visualizer;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.SystemClock;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.UserHandle;
import android.provider.AlarmClock;
import android.provider.Settings;
import android.util.Base64;
import android.util.Log;
import android.view.KeyEvent;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Arrays;
import java.util.Map;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/** Hosts the launcher page and gives it what a page cannot reach: apps, icons, battery, music, and files. */
public class MainActivity extends Activity {
    private static final String TAG = "Forma";
    private static final String ORIGIN = "https://forma.local/";
    private static final int PICK = 1, SAVE = 2;

    private final Handler main = new Handler(Looper.getMainLooper());
    private WebView web;
    private Widgets widgets;
    private LauncherApps launcher;
    private AudioManager audio;
    private CameraManager camera;
    private MediaSessionManager sessions;
    private final List<MediaController> players = new ArrayList<>();
    private MediaController player;
    private ComponentName musicAccess;
    private ValueCallback<Uri[]> picking;
    private String saving, flashId;
    private boolean ready, torch, sounding, resumed, through;
    private Visualizer ear;
    private volatile byte[] art;
    private int artVersion;
    private String artOf = "", told = "";
    private int battery = -1;
    private boolean charging;

    @Override
    @SuppressLint("SetJavaScriptEnabled")
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        launcher = getSystemService(LauncherApps.class);
        audio = getSystemService(AudioManager.class);
        camera = getSystemService(CameraManager.class);
        sessions = getSystemService(MediaSessionManager.class);
        musicAccess = new ComponentName(this, MusicAccess.class);
        flashId = findFlash();
        getWindow().setDecorFitsSystemWindows(false);
        // Android decides once, when the window is made, whether to clear it before each frame. Turned see-through later,
        // it would keep every old frame on screen. The background color keeps it opaque until a video needs otherwise.
        getWindow().setFormat(PixelFormat.TRANSLUCENT);

        if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) WebView.setWebContentsDebuggingEnabled(true);
        web = new WebView(this) {
            @Override
            public void setKeepScreenOn(boolean on) {
                // A playing wallpaper video would otherwise keep the screen from ever turning off.
                super.setKeepScreenOn(false);
            }
        };
        web.setBackgroundColor(getColor(R.color.night));
        web.setOverScrollMode(WebView.OVER_SCROLL_NEVER);
        web.setVerticalScrollBarEnabled(false);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setMediaPlaybackRequiresUserGesture(false);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.getSettings().setTextZoom(100);
        web.addJavascriptInterface(new Bridge(), "Native");
        web.setWebViewClient(new Page());
        web.setWebChromeClient(new Picker());
        web.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars()), keys = insets.getInsets(WindowInsets.Type.ime());
            Insets camera = insets.getInsets(WindowInsets.Type.displayCutout()); // still there when the status bar is hidden
            Insets home = insets.getInsets(WindowInsets.Type.mandatorySystemGestures());
            float d = getResources().getDisplayMetrics().density;
            v.setTag(new float[]{Math.max(bars.top, camera.top) / d, bars.bottom / d, keys.bottom / d, home.bottom / d});
            pushInsets();
            return WindowInsets.CONSUMED;
        });
        // Keep "back" out of the bottom corners, where the letter dial lives. Android allows 200dp per edge.
        web.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int keep = Math.round(200 * getResources().getDisplayMetrics().density);
            v.setSystemGestureExclusionRects(Collections.singletonList(new Rect(0, b - t - keep, r - l, b - t)));
        });
        FrameLayout behind = new FrameLayout(this), root = new FrameLayout(this);
        widgets = new Widgets(this, behind, this::js);
        behind.setTranslationX(100_000); // the page shows pictures of these views; they must not show through it
        beat = new Beat(this, here -> js("beatHere(" + here + ")"));
        root.addView(beat); // behind the page, over the wallpaper
        root.addView(behind);
        root.addView(web);
        setContentView(root);
        launcher.registerCallback(packages, main);
        FormaWallpaper.follow(() -> js("wallpaperMoved()"));
        FormaWallpaper.prepare(this);
        web.loadUrl(ORIGIN + "index.html");
    }

    @Override
    protected void onStart() {
        super.onStart();
        registerReceiver(system, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        IntentFilter changes = new IntentFilter(AudioManager.RINGER_MODE_CHANGED_ACTION);
        changes.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
        registerReceiver(system, changes);
        camera.registerTorchCallback(light, main);
        followMusic();
        widgets.start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        watch();
        web.onResume();
        push();
    }

    @Override
    protected void onPause() {
        web.onPause();
        super.onPause();
        resumed = false;
        watch();
        listen();
    }

    @Override
    protected void onStop() {
        widgets.stop();
        unregisterReceiver(system);
        camera.unregisterTorchCallback(light);
        sessions.removeOnActiveSessionsChangedListener(sessionsChanged);
        follow(null);
        player = null;
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        launcher.unregisterCallback(packages);
        FormaWallpaper.follow(null);
        widgets.close();
        web.destroy();
        super.onDestroy();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent.hasCategory(Intent.CATEGORY_HOME)) js("phoneHome()");
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        js("phoneBack()"); // A home screen has nothing behind it.
    }

    // ---------- Page

    private void js(String call) {
        if (ready) web.evaluateJavascript(call, null);
    }

    private final class Page extends WebViewClient {
        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            if (!"forma.local".equals(uri.getHost())) return null;
            List<String> path = uri.getPathSegments();
            try {
                if (path.size() == 1 && path.get(0).equals("index.html")) return answer("text/html", getAssets().open("index.html"));
                if (path.size() == 2 && path.get(0).equals("art") && art != null) return answer("image/png", new ByteArrayInputStream(art));
                if (path.size() == 3 && path.get(0).equals("widget")) {
                    byte[] png = widgets.picture(Integer.parseInt(path.get(1)));
                    if (png != null) return answer("image/png", new ByteArrayInputStream(png));
                }
                if (path.size() == 3 && path.get(0).equals("preview")) {
                    byte[] png = kept("preview" + path.get(1) + path.get(2), () -> widgets.preview(path.get(1)));
                    if (png != null) return answer("image/png", new ByteArrayInputStream(png));
                }
                if (path.size() == 4 && path.get(0).equals("icon")) {
                    byte[] png = icon(path.get(2), path.get(3), path.get(1).equals("glyph"));
                    if (png != null) {
                        WebResourceResponse answer = answer("image/png", new ByteArrayInputStream(png));
                        answer.setResponseHeaders(Collections.singletonMap("Cache-Control", "max-age=31536000, immutable"));
                        return answer;
                    }
                }
            } catch (IOException | RuntimeException e) {
                // A picture that cannot be made, for any reason, must never close the home screen.
                Log.e(TAG, "Cannot serve " + uri, e);
            }
            return new WebResourceResponse("text/plain", "utf-8", 404, "Not found", Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
        }

        private WebResourceResponse answer(String type, InputStream body) {
            return new WebResourceResponse(type, "utf-8", body);
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            return true; // The bridge must never be reachable from another page.
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            ready = true;
            js("wallpaperMoved()"); // it may have started while the page was loading
            told = "";
            pushInsets();
            push();
        }

        @Override
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            Log.w(TAG, "Page process ended, crashed: " + detail.didCrash());
            ready = false;
            recreate();
            return true;
        }
    }

    private final class Picker extends WebChromeClient {
        @Override
        public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
            if (picking != null) picking.onReceiveValue(null);
            picking = callback;
            Intent pick = new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
            boolean design = String.join(",", params.getAcceptTypes()).contains("json");
            // File managers often label JSON as plain bytes, so designs are not filtered; the page validates them.
            if (!design) pick.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
            try {
                startActivityForResult(pick, PICK);
            } catch (ActivityNotFoundException e) {
                picking = null;
                return false;
            }
            return true;
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (widgets.result(request, result)) return;
        Uri uri = result == RESULT_OK && data != null ? data.getData() : null;
        if (request == PICK && picking != null) {
            picking.onReceiveValue(uri == null ? null : new Uri[]{uri});
            picking = null;
        }
        if (request == SAVE && saving != null) {
            String design = saving;
            saving = null;
            if (uri == null) return;
            try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                out.write(design.getBytes(StandardCharsets.UTF_8));
                say("Diseño guardado");
            } catch (IOException | RuntimeException e) {
                Log.e(TAG, "Cannot save design", e);
                say("No se pudo guardar el diseño. Prueba en otra carpeta.");
            }
        }
    }

    /** Runs a page request on the main thread. Another app's widget or a just removed app must not close the home screen. */
    private void safely(Runnable job) {
        main.post(() -> {
            try {
                job.run();
            } catch (RuntimeException e) {
                Log.w(TAG, "Request failed", e);
            }
        });
    }

    private void say(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    // ---------- Phone state

    private void pushInsets() {
        float[] i = (float[]) web.getTag();
        if (i != null) js("phoneInsets(" + i[0] + "," + i[1] + "," + i[2] + "," + i[3] + ")");
    }

    private void push() {
        JSONObject s = new JSONObject();
        try {
            s.put("battery", battery).put("charging", charging);
            s.put("wifi", getSystemService(WifiManager.class).isWifiEnabled());
            s.put("bluetooth", Settings.Global.getInt(getContentResolver(), Settings.Global.BLUETOOTH_ON, 0) == 1);
            s.put("torch", torch).put("silent", audio.getRingerMode() != AudioManager.RINGER_MODE_NORMAL);
            player = loudest();
            s.put("musicAccess", canFollowMusic());
            s.put("player", player == null ? "" : player.getPackageName());
            s.put("playerIsBrowser", player != null && isBrowser(player.getPackageName()));
            MediaMetadata song = player == null ? null : player.getMetadata();
            PlaybackState play = player == null ? null : player.getPlaybackState();
            s.put("title", song == null ? "" : text(song, MediaMetadata.METADATA_KEY_TITLE));
            s.put("artist", song == null ? "" : text(song, MediaMetadata.METADATA_KEY_ARTIST));
            sounding = play == null ? audio.isMusicActive() : play.getState() == PlaybackState.STATE_PLAYING;
            s.put("playing", sounding);
            s.put("art", cover(song));
            s.put("hears", canHear());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        // Players report their position several times a second: only real news reaches the page.
        String news = s.toString();
        if (ready && !news.equals(told)) {
            told = news;
            js("phoneState(" + news + ")");
        }
        listen();
    }

    /** Keeps the current cover ready for the page and returns its number, or 0 when the song has none. */
    private int cover(MediaMetadata song) {
        Bitmap image = null;
        if (song != null) for (String key : new String[]{MediaMetadata.METADATA_KEY_ALBUM_ART, MediaMetadata.METADATA_KEY_ART, MediaMetadata.METADATA_KEY_DISPLAY_ICON}) {
            image = song.getBitmap(key);
            if (image != null) break;
        }
        if (image == null) {
            artOf = "";
            art = null;
            return 0;
        }
        // Android hands over a fresh copy of the same picture every time, so only its content tells whether it changed.
        int[] px = new int[144];
        Bitmap tiny = Bitmap.createScaledBitmap(image, 12, 12, true).copy(Bitmap.Config.ARGB_8888, false);
        tiny.getPixels(px, 0, 12, 0, 0, 12, 12);
        String now = text(song, MediaMetadata.METADATA_KEY_TITLE) + "|" + java.util.Arrays.hashCode(px);
        if (now.equals(artOf)) return artVersion;
        artOf = now;
        int side = 256;
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        Bitmap.createScaledBitmap(image, side, Math.max(1, side * image.getHeight() / Math.max(1, image.getWidth())), true).compress(Bitmap.CompressFormat.PNG, 100, bytes);
        art = bytes.toByteArray();
        int least = Math.min(image.getWidth(), image.getHeight());
        Bitmap soft = image.getConfig() == Bitmap.Config.HARDWARE ? image.copy(Bitmap.Config.ARGB_8888, false) : image;
        picture = Bitmap.createScaledBitmap(Bitmap.createBitmap(soft, (soft.getWidth() - least) / 2, (soft.getHeight() - least) / 2, least, least), 72, 72, true).copy(Bitmap.Config.ARGB_8888, false);
        return ++artVersion;
    }

    // ---------- One video: Android's wallpaper plays it and this window lets it through

    /** Pictures for the glass by their colors. A video repeats, so each one is made once. */
    private final Map<Integer, String> glass = new LinkedHashMap<>(16, .75f, true) {
        @Override
        protected boolean removeEldestEntry(Entry<Integer, String> oldest) {
            return size() > 64;
        }
    };

    private void watch() {
        FormaWallpaper.watch(through && resumed ? colors -> js(glass.computeIfAbsent(Arrays.hashCode(colors), key -> {
            Bitmap soft = Bitmap.createScaledBitmap(Bitmap.createBitmap(colors, Scenes.ACROSS, Scenes.DOWN, Bitmap.Config.ARGB_8888), 36, 78, true);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            soft.compress(Bitmap.CompressFormat.JPEG, 82, bytes);
            return "seen('data:image/jpeg;base64," + Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP) + "')";
        })) : null);
    }

    // ---------- Sound: loudness by pitch of what the phone is playing, only while the home screen shows a song

    private boolean canHear() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private Beat beat;
    private boolean musicSeen = true;
    private Bitmap picture; // the cover, small and square, for the native drawing

    private void listen() {
        boolean want = sounding && resumed && musicSeen && canHear();
        if (want == (ear != null)) return;
        if (!want) {
            ear.release();
            ear = null;
            return;
        }
        try {
            ear = new Visualizer(0); // 0 is the mix the phone plays, never the microphone
            ear.setEnabled(false);
            ear.setCaptureSize(Math.min(1024, Visualizer.getCaptureSizeRange()[1]));
            ear.setScalingMode(Visualizer.SCALING_MODE_NORMALIZED);
            ear.setDataCaptureListener(new Visualizer.OnDataCaptureListener() {
                @Override
                public void onWaveFormDataCapture(Visualizer v, byte[] wave, int rate) {
                }

                @Override
                public void onFftDataCapture(Visualizer v, byte[] fft, int rate) {
                    float[] levels = bands(fft);
                    float most = 0;
                    for (float level : levels) most = Math.max(most, level);
                    if (most < .02f) return;
                    if (beat.placed()) beat.hear(levels);
                    else js("sound(" + Arrays.toString(levels) + ")");
                }
            }, Math.min(15_000, Visualizer.getMaxCaptureRate()), false, true); // in thousandths per second, about as often as the page draws
            ear.setEnabled(true);
        } catch (RuntimeException e) {
            Log.w(TAG, "Cannot follow the sound", e); // Some phones refuse it; the drawings keep their own rhythm.
            if (ear != null) ear.release();
            ear = null;
        }
    }

    /** Sixteen levels from 0 to 1, spaced the way ears hear pitch. */
    static float[] bands(byte[] fft) {
        int bins = fft.length / 2;
        float[] out = new float[16];
        for (int i = 0; i < out.length; i++) {
            int from = (int) Math.pow(bins * .7, i / (double) out.length), to = Math.max(from + 1, (int) Math.pow(bins * .7, (i + 1) / (double) out.length));
            double peak = 0;
            for (int k = Math.max(1, from); k <= to && k < bins; k++) peak = Math.max(peak, Math.hypot(fft[2 * k], fft[2 * k + 1]));
            double level = Math.min(1, Math.log10(1 + peak * (1 + i * .12)) / 2.1);
            out[i] = Math.round(level * level * 100) / 100f;
        }
        return out;
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] names, int[] results) {
        super.onRequestPermissionsResult(request, names, results);
        push();
    }

    private static String text(MediaMetadata song, String key) {
        String value = song.getString(key);
        return value == null ? "" : value;
    }

    private final BroadcastReceiver system = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_BATTERY_CHANGED.equals(intent.getAction())) {
                battery = 100 * intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) / Math.max(1, intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100));
                charging = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
            }
            push();
        }
    };

    private final CameraManager.TorchCallback light = new CameraManager.TorchCallback() {
        @Override
        public void onTorchModeChanged(String id, boolean enabled) {
            if (!id.equals(flashId)) return;
            torch = enabled;
            push();
        }
    };

    private String findFlash() {
        try {
            for (String id : camera.getCameraIdList()) {
                if (Boolean.TRUE.equals(camera.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE))) return id;
            }
        } catch (CameraAccessException e) {
            Log.w(TAG, "No camera service", e);
        }
        return null;
    }

    // ---------- Music

    private boolean canFollowMusic() {
        return getSystemService(NotificationManager.class).isNotificationListenerAccessGranted(musicAccess);
    }

    private final MediaSessionManager.OnActiveSessionsChangedListener sessionsChanged = list -> {
        follow(list);
        push();
    };

    private final MediaController.Callback song = new MediaController.Callback() {
        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            soon();
        }

        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            soon();
        }
    };

    private final Runnable news = this::push;

    /** Players report several times a second and reading the song is costly: at most five reads a second. */
    private void soon() {
        if (!main.hasCallbacks(news)) main.postDelayed(news, 200);
    }

    private void followMusic() {
        if (!canFollowMusic()) return;
        try {
            sessions.addOnActiveSessionsChangedListener(sessionsChanged, musicAccess);
            follow(sessions.getActiveSessions(musicAccess));
        } catch (SecurityException e) { // access revoked between the check and the call
            Log.w(TAG, "Cannot follow music", e);
        }
    }

    private void follow(List<MediaController> next) {
        for (MediaController old : players) old.unregisterCallback(song);
        players.clear();
        if (next != null) players.addAll(next);
        for (MediaController one : players) one.registerCallback(song, main);
    }

    /** The app that is sounding; if none is, one that is paused and can go on. */
    private MediaController loudest() {
        // What this phone plays comes before what it only controls, such as a computer through KDE Connect.
        MediaController remote = null, paused = null;
        for (MediaController one : players) {
            PlaybackState state = one.getPlaybackState();
            if (state == null) continue;
            if (state.getState() == PlaybackState.STATE_PLAYING || state.getState() == PlaybackState.STATE_BUFFERING) {
                MediaController.PlaybackInfo info = one.getPlaybackInfo();
                if (info == null || info.getPlaybackType() == MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL) return one;
                if (remote == null) remote = one;
            }
            if (paused == null && state.getState() == PlaybackState.STATE_PAUSED) paused = one;
        }
        return remote != null ? remote : paused;
    }

    private final Map<String, Boolean> browsers = new HashMap<>();

    private boolean isBrowser(String name) {
        return browsers.computeIfAbsent(name, this::opensAnyPage);
    }

    private boolean opensAnyPage(String name) {
        Intent page = new Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(name);
        ResolveInfo found = getPackageManager().resolveActivity(page, 0);
        if (found == null) return false;
        // Music apps may open their own site's links; only a browser opens any page.
        // A selector intent cannot take a package: setPackage throws and closes the launcher on every resume.
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER).setPackage(name);
        return getPackageManager().resolveActivity(main, 0) != null || name.equals(defaultFor(page.cloneFilter()));
    }

    /** The package the user set for an intent, or null while Android would ask which one to use. */
    private String defaultFor(Intent intent) {
        ResolveInfo found = getPackageManager().resolveActivity(intent.setPackage(null), PackageManager.MATCH_DEFAULT_ONLY);
        return found == null || found.activityInfo.packageName.equals("android") ? null : found.activityInfo.packageName;
    }

    // ---------- Apps

    private LauncherActivityInfo find(String id) {
        ComponentName name = ComponentName.unflattenFromString(id);
        if (name == null) return null;
        for (LauncherActivityInfo app : launcher.getActivityList(name.getPackageName(), Process.myUserHandle())) {
            if (app.getComponentName().equals(name)) return app;
        }
        return null;
    }

    private byte[] icon(String id, String version, boolean glyph) throws IOException {
        return kept(Icons.VERSION + glyph + id + version, () -> {
            LauncherActivityInfo app = find(id);
            return app == null ? null : Icons.png(app.getIcon(0), glyph);
        });
    }

    /** Drawing icons and previews is slow, so each one stays on disk until its app updates and its key changes. */
    private byte[] kept(String key, Supplier<byte[]> draw) throws IOException {
        Path file = getCacheDir().toPath().resolve("icons").resolve(UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)) + ".png");
        if (Files.exists(file)) return Files.readAllBytes(file);
        byte[] png = draw.get();
        if (png == null) return null;
        try {
            Files.createDirectories(file.getParent());
            Path part = Files.createTempFile(file.getParent(), "icon", null);
            Files.write(part, png);
            Files.move(part, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Log.w(TAG, "Cannot keep picture", e); // Storage may be full; the picture itself is fine.
        }
        return png;
    }

    private final LauncherApps.Callback packages = new LauncherApps.Callback() {
        @Override
        public void onPackageRemoved(String name, UserHandle user) {
            js("phoneApps()");
        }

        @Override
        public void onPackageAdded(String name, UserHandle user) {
            js("phoneApps()");
        }

        @Override
        public void onPackageChanged(String name, UserHandle user) {
            js("phoneApps()");
        }

        @Override
        public void onPackagesAvailable(String[] names, UserHandle user, boolean replacing) {
            js("phoneApps()");
        }

        @Override
        public void onPackagesUnavailable(String[] names, UserHandle user, boolean replacing) {
            // An update in progress comes back in a moment: do not empty the user's tiles.
        }
    };

    private void open(Intent intent) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException | SecurityException e) {
            js("clearFill()");
            say("Este ajuste no está disponible en tu celular.");
        }
    }

    /** Called by the page, off the main thread. */
    private final class Bridge {
        @JavascriptInterface
        public String apps() {
            JSONArray list = new JSONArray();
            try {
                for (LauncherActivityInfo app : launcher.getActivityList(null, Process.myUserHandle())) {
                    if (app.getComponentName().getPackageName().equals(getPackageName())) continue;
                    list.put(new JSONObject().put("id", app.getComponentName().flattenToString()).put("name", app.getLabel().toString())
                            .put("music", app.getApplicationInfo().category == ApplicationInfo.CATEGORY_AUDIO)
                            // The install path changes with every update, which refreshes the icon.
                            .put("v", Integer.toHexString(String.valueOf(app.getApplicationInfo().sourceDir).hashCode())));
                }
            } catch (JSONException e) {
                throw new IllegalStateException(e);
            }
            return list.toString();
        }

        /** The design shipped with the app, or empty when there is none. */
        @JavascriptInterface
        public String design() {
            try (InputStream in = getAssets().open("forma-s24fe.json")) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                return "";
            }
        }

        /**
         * The page has already filled the screen with the app's plate, so the system adds no motion of its own.
         * A plain intent is used because LauncherApps offers no way to turn the system animation off.
         */
        @JavascriptInterface
        public void open(String id) {
            main.post(() -> {
                LauncherActivityInfo app = find(id);
                if (app == null) {
                    say("Esta app ya no está instalada.");
                    js("clearFill();phoneApps()");
                    return;
                }
                Intent start = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(app.getComponentName())
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED | Intent.FLAG_ACTIVITY_NO_ANIMATION);
                try {
                    startActivity(start);
                } catch (ActivityNotFoundException | SecurityException e) {
                    Log.w(TAG, "Cannot open " + id, e);
                    js("clearFill()");
                    say("No se pudo abrir esta app.");
                }
            });
        }

        @JavascriptInterface
        public void info(String id) {
            safely(() -> {
                ComponentName name = ComponentName.unflattenFromString(id);
                if (name != null) launcher.startAppDetailsActivity(name, Process.myUserHandle(), null, null);
            });
        }

        @JavascriptInterface
        public String widgets() {
            try {
                return widgets.offered();
            } catch (JSONException e) {
                throw new IllegalStateException(e);
            }
        }

        @JavascriptInterface
        public String widgetIds() {
            return widgets.ids();
        }

        @JavascriptInterface
        public void addWidget(String provider) {
            safely(() -> widgets.add(provider));
        }

        @JavascriptInterface
        public void keepWidgets(String ids) {
            safely(() -> {
                try {
                    widgets.keep(ids);
                } catch (JSONException e) {
                    Log.w(TAG, "Bad widget list", e);
                }
            });
        }

        @JavascriptInterface
        public void sizeWidget(int id, float w, float h) {
            safely(() -> widgets.size(id, w, h));
        }

        @JavascriptInterface
        public void widgetsSeen(String ids) {
            safely(() -> {
                try {
                    widgets.seen(ids);
                } catch (JSONException e) {
                    Log.w(TAG, "Bad widget list", e);
                }
            });
        }

        @JavascriptInterface
        public void touchWidget(int id, int action, float x, float y) {
            safely(() -> widgets.touch(id, action, x, y));
        }

        @JavascriptInterface
        public void playPause() {
            main.post(() -> {
                audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
                audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
                main.postDelayed(MainActivity.this::push, 600);
            });
        }

        /** Packages the user opens by default for each job; the page falls back to well-known apps. */
        @JavascriptInterface
        public String defaults() {
            try {
                return new JSONObject()
                        .put("clock", defaultFor(new Intent(AlarmClock.ACTION_SHOW_ALARMS)))
                        .put("calendar", defaultFor(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR)))
                        .put("browser", defaultFor(new Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)))
                        .toString();
            } catch (JSONException e) {
                throw new IllegalStateException(e);
            }
        }

        /** Opens the screen the playing app offers for its session; for a browser, the tab with the song. */
        @JavascriptInterface
        public void openPlayer() {
            main.post(() -> {
                MediaController now = player;
                PendingIntent screen = now == null ? null : now.getSessionActivity();
                try {
                    if (screen == null) throw new PendingIntent.CanceledException();
                    ActivityOptions allow = ActivityOptions.makeBasic();
                    if (Build.VERSION.SDK_INT >= 34) allow.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                    screen.send(MainActivity.this, 0, null, null, null, null, allow.toBundle());
                } catch (PendingIntent.CanceledException e) {
                    Intent start = now == null ? null : getPackageManager().getLaunchIntentForPackage(now.getPackageName());
                    if (start == null) js("clearFill()");
                    else MainActivity.this.open(start.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION));
                }
            });
        }

        @JavascriptInterface
        public void batterySettings() {
            main.post(() -> MainActivity.this.open(new Intent(Intent.ACTION_POWER_USAGE_SUMMARY).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)));
        }

        @JavascriptInterface
        public void askSound() {
            main.post(() -> requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 21));
        }

        @JavascriptInterface
        public void askMusicAccess() {
            main.post(() -> MainActivity.this.open(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, musicAccess.flattenToString())));
        }

        /** Android lets apps switch the light and the ringer; Wi-Fi and Bluetooth open their system panel. */
        @JavascriptInterface
        public void toggle(String what) {
            main.post(() -> {
                switch (what) {
                    case "wifi":
                        MainActivity.this.open(new Intent(Settings.Panel.ACTION_WIFI));
                        break;
                    case "bluetooth":
                        MainActivity.this.open(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
                        break;
                    case "torch":
                        try {
                            if (flashId != null) camera.setTorchMode(flashId, !torch);
                        } catch (CameraAccessException | IllegalArgumentException e) {
                            say("Otra app está usando la cámara.");
                        }
                        break;
                    case "silent":
                        try {
                            audio.setRingerMode(audio.getRingerMode() == AudioManager.RINGER_MODE_NORMAL ? AudioManager.RINGER_MODE_VIBRATE : AudioManager.RINGER_MODE_NORMAL);
                        } catch (SecurityException e) {
                            MainActivity.this.open(new Intent(Settings.ACTION_SOUND_SETTINGS)); // Do Not Disturb is on.
                        }
                        break;
                    default:
                        break;
                }
            });
        }

        @JavascriptInterface
        public void save(String design) {
            main.post(() -> {
                saving = design;
                try {
                    startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("application/json").putExtra(Intent.EXTRA_TITLE, "forma-s24fe.json"), SAVE);
                } catch (ActivityNotFoundException e) {
                    saving = null;
                    say("No hay una app de archivos para guardar el diseño.");
                }
            });
        }

        /** Whether the user has chosen Forma as the phone's wallpaper. */
        @JavascriptInterface
        public boolean wallpaperOn() {
            return FormaWallpaper.active(MainActivity.this);
        }

        /** Chosen, but Android did not start it, as can happen after an update. */
        @JavascriptInterface
        public boolean wallpaperStopped() {
            return FormaWallpaper.chosen(MainActivity.this) && !FormaWallpaper.active(MainActivity.this);
        }

        /** Opens Android's own preview, where the user decides whether to replace the current wallpaper. */
        @JavascriptInterface
        public void chooseWallpaper() {
            main.post(() -> MainActivity.this.open(new Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                    .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, new ComponentName(MainActivity.this, FormaWallpaper.class))));
        }

        /** Receives the still image or the video in pieces; the new file takes over once it is whole. */
        @JavascriptInterface
        public boolean wallpaperPart(boolean video, String base64, boolean first, boolean last) {
            java.io.File file = video ? FormaWallpaper.film(MainActivity.this) : FormaWallpaper.still(MainActivity.this), part = new java.io.File(file.getPath() + ".part");
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(part, !first)) {
                out.write(Base64.decode(base64, Base64.DEFAULT));
            } catch (IOException e) {
                Log.e(TAG, "Cannot keep wallpaper", e);
                return false;
            }
            return !last || FormaWallpaper.replace(MainActivity.this, part, video);
        }

        /** All pieces are in. Without a video, the still image is the wallpaper. */
        @JavascriptInterface
        public void wallpaperDone(boolean video) {
            if (!video && FormaWallpaper.film(MainActivity.this).exists() && !FormaWallpaper.film(MainActivity.this).delete()) Log.w(TAG, "Old wallpaper video stays");
            main.post(FormaWallpaper::refresh);
            FormaWallpaper.prepare(MainActivity.this);
        }

        /** Where Android may draw the music itself, in page pixels; no width when it may not. */
        @JavascriptInterface
        public void music(float x, float y, float w, float h, String look, int color, float a, float b, float c, boolean cover) {
            safely(() -> {
                float d = getResources().getDisplayMetrics().density;
                beat.place(Math.round(x * d), Math.round(y * d), Math.round(w * d), Math.round(h * d), look, color, a, b, c, d, cover ? picture : null);
            });
        }

        /** Whether a music drawing is in sight. Without one, nothing listens. */
        @JavascriptInterface
        public void musicSeen(boolean on) {
            main.post(() -> {
                musicSeen = on;
                listen();
            });
        }

        /** Shows Android's wallpaper behind the page, or an opaque window. */
        @JavascriptInterface
        public void seeThrough(boolean on) {
            main.post(() -> {
                through = on;
                if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER);
                else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER);
                getWindow().setBackgroundDrawable(new ColorDrawable(on ? Color.TRANSPARENT : getColor(R.color.night)));
                web.setBackgroundColor(on ? Color.TRANSPARENT : getColor(R.color.night));
                watch();
            });
        }

        @JavascriptInterface
        public void wallpaperAt(float seconds) {
            FormaWallpaper.at(seconds);
        }

        /** Dark icons for light wallpapers. Android can only hide the whole status bar, not just its clock. */
        @JavascriptInterface
        public void bars(boolean darkIcons, boolean show) {
            main.post(() -> {
                WindowInsetsController bars = getWindow().getInsetsController();
                bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                if (show) bars.show(WindowInsets.Type.statusBars());
                else bars.hide(WindowInsets.Type.statusBars());
                int flag = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                bars.setSystemBarsAppearance(darkIcons ? flag : 0, flag);
            });
        }
    }
}
