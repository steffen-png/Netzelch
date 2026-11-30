package de.netzelch.screenshot;

import android.accessibilityservice.AccessibilityService;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.hardware.HardwareBuffer;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.MediaStore;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ImageView;
import android.widget.Toast;

import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Bedienungshilfe, die einen schwebenden Kamera-Knopf anzeigt.
 * Tippen: Screenshot speichern · Ziehen: verschieben · Lange drücken: App öffnen.
 * Ist eine Trainingsapp gewählt, erscheint der Knopf nur, solange diese App vorn ist.
 */
public class ShotService extends AccessibilityService
        implements SharedPreferences.OnSharedPreferenceChangeListener {

    static final String PREFS = "settings";
    static final String KEY_ENABLED = "enabled";
    static final String KEY_TARGET = "target";
    static final String KEY_X = "x";
    static final String KEY_Y = "y";
    static final String FOLDER = Environment.DIRECTORY_PICTURES + "/Trainingsapp/";

    private static final int SIZE_DP = 56;
    private static final int IDLE = Color.argb(0xD0, 0x1B, 0x1F, 0x2A);
    private static final int OK = Color.rgb(0x2E, 0x8B, 0x3E);
    private static final int ERROR = Color.rgb(0xD6, 0x28, 0x39);

    /** Gesetzt, solange der Dienst läuft. Die App zeigt damit den Status an. */
    static volatile boolean running;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService saver = Executors.newSingleThreadExecutor();
    private final Map<String, Boolean> appCache = new HashMap<>();
    private Set<String> homeApps;

    private SharedPreferences prefs;
    private WindowManager wm;
    private ImageView button;
    private WindowManager.LayoutParams lp;
    private boolean attached;
    private boolean busy;
    private String foreground = "";

    @Override
    protected void onServiceConnected() {
        running = true;
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        prefs.registerOnSharedPreferenceChangeListener(this);
        wm = getSystemService(WindowManager.class);
        createButton();
        updateVisibility();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence pkg = event.getPackageName();
        if (pkg == null) return;
        String p = pkg.toString();
        // Dialoge, Tastatur und Systemleiste ändern nichts an der Vordergrund-App.
        if (!p.equals(foreground) && isApp(p)) {
            foreground = p;
            updateVisibility();
        }
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences p, String key) {
        if (KEY_ENABLED.equals(key) || KEY_TARGET.equals(key)) updateVisibility();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (attached) {
            clamp();
            wm.updateViewLayout(button, lp);
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        if (prefs != null) prefs.unregisterOnSharedPreferenceChangeListener(this);
        if (attached) wm.removeView(button);
        attached = false;
        saver.shutdown();
        super.onDestroy();
    }

    // ---------------------------------------------------------------- Knopf

    private void createButton() {
        int size = dp(SIZE_DP);
        button = new ImageView(this);
        button.setImageResource(R.drawable.ic_shutter);
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int pad = dp(14);
        button.setPadding(pad, pad, pad, pad);
        button.setContentDescription("Screenshot aufnehmen");
        setColor(IDLE);

        lp = new WindowManager.LayoutParams(size, size,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                android.graphics.PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        Rect screen = screen();
        lp.x = prefs.getInt(KEY_X, screen.width() - size - dp(8));
        lp.y = prefs.getInt(KEY_Y, screen.height() / 3);
        clamp();

        button.setOnTouchListener(new DragListener());
    }

    private void updateVisibility() {
        if (button == null) return;
        String target = prefs.getString(KEY_TARGET, "");
        boolean show = prefs.getBoolean(KEY_ENABLED, true)
                && (target.isEmpty() || target.equals(foreground));
        if (show && !attached) {
            clamp();
            wm.addView(button, lp);
            attached = true;
        } else if (!show && attached) {
            wm.removeView(button);
            attached = false;
        }
    }

    private final class DragListener implements View.OnTouchListener {
        private final int slop = ViewConfiguration.get(ShotService.this).getScaledTouchSlop();
        private float downX, downY;
        private int startX, startY;
        private boolean dragging, longPressed;

        private final Runnable longPress = () -> {
            longPressed = true;
            vibrate(40);
            Intent i = new Intent(ShotService.this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        };

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX();
                    downY = e.getRawY();
                    startX = lp.x;
                    startY = lp.y;
                    dragging = false;
                    longPressed = false;
                    handler.postDelayed(longPress, ViewConfiguration.getLongPressTimeout());
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                    if (!dragging && !longPressed && Math.hypot(dx, dy) > slop) {
                        dragging = true;
                        handler.removeCallbacks(longPress);
                    }
                    if (dragging) {
                        lp.x = startX + Math.round(dx);
                        lp.y = startY + Math.round(dy);
                        clamp();
                        wm.updateViewLayout(button, lp);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    handler.removeCallbacks(longPress);
                    if (dragging) {
                        prefs.edit().putInt(KEY_X, lp.x).putInt(KEY_Y, lp.y).apply();
                    } else if (!longPressed) {
                        shoot();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    handler.removeCallbacks(longPress);
                    return true;
            }
            return false;
        }
    }

    // ------------------------------------------------------------ Screenshot

    private void shoot() {
        if (busy) return;
        busy = true;
        // Knopf ausblenden, damit er nicht mit auf dem Bild ist.
        button.setVisibility(View.INVISIBLE);
        String app = foreground;
        handler.postDelayed(() -> takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(),
                new TakeScreenshotCallback() {
                    @Override
                    public void onSuccess(ScreenshotResult result) {
                        Bitmap bitmap;
                        try (HardwareBuffer buffer = result.getHardwareBuffer()) {
                            Bitmap hw = Bitmap.wrapHardwareBuffer(buffer, result.getColorSpace());
                            bitmap = hw == null ? null : hw.copy(Bitmap.Config.ARGB_8888, false);
                            if (hw != null) hw.recycle();
                        }
                        button.setVisibility(View.VISIBLE);
                        if (bitmap == null) {
                            failed("Screenshot konnte nicht gelesen werden.");
                            return;
                        }
                        vibrate(25);
                        flash(OK);
                        saver.execute(() -> save(bitmap, app));
                    }

                    @Override
                    public void onFailure(int code) {
                        button.setVisibility(View.VISIBLE);
                        failed(code == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT
                                ? "Bitte eine Sekunde warten."
                                : "Screenshot nicht möglich (Fehler " + code + ").");
                    }
                }), 150);
    }

    /** Speichert als PNG in Bilder/Trainingsapp. Läuft im Hintergrund. */
    private void save(Bitmap bitmap, String pkg) {
        String name = label(pkg) + "_"
                + new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.GERMANY).format(new Date());
        ContentResolver cr = getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.Images.Media.DISPLAY_NAME, name + ".png");
        v.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        v.put(MediaStore.Images.Media.RELATIVE_PATH, FOLDER);
        v.put(MediaStore.Images.Media.IS_PENDING, 1);
        Uri uri = null;
        try {
            uri = cr.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
            if (uri == null) throw new IllegalStateException("insert");
            try (OutputStream out = cr.openOutputStream(uri)) {
                if (out == null || !bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    throw new IllegalStateException("write");
                }
            }
            v.clear();
            v.put(MediaStore.Images.Media.IS_PENDING, 0);
            cr.update(uri, v, null, null);
        } catch (Exception e) {
            if (uri != null) cr.delete(uri, null, null);
            handler.post(() -> failed("Speichern fehlgeschlagen."));
        } finally {
            bitmap.recycle();
            handler.post(() -> busy = false);
        }
    }

    private void failed(String message) {
        busy = false;
        flash(ERROR);
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    // ---------------------------------------------------------------- Hilfen

    /** Echte App (im Launcher oder Startbildschirm), keine Tastatur und kein Systemfenster. */
    private boolean isApp(String pkg) {
        Boolean cached = appCache.get(pkg);
        if (cached != null) return cached;
        PackageManager pm = getPackageManager();
        if (homeApps == null) {
            homeApps = new HashSet<>();
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            for (ResolveInfo r : pm.queryIntentActivities(home, 0)) {
                homeApps.add(r.activityInfo.packageName);
            }
        }
        boolean app = homeApps.contains(pkg) || pm.getLaunchIntentForPackage(pkg) != null;
        if (app) {
            InputMethodManager imm = getSystemService(InputMethodManager.class);
            for (InputMethodInfo ime : imm.getEnabledInputMethodList()) {
                if (ime.getPackageName().equals(pkg)) app = false;
            }
        }
        appCache.put(pkg, app);
        return app;
    }

    /** Name der App für den Dateinamen, z. B. „Strava“. */
    private String label(String pkg) {
        if (pkg == null || pkg.isEmpty()) return "Screenshot";
        try {
            ApplicationInfo info = getPackageManager().getApplicationInfo(pkg, 0);
            String l = getPackageManager().getApplicationLabel(info).toString()
                    .replaceAll("[^\\p{L}\\p{N}._-]+", "-").replaceAll("^-+|-+$", "");
            return l.isEmpty() ? "Screenshot" : l;
        } catch (PackageManager.NameNotFoundException e) {
            return "Screenshot";
        }
    }

    private void flash(int color) {
        setColor(color);
        handler.postDelayed(() -> setColor(IDLE), 500);
    }

    private void setColor(int color) {
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(color);
        bg.setStroke(dp(2), Color.argb(0x90, 0xFF, 0xFF, 0xFF));
        button.setBackground(bg);
    }

    private void vibrate(long ms) {
        Vibrator v = getSystemService(Vibrator.class);
        if (v != null && v.hasVibrator()) {
            v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
        }
    }

    /** Hält den Knopf auf dem Bildschirm, z. B. nach dem Drehen. */
    private void clamp() {
        Rect s = screen();
        lp.x = Math.max(0, Math.min(lp.x, s.width() - lp.width));
        lp.y = Math.max(0, Math.min(lp.y, s.height() - lp.height));
    }

    private Rect screen() {
        return wm.getCurrentWindowMetrics().getBounds();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
