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
 * Doppeltippen: alle Trainingsteile nacheinander · Ziehen: verschieben.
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
    /** Eigener Faden für Protokoll-Dateien, damit Schreiben nie die Bildverarbeitung aufhält. */
    private final ExecutorService logWriter = Executors.newSingleThreadExecutor();
    private final java.util.concurrent.atomic.AtomicBoolean logWritePending =
            new java.util.concurrent.atomic.AtomicBoolean();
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
    /** Knopf-Fenster während einer Aufnahme: vorhanden, aber durchsichtig und nicht berührbar. */
    private boolean ghost;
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
    /** Wird nach einem langen Screenshot ausgeführt (Serienmodus), sonst null. */
    private Runnable longDone;
    /** Zusatz für den Dateinamen, z. B. „1 Allgemein - Row Pace Finder“. */
    private String longTitle;

    // Serienmodus: alle Trainingsteile nacheinander
    private boolean seqRunning, seqAbort;
    private List<String> seqTitles;
    private int seqIndex, seqDoneCount;
    private String seqDate, seqPackage;
    private long lastTapUp;
    private final Runnable singleTap = this::shoot;
    /** Protokoll des letzten langen Screenshots (Download/Trainingsapp/protokoll.txt). */
    private final StringBuilder longLog = new StringBuilder();
    private long longLogStart;
    private int swipeRetries;
    private Rect longList;
    private int noMoveRetries;
    /** Wischstelle: 0 = Mitte, 1 = linkes Drittel, 2 = rechtes Drittel. */
    private int swipeSpot;
    private int grabTimeouts;
    // Zeitmessung pro Bild fürs Protokoll
    private volatile long swipeDoneAt, shotWaitMs, copyMs, requestDelayMs;
    /** Höchster Abstand zwischen Loslassen des ersten und Drücken des zweiten Tipps. */
    private static final long DOUBLE_TAP_MS = 400;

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
        // Falls die App mitten in einer Aufnahme beendet wurde: Schriftgröße zurücksetzen.
        restoreFont();
        AppUpdate.schedule(this);
    }

    // ------------------------------------------------- Schrift beim Aufnehmen

    static final String KEY_SMALL_FONT = "smallFont";
    static final String KEY_SMALL_FONT_SCALE = "smallFontScale";
    private static final String KEY_FONT_SAVED = "fontSaved";

    /**
     * Verkleinert für die Aufnahme die Schrift des ganzen Systems, damit lange Titel nicht mit „…“
     * abgeschnitten werden. Der alte Wert wird gespeichert und danach wiederhergestellt.
     * Braucht die Erlaubnis „Systemeinstellungen ändern“.
     */
    private void applySmallFont(Runnable then) {
        if (!prefs.getBoolean(KEY_SMALL_FONT, false) || prefs.contains(KEY_FONT_SAVED)
                || !android.provider.Settings.System.canWrite(this)) {
            then.run();
            return;
        }
        try {
            android.content.ContentResolver cr = getContentResolver();
            float old = android.provider.Settings.System.getFloat(cr,
                    android.provider.Settings.System.FONT_SCALE, 1f);
            float target = prefs.getFloat(KEY_SMALL_FONT_SCALE, 0.75f);
            if (target >= old) {
                then.run();
                return;
            }
            prefs.edit().putFloat(KEY_FONT_SAVED, old).commit();
            android.provider.Settings.System.putFloat(cr, android.provider.Settings.System.FONT_SCALE, target);
            log("Schrift verkleinert: " + old + " → " + target);
            // Der App Zeit geben, die Seite neu aufzubauen.
            handler.postDelayed(then, 1500);
        } catch (RuntimeException e) {
            log("Schrift verkleinern nicht möglich: " + e);
            prefs.edit().remove(KEY_FONT_SAVED).apply();
            then.run();
        }
    }

    private void restoreFont() {
        if (prefs == null || !prefs.contains(KEY_FONT_SAVED)) return;
        float old = prefs.getFloat(KEY_FONT_SAVED, 1f);
        try {
            android.provider.Settings.System.putFloat(getContentResolver(),
                    android.provider.Settings.System.FONT_SCALE, old);
            log("Schrift zurückgesetzt auf " + old);
        } catch (RuntimeException e) {
            log("Schrift zurücksetzen nicht möglich: " + e);
        }
        prefs.edit().remove(KEY_FONT_SAVED).apply();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        int type = event.getEventType();
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && type != AccessibilityEvent.TYPE_WINDOWS_CHANGED) return;
        // Während einer Aufnahme keine Fragen an die App stellen: Ist sie beschäftigt, wartet
        // Android bis zu 5 s pro Frage, und die Aufnahme steht so lange still.
        if (longRunning || seqRunning) return;
        // Am zuverlässigsten: das aktive App-Fenster selbst fragen.
        String active = appPackage();
        if (active != null) {
            if (active.equals(getPackageName()) || isApp(active)) {
                if (!active.equals(foreground)) {
                    foreground = active;
                    updateVisibility();
                }
                return;
            }
        }
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence pkg = event.getPackageName();
        if (pkg == null) return;
        String p = pkg.toString();
        // Das eigene Knopf-Fenster meldet sich auch: Nur die App-Oberfläche selbst zählt,
        // sonst versteckt sich der Knopf gleich nach dem Einblenden wieder.
        if (p.equals(getPackageName())) {
            CharSequence cls = event.getClassName();
            if (cls == null || !cls.toString().equals(MainActivity.class.getName())) return;
        }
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
        // Sicherheitsnetz: Hängt eine Aufnahme oder Serie seit über einer Minute ohne Fortschritt,
        // Zustand zurücksetzen, damit der Knopf wiederkommt.
        if ((longRunning || seqRunning)
                && android.os.SystemClock.uptimeMillis() - lastProgress > 60_000) {
            log("Zustand nach über 60 s ohne Fortschritt zurückgesetzt");
            writeLog();
            longRunning = false;
            seqRunning = false;
            busy = false;
            restoreFont();
            captureEnded();
        }
        // Während einer Aufnahme bleibt das Knopf-Fenster da, aber unsichtbar und nicht berührbar.
        // Ohne sichtbares Fenster stuft Android die App als Hintergrund ein und drosselt sie;
        // das führte zu Pausen von mehreren Sekunden mitten in der Aufnahme.
        if (longRunning || seqRunning) {
            if (!ghost) {
                ghost = true;
                root.setAlpha(0f);
                lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                if (attached) {
                    wm.updateViewLayout(root, lp);
                } else {
                    clamp();
                    wm.addView(root, lp);
                    attached = true;
                }
            }
            return;
        }
        if (ghost) {
            ghost = false;
            root.setAlpha(1f);
            lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            if (attached) wm.updateViewLayout(root, lp);
        }
        String target = prefs.getString(KEY_TARGET, "");
        boolean show = prefs.getBoolean(KEY_ENABLED, true)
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
        private boolean dragging, longPressed, secondTap;

        // Lange gedrückt: nur vibrieren. Gestartet wird erst beim Loslassen, denn solange
        // ein Finger auf dem Bildschirm liegt, bricht Android die Wischgesten der App ab.
        private final Runnable longPress = () -> {
            longPressed = true;
            vibrate(40);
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
                    // Zweiter Tipp kurz nach dem ersten: Doppeltippen. Gemessen wird wie bei
                    // Android üblich vom Loslassen des ersten bis zum Drücken des zweiten Tipps.
                    secondTap = android.os.SystemClock.uptimeMillis() - lastTapUp < DOUBLE_TAP_MS;
                    if (secondTap) {
                        handler.removeCallbacks(singleTap);
                        lastTapUp = 0;
                    } else {
                        handler.postDelayed(longPress, ViewConfiguration.getLongPressTimeout());
                    }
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
                    } else if (longPressed) {
                        startLong();
                    } else if (secondTap) {
                        // Doppeltippen startet den Serienmodus.
                        secondTap = false;
                        startSequence();
                    } else if (!longPressed) {
                        // Einfaches Tippen: Screenshot, falls kein zweiter Tipp folgt.
                        lastTapUp = android.os.SystemClock.uptimeMillis();
                        handler.postDelayed(singleTap, DOUBLE_TAP_MS);
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    handler.removeCallbacks(longPress);
                    secondTap = false;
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
        // Falls Android den Screenshot nie beantwortet: Knopf nach 5 s wieder zeigen.
        handler.postDelayed(() -> {
            if (root.getVisibility() != View.VISIBLE && !longRunning) {
                root.setVisibility(View.VISIBLE);
                busy = false;
            }
        }, 5000);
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
                        saver.execute(() -> save(bitmap, app, date, null));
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
        long requested = lastShot;
        if (swipeDoneAt > 0) requestDelayMs = requested - swipeDoneAt;
        // Antwortet Android nicht (kommt vor), nach 3 s neu anfordern statt ewig zu warten.
        boolean[] answered = {false};
        Runnable timeout = () -> {
            if (answered[0]) return;
            answered[0] = true;
            if (++grabTimeouts > 3) {
                log("Screenshot viermal ohne Antwort – gebe auf");
                grabTimeouts = 0;
                fail.accept(-2);
                return;
            }
            log("Screenshot ohne Antwort nach 3 s – fordere neu an");
            grab(ok, fail);
        };
        handler.postDelayed(timeout, 3000);
        takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new TakeScreenshotCallback() {
            @Override
            public void onSuccess(ScreenshotResult result) {
                handler.removeCallbacks(timeout);
                if (answered[0]) {
                    result.getHardwareBuffer().close();
                    return;
                }
                answered[0] = true;
                grabTimeouts = 0;
                long took = android.os.SystemClock.uptimeMillis() - requested;
                shotWaitMs = took;
                Bitmap bitmap;
                try (HardwareBuffer buffer = result.getHardwareBuffer()) {
                    Bitmap hw = Bitmap.wrapHardwareBuffer(buffer, result.getColorSpace());
                    bitmap = hw == null ? null : hw.copy(Bitmap.Config.ARGB_8888, false);
                    if (hw != null) hw.recycle();
                }
                copyMs = android.os.SystemClock.uptimeMillis() - requested - took;
                if (bitmap == null) fail.accept(-1);
                else ok.accept(bitmap);
            }

            @Override
            public void onFailure(int code) {
                handler.removeCallbacks(timeout);
                if (answered[0]) return;
                answered[0] = true;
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
    /** Kleine Hilfe für die Versionsangabe im Protokoll. */
    private static final class BuildInfo {
        static String version(android.content.Context c) {
            try {
                return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
            } catch (Exception e) {
                return "?";
            }
        }
    }

    /** Neues Protokoll mit Kopfzeile (Datum, Version, Gerät, Bildschirm, App). */
    private void startLog(String what) {
        synchronized (longLog) {
            longLog.setLength(0);
        }
        longLogStart = android.os.SystemClock.uptimeMillis();
        writtenLogLength = 0;
        handler.removeCallbacks(watchdog);
        handler.postDelayed(watchdog, 5000);
        Rect scr = screen();
        log(what + " " + new SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.GERMANY).format(new Date())
                + " · Version " + BuildInfo.version(this) + " · " + android.os.Build.MANUFACTURER + " "
                + android.os.Build.MODEL + " · Android " + android.os.Build.VERSION.RELEASE + " · Bildschirm "
                + scr.width() + "×" + scr.height() + " · App " + foreground + " · Liste " + scrollArea());
    }

    /** Zeitpunkt des letzten Fortschritts (jede Protokollzeile zählt). */
    private volatile long lastProgress;
    private int writtenLogLength;

    /**
     * Wächter: Schreibt alle 5 s das Protokoll und bricht ab, wenn 25 s lang nichts vorangeht.
     * So bleibt die App nie hängen und das Protokoll zeigt, bei welchem Schritt es stockte.
     */
    private final Runnable watchdog = new Runnable() {
        @Override
        public void run() {
            if (!longRunning && !seqRunning) return;
            int len;
            synchronized (longLog) {
                len = longLog.length();
            }
            if (len != writtenLogLength) {
                writtenLogLength = len;
                writeLog();
            }
            long idle = android.os.SystemClock.uptimeMillis() - lastProgress;
            if (idle > 25_000) {
                stalled(idle);
            } else {
                handler.postDelayed(this, 5000);
            }
        }
    };

    private void stalled(long idle) {
        log("HÄNGT seit " + idle / 1000 + " s (letzter Schritt steht darüber) – breche ab.");
        seqAbort = true;
        if (longRunning) {
            endReason = "Zeitüberschreitung";
            if (prevPixels != null) {
                saver.execute(this::longFinish);
            } else {
                longRunning = false;
                busy = false;
                if (!seqRunning) restoreFont();
                if (!seqRunning) captureEnded();
                syncForeground();
                updateVisibility();
                runLongDone();
            }
        } else if (seqRunning) {
            finishSequence();
        }
        writeLog();
    }

    private void log(String line) {
        lastProgress = android.os.SystemClock.uptimeMillis();
        synchronized (longLog) {
            long ms = android.os.SystemClock.uptimeMillis() - longLogStart;
            longLog.append(String.format(Locale.ROOT, "%6.1f s  ", ms / 1000.0)).append(line).append('\n');
        }
    }

    private void writeLog() {
        // Steht schon ein Schreiben an, schreibt es ohnehin den neuesten Stand mit.
        if (!logWritePending.compareAndSet(false, true)) return;
        logWriter.execute(() -> {
            logWritePending.set(false);
            String latest;
            synchronized (longLog) {
                latest = longLog.toString();
            }
            writeDownload("protokoll.txt", latest);
        });
    }

    private void startLong() {
        if (busy) {
            synchronized (longLog) {
                longLog.append("Langer Screenshot nicht gestartet: noch beschäftigt.\n");
            }
            writeLog();
            return;
        }
        // In der Serie läuft ein gemeinsames Protokoll für alle Teile weiter.
        // Die Lage der Liste nur einmal pro Aufnahme erfragen, nicht vor jedem Wischen.
        longList = scrollArea();
        if (seqRunning) {
            log("Teil " + (seqIndex + 1) + ": langer Screenshot · Liste " + longList);
        } else {
            startLog("Langer Screenshot");
        }
        busy = true;
        longRunning = true;
        Uploader.paused = true;
        captureStarted();
        swipeDoneAt = 0;
        swipeRetries = 0;
        noMoveRetries = 0;
        swipeSpot = 0;
        vibrate(40);
        // Knopf ganz entfernen: Er wäre sonst im Bild und würde die Wischgesten abfangen.
        updateVisibility();
        frames = 0;
        rows = 0;
        prevPixels = null;
        prevSig = null;
        footer = null;
        if (!seqRunning) {
            longDate = findDate();
            longTitle = null;
            longDone = null;
        }
        headingFirst = -1;
        strips.clear();
        applySmallFont(() -> handler.postDelayed(this::longShot, 400));
    }

    private void longShot() {
        if (!longRunning) return;
        grab(bitmap -> {
                    if (!longRunning) {
                        bitmap.recycle();
                        return;
                    }
                    // Keine Frage an die App nach der Überschrift: Kernwerk meldet sie ohnehin immer
                    // unten, und ist die App beschäftigt, stünde die Aufnahme bis zu 5 s pro Frage.
                    // Das Ende („Übungen“) erkennt die App am farbigen Feld im Bild.
                    long queued = android.os.SystemClock.uptimeMillis();
                    saver.execute(() -> {
                        long queueMs = android.os.SystemClock.uptimeMillis() - queued;
                        if (frames > 0) {
                            log("  Zeiten: bis Anfrage " + requestDelayMs + " ms, Screenshot " + shotWaitMs
                                    + " ms, Kopie " + copyMs + " ms, Warteschlange " + queueMs + " ms");
                        }
                        longFrame(bitmap, null);
                    });
                },
                code -> {
                    log("Screenshot fehlgeschlagen, Fehlercode " + code);
                    if (frames == 0) {
                        writeLog();
                        longRunning = false;
                        if (!seqRunning) restoreFont();
                        if (!seqRunning) captureEnded();
                        updateVisibility();
                        failed("Screenshot nicht möglich (Fehler " + code + ").");
                        runLongDone();
                    } else {
                        saver.execute(this::longFinish);
                    }
                });
    }

    /** Verarbeitet eine Aufnahme. Läuft im Hintergrund. */
    private void longFrame(Bitmap bitmap, Rect heading) {
        try {
            longFrameInner(bitmap, heading);
        } catch (Throwable t) {
            java.io.StringWriter sw = new java.io.StringWriter();
            t.printStackTrace(new java.io.PrintWriter(sw));
            log("FEHLER: " + sw);
            endReason = "Fehler: " + t.getClass().getSimpleName();
            if (prevPixels != null) {
                longFinish();
            } else {
                writeLog();
                handler.post(() -> {
                    longRunning = false;
                    if (!seqRunning) restoreFont();
                    if (!seqRunning) captureEnded();
                    updateVisibility();
                    failed("Langer Screenshot: " + t.getClass().getSimpleName() + ". Details in Download/Trainingsapp/protokoll.txt");
                    runLongDone();
                });
            }
        }
    }

    private void longFrameInner(Bitmap bitmap, Rect heading) {
        int w = bitmap.getWidth(), h = bitmap.getHeight();
        log("Bild " + (frames + 1) + ": " + w + "×" + h + (heading != null ? " · „" + STOP_HEADING + "“ bei " + heading.toShortString() : ""));
        int[] px = new int[w * h];
        bitmap.getPixels(px, 0, w, 0, 0, w, h);
        bitmap.recycle();
        int[] sig = StitchMath.signature(px, w, h);
        // Farbiges Feld („Übungen“) am linken Rand: klebt es nicht mehr unten, sondern steht
        // weiter oben, ist der Inhalt darüber vollständig. Klappt auch bei kurzen Teilen,
        // bei denen das Feld schon auf dem ersten Bild mitten im Bildschirm steht.
        int panel = StitchMath.coloredPanelTop(px, w, h);
        boolean panelUp = panel >= 0 && panel < h * 0.72;
        log("  farbiges Feld am linken Rand ab Zeile " + panel + (panelUp ? " → steht oben, Ende" : ""));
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
            if (panelUp) {
                lastEnd = Math.max(1, panel - h / 50);
                endReason = STOP_HEADING + " erreicht";
                longFinish();
                return;
            }
            if (heading != null) {
                headingFirst = heading.top;
                if (cutAtHeading(sig, heading, 0)) return;
            }
            handler.post(this::scrollThenShoot);
            return;
        }

        int d = StitchMath.findShift(prevSig, sig, h);
        log("  verschoben um " + d + " Zeilen (0 = keine Bewegung, -1 = passt nicht)");
        if (d <= 0 && noMoveRetries < 2) {
            // Nichts bewegt (oder Bild passt nicht, z. B. weil ein Video läuft): vielleicht hat
            // etwas die Wischgeste abgefangen. An einer anderen Stelle neu wischen, bevor es als
            // Seitenende gilt. Das aktuelle Bild wird verworfen, das vorige bleibt die Grundlage.
            noMoveRetries++;
            swipeSpot++;
            log("  " + (d == 0 ? "keine Bewegung" : "Bild passt nicht") + " – wische an anderer Stelle noch einmal");
            handler.post(this::scrollThenShoot);
            return;
        }
        if (d <= 0) {
            // 0: Seitenende erreicht. -1: Bild passt nicht (z. B. Seite gewechselt).
            endReason = d == 0 ? "Seitenende" : "Bild passte nicht mehr";
            longFinish();
            return;
        }
        noMoveRetries = 0;
        int top = StitchMath.fixedTop(prevSig, sig, h, d);
        int bottom = StitchMath.fixedBottom(prevSig, sig, h);
        log("  fest oben bis " + top + ", fest unten ab " + bottom);
        // Löst sich die klebende Leiste und scrollt mit, ist der Inhalt darüber vollständig.
        // Ab dort (z. B. „Übungen“) wird nichts mehr gebraucht.
        int released = footer == null ? -1 : StitchMath.find(footer, sig, top, footerTop - h / 100);
        addStrip(prevPixels, prevStart, top + d);
        prevPixels = px;
        prevSig = sig;
        prevStart = top;
        frames++;
        if (panelUp) {
            lastEnd = Math.max(top + 1, panel - h / 50);
            endReason = STOP_HEADING + " erreicht";
            longFinish();
            return;
        }
        if (heading != null) {
            if (headingFirst < 0) headingFirst = heading.top;
            if (cutAtHeading(sig, heading, top)) return;
        }
        if (footer != null) log("  Leiste weiter oben gefunden: " + (released >= 0 ? "ja, Zeile " + released : "nein"));
        if (released >= 0) {
            lastEnd = released;
            endReason = "Leiste gelöst";
            longFinish();
            return;
        }
        // Vorlage nur vom oberen Rand der Leiste: Darunter kann eine weitere, fest stehende
        // Leiste („Start“) folgen, die nicht mitwandert (Tablet).
        int tplRows = StitchMath.footerTemplateRows(h);
        if (footer == null && bottom <= h - tplRows) {
            footerTop = bottom;
            footer = StitchMath.rows(sig, bottom, bottom + tplRows);
            log("  klebende Leiste gemerkt ab Zeile " + bottom + " (" + tplRows + " Zeilen)");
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

    /**
     * Bildschirmposition der Überschrift STOP_HEADING in der App, oder null. Kernwerk hat sie
     * doppelt: als unten klebende Leiste und als Überschrift, die mitscrollt. Genommen wird die
     * oberste sichtbare, denn sobald die mitscrollende Überschrift auftaucht, liegt sie höher.
     */
    private Rect findHeading() {
        Rect best = null;
        try {
            for (AccessibilityWindowInfo w : getWindows()) {
                if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                best = searchHeading(w.getRoot(), best, new int[]{0});
            }
        } catch (RuntimeException ignored) {
        }
        return best;
    }

    private Rect searchHeading(AccessibilityNodeInfo node, Rect best, int[] count) {
        if (node == null || count[0]++ > 4000) return best;
        if (isHeading(node.getText()) || isHeading(node.getContentDescription())) {
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            if (r.height() > 0 && r.bottom > 0 && r.top < screen().height()
                    && (best == null || r.top < best.top)) {
                best = r;
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            best = searchHeading(node.getChild(i), best, count);
        }
        return best;
    }

    /** „Übungen“ allein oder als erste Zeile eines längeren Texts. */
    private static boolean isHeading(CharSequence text) {
        String first = text == null ? null : firstLine(text.toString());
        return first != null && first.equalsIgnoreCase(STOP_HEADING);
    }

    private void addStrip(int[] px, int from, int to) {
        if (to <= from) return;
        strips.add(Bitmap.createBitmap(px, from * frameW, frameW, frameW, to - from,
                Bitmap.Config.ARGB_8888));
        rows += to - from;
    }

    /** Wischt ein Stück nach oben und hält kurz still, damit die Seite nicht weiterrollt. */
    private void scrollThenShoot() {
        if (!longRunning) return;
        Rect s = screen();
        // Auf Tablets (zwei Spalten, Querformat) liegt die scrollende Liste nicht unbedingt
        // in der Mitte: dann mitten in der Liste wischen.
        Rect list = longList;
        Rect area = list != null ? list : s;
        // Wischstelle: Mitte, sonst linkes bzw. rechtes Drittel (falls dort etwas die Geste
        // abfängt, z. B. eine waagrecht wischbare Übungszeile).
        float[] spots = {0.5f, 0.25f, 0.75f};
        float x = area.left + area.width() * spots[swipeSpot % spots.length];
        float y0 = s.height() * 0.62f, y1 = s.height() * 0.30f;
        if (list != null) {
            y0 = Math.min(y0, list.bottom - s.height() * 0.05f);
            y1 = Math.max(y1, list.top + s.height() * 0.05f);
        }
        // EINE Geste: erst nach oben ziehen, am Ende auf der Stelle zittern (±2 px), damit
        // der Finger beim Loslassen stillsteht und die Seite nicht weiterrollt. Früher war das
        // eine zweiteilige Geste; blieb der zweite Teil aus, hing der „Finger“ fest.
        Path move = new Path();
        move.moveTo(x, y0);
        move.lineTo(x, y1);
        int wiggles = Math.max(20, Math.round((y0 - y1) * 0.3f / 2f));
        for (int i = 0; i < wiggles; i++) move.lineTo(x, (i % 2 == 0) ? y1 + 2 : y1);
        move.lineTo(x, y1);
        GestureDescription.StrokeDescription swipe =
                new GestureDescription.StrokeDescription(move, 0, 650);
        Runnable cancelled = () -> {
            log("Wischen abgebrochen (Bildschirm berührt?)");
            if (frames <= 1 && swipeRetries < 2) {
                // Ganz am Anfang liegt oft noch der Finger auf: kurz warten, neu versuchen.
                swipeRetries++;
                log("  neuer Versuch " + swipeRetries);
                handler.postDelayed(this::scrollThenShoot, 800);
                return;
            }
            endReason = "abgebrochen";
            // Bildschirm berührt: auch den Serienmodus beenden.
            seqAbort = true;
            saver.execute(this::longFinish);
        };
        log("Wischen bei x=" + Math.round(x) + " von y=" + Math.round(y0) + " nach y=" + Math.round(y1)
                + (swipeSpot % 3 != 0 ? " (andere Stelle)" : ""));
        // Manchmal meldet Android das Ende einer Wischgeste nie. Dann nicht ewig warten,
        // sondern nach einer Weile einfach mit der nächsten Aufnahme weitermachen.
        boolean[] settled = {false};
        Runnable proceed = () -> {
            if (settled[0]) return;
            settled[0] = true;
            handler.postDelayed(ShotService.this::longShot, 450);
        };
        Runnable gestureTimeout = () -> {
            if (settled[0]) return;
            log("Wischen ohne Rückmeldung nach 2 s – mache weiter");
            swipeDoneAt = android.os.SystemClock.uptimeMillis();
            proceed.run();
        };
        handler.postDelayed(gestureTimeout, 650 + 1400);
        boolean dispatched = dispatchGesture(new GestureDescription.Builder().addStroke(swipe).build(),
                new GestureResultCallback() {
                    @Override
                    public void onCompleted(GestureDescription g) {
                        if (settled[0]) return;
                        handler.removeCallbacks(gestureTimeout);
                        swipeDoneAt = android.os.SystemClock.uptimeMillis();
                        log("Wischen fertig");
                        proceed.run();
                    }

                    @Override
                    public void onCancelled(GestureDescription g) {
                        if (settled[0]) return;
                        settled[0] = true;
                        handler.removeCallbacks(gestureTimeout);
                        cancelled.run();
                    }
                }, handler);
        if (!dispatched) {
            settled[0] = true;
            handler.removeCallbacks(gestureTimeout);
            log("Wischgeste wurde vom System abgelehnt.");
            endReason = "Wischen nicht möglich";
            saver.execute(this::longFinish);
        }
    }

    /** Fügt die Streifen zu einem Bild zusammen und speichert es. Läuft im Hintergrund. */
    private void longFinish() {
        try {
            longFinishInner();
        } catch (Throwable t) {
            log("FEHLER beim Fertigstellen: " + t);
            writeLog();
            handler.post(() -> {
                longRunning = false;
                busy = false;
                if (!seqRunning) restoreFont();
                if (!seqRunning) captureEnded();
                syncForeground();
                updateVisibility();
                failed("Langer Screenshot: Fehler beim Speichern (" + t.getClass().getSimpleName() + ").");
                runLongDone();
            });
        }
    }

    private void longFinishInner() {
        if (prevPixels == null) return;
        addStrip(prevPixels, prevStart, Math.max(prevStart + 1, lastEnd));
        prevPixels = null;
        prevSig = null;
        int count = frames;
        String reason = endReason;
        log("Ende: " + (reason != null ? reason : "?") + " · " + count + " Bilder · " + rows + " Zeilen");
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
        if (result != null && prefs.getBoolean(KEY_CUT_HEADER, true)) result = cutHeader(result);

        Bitmap image = result;
        handler.post(() -> {
            longRunning = false;
            if (!seqRunning) restoreFont();
            syncForeground();
            updateVisibility();
            if (!seqRunning) captureEnded();
            if (image == null) {
                failed("Zu wenig Speicher für das lange Bild.");
            } else if (seqRunning) {
                // Im Serienmodus keine Meldung: Sie wäre auf der nächsten Aufnahme.
                vibrate(25);
                seqDoneCount++;
            } else {
                vibrate(25);
                handler.postDelayed(() -> vibrate(25), 150);
                flash(OK);
                Toast.makeText(this, "Langer Screenshot aus " + count + " Bildern gespeichert"
                                + (reason != null ? " (" + reason + ")." : "."),
                        Toast.LENGTH_SHORT).show();
            }
        });
        if (image != null) save(image, foreground, longDate, longTitle);
        writeLog();
        // Erst nach dem Speichern (busy ist dann wieder frei) geht es weiter.
        handler.post(this::runLongDone);
    }

    static final String KEY_CUT_HEADER = "cutHeader";

    /**
     * Schneidet alles über dem aufgeklappten Abschnitt ab (Statusleiste, Knöpfe, Titel mit Datum,
     * Warm-up- und Part-Karten). Findet sich kein Abschnitt, bleibt das Bild unverändert.
     */
    private Bitmap cutHeader(Bitmap image) {
        int w = image.getWidth(), h = image.getHeight();
        double scale = w / 1080.0;
        int edge = (int) Math.round(12 * scale);
        int[] left = new int[h], mid = new int[h], right = new int[h];
        image.getPixels(left, 0, 1, edge, 0, 1, h);
        image.getPixels(mid, 0, 1, w / 2, 0, 1, h);
        image.getPixels(right, 0, 1, w - 1 - edge, 0, 1, h);
        int cut = StitchMath.sectionTop(left, mid, right, h, scale);
        if (cut < 0) {
            log("Kopfbereich: kein aufgeklappter Abschnitt gefunden, Bild bleibt unverändert");
            return image;
        }
        if (cut == 0) {
            log("Kopfbereich: Abschnitt beginnt schon oben, nichts abzuschneiden");
            return image;
        }
        try {
            Bitmap out = Bitmap.createBitmap(w, h - cut, Bitmap.Config.ARGB_8888);
            new Canvas(out).drawBitmap(image, 0, -cut, null);
            image.recycle();
            log("Kopfbereich bis Zeile " + cut + " abgeschnitten (" + (h - cut) + " Zeilen bleiben)");
            return out;
        } catch (OutOfMemoryError e) {
            log("Kopfbereich: zu wenig Speicher zum Zuschneiden, Bild bleibt unverändert");
            return image;
        }
    }

    // ------------------------------------------------ Rechenzeit und Hänger-Monitor

    private volatile boolean monitorOn;
    private volatile long mainBeat;

    /** Für die Dauer der Aufnahme: höhere Priorität und Hänger-Monitor an. */
    private void captureStarted() {
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY);
        } catch (RuntimeException e) {
            log("  Priorität nicht erhöht: " + e.getMessage());
        }
        saver.execute(() -> {
            try {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY);
            } catch (RuntimeException ignored) {
            }
        });
        if (monitorOn) return;
        monitorOn = true;
        mainBeat = android.os.SystemClock.uptimeMillis();
        Thread t = new Thread(() -> {
            boolean reported = false;
            while (monitorOn) {
                long before = android.os.SystemClock.uptimeMillis();
                handler.post(() -> mainBeat = android.os.SystemClock.uptimeMillis());
                try {
                    Thread.sleep(200);
                } catch (InterruptedException e) {
                    return;
                }
                long now = android.os.SystemClock.uptimeMillis();
                long late = now - before - 200;
                if (late > 1000) {
                    // Auch dieser Faden kam nicht dran: Die ganze App bekam keine Rechenzeit.
                    log("  ⚠ ganze App stand " + late + " ms still (keine Rechenzeit vom System)");
                    continue;
                }
                long lag = now - mainBeat;
                if (lag > 1200 && !reported) {
                    reported = true;
                    log("  ⚠ Hauptfaden reagiert seit " + lag + " ms nicht, steckt in: " + mainStack());
                } else if (lag < 500 && reported) {
                    reported = false;
                    log("  Hauptfaden wieder frei");
                }
            }
        }, "Haenger-Monitor");
        t.setDaemon(true);
        t.start();
    }

    /** Nach Aufnahme bzw. Serie: Priorität normal, Monitor aus, Uploads wieder erlauben. */
    private void captureEnded() {
        monitorOn = false;
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT);
        } catch (RuntimeException ignored) {
        }
        resumeUploads();
    }

    /** Die obersten Aufrufe des Hauptfadens, z. B. „AccessibilityInteractionClient.getRoot:812 ← …“. */
    private static String mainStack() {
        StackTraceElement[] st = Looper.getMainLooper().getThread().getStackTrace();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < st.length && i < 8; i++) {
            if (i > 0) sb.append(" ← ");
            String cls = st[i].getClassName();
            sb.append(cls.substring(cls.lastIndexOf('.') + 1)).append('.').append(st[i].getMethodName())
                    .append(':').append(st[i].getLineNumber());
        }
        return sb.toString();
    }

    /** Uploads nach Aufnahme/Serie wieder erlauben; erst nach dem Speichern starten. */
    private void resumeUploads() {
        handler.postDelayed(() -> {
            if (longRunning || seqRunning) return;
            Uploader.paused = false;
            Uploader.schedule(this);
        }, 1500);
    }

    private void runLongDone() {
        Runnable done = longDone;
        longDone = null;
        if (done != null) done.run();
    }

    /** Speichert als PNG in Bilder/Trainingsapp. Läuft im Hintergrund. */
    /**
     * Dateiname ist das Datum aus der Kopfzeile, z. B. „2026-11-30.png“. Gibt es den Namen
     * schon, hängt Android „ (1)“ usw. an. Ohne Datum: App-Name und Uhrzeit.
     */
    private void save(Bitmap bitmap, String pkg, String date, String title) {
        // Das Datum gehört immer in den Namen. Ohne Datum aus der Kopfzeile: Aufnahmedatum.
        if (date == null) {
            date = new SimpleDateFormat("yyyy-MM-dd", Locale.GERMANY).format(new Date());
            log("Kein Datum in der Kopfzeile gefunden, nehme das Aufnahmedatum " + date);
        }
        String name = date;
        if (title != null) name += "_" + title;
        ContentResolver cr = getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.Images.Media.DISPLAY_NAME, name + ".png");
        v.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
        v.put(MediaStore.Images.Media.RELATIVE_PATH, FOLDER);
        v.put(MediaStore.Images.Media.IS_PENDING, 1);
        Uri uri = null;
        try {
            log("Speichere " + name + ".png (" + bitmap.getWidth() + "×" + bitmap.getHeight() + ")");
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
            log("Gespeichert");
        } catch (Exception e) {
            if (uri != null) cr.delete(uri, null, null);
            log("Speichern fehlgeschlagen: " + e);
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

    // ------------------------------------------------------------ Serienmodus

    /**
     * Serienmodus: Auf der Übersicht alle Trainingsteile (Warm-Up, Daily Workout …) der Reihe
     * nach antippen, jeweils einen langen Screenshot machen, nach oben scrollen, weiter.
     * Bildschirm berühren oder die App wechseln bricht ab.
     */
    private void startSequence() {
        if (busy || seqRunning) return;
        startLog("Serie");
        List<String> titles = findParts();
        log("Gefundene Teile: " + titles);
        saveTreeDump(titles);
        if (titles.isEmpty()) {
            writeLog();
            failed("Keine Trainingsteile gefunden. Seitenstruktur liegt in Download/Trainingsapp.");
            return;
        }
        seqRunning = true;
        Uploader.paused = true;
        captureStarted();
        seqAbort = false;
        seqTitles = titles;
        seqIndex = 0;
        seqDoneCount = 0;
        seqDate = findDate();
        seqPackage = appPackage() != null ? appPackage() : foreground;
        vibrate(60);
        updateVisibility();
        applySmallFont(() -> handler.postDelayed(this::nextPart, 300));
    }

    private void nextPart() {
        // Welche App wirklich vorn ist, steht im Fenster selbst. Die Fensterwechsel-Meldungen
        // sind unzuverlässig: Beim Ändern der Schriftgröße meldet Android z. B. kurz andere Fenster.
        String front = appPackage();
        boolean otherApp = front != null && !front.equals(seqPackage);
        if (seqAbort || seqIndex >= seqTitles.size() || otherApp) {
            log("Serie endet: " + (seqAbort ? "abgebrochen" : seqIndex >= seqTitles.size()
                    ? "alle Teile erledigt" : "andere App im Vordergrund (" + front + ")"));
            finishSequence();
            return;
        }
        log("Teil " + (seqIndex + 1) + ": nach oben scrollen");
        scrollToTop(() -> {
            String title = seqTitles.get(seqIndex);
            boolean clicked = clickPart(title);
            log("Teil " + (seqIndex + 1) + ": „" + title + "“ antippen → " + (clicked ? "ok" : "NICHT GEFUNDEN"));
            if (!clicked) {
                seqIndex++;
                nextPart();
                return;
            }
            // Warten, bis der Teil geladen ist, dann noch einmal ganz nach oben.
            handler.postDelayed(() -> scrollToTop(() -> {
                if (seqAbort) {
                    log("Serie abgebrochen vor der Aufnahme");
                    finishSequence();
                    return;
                }
                longDate = seqDate != null ? seqDate : findDate();
                longTitle = (seqIndex + 1) + " " + fileTitle(title);
                longDone = () -> {
                    seqIndex++;
                    handler.postDelayed(this::nextPart, 500);
                };
                startLong();
            }), 1500);
        });
    }

    private void finishSequence() {
        boolean aborted = seqAbort || seqIndex < seqTitles.size();
        seqRunning = false;
        restoreFont();
        log("Serie fertig: " + seqDoneCount + " von " + seqTitles.size() + " Teilen");
        writeLog();
        captureEnded();
        syncForeground();
        longDone = null;
        longTitle = null;
        updateVisibility();
        flash(aborted ? ERROR : OK);
        Toast.makeText(this, (aborted ? "Serie abgebrochen: " : "Serie fertig: ")
                + seqDoneCount + " von " + seqTitles.size() + " Teilen aufgenommen.", Toast.LENGTH_LONG).show();
    }

    /** Titel der Trainingsteile auf der Übersicht, in Bildschirmreihenfolge. */
    private List<String> findParts() {
        List<String> titles = new ArrayList<>();
        AccessibilityNodeInfo root = appRoot();
        if (root != null) collectParts(root, titles, new boolean[]{false}, new int[]{0});
        return titles;
    }

    /**
     * Ein Trainingsteil ist ein antippbares Element, dessen erste Zeile wie „Allgemein: Row Pace
     * Finder“ oder „Daily Workout, Part 1: Strength“ aussieht. Die Suche endet, sobald ein Titel
     * zum zweiten Mal vorkommt (Kopf des aufgeklappten Teils) oder „Anweisungen“/„Übungen“ kommt.
     */
    private void collectParts(AccessibilityNodeInfo node, List<String> out, boolean[] stop, int[] count) {
        if (node == null || stop[0] || count[0]++ > 4000) return;
        // Zum Anhalten zählt nur der eigene Text eines Elements. Ein Behälter, dessen Kinder
        // „Übungen“ enthalten (z. B. die untere Leiste), darf die Suche nicht vorzeitig beenden.
        CharSequence ownText = node.getText() != null && node.getText().length() > 0
                ? node.getText() : node.getContentDescription();
        String own = firstLine(ownText == null ? null : ownText.toString());
        if (own != null) {
            if (own.equalsIgnoreCase("Anweisungen") || own.equalsIgnoreCase(STOP_HEADING)) {
                stop[0] = true;
                return;
            }
            if (out.contains(own)) {
                stop[0] = true;
                return;
            }
        }
        String first = firstLine(label(node));
        if (first != null) {
            if (isClickable(node) && first.matches("\\p{L}[^:\\n]{1,60}: \\S.{0,80}")
                    && !first.matches("(?i)(dauer|goal|pace|ziel|tempo|zeit):.*")) {
                out.add(first);
                return;
            }
        }
        for (int i = 0; i < node.getChildCount() && !stop[0]; i++) {
            collectParts(node.getChild(i), out, stop, count);
        }
    }

    private static boolean isClickable(AccessibilityNodeInfo n) {
        return n.isClickable()
                || n.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);
    }

    /** Text eines Elements; bei Containern die Texte der Kinder. */
    private static String label(AccessibilityNodeInfo n) {
        CharSequence t = n.getText();
        if (t == null || t.length() == 0) t = n.getContentDescription();
        if (t != null && t.length() > 0) return t.toString();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n.getChildCount() && sb.length() < 300; i++) {
            AccessibilityNodeInfo c = n.getChild(i);
            if (c == null) continue;
            CharSequence ct = c.getText() != null ? c.getText() : c.getContentDescription();
            if (ct != null && ct.length() > 0) sb.append(ct).append('\n');
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private static String firstLine(String s) {
        if (s == null) return null;
        String f = s.trim().split("\\n", 2)[0].trim();
        return f.isEmpty() ? null : f;
    }

    /** Tippt den Teil mit diesem Titel an (über die Bedienungshilfe, nicht per Fingertipp). */
    private boolean clickPart(String title) {
        AccessibilityNodeInfo node = findByFirstLine(appRoot(), title, new int[]{0});
        while (node != null && !isClickable(node)) node = node.getParent();
        return node != null && node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
    }

    private AccessibilityNodeInfo findByFirstLine(AccessibilityNodeInfo node, String title, int[] count) {
        if (node == null || count[0]++ > 4000) return null;
        if (title.equals(firstLine(label(node))) && isClickable(node)) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo r = findByFirstLine(node.getChild(i), title, count);
            if (r != null) return r;
        }
        return null;
    }

    /** Scrollt die Seite ganz nach oben und ruft dann „then“ auf. */
    private void scrollToTop(Runnable then) {
        AccessibilityNodeInfo list = largestScrollable(appRoot(), null, new int[]{0});
        if (list == null) {
            log("  keine scrollbare Liste gefunden, wische nach unten");
            // Keine scrollbare Liste gefunden: dreimal kräftig nach unten wischen.
            fling(3, then);
            return;
        }
        scrollBack(list, 0, then);
    }

    private void scrollBack(AccessibilityNodeInfo list, int step, Runnable then) {
        list.refresh();
        boolean canGoBack = list.getActionList().contains(
                AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
        if (!canGoBack || step >= 40 || !list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) {
            log("  oben nach " + step + " Schritten" + (canGoBack ? " (Liste meldet: weiter möglich)" : ""));
            handler.postDelayed(then, 600);
            return;
        }
        handler.postDelayed(() -> scrollBack(list, step + 1, then), 250);
    }

    private void fling(int times, Runnable then) {
        if (times <= 0) {
            handler.postDelayed(then, 800);
            return;
        }
        Rect s = screen();
        Path p = new Path();
        p.moveTo(s.width() / 2f, s.height() * 0.30f);
        p.lineTo(s.width() / 2f, s.height() * 0.75f);
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, 120)).build();
        boolean[] settled = {false};
        Runnable next = () -> {
            if (settled[0]) return;
            settled[0] = true;
            handler.postDelayed(() -> fling(times - 1, then), 400);
        };
        // Ohne Rückmeldung von Android nicht hängen bleiben.
        handler.postDelayed(() -> {
            if (!settled[0]) log("  Wischen nach oben ohne Rückmeldung – mache weiter");
            next.run();
        }, 1500);
        boolean ok = dispatchGesture(g, new GestureResultCallback() {
            @Override
            public void onCompleted(GestureDescription d) {
                next.run();
            }

            @Override
            public void onCancelled(GestureDescription d) {
                if (settled[0]) return;
                settled[0] = true;
                log("  Wischen nach oben abgebrochen");
                seqAbort = true;
                handler.post(then);
            }
        }, handler);
        if (!ok) next.run();
    }

    /** Größte senkrecht scrollbare Liste (nicht die waagrechten Bilder- oder Chip-Leisten). */
    private AccessibilityNodeInfo largestScrollable(AccessibilityNodeInfo node, AccessibilityNodeInfo best,
                                                    int[] count) {
        if (node == null || count[0]++ > 4000) return best;
        if (node.isScrollable()) {
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            Rect b = new Rect();
            if (best != null) best.getBoundsInScreen(b);
            if (r.height() > screen().height() / 2 && (best == null || r.height() * r.width() > b.height() * b.width())) {
                best = node;
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            best = largestScrollable(node.getChild(i), best, count);
        }
        return best;
    }

    /** Bereich der größten senkrecht scrollbaren Liste, falls sie gut erkennbar ist. */
    private Rect scrollArea() {
        AccessibilityNodeInfo node = largestScrollable(appRoot(), null, new int[]{0});
        if (node == null) return null;
        Rect r = new Rect();
        node.getBoundsInScreen(r);
        Rect s = screen();
        r.intersect(s);
        return r.width() >= s.width() / 4 && r.height() >= s.height() / 2 ? r : null;
    }

    /** Vordergrund-App aus dem echten Fenster übernehmen (nach Schriftwechsel o. Ä.). */
    private void syncForeground() {
        String p = appPackage();
        if (p != null && isApp(p)) foreground = p;
    }

    /** Paketname der App, deren Fenster gerade vorn ist, oder null. */
    private String appPackage() {
        AccessibilityNodeInfo root = appRoot();
        CharSequence p = root == null ? null : root.getPackageName();
        return p == null ? null : p.toString();
    }

    /** Hauptfenster der App im Vordergrund. */
    private AccessibilityNodeInfo appRoot() {
        // Das aktive bzw. fokussierte App-Fenster. Nicht einfach das erste: Android listet auch
        // verdeckte Fenster anderer Apps, dann hielt der Knopf die falsche App für „vorn“.
        AccessibilityNodeInfo first = null;
        try {
            for (AccessibilityWindowInfo w : getWindows()) {
                if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null) continue;
                if (w.isActive() || w.isFocused()) return root;
                if (first == null) first = root;
            }
        } catch (RuntimeException ignored) {
        }
        return first;
    }

    /** „Daily Workout, Part 1: Strength 💪“ → „Daily Workout, Part 1 - Strength“. */
    private static String fileTitle(String title) {
        String t = title.replace(":", " -").replaceAll("[^\\p{L}\\p{N} ,.()-]+", "")
                .replaceAll("\\s+", " ").trim();
        return t.length() > 60 ? t.substring(0, 60).trim() : t;
    }

    /**
     * Schreibt die Seitenstruktur (Texte, antippbar, scrollbar, Position) nach
     * Download/Trainingsapp/seitenstruktur.txt – zur Fehlersuche, falls Teile nicht passen.
     */
    private void saveTreeDump(List<String> found) {
        StringBuilder sb = new StringBuilder("Gefundene Teile: ").append(found).append("\n\n");
        dump(appRoot(), 0, sb, new int[]{0});
        String text = sb.toString();
        logWriter.execute(() -> writeDownload("seitenstruktur.txt", text));
    }

    /** Schreibt eine Textdatei nach Download/Trainingsapp (ersetzt eine gleichnamige). */
    private void writeDownload(String name, String text) {
        {
            ContentResolver cr = getContentResolver();
            Uri files = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
            String dir = Environment.DIRECTORY_DOWNLOADS + "/Trainingsapp/";
            try {
                cr.delete(files, MediaStore.Downloads.RELATIVE_PATH + "=? AND "
                        + MediaStore.Downloads.DISPLAY_NAME + "=?", new String[]{dir, name});
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.DISPLAY_NAME, name);
                v.put(MediaStore.Downloads.MIME_TYPE, "text/plain");
                v.put(MediaStore.Downloads.RELATIVE_PATH, dir);
                Uri uri = cr.insert(files, v);
                if (uri != null) {
                    try (OutputStream out = cr.openOutputStream(uri)) {
                        if (out != null) out.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    }
                }
            } catch (Exception ignored) {
            }
        }
    }

    private void dump(AccessibilityNodeInfo n, int depth, StringBuilder sb, int[] count) {
        if (n == null || count[0]++ > 3000) return;
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        for (int i = 0; i < depth; i++) sb.append("  ");
        sb.append(n.getClassName() == null ? "?" : n.getClassName().toString().replaceAll(".*\\.", ""));
        if (isClickable(n)) sb.append(" [klick]");
        if (n.isScrollable()) sb.append(" [scroll]");
        sb.append(' ').append(r.toShortString());
        CharSequence t = n.getText(), d = n.getContentDescription();
        if (t != null) sb.append(" text=\"").append(t.toString().replace("\n", "⏎")).append('"');
        if (d != null) sb.append(" desc=\"").append(d.toString().replace("\n", "⏎")).append('"');
        sb.append('\n');
        for (int i = 0; i < n.getChildCount(); i++) dump(n.getChild(i), depth + 1, sb, count);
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
