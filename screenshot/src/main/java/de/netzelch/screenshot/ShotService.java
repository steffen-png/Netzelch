package de.netzelch.screenshot;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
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
import android.widget.ImageView;
import android.widget.Toast;

import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Vordergrund-Dienst mit schwebendem Kamera-Knopf. Er spiegelt den Bildschirm über die
 * Bildschirmaufnahme-Schnittstelle in einen Puffer; ein Tipp auf den Knopf speichert das
 * aktuelle Bild. Tippen: Screenshot · Ziehen: verschieben · Lange drücken: App öffnen.
 */
public class ShotService extends Service {

    static final String PREFS = "settings";
    static final String KEY_TARGET = "target";
    static final String KEY_X = "x";
    static final String KEY_Y = "y";
    static final String KEY_STATE = "state";
    static final String FOLDER = Environment.DIRECTORY_PICTURES + "/Trainingsapp/";

    static final String EXTRA_CODE = "code";
    static final String EXTRA_DATA = "data";
    static final String ACTION_STOP = "de.netzelch.screenshot.STOP";

    private static final String CHANNEL = "knopf";
    private static final int SIZE_DP = 56;
    private static final int IDLE = Color.argb(0xD0, 0x1B, 0x1F, 0x2A);
    private static final int OK = Color.rgb(0x2E, 0x8B, 0x3E);
    private static final int ERROR = Color.rgb(0xD6, 0x28, 0x39);

    /** Gesetzt, solange der Knopf läuft. Die App zeigt damit den Status an. */
    static volatile boolean running;

    private final Handler main = new Handler(Looper.getMainLooper());
    private HandlerThread thread;
    private Handler capture;

    private SharedPreferences prefs;
    private WindowManager wm;
    private int densityDpi;
    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private int width, height;
    /** Neuestes Bild des Bildschirms, nur im Capture-Thread benutzt. */
    private Image latest;

    private ImageView button;
    private WindowManager.LayoutParams lp;
    private boolean attached;
    private boolean busy;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        // Muss vor getMediaProjection laufen (Android 14).
        startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        if (projection != null) return START_NOT_STICKY;

        @SuppressWarnings("deprecation")
        Intent data = intent.getParcelableExtra(EXTRA_DATA);
        int code = intent.getIntExtra(EXTRA_CODE, 0);
        MediaProjectionManager mpm = getSystemService(MediaProjectionManager.class);
        try {
            projection = data == null ? null : mpm.getMediaProjection(code, data);
        } catch (RuntimeException e) {
            projection = null;
        }
        if (projection == null) {
            Toast.makeText(this, "Bildschirmaufnahme wurde nicht erlaubt.", Toast.LENGTH_LONG).show();
            stopSelf();
            return START_NOT_STICKY;
        }
        projection.registerCallback(new MediaProjection.Callback() {
            @Override
            public void onStop() {
                // z. B. über das Aufnahme-Symbol in der Statusleiste beendet
                stopSelf();
            }
        }, main);

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        Display d = getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        Context windowContext = createDisplayContext(d)
                .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
        wm = windowContext.getSystemService(WindowManager.class);
        densityDpi = getResources().getConfiguration().densityDpi;

        thread = new HandlerThread("capture");
        thread.start();
        capture = new Handler(thread.getLooper());

        Rect s = screen();
        width = s.width();
        height = s.height();
        reader = newReader(width, height);
        display = projection.createVirtualDisplay("Screenshot-Knopf", width, height, densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, capture);

        createButton();
        running = true;
        notifyState();
        return START_NOT_STICKY;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (!running) return;
        Rect s = screen();
        if (s.width() != width || s.height() != height) {
            // Gedreht: Puffer an die neue Bildschirmgröße anpassen.
            int w = s.width(), h = s.height();
            capture.post(() -> {
                if (display == null) return;
                ImageReader old = reader;
                reader = newReader(w, h);
                display.resize(w, h, densityDpi);
                display.setSurface(reader.getSurface());
                width = w;
                height = h;
                if (latest != null) latest.close();
                latest = null;
                old.close();
            });
        }
        if (attached) {
            clamp();
            wm.updateViewLayout(button, lp);
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        if (attached) wm.removeView(button);
        attached = false;
        if (capture != null) {
            capture.post(() -> {
                if (display != null) display.release();
                display = null;
                if (latest != null) latest.close();
                latest = null;
                if (reader != null) reader.close();
                reader = null;
            });
            thread.quitSafely();
        }
        if (projection != null) {
            MediaProjection p = projection;
            projection = null;
            p.stop();
        }
        notifyState();
        super.onDestroy();
    }

