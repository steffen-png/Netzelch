package de.netzelch.screenshot;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Path;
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
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ImageView;
import android.widget.Toast;

import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Bedienungshilfe, die einen schwebenden Kamera-Knopf anzeigt.
 * Tippen: Screenshot speichern · Lange drücken: langer Screenshot (scrollt selbst) ·
 * Ziehen: verschieben.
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

    /** Langer Screenshot: höchstens so viele Aufnahmen bzw. Bildzeilen. */
    private static final int MAX_FRAMES = 25;
    private static final int MAX_ROWS = 24000;
    /** Android erlaubt etwa einen Screenshot pro Sekunde. */
    private static final long SHOT_INTERVAL_MS = 1100;
    /** Beim langen Screenshot endet das Bild über diesem Abschnitt. */
    private static final String STOP_HEADING = "Übungen";

    /** Gesetzt, solange der Dienst läuft. Die App zeigt damit den Status an. */
    static volatile boolean running;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService saver = Executors.newSingleThreadExecutor();
    private final Map<String, Boolean> appCache = new HashMap<>();
    private Set<String> homeApps;

    private SharedPreferences prefs;
    private WindowManager wm;
    private ImageView button;
    /** Fenster des Knopfs: der Knopf selbst und das Abzeichen für den Upload-Status. */
    private android.widget.FrameLayout root;
    private android.widget.TextView badge;
    private android.animation.ObjectAnimator pulse;
    private final Runnable badgeRefresh = this::updateBadge;
    private WindowManager.LayoutParams lp;
    private boolean attached;
    private boolean busy;
    private String foreground = "";

    // Zustand des langen Screenshots
    private boolean longRunning;
    private long lastShot;
    private int frameW, frameH, frames, rows;
    private int[] prevPixels, prevSig;
    private int prevStart;
    /** Wo das letzte Bild endet: über der unten klebenden Leiste. */
    private int lastEnd;
    /** Anfang der unten klebenden Leiste (z. B. „Übungen“) und wo sie klebt. */
    private int[] footer;
    private int footerTop;
    private final List<Bitmap> strips = new ArrayList<>();
    private String longDate;
    /** Wo die Überschrift STOP_HEADING zuerst gesehen wurde (Bildschirmzeile), sonst -1. */
    private int headingFirst;
    private String endReason;

    // Zuletzt gefundenes Datum (für Screenshots, auf denen die Kopfzeile fehlt)
    private String lastDate, lastDatePkg;
    private long lastDateAt;

    @Override
    protected void onServiceConnected() {
        running = true;
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        prefs.registerOnSharedPreferenceChangeListener(this);
        wm = getSystemService(WindowManager.class);
        createButton();
        updateVisibility();
        updateBadge();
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
        if (Uploader.KEY_PENDING.equals(key) || Uploader.KEY_STATE.equals(key)) {
            handler.post(this::updateBadge);
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (attached) {
            clamp();
            wm.updateViewLayout(root, lp);
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        if (prefs != null) prefs.unregisterOnSharedPreferenceChangeListener(this);
        if (attached) wm.removeView(root);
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

        // Fenster etwas größer als der Knopf: oben rechts sitzt das Upload-Abzeichen.
        int badgeSize = dp(22);
        int outer = size + dp(8);
        root = new android.widget.FrameLayout(this);
        root.addView(button, new android.widget.FrameLayout.LayoutParams(size, size,
                Gravity.BOTTOM | Gravity.START));
        badge = new android.widget.TextView(this);
        badge.setGravity(Gravity.CENTER);
        badge.setTextColor(Color.WHITE);
        badge.setTextSize(11);
        badge.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        badge.setVisibility(View.GONE);
        root.addView(badge, new android.widget.FrameLayout.LayoutParams(badgeSize, badgeSize,
                Gravity.TOP | Gravity.END));
        pulse = android.animation.ObjectAnimator.ofFloat(badge, "alpha", 1f, 0.35f);
        pulse.setDuration(600);
        pulse.setRepeatMode(android.animation.ValueAnimator.REVERSE);
        pulse.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        size = outer;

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
        boolean show = !longRunning && prefs.getBoolean(KEY_ENABLED, true)
                && (target.isEmpty() || target.equals(foreground));
        if (show && !attached) {
            clamp();
            wm.addView(root, lp);
            attached = true;
        } else if (!show && attached) {
            wm.removeView(root);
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
            startLong();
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
                        wm.updateViewLayout(root, lp);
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
        root.setVisibility(View.INVISIBLE);
        String app = foreground;
        String date = findDate();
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
                        root.setVisibility(View.VISIBLE);
                        if (bitmap == null) {
                            failed("Screenshot konnte nicht gelesen werden.");
                            return;
                        }
                        vibrate(25);
                        flash(OK);
                        saver.execute(() -> save(bitmap, app, date));
                    }

                    @Override
                    public void onFailure(int code) {
                        root.setVisibility(View.VISIBLE);
                        failed(code == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT
                                ? "Bitte eine Sekunde warten."
                                : "Screenshot nicht möglich (Fehler " + code + ").");
                    }
                }), 150);
    }

    /** Macht einen Screenshot und liefert ihn als normales Bitmap, oder null mit Fehlercode. */
    private void grab(java.util.function.Consumer<Bitmap> ok, java.util.function.IntConsumer fail) {
        long wait = lastShot + SHOT_INTERVAL_MS - android.os.SystemClock.uptimeMillis();
        if (wait > 0) {
            handler.postDelayed(() -> grab(ok, fail), wait);
            return;
        }
        lastShot = android.os.SystemClock.uptimeMillis();
        takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new TakeScreenshotCallback() {
            @Override
            public void onSuccess(ScreenshotResult result) {
                Bitmap bitmap;
                try (HardwareBuffer buffer = result.getHardwareBuffer()) {
                    Bitmap hw = Bitmap.wrapHardwareBuffer(buffer, result.getColorSpace());
                    bitmap = hw == null ? null : hw.copy(Bitmap.Config.ARGB_8888, false);
                    if (hw != null) hw.recycle();
                }
                if (bitmap == null) fail.accept(-1);
                else ok.accept(bitmap);
            }

            @Override
            public void onFailure(int code) {
                if (code == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                    lastShot = android.os.SystemClock.uptimeMillis();
                    grab(ok, fail);
                } else {
                    fail.accept(code);
                }
            }
        });
    }

    // ------------------------------------------------------ Langer Screenshot

    /**
     * Langer Screenshot: aufnehmen, ein Stück nach oben wischen, wieder aufnehmen …
     * bis sich nichts mehr bewegt. Berühren des Bildschirms bricht ab und speichert.
     */
    private void startLong() {
        if (busy) return;
        busy = true;
        longRunning = true;
        vibrate(40);
        // Knopf ganz entfernen: Er wäre sonst im Bild und würde die Wischgesten abfangen.
        updateVisibility();
        frames = 0;
        rows = 0;
        prevPixels = null;
        prevSig = null;
        footer = null;
        longDate = findDate();
        headingFirst = -1;
        strips.clear();
        handler.postDelayed(this::longShot, 400);
    }

    private void longShot() {
        grab(bitmap -> {
                    // Die Seite steht still: Position der Überschrift passt zum Bild.
                    Rect heading = findHeading();
                    saver.execute(() -> longFrame(bitmap, heading));
                },
                code -> {
                    if (frames == 0) {
                        longRunning = false;
                        updateVisibility();
                        failed("Screenshot nicht möglich (Fehler " + code + ").");
                    } else {
                        saver.execute(this::longFinish);
                    }
                });
    }

    /** Verarbeitet eine Aufnahme. Läuft im Hintergrund. */
    private void longFrame(Bitmap bitmap, Rect heading) {
        int w = bitmap.getWidth(), h = bitmap.getHeight();
        int[] px = new int[w * h];
        bitmap.getPixels(px, 0, w, 0, 0, w, h);
        bitmap.recycle();
        int[] sig = StitchMath.signature(px, w, h);
        StitchMath.eraseScrollbar(px, w, h);

        if (prevPixels == null || w != frameW || h != frameH) {
            if (prevPixels != null) {
                longFinish();
                return;
            }
            frameW = w;
            frameH = h;
            prevPixels = px;
            prevSig = sig;
            prevStart = 0;
            lastEnd = h;
            frames = 1;
            endReason = null;
            if (heading != null) {
                headingFirst = heading.top;
                if (cutAtHeading(sig, heading, 0)) return;
            }
            handler.post(this::scrollThenShoot);
            return;
        }

        int d = StitchMath.findShift(prevSig, sig, h);
        if (d <= 0) {
            // 0: Seitenende erreicht. -1: Bild passt nicht (z. B. Seite gewechselt).
            endReason = d == 0 ? "Seitenende" : "Bild passte nicht mehr";
            longFinish();
            return;
        }
        int top = StitchMath.fixedTop(prevSig, sig, h, d);
        int bottom = StitchMath.fixedBottom(prevSig, sig, h);
        // Löst sich die klebende Leiste und scrollt mit, ist der Inhalt darüber vollständig.
        // Ab dort (z. B. „Übungen“) wird nichts mehr gebraucht.
        int released = footer == null ? -1 : StitchMath.find(footer, sig, top, footerTop - h / 100);
        addStrip(prevPixels, prevStart, top + d);
        prevPixels = px;
        prevSig = sig;
        prevStart = top;
        frames++;
        if (heading != null) {
            if (headingFirst < 0) headingFirst = heading.top;
            if (cutAtHeading(sig, heading, top)) return;
        }
        if (released >= 0) {
            lastEnd = released;
            endReason = "Leiste gelöst";
            longFinish();
            return;
        }
        if (footer == null && bottom <= h - h / 12) {
            footerTop = bottom;
            footer = StitchMath.rows(sig, bottom, bottom + h / 12);
        }
        // Am Seitenende: das letzte Bild endet über den klebenden Leisten („Start“).
        lastEnd = footer != null ? bottom : h;
        if (frames >= MAX_FRAMES || rows + h > MAX_ROWS) {
            endReason = "Höchstlänge";
            longFinish();
        } else {
            handler.post(this::scrollThenShoot);
        }
    }

    /**
     * Endet die Aufnahme an der Überschrift STOP_HEADING? Ja, sobald sie nicht mehr unten
     * klebt: wenn sie gegenüber ihrer ersten Position nach oben gewandert ist oder im
     * oberen Teil des Bildes steht. Dann endet das Bild über ihrem Feld.
     */
    private boolean cutAtHeading(int[] sig, Rect heading, int top) {
        int h = frameH;
        boolean moved = heading.top < headingFirst - h / 100;
        boolean inContent = heading.top < h * 0.72;
        if (!moved && !inContent) return false;
        int cut = StitchMath.panelTop(sig, h, heading.top, heading.height());
        lastEnd = Math.max(top + 1, cut);
        endReason = STOP_HEADING + " erreicht";
        longFinish();
        return true;
    }

    /** Bildschirmposition der Überschrift STOP_HEADING in der App, oder null. */
    private Rect findHeading() {
        try {
            for (AccessibilityWindowInfo w : getWindows()) {
                if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                Rect r = searchHeading(w.getRoot(), new int[]{0});
                if (r != null) return r;
            }
        } catch (RuntimeException ignored) {
        }
        return null;
    }

    private Rect searchHeading(AccessibilityNodeInfo node, int[] count) {
        if (node == null || count[0]++ > 3000) return null;
        if (isHeading(node.getText()) || isHeading(node.getContentDescription())) {
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            if (r.height() > 0 && r.bottom > 0 && r.top < screen().height()) return r;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            Rect r = searchHeading(node.getChild(i), count);
            if (r != null) return r;
        }
        return null;
    }

    private static boolean isHeading(CharSequence text) {
        return text != null && text.toString().trim().equalsIgnoreCase(STOP_HEADING);
    }

    private void addStrip(int[] px, int from, int to) {
        if (to <= from) return;
        strips.add(Bitmap.createBitmap(px, from * frameW, frameW, frameW, to - from,
                Bitmap.Config.ARGB_8888));
        rows += to - from;
    }

    /** Wischt ein Stück nach oben und hält kurz still, damit die Seite nicht weiterrollt. */
    private void scrollThenShoot() {
        if (longDate == null) longDate = findDate();
        Rect s = screen();
        float x = s.width() / 2f;
        float y0 = s.height() * 0.62f, y1 = s.height() * 0.30f;
        Path move = new Path();
        move.moveTo(x, y0);
        move.lineTo(x, y1);
        GestureDescription.StrokeDescription swipe =
                new GestureDescription.StrokeDescription(move, 0, 500, true);
        Runnable cancelled = () -> saver.execute(this::longFinish);
        dispatchGesture(new GestureDescription.Builder().addStroke(swipe).build(),
                new GestureResultCallback() {
                    @Override
                    public void onCompleted(GestureDescription g) {
                        Path hold = new Path();
                        hold.moveTo(x, y1);
                        GestureDescription.StrokeDescription still = swipe.continueStroke(hold, 0, 200, false);
                        dispatchGesture(new GestureDescription.Builder().addStroke(still).build(),
                                new GestureResultCallback() {
                                    @Override
                                    public void onCompleted(GestureDescription g2) {
                                        handler.postDelayed(ShotService.this::longShot, 450);
                                    }

                                    @Override
                                    public void onCancelled(GestureDescription g2) {
                                        cancelled.run();
                                    }
                                }, handler);
                    }

                    @Override
                    public void onCancelled(GestureDescription g) {
                        cancelled.run();
                    }
                }, handler);
    }

    /** Fügt die Streifen zu einem Bild zusammen und speichert es. Läuft im Hintergrund. */
    private void longFinish() {
        if (prevPixels == null) return;
        addStrip(prevPixels, prevStart, Math.max(prevStart + 1, lastEnd));
        prevPixels = null;
        prevSig = null;
        int count = frames;
        String reason = endReason;
        Bitmap result = null;
        try {
            result = Bitmap.createBitmap(frameW, rows, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(result);
            int y = 0;
            for (Bitmap strip : strips) {
                canvas.drawBitmap(strip, 0, y, null);
                y += strip.getHeight();
            }
        } catch (OutOfMemoryError e) {
            result = null;
        }
        for (Bitmap strip : strips) strip.recycle();
        strips.clear();

        Bitmap image = result;
        handler.post(() -> {
            longRunning = false;
            updateVisibility();
            if (image == null) {
                failed("Zu wenig Speicher für das lange Bild.");
            } else {
                vibrate(25);
                handler.postDelayed(() -> vibrate(25), 150);
                flash(OK);
                Toast.makeText(this, "Langer Screenshot aus " + count + " Bildern gespeichert"
                                + (reason != null ? " (" + reason + ")." : "."),
                        Toast.LENGTH_SHORT).show();
            }
        });
        if (image != null) save(image, foreground, longDate);
    }

    /** Speichert als PNG in Bilder/Trainingsapp. Läuft im Hintergrund. */
    /**
     * Dateiname ist das Datum aus der Kopfzeile, z. B. „2026-11-30.png“. Gibt es den Namen
     * schon, hängt Android „ (1)“ usw. an. Ohne Datum: App-Name und Uhrzeit.
     */
    private void save(Bitmap bitmap, String pkg, String date) {
        String name = date != null ? date : label(pkg) + "_"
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
            Uploader.enqueue(this, uri);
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

    /** Sucht ein Datum wie „30. November 2026“ im Text der App-Fenster. */
    private String findDate() {
        String found = null;
        try {
            for (AccessibilityWindowInfo w : getWindows()) {
                if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                found = searchDate(w.getRoot(), new int[]{0});
                if (found != null) break;
            }
        } catch (RuntimeException ignored) {
        }
        long now = android.os.SystemClock.uptimeMillis();
        if (found != null) {
            lastDate = found;
            lastDatePkg = foreground;
            lastDateAt = now;
            return found;
        }
        // Weiter unten auf der Seite ist die Kopfzeile oft nicht mehr da:
        // dann das zuletzt in derselben App gesehene Datum (höchstens 3 Stunden alt).
        if (lastDate != null && foreground.equals(lastDatePkg) && now - lastDateAt < 3 * 3600_000L) {
            return lastDate;
        }
        return null;
    }

    private String searchDate(AccessibilityNodeInfo node, int[] count) {
        if (node == null || count[0]++ > 3000) return null;
        String d = DateText.find(node.getText());
        if (d == null) d = DateText.find(node.getContentDescription());
        if (d != null) return d;
        for (int i = 0; i < node.getChildCount(); i++) {
            String r = searchDate(node.getChild(i), count);
            if (r != null) return r;
        }
        return null;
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

    /**
     * Upload-Status am Knopf: orange Zahl = wartet/lädt hoch (blinkt beim Hochladen),
     * grau = wartet auf Internet, rot „!“ = Fehler (Details in der App), grüner Haken =
     * alles hochgeladen (verschwindet nach ein paar Sekunden).
     */
    private void updateBadge() {
        if (badge == null) return;
        handler.removeCallbacks(badgeRefresh);
        int count = Uploader.pending(this).size();
        String state = prefs.getString(Uploader.KEY_STATE, "");
        long age = System.currentTimeMillis() - prefs.getLong(Uploader.KEY_STATE_AT, 0);
        String text = null;
        int color = 0;
        boolean blink = false;
        if (count > 0) {
            text = count > 99 ? "99+" : String.valueOf(count);
            if ("error".equals(state)) {
                text = "!";
                color = ERROR;
            } else if ("waiting".equals(state)) {
                color = Color.rgb(0x6B, 0x72, 0x80);
            } else {
                color = Color.rgb(0xE8, 0x8B, 0x1A);
                blink = "uploading".equals(state);
            }
        } else if ("done".equals(state) && age < 4000) {
            text = "✓";
            color = OK;
            handler.postDelayed(badgeRefresh, 4000 - age);
        }
        if (text == null) {
            pulse.cancel();
            badge.setAlpha(1f);
            badge.setVisibility(View.GONE);
            return;
        }
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(color);
        bg.setStroke(dp(1), Color.WHITE);
        badge.setBackground(bg);
        badge.setText(text);
        badge.setVisibility(View.VISIBLE);
        if (blink && !pulse.isRunning()) {
            pulse.start();
        } else if (!blink) {
            pulse.cancel();
            badge.setAlpha(1f);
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
