package de.netzelch.screenshot;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentUris;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Size;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Einrichtung, Auswahl der Trainingsapp und Übersicht der gespeicherten Screenshots. */
public class MainActivity extends Activity {

    private static final String RELEASE =
            "https://github.com/steffen-png/Netzelch/releases/download/screenshot/";

    private static final int BG = Color.rgb(0x12, 0x14, 0x1A);
    private static final int CARD = Color.rgb(0x23, 0x27, 0x33);
    private static final int ACCENT = Color.rgb(0x2E, 0xC4, 0xB6);
    private static final int GOOD = Color.rgb(0x3D, 0xC1, 0x5A);
    private static final int WARN = Color.rgb(0xE8, 0x8B, 0x1A);
    private static final int MUTED = Color.rgb(0x8A, 0x90, 0xA0);
    private static final int MAX_SHOTS = 60;

    private static final int REQ_CAPTURE = 1;
    private static final int REQ_NOTIFY = 2;

    private SharedPreferences prefs;
    private TextView overlayStatus, overlayHelp, targetText, galleryTitle, updateStatus;
    private Button overlayButton, startButton, updateButton;
    /** Der Dienst meldet Start und Ende über diesen Schlüssel. */
    private final SharedPreferences.OnSharedPreferenceChangeListener stateListener = (p, key) -> {
        if (ShotService.KEY_STATE.equals(key)) refreshButton();
    };
    private LinearLayout grid;
    private int latestVersion = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(ShotService.PREFS, MODE_PRIVATE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, pad);

        TextView title = text("Screenshot-Knopf", 24, true);
        root.addView(title);
        TextView sub = text("Tippen: Screenshot · Ziehen: verschieben · Lange drücken: diese App öffnen",
                13, false);
        sub.setTextColor(MUTED);
        sub.setPadding(0, dp(4), 0, dp(8));
        root.addView(sub);

        root.addView(buildSetupCard());
        root.addView(buildButtonCard());
        root.addView(buildGalleryCard());
        root.addView(buildUpdateCard());

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFitsSystemWindows(true);
        scroll.addView(root);
        setContentView(scroll);