    private void notifyState() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putLong(KEY_STATE, System.nanoTime()).apply();
    }

    // --------------------------------------------------------------- Puffer

    private ImageReader newReader(int w, int h) {
        ImageReader r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3);
        // Immer nur das neueste Bild behalten.
        r.setOnImageAvailableListener(ir -> {
            Image img;
            try {
                img = ir.acquireLatestImage();
            } catch (IllegalStateException e) {
                return;
            }
            if (img == null) return;
            if (ir != reader) {
                img.close();
                return;
            }
            if (latest != null) latest.close();
            latest = img;
        }, capture);
        return r;
    }

    /** Wandelt das neueste Bild in ein Bitmap. Läuft im Capture-Thread. */
    private Bitmap grab() {
        Image img = latest;
        if (img == null) return null;
        Image.Plane plane = img.getPlanes()[0];
        int pixelStride = plane.getPixelStride();
        int rowStride = plane.getRowStride();
        int w = img.getWidth(), h = img.getHeight();
        ByteBuffer buf = plane.getBuffer();
        buf.rewind();
        Bitmap padded = Bitmap.createBitmap(rowStride / pixelStride, h, Bitmap.Config.ARGB_8888);
        padded.copyPixelsFromBuffer(buf);
        if (padded.getWidth() == w) return padded;
        Bitmap exact = Bitmap.createBitmap(padded, 0, 0, w, h);
        padded.recycle();
        return exact;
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
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        Rect screen = screen();
        lp.x = prefs.getInt(KEY_X, screen.width() - size - dp(8));
        lp.y = prefs.getInt(KEY_Y, screen.height() / 3);
        clamp();

        button.setOnTouchListener(new DragListener());
        wm.addView(button, lp);
        attached = true;
    }

    private final class DragListener implements View.OnTouchListener {
        private final int slop = ViewConfiguration.get(ShotService.this).getScaledTouchSlop();
        private float downX, downY;
        private int startX, startY;
        private boolean dragging, longPressed;

        private final Runnable longPress = () -> {
            longPressed = true;
            vibrate(40);
            startActivity(new Intent(ShotService.this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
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
                    main.postDelayed(longPress, ViewConfiguration.getLongPressTimeout());
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                    if (!dragging && !longPressed && Math.hypot(dx, dy) > slop) {
                        dragging = true;
                        main.removeCallbacks(longPress);
                    }
                    if (dragging) {
                        lp.x = startX + Math.round(dx);
                        lp.y = startY + Math.round(dy);
                        clamp();
                        wm.updateViewLayout(button, lp);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    main.removeCallbacks(longPress);
                    if (dragging) {
                        prefs.edit().putInt(KEY_X, lp.x).putInt(KEY_Y, lp.y).apply();
                    } else if (!longPressed) {
                        shoot();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    main.removeCallbacks(longPress);
                    return true;
            }
            return false;
        }
    }

    // ------------------------------------------------------------ Screenshot

    private void shoot() {
        if (busy) return;
        busy = true;
        // Knopf ausblenden und warten, bis ein Bild ohne Knopf im Puffer liegt.
        button.setVisibility(View.INVISIBLE);
        main.postDelayed(() -> capture.post(() -> {
            Bitmap bitmap = null;
            try {
                bitmap = grab();
            } catch (RuntimeException ignored) {
            }
            Bitmap result = bitmap;
            main.post(() -> {
                button.setVisibility(View.VISIBLE);
                if (result == null) {
                    failed("Noch kein Bild – bitte gleich noch einmal.");
                } else {
                    vibrate(25);
                    flash(OK);
                }
            });
            if (result != null) save(result);
        }), 250);
    }

    /** Speichert als PNG in Bilder/Trainingsapp. Läuft im Capture-Thread. */
    private void save(Bitmap bitmap) {
        String name = label() + "_"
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
            main.post(() -> busy = false);
        } catch (Exception e) {
            if (uri != null) cr.delete(uri, null, null);
            main.post(() -> failed("Speichern fehlgeschlagen."));
        } finally {
            bitmap.recycle();
        }
    }

    private void failed(String message) {
        busy = false;
        flash(ERROR);
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    // ---------------------------------------------------------------- Hilfen

    /** Name der gewählten Trainingsapp für den Dateinamen, z. B. „Strava“. */
    private String label() {
        String pkg = prefs.getString(KEY_TARGET, "");
        if (pkg.isEmpty()) return "Screenshot";
        try {
            ApplicationInfo info = getPackageManager().getApplicationInfo(pkg, 0);
            String l = getPackageManager().getApplicationLabel(info).toString()
                    .replaceAll("[^\\p{L}\\p{N}._-]+", "-").replaceAll("^-+|-+$", "");
            return l.isEmpty() ? "Screenshot" : l;
        } catch (PackageManager.NameNotFoundException e) {
            return "Screenshot";
        }
    }

    private Notification notification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Screenshot-Knopf",
                NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop = PendingIntent.getService(this, 0,
                new Intent(this, ShotService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE);
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_shutter)
                .setContentTitle("Screenshot-Knopf ist aktiv")
                .setContentText("Tippen auf den Knopf speichert einen Screenshot.")
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "Beenden", stop).build())
                .setOngoing(true)
                .build();
    }

    private void flash(int color) {
        setColor(color);
        main.postDelayed(() -> setColor(IDLE), 500);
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
        return wm.getMaximumWindowMetrics().getBounds();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
