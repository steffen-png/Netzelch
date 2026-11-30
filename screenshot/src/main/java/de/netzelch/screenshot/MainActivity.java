package de.netzelch.screenshot;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentUris;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Size;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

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

    private SharedPreferences prefs;
    private TextView serviceStatus, targetText, galleryTitle, updateStatus;
    private Button serviceButton, updateButton;
    private View restrictedHelp;
    private Switch enabledSwitch;
    private LinearLayout grid;
    private TextView driveStatus;
    private final List<Uri> shownUris = new ArrayList<>();
    private final SharedPreferences.OnSharedPreferenceChangeListener driveListener = (p, key) -> {
        if (Uploader.KEY_STATUS.equals(key) || Uploader.KEY_PENDING.equals(key)) {
            runOnUiThread(this::refreshDrive);
        }
        // Hochgeladene Bilder können gelöscht worden sein: Vorschau neu laden.
        if (Uploader.KEY_PENDING.equals(key)) runOnUiThread(this::loadGallery);
    };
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
        TextView sub = text("Tippen: Screenshot · Lange drücken: langer Screenshot · Doppeltippen: alle Trainingsteile · Ziehen: verschieben",
                13, false);
        sub.setTextColor(MUTED);
        sub.setPadding(0, dp(4), 0, dp(8));
        root.addView(sub);

        root.addView(buildServiceCard());
        root.addView(buildButtonCard());
        root.addView(buildDriveCard());
        root.addView(buildGalleryCard());
        root.addView(buildUpdateCard());

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFitsSystemWindows(true);
        scroll.addView(root);
        setContentView(scroll);

        prefs.registerOnSharedPreferenceChangeListener(driveListener);
        checkForUpdate();
    }

    @Override
    protected void onDestroy() {
        prefs.unregisterOnSharedPreferenceChangeListener(driveListener);
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshService();
        refreshTarget();
        refreshDrive();
        Uploader.schedule(this);
        loadGallery();
    }

    // -------------------------------------------------------- Bedienungshilfe

    private View buildServiceCard() {
        LinearLayout card = card("1. Bedienungshilfe einschalten");

        serviceStatus = text("", 15, true);
        serviceStatus.setPadding(0, dp(6), 0, dp(8));
        card.addView(serviceStatus);

        serviceButton = button("Einstellungen öffnen",
                v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        card.addView(serviceButton);

        LinearLayout help = new LinearLayout(this);
        help.setOrientation(LinearLayout.VERTICAL);
        TextView steps = text("Dort „Screenshot-Knopf“ antippen (oft unter „Installierte Apps“ "
                + "oder „Heruntergeladene Apps“) und einschalten.\n\n"
                + "Ist der Schalter gesperrt („Eingeschränkte Einstellung“)? Dann App-Info öffnen, "
                + "oben rechts ⋮ antippen, „Eingeschränkte Einstellungen zulassen“ wählen und es "
                + "noch einmal versuchen.", 13, false);
        steps.setTextColor(MUTED);
        steps.setPadding(0, dp(10), 0, dp(6));
        help.addView(steps);
        help.addView(button("App-Info öffnen", v -> startActivity(
                new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", getPackageName(), null)))));
        restrictedHelp = help;
        card.addView(help);
        return card;
    }

    private void refreshService() {
        boolean on = serviceEnabled();
        serviceStatus.setText(on ? "✓ Aktiv" : "Aus – der Knopf erscheint erst danach.");
        serviceStatus.setTextColor(on ? GOOD : WARN);
        serviceButton.setText(on ? "Bedienungshilfen-Einstellungen" : "Einstellungen öffnen");
        restrictedHelp.setVisibility(on ? View.GONE : View.VISIBLE);
    }

    private boolean serviceEnabled() {
        if (ShotService.running) return true;
        AccessibilityManager am = getSystemService(AccessibilityManager.class);
        for (AccessibilityServiceInfo info :
                am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
            ServiceInfo s = info.getResolveInfo().serviceInfo;
            if (s.packageName.equals(getPackageName()) && s.name.equals(ShotService.class.getName())) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ Knopf

    private View buildButtonCard() {
        LinearLayout card = card("2. Knopf");

        enabledSwitch = new Switch(this);
        enabledSwitch.setText("Knopf anzeigen");
        enabledSwitch.setTextColor(Color.WHITE);
        enabledSwitch.setTextSize(16);
        enabledSwitch.setChecked(prefs.getBoolean(ShotService.KEY_ENABLED, true));
        enabledSwitch.setPadding(0, dp(8), 0, dp(8));
        enabledSwitch.setOnCheckedChangeListener((b, checked) ->
                prefs.edit().putBoolean(ShotService.KEY_ENABLED, checked).apply());
        card.addView(enabledSwitch);

        TextView label = text("Nur in dieser App anzeigen:", 14, false);
        label.setTextColor(MUTED);
        label.setPadding(0, dp(8), 0, 0);
        card.addView(label);

        targetText = text("", 17, true);
        targetText.setPadding(0, dp(2), 0, dp(8));
        card.addView(targetText);

        card.addView(button("Trainingsapp wählen", v -> pickApp()));
        return card;
    }

    private void refreshTarget() {
        String target = prefs.getString(ShotService.KEY_TARGET, "");
        targetText.setText(target.isEmpty() ? "Überall (alle Apps)" : appLabel(target));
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
        names[0] = "Überall (alle Apps)";
        for (int i = 0; i < apps.size(); i++) names[i + 1] = apps.get(i)[0];

        new AlertDialog.Builder(this)
                .setTitle("Knopf nur zeigen in …")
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

    // ------------------------------------------------------------ Google Drive

    private View buildDriveCard() {
        LinearLayout card = card("Google Drive");

        TextView steps = text("Einmalig einrichten (am besten am Computer, geht auch am Handy):\n"
                + "1. „Skript kopieren“ tippen und das Skript z. B. per Mail an dich schicken.\n"
                + "2. script.google.com öffnen → „Neues Projekt“ → alles im Editor durch das "
                + "Skript ersetzen → Speichern.\n"
                + "3. „Bereitstellen“ → „Neue Bereitstellung“ → Typ „Web-App“. Ausführen als: Ich. "
                + "Zugriff: Jeder. → „Bereitstellen“ und den Zugriff auf Drive erlauben.\n"
                + "4. Die angezeigte Web-App-URL (endet auf /exec) unten einfügen und „Testen“ tippen.\n\n"
                + "Die Bilder landen im Drive-Ordner „Trainingsapp“. Das Skript läuft in deinem "
                + "eigenen Google-Konto und nimmt nur Bilder mit dem geheimen Schlüssel an.", 13, false);
        steps.setTextColor(MUTED);
        steps.setPadding(0, dp(6), 0, dp(8));
        card.addView(steps);

        card.addView(button("Skript kopieren", v -> {
            ClipboardManager cm = getSystemService(ClipboardManager.class);
            cm.setPrimaryClip(ClipData.newPlainText("Drive-Skript", Uploader.script(this)));
            Toast.makeText(this, "Skript kopiert.", Toast.LENGTH_SHORT).show();
        }));

        EditText url = new EditText(this);
        url.setHint("https://script.google.com/macros/s/…/exec");
        url.setHintTextColor(MUTED);
        url.setTextColor(Color.WHITE);
        url.setTextSize(14);
        url.setSingleLine(true);
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        url.setText(prefs.getString(Uploader.KEY_URL, ""));
        url.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable e) {
                prefs.edit().putString(Uploader.KEY_URL, e.toString().trim()).apply();
            }
        });
        card.addView(url);

        card.addView(button("Testen", v -> {
            driveStatus.setText("Teste …");
            new Thread(() -> {
                Uploader.Result r = Uploader.ping(this);
                runOnUiThread(() -> {
                    driveStatus.setText(r.message);
                    driveStatus.setTextColor(r.ok ? GOOD : WARN);
                    if (r.ok) Uploader.restart(this);
                });
            }).start();
        }));

        Switch auto = new Switch(this);
        auto.setText("Neue Screenshots automatisch hochladen");
        auto.setTextColor(Color.WHITE);
        auto.setTextSize(16);
        auto.setPadding(0, dp(10), 0, dp(6));
        auto.setChecked(prefs.getBoolean(Uploader.KEY_AUTO, false));
        auto.setOnCheckedChangeListener((b, on) -> prefs.edit().putBoolean(Uploader.KEY_AUTO, on).apply());
        card.addView(auto);

        Switch delete = new Switch(this);
        delete.setText("Nach dem Hochladen vom Handy löschen");
        delete.setTextColor(Color.WHITE);
        delete.setTextSize(16);
        delete.setPadding(0, dp(6), 0, dp(6));
        delete.setChecked(prefs.getBoolean(Uploader.KEY_DELETE, true));
        delete.setOnCheckedChangeListener((b, on) -> prefs.edit().putBoolean(Uploader.KEY_DELETE, on).apply());
        card.addView(delete);

        card.addView(button("Bisherige Screenshots hochladen", v -> {
            if (!Uploader.configured(this)) {
                Toast.makeText(this, "Bitte zuerst die URL eintragen.", Toast.LENGTH_SHORT).show();
                return;
            }
            for (Uri u : shownUris) Uploader.add(this, u);
            Toast.makeText(this, shownUris.size() + " Bilder vorgemerkt.", Toast.LENGTH_SHORT).show();
        }));

        driveStatus = text("", 13, false);
        driveStatus.setPadding(0, dp(8), 0, 0);
        card.addView(driveStatus);
        return card;
    }

    private void refreshDrive() {
        int waiting = Uploader.pending(this).size();
        String last = prefs.getString(Uploader.KEY_STATUS, "");
        String text = (waiting > 0 ? "Wartend: " + waiting + "\n" : "") + (last.isEmpty() ? "" : "Zuletzt: " + last);
        driveStatus.setText(text.isEmpty() ? (Uploader.configured(this) ? "Eingerichtet." : "Noch nicht eingerichtet.") : text);
        driveStatus.setTextColor(MUTED);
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
            runOnUiThread(() -> {
                shownUris.clear();
                shownUris.addAll(uris);
                showGallery(new ArrayList<>(shown), thumbs, total);
            });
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