        prefs.registerOnSharedPreferenceChangeListener(stateListener);
        checkForUpdate();
    }

    @Override
    protected void onDestroy() {
        prefs.unregisterOnSharedPreferenceChangeListener(stateListener);
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshSetup();
        refreshButton();
        refreshTarget();
        loadGallery();
    }

    // ------------------------------------------------------------- Einrichtung

    private View buildSetupCard() {
        LinearLayout card = card("1. Einmalig: Einblenden erlauben");

        overlayStatus = text("", 15, true);
        overlayStatus.setPadding(0, dp(6), 0, dp(8));
        card.addView(overlayStatus);

        overlayButton = button("Erlauben", v -> startActivity(
                new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.fromParts("package", getPackageName(), null))));
        card.addView(overlayButton);

        overlayHelp = text("Dort „Über anderen Apps einblenden“ für Screenshot-Knopf einschalten "
                + "und mit Zurück hierher wechseln.", 13, false);
        overlayHelp.setTextColor(MUTED);
        overlayHelp.setPadding(0, dp(8), 0, 0);
        card.addView(overlayHelp);
        return card;
    }

    private void refreshSetup() {
        boolean ok = Settings.canDrawOverlays(this);
        overlayStatus.setText(ok ? "✓ Erlaubt" : "Noch nicht erlaubt");
        overlayStatus.setTextColor(ok ? GOOD : WARN);
        overlayButton.setVisibility(ok ? View.GONE : View.VISIBLE);
        overlayHelp.setVisibility(ok ? View.GONE : View.VISIBLE);
    }

    // ------------------------------------------------------------------ Knopf

    private View buildButtonCard() {
        LinearLayout card = card("2. Knopf");

        startButton = button("", v -> {
            if (ShotService.running) {
                startService(new Intent(this, ShotService.class).setAction(ShotService.ACTION_STOP));
            } else {
                start();
            }
        });
        startButton.setTextSize(18);
        card.addView(startButton);

        TextView note = text("Android fragt bei jedem Start, ob die App den Bildschirm aufnehmen darf: "
                + "„Gesamten Bildschirm“ wählen und „Starten“ tippen. Solange der Knopf läuft, "
                + "zeigt Android oben ein Aufnahme-Symbol. Gespeichert wird nur beim Tippen.", 13, false);
        note.setTextColor(MUTED);
        note.setPadding(0, dp(8), 0, dp(4));
        card.addView(note);

        TextView label = text("Nach dem Start öffnen:", 14, false);
        label.setTextColor(MUTED);
        label.setPadding(0, dp(10), 0, 0);
        card.addView(label);

        targetText = text("", 17, true);
        targetText.setPadding(0, dp(2), 0, dp(8));
        card.addView(targetText);

        card.addView(button("Trainingsapp wählen", v -> pickApp()));
        return card;
    }

    private void refreshButton() {
        startButton.setText(ShotService.running ? "Knopf beenden" : "Knopf starten");
    }

    private void start() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Bitte zuerst das Einblenden erlauben (Schritt 1).",
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED && Build.VERSION.SDK_INT >= 33
                && !prefs.getBoolean("askedNotifications", false)) {
            // Einmal fragen: Über die Benachrichtigung lässt sich der Knopf beenden.
            prefs.edit().putBoolean("askedNotifications", true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFY);
            return;
        }
        MediaProjectionManager mpm = getSystemService(MediaProjectionManager.class);
        Intent consent = Build.VERSION.SDK_INT >= 34
                ? mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                : mpm.createScreenCaptureIntent();
        startActivityForResult(consent, REQ_CAPTURE);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        if (requestCode == REQ_NOTIFY) start();
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_CAPTURE) return;
        if (resultCode != RESULT_OK || data == null) {
            Toast.makeText(this, "Ohne Erlaubnis kann der Knopf keine Screenshots machen.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        startForegroundService(new Intent(this, ShotService.class)
                .putExtra(ShotService.EXTRA_CODE, resultCode)
                .putExtra(ShotService.EXTRA_DATA, data));

        String target = prefs.getString(ShotService.KEY_TARGET, "");
        Intent app = target.isEmpty() ? null : getPackageManager().getLaunchIntentForPackage(target);
        if (app != null) {
            startActivity(app);
        } else {
            moveTaskToBack(true);
        }
    }

    private void refreshTarget() {
        String target = prefs.getString(ShotService.KEY_TARGET, "");
        targetText.setText(target.isEmpty() ? "Nichts (zurück zum Startbildschirm)" : appLabel(target));
        targetText.setTextColor(target.isEmpty() ? Color.WHITE : ACCENT);
    }

    private void pickApp() {
        PackageManager pm = getPackageManager();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<String[]> apps = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        for (ResolveInfo r : pm.queryIntentActivities(launcher, 0)) {
            String pkg = r.activityInfo.packageName;
            if (pkg.equals(getPackageName()) || seen.contains(pkg)) continue;
            seen.add(pkg);
            apps.add(new String[]{r.loadLabel(pm).toString(), pkg});
        }
        Collections.sort(apps, (a, b) -> a[0].compareToIgnoreCase(b[0]));

        String[] names = new String[apps.size() + 1];
        names[0] = "Nichts (zurück zum Startbildschirm)";
        for (int i = 0; i < apps.size(); i++) names[i + 1] = apps.get(i)[0];

        new AlertDialog.Builder(this)
                .setTitle("Nach dem Start öffnen …")
                .setItems(names, (d, which) -> {
                    String pkg = which == 0 ? "" : apps.get(which - 1)[1];
                    prefs.edit().putString(ShotService.KEY_TARGET, pkg).apply();
                    refreshTarget();
                })
                .show();
    }

    private String appLabel(String pkg) {
        try {
            ApplicationInfo info = getPackageManager().getApplicationInfo(pkg, 0);
            return getPackageManager().getApplicationLabel(info).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkg + " (nicht installiert)";
        }
    }

    // ---------------------------------------------------------------- Galerie

    private View buildGalleryCard() {
        LinearLayout card = card("Gespeicherte Screenshots");
        galleryTitle = (TextView) card.getChildAt(0);

        TextView hint = text("Ordner „Bilder/Trainingsapp“, auch in der Galerie-App. "
                + "Tippen: öffnen · Lange drücken: teilen oder löschen", 13, false);
        hint.setTextColor(MUTED);
        hint.setPadding(0, dp(4), 0, dp(8));
        card.addView(hint);

        grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        card.addView(grid);
        return card;
    }

    private void loadGallery() {
        new Thread(() -> {
            List<Uri> uris = new ArrayList<>();
            Uri collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
            // Ohne Leseberechtigung liefert Android nur Bilder, die diese App selbst gespeichert hat.
            try (Cursor c = getContentResolver().query(collection,
                    new String[]{MediaStore.Images.Media._ID},
                    MediaStore.Images.Media.RELATIVE_PATH + "=?",
                    new String[]{ShotService.FOLDER},
                    MediaStore.Images.Media.DATE_ADDED + " DESC")) {
                while (c != null && c.moveToNext()) {
                    uris.add(ContentUris.withAppendedId(collection, c.getLong(0)));
                }
            } catch (Exception ignored) {
            }
            int total = uris.size();
            List<Uri> shown = uris.subList(0, Math.min(total, MAX_SHOTS));
            Bitmap[] thumbs = new Bitmap[shown.size()];
            int px = dp(200);
            for (int i = 0; i < thumbs.length; i++) {
                try {
                    thumbs[i] = getContentResolver().loadThumbnail(shown.get(i), new Size(px, px), null);
                } catch (Exception ignored) {
                }
            }
            runOnUiThread(() -> showGallery(new ArrayList<>(shown), thumbs, total));
        }).start();
    }

    private void showGallery(List<Uri> uris, Bitmap[] thumbs, int total) {
        if (isFinishing()) return;
        galleryTitle.setText("Gespeicherte Screenshots (" + total + ")");
        grid.removeAllViews();
        if (uris.isEmpty()) {
            TextView empty = text("Noch keine Screenshots.", 14, false);
            empty.setTextColor(MUTED);
            grid.addView(empty);
            return;
        }
        LinearLayout row = null;
        for (int i = 0; i < uris.size(); i++) {
            if (i % 3 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                grid.addView(row);
            }
            Uri uri = uris.get(i);
            ImageView img = new ImageView(this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setBackgroundColor(Color.BLACK);
            if (thumbs[i] != null) img.setImageBitmap(thumbs[i]);
            img.setOnClickListener(v -> open(uri));
            img.setOnLongClickListener(v -> {
                actions(uri);
                return true;
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(170), 1f);
            lp.setMargins(dp(3), dp(3), dp(3), dp(3));
            row.addView(img, lp);
        }
        // Letzte Reihe auffüllen, damit alle Bilder gleich breit sind.
        for (int i = uris.size() % 3; i != 0 && i < 3; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(170), 1f);
            lp.setMargins(dp(3), dp(3), dp(3), dp(3));
            row.addView(new View(this), lp);
        }
        if (total > uris.size()) {
            TextView more = text("… und " + (total - uris.size()) + " ältere in der Galerie.", 13, false);
            more.setTextColor(MUTED);
            more.setPadding(0, dp(6), 0, 0);
            grid.addView(more);
        }
    }

    private void open(Uri uri) {
        Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/png")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(i);
        } catch (Exception e) {
            share(uri);
        }
    }

    private void share(Uri uri) {
        Intent i = new Intent(Intent.ACTION_SEND).setType("image/png")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(i, "Screenshot teilen"));
    }

    private void actions(Uri uri) {
        new AlertDialog.Builder(this)
                .setItems(new String[]{"Teilen", "Löschen"}, (d, which) -> {
                    if (which == 0) {
                        share(uri);
                    } else {
                        try {
                            getContentResolver().delete(uri, null, null);
                        } catch (Exception ignored) {
                        }
                        loadGallery();
                    }
                })
                .show();
    }

    // ----------------------------------------------------------------- Update

    private View buildUpdateCard() {
        LinearLayout card = card("App-Update");

        TextView version = text("Installiert: " + versionName(), 14, false);
        version.setPadding(0, dp(6), 0, 0);
        card.addView(version);

        updateStatus = text("Suche nach Updates …", 14, false);
        updateStatus.setTextColor(MUTED);
        updateStatus.setPadding(0, dp(4), 0, dp(10));
        card.addView(updateStatus);

        updateButton = button("Nach Updates suchen", v -> {
            if (latestVersion > versionCode()) {
                // Android erlaubt Apps außerhalb eines Stores kein Selbst-Update,
                // daher lädt der Browser die neue Version.
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(RELEASE + "Screenshot.apk")));
            } else {
                checkForUpdate();
            }
        });
        card.addView(updateButton);

        TextView how = text("Der Browser lädt die neue Version. Danach die Datei öffnen und "
                + "„Aktualisieren“ tippen. Die Screenshots bleiben erhalten.", 12, false);
        how.setTextColor(MUTED);
        how.setPadding(0, dp(8), 0, 0);
        card.addView(how);
        return card;
    }

    private void checkForUpdate() {
        updateStatus.setText("Suche nach Updates …");
        updateButton.setEnabled(false);
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(RELEASE + "version.txt").openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(10000);
                c.setUseCaches(false);
                int latest;
                try (BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream()))) {
                    latest = Integer.parseInt(in.readLine().trim());
                } finally {
                    c.disconnect();
                }
                runOnUiThread(() -> {
                    latestVersion = latest;
                    boolean available = latest > versionCode();
                    showUpdateState(available ? "Neue Version 1." + latest + " verfügbar"
                            : "Die App ist aktuell.", available);
                });
            } catch (Exception e) {
                runOnUiThread(() -> showUpdateState("Keine Verbindung zum Update-Server.", false));
            }
        }).start();
    }

    private void showUpdateState(String status, boolean available) {
        updateStatus.setText(status);
        updateStatus.setTextColor(available ? WARN : MUTED);
        updateButton.setText(available ? "Update herunterladen" : "Nach Updates suchen");
        updateButton.setEnabled(true);
    }

    private long versionCode() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).getLongVersionCode();
        } catch (Exception e) {
            return 0;
        }
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    // ---------------------------------------------------------------- Hilfen

    private LinearLayout card(String title) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(14);
        card.setPadding(pad, pad, pad, pad);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        bg.setCornerRadius(dp(16));
        card.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        card.setLayoutParams(lp);

        TextView t = text(title, 17, true);
        t.setTextColor(ACCENT);
        card.addView(t);
        return card;
    }

    private Button button(String label, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(click);
        return b;
    }

    private TextView text(String s, int sp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(Color.WHITE);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.START);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
