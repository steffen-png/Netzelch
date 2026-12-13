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

/**
 * Zwei Reiter: „Bedienung“ (Status, Bedienhilfe, Screenshots) und „Einstellungen“
 * (Bedienungshilfe, Trainingsapp, Google Drive, Update).
 */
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
    private TextView driveStatus, opService, opTarget, opDrive;
    private Button opSetup;
    private TextView tabOp, tabSettings;
    private View pageOp, pageSettings;
    private boolean updateAvailable;
    private EditText urlField, keyField, folderField;
    private Uri scanPhoto;
    private static final int REQ_SCAN = 7;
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
        root.setBackgroundColor(BG);
        root.setFitsSystemWindows(true);

        // Kopf mit Titel und Reitern
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        head.setPadding(pad, pad, pad, dp(4));
        head.addView(text("Screenshot-Knopf", 24, true));
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setPadding(dp(4), dp(4), dp(4), dp(4));
        GradientDrawable tabsBg = new GradientDrawable();
        tabsBg.setColor(CARD);
        tabsBg.setCornerRadius(dp(14));
        tabs.setBackground(tabsBg);
        tabOp = tab("Bedienung");
        tabSettings = tab("Einstellungen");
        tabs.addView(tabOp, new LinearLayout.LayoutParams(0, dp(44), 1f));
        tabs.addView(tabSettings, new LinearLayout.LayoutParams(0, dp(44), 1f));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(12);
        head.addView(tabs, tlp);
        root.addView(head);

        // Reiter „Bedienung“
        LinearLayout op = page();
        op.addView(buildUpdateBanner());
        op.addView(buildReminderBanner());
        op.addView(buildStatusCard());
        op.addView(buildGalleryCard());
        op.addView(buildHelpCard());

        // Reiter „Einstellungen“
        LinearLayout settings = page();
        settings.addView(buildServiceCard());
        settings.addView(buildButtonCard());
        settings.addView(buildCaptureCard());
        settings.addView(buildDriveCard());
        settings.addView(buildUpdateCard());

        pageOp = scroll(op);
        pageSettings = scroll(settings);
        root.addView(pageOp, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(pageSettings, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);

        tabOp.setOnClickListener(v -> showTab(false));
        tabSettings.setOnClickListener(v -> showTab(true));
        // Ist noch nichts eingerichtet, gleich die Einstellungen zeigen.
        showTab(prefs.getBoolean("tabSettings", !serviceEnabled()));

        prefs.registerOnSharedPreferenceChangeListener(driveListener);
        AppUpdate.schedule(this);
        askForNotifications();
        checkForUpdate();
        handleSetupLink(getIntent());
        handleUpdateIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleSetupLink(intent);
        handleUpdateIntent(intent);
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
        refreshStatus();
        refreshUpdateBanners();
        refreshCapture();
        refreshDrive();
        Uploader.schedule(this);
        loadGallery();
    }

    // ------------------------------------------------------------------ Reiter

    private TextView tab(String label) {
        TextView t = text(label, 16, true);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private void showTab(boolean settings) {
        prefs.edit().putBoolean("tabSettings", settings).apply();
        if (opService != null && !settings) refreshStatus();
        pageOp.setVisibility(settings ? View.GONE : View.VISIBLE);
        pageSettings.setVisibility(settings ? View.VISIBLE : View.GONE);
        styleTab(tabOp, !settings);
        styleTab(tabSettings, settings);
    }

    private void styleTab(TextView t, boolean selected) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(11));
        bg.setColor(selected ? ACCENT : Color.TRANSPARENT);
        t.setBackground(bg);
        t.setTextColor(selected ? BG : Color.WHITE);
        if (t == tabSettings) t.setText(updateAvailable ? "Einstellungen ●" : "Einstellungen");
    }

    private LinearLayout page() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(16), 0, dp(16), dp(16));
        return l;
    }

    private ScrollView scroll(View content) {
        ScrollView sv = new ScrollView(this);
        sv.addView(content);
        return sv;
    }

    // ------------------------------------------------------------- Bedienung

    private View buildStatusCard() {
        LinearLayout card = card("Status");

        opService = text("", 15, true);
        opService.setPadding(0, dp(6), 0, dp(2));
        card.addView(opService);

        opSetup = button("Einrichten", v -> showTab(true));
        card.addView(opSetup);

        enabledSwitch = new Switch(this);
        enabledSwitch.setText("Knopf anzeigen");
        enabledSwitch.setTextColor(Color.WHITE);
        enabledSwitch.setTextSize(16);
        enabledSwitch.setChecked(prefs.getBoolean(ShotService.KEY_ENABLED, true));
        enabledSwitch.setPadding(0, dp(8), 0, dp(4));
        enabledSwitch.setOnCheckedChangeListener((b, checked) ->
                prefs.edit().putBoolean(ShotService.KEY_ENABLED, checked).apply());
        card.addView(enabledSwitch);

        opTarget = text("", 14, false);
        opTarget.setTextColor(MUTED);
        card.addView(opTarget);

        opDrive = text("", 14, false);
        opDrive.setTextColor(MUTED);
        opDrive.setPadding(0, dp(6), 0, 0);
        card.addView(opDrive);
        return card;
    }

    private void refreshStatus() {
        boolean on = serviceEnabled();
        opService.setText(on ? "✓ Bedienungshilfe aktiv" : "Bedienungshilfe aus – der Knopf erscheint erst danach.");
        opService.setTextColor(on ? GOOD : WARN);
        opSetup.setVisibility(on ? View.GONE : View.VISIBLE);
        String target = prefs.getString(ShotService.KEY_TARGET, "");
        opTarget.setText("Knopf erscheint in: " + (target.isEmpty() ? "allen Apps" : appLabel(target)));
    }

    private View buildHelpCard() {
        LinearLayout card = card("So geht's");
        TextView t = text("Tippen: Screenshot\n"
                + "Lange drücken, bis es vibriert, dann loslassen: langer Screenshot (scrollt selbst, endet über „Übungen“)\n"
                + "Doppeltippen: alle Trainingsteile nacheinander\n"
                + "Ziehen: Knopf verschieben\n"
                + "Bildschirm berühren: lange Aufnahme oder Serie abbrechen\n\n"
                + "Punkt am Knopf: orange Zahl = wartet auf Upload (blinkt beim Hochladen), "
                + "grau = kein Internet, rot „!“ = Fehler, grüner Haken = alles in Drive.", 14, false);
        t.setTextColor(Color.rgb(0xC8, 0xCC, 0xD8));
        t.setPadding(0, dp(6), 0, 0);
        t.setLineSpacing(dp(3), 1f);
        card.addView(t);
        return card;
    }

    // -------------------------------------------------------- Bedienungshilfe

    private View buildServiceCard() {
        LinearLayout card = card("Bedienungshilfe");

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

    // --------------------------------------------------------------- Aufnahme

    private static final float[] FONT_SCALES = {0.85f, 0.75f, 0.65f};
    private Switch smallFont;
    private Button fontScaleButton;

    private View buildCaptureCard() {
        LinearLayout card = card("Langer Screenshot");

        smallFont = new Switch(this);
        smallFont.setText("Schrift beim Aufnehmen verkleinern");
        smallFont.setTextColor(Color.WHITE);
        smallFont.setTextSize(16);
        smallFont.setPadding(0, dp(8), 0, dp(4));
        smallFont.setChecked(prefs.getBoolean(ShotService.KEY_SMALL_FONT, false));
        smallFont.setOnCheckedChangeListener((b, on) -> {
            prefs.edit().putBoolean(ShotService.KEY_SMALL_FONT, on).apply();
            if (on && !Settings.System.canWrite(this)) {
                Toast.makeText(this, "Bitte „Systemeinstellungen ändern“ für Screenshot-Knopf erlauben.",
                        Toast.LENGTH_LONG).show();
                startActivity(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                        Uri.fromParts("package", getPackageName(), null)));
            }
            refreshCapture();
        });
        card.addView(smallFont);

        Switch cutHeader = new Switch(this);
        cutHeader.setText("Kopfbereich abschneiden");
        cutHeader.setTextColor(Color.WHITE);
        cutHeader.setTextSize(16);
        cutHeader.setPadding(0, dp(8), 0, dp(4));
        cutHeader.setChecked(prefs.getBoolean(ShotService.KEY_CUT_HEADER, true));
        cutHeader.setOnCheckedChangeListener((b, on) ->
                prefs.edit().putBoolean(ShotService.KEY_CUT_HEADER, on).apply());
        card.addView(cutHeader);
        TextView cutHow = text("Das Bild beginnt an der Überschrift des aufgeklappten Abschnitts. Titel, "
                + "Datum, Warm-up- und Part-Karten fallen weg; das Datum steht im Dateinamen.", 13, false);
        cutHow.setTextColor(MUTED);
        cutHow.setPadding(0, 0, 0, dp(8));
        card.addView(cutHow);

        TextView how = text("Damit lange Titel nicht mit „…“ abgeschnitten werden, wird die Schriftgröße "
                + "des Systems nur während eines langen Screenshots oder einer Serie verkleinert und "
                + "danach zurückgestellt.", 13, false);
        how.setTextColor(MUTED);
        card.addView(how);

        fontScaleButton = button("", v -> {
            float cur = prefs.getFloat(ShotService.KEY_SMALL_FONT_SCALE, 0.75f);
            int i = 0;
            while (i < FONT_SCALES.length && Math.abs(FONT_SCALES[i] - cur) > 0.01f) i++;
            float next = FONT_SCALES[(i + 1) % FONT_SCALES.length];
            prefs.edit().putFloat(ShotService.KEY_SMALL_FONT_SCALE, next).apply();
            refreshCapture();
        });
        card.addView(fontScaleButton);
        return card;
    }

    private void refreshCapture() {
        if (fontScaleButton == null) return;
        float scale = prefs.getFloat(ShotService.KEY_SMALL_FONT_SCALE, 0.75f);
        boolean on = prefs.getBoolean(ShotService.KEY_SMALL_FONT, false);
        boolean allowed = Settings.System.canWrite(this);
        fontScaleButton.setText("Schriftgröße beim Aufnehmen: " + Math.round(scale * 100) + " % (tippen zum Ändern)");
        fontScaleButton.setEnabled(on);
        if (on && !allowed) smallFont.setText("Schrift beim Aufnehmen verkleinern (Erlaubnis fehlt!)");
        else smallFont.setText("Schrift beim Aufnehmen verkleinern");
    }

    private View buildButtonCard() {
        LinearLayout card = card("Trainingsapp");

        TextView label = text("Knopf nur in dieser App anzeigen:", 14, false);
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
                    refreshStatus();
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
                + "Die Bilder landen im unten eingestellten Drive-Ordner. Das Skript läuft in deinem "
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
        urlField = url;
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

        TextView folderLabel = text("Ordner in Drive – Name, Pfad (z. B. Sport/Kernwerk) oder Link "
                + "zu einem Drive-Ordner. Fehlende Ordner werden angelegt:", 13, false);
        folderLabel.setTextColor(MUTED);
        folderLabel.setPadding(0, dp(10), 0, 0);
        card.addView(folderLabel);

        EditText folder = new EditText(this);
        folderField = folder;
        folder.setHint(Uploader.DEFAULT_FOLDER);
        folder.setHintTextColor(MUTED);
        folder.setTextColor(Color.WHITE);
        folder.setTextSize(14);
        folder.setSingleLine(true);
        folder.setText(prefs.getString(Uploader.KEY_FOLDER, ""));
        folder.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable e) {
                prefs.edit().putString(Uploader.KEY_FOLDER, e.toString().trim()).apply();
            }
        });
        card.addView(folder);

        // Der Schlüssel muss auf allen Geräten gleich sein: Das Skript merkt sich den ersten.
        TextView keyLabel = text("Geheimer Schlüssel – auf allen Geräten gleich. Für ein zweites "
                + "Gerät hier den Schlüssel vom ersten Gerät einfügen:", 13, false);
        keyLabel.setTextColor(MUTED);
        keyLabel.setPadding(0, dp(10), 0, 0);
        card.addView(keyLabel);

        EditText key = new EditText(this);
        keyField = key;
        key.setTextColor(Color.WHITE);
        key.setTextSize(14);
        key.setSingleLine(true);
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        key.setText(Uploader.token(this));
        key.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable e) {
                String t = e.toString().trim();
                if (!t.isEmpty()) prefs.edit().putString(Uploader.KEY_TOKEN, t).apply();
            }
        });
        card.addView(key);

        LinearLayout qr = new LinearLayout(this);
        qr.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        qr.addView(button("QR-Code zeigen", v -> showSetupQr()), half);
        qr.addView(button("QR-Code scannen", v -> scanSetupQr()), new LinearLayout.LayoutParams(half));
        card.addView(qr);

        card.addView(button("Schlüssel kopieren", v -> {
            ClipboardManager cm = getSystemService(ClipboardManager.class);
            cm.setPrimaryClip(ClipData.newPlainText("Schlüssel", Uploader.token(this)));
            Toast.makeText(this, "Schlüssel kopiert.", Toast.LENGTH_SHORT).show();
        }));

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
        auto.setOnCheckedChangeListener((b, on) -> {
            prefs.edit().putBoolean(Uploader.KEY_AUTO, on).apply();
            refreshDrive();
        });
        card.addView(auto);

        Switch delete = new Switch(this);
        delete.setText("Nach dem Hochladen vom Handy löschen");
        delete.setTextColor(Color.WHITE);
        delete.setTextSize(16);
        delete.setPadding(0, dp(6), 0, dp(6));
        delete.setChecked(prefs.getBoolean(Uploader.KEY_DELETE, true));
        delete.setOnCheckedChangeListener((b, on) -> prefs.edit().putBoolean(Uploader.KEY_DELETE, on).apply());
        card.addView(delete);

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
        if (opDrive != null) {
            opDrive.setText(!Uploader.configured(this) ? "Google Drive: nicht eingerichtet"
                    : !prefs.getBoolean(Uploader.KEY_AUTO, false) ? "Google Drive: automatisches Hochladen aus"
                    : "Google Drive: " + (text.isEmpty() ? "bereit" : text.replace("\n", " · ")));
        }
    }

    // --------------------------------------------- Drive per QR-Code übertragen

    /** Inhalt des QR-Codes: screenshotknopf://drive?url=…&key=… */
    private String setupLink() {
        return new Uri.Builder().scheme("screenshotknopf").authority("drive")
                .appendQueryParameter("url", prefs.getString(Uploader.KEY_URL, ""))
                .appendQueryParameter("key", Uploader.token(this))
                .appendQueryParameter("folder", prefs.getString(Uploader.KEY_FOLDER, ""))
                .build().toString();
    }

    private void showSetupQr() {
        if (!Uploader.configured(this)) {
            Toast.makeText(this, "Erst auf diesem Gerät die URL eintragen und testen.", Toast.LENGTH_LONG).show();
            return;
        }
        ImageView img = new ImageView(this);
        try {
            img.setImageBitmap(QrCode.make(setupLink(), dp(280)));
        } catch (Exception e) {
            Toast.makeText(this, "QR-Code konnte nicht erzeugt werden.", Toast.LENGTH_SHORT).show();
            return;
        }
        img.setBackgroundColor(Color.WHITE);
        img.setAdjustViewBounds(true);
        int pad = dp(12);
        img.setPadding(pad, pad, pad, pad);
        new AlertDialog.Builder(this)
                .setTitle("Drive auf anderes Gerät übertragen")
                .setMessage("Auf dem anderen Gerät: Einstellungen → Google Drive → „QR-Code scannen“ "
                        + "und diesen Code fotografieren.")
                .setView(img)
                .setPositiveButton("Fertig", null)
                .show();
    }

    /** Öffnet die Kamera-App; das Foto wird danach nach dem QR-Code durchsucht und gelöscht. */
    private void scanSetupQr() {
        android.content.ContentValues v = new android.content.ContentValues();
        v.put(MediaStore.Images.Media.DISPLAY_NAME, "qr-scan.jpg");
        v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        v.put(MediaStore.Images.Media.RELATIVE_PATH, android.os.Environment.DIRECTORY_PICTURES + "/TrainingsappScan/");
        scanPhoto = getContentResolver().insert(
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
        if (scanPhoto == null) {
            Toast.makeText(this, "Kein Speicherplatz für das Foto.", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent cam = new Intent(MediaStore.ACTION_IMAGE_CAPTURE)
                .putExtra(MediaStore.EXTRA_OUTPUT, scanPhoto)
                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(cam, REQ_SCAN);
            Toast.makeText(this, "QR-Code vom anderen Gerät fotografieren.", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            getContentResolver().delete(scanPhoto, null, null);
            Toast.makeText(this, "Keine Kamera-App gefunden.", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_SCAN || scanPhoto == null) return;
        Uri photo = scanPhoto;
        scanPhoto = null;
        if (resultCode != RESULT_OK) {
            getContentResolver().delete(photo, null, null);
            return;
        }
        driveStatus.setText("Lese QR-Code …");
        new Thread(() -> {
            String text = null;
            try {
                text = QrCode.read(getContentResolver(), photo);
            } catch (Exception ignored) {
            }
            try {
                getContentResolver().delete(photo, null, null);
            } catch (Exception ignored) {
            }
            String found = text;
            runOnUiThread(() -> {
                if (found == null || !applySetup(Uri.parse(found))) {
                    driveStatus.setText("Kein passender QR-Code erkannt. Bitte näher ran und scharf fotografieren.");
                    driveStatus.setTextColor(WARN);
                }
            });
        }).start();
    }

    /** Link aus einem fremden QR-Scanner: erst nachfragen. */
    private void handleSetupLink(Intent intent) {
        Uri u = intent == null ? null : intent.getData();
        if (u == null || !"screenshotknopf".equals(u.getScheme())) return;
        setIntent(new Intent(this, MainActivity.class));
        String url = u.getQueryParameter("url");
        if (url == null) return;
        new AlertDialog.Builder(this)
                .setTitle("Drive-Einrichtung übernehmen?")
                .setMessage("Screenshots künftig hierhin hochladen:\n" + url)
                .setNegativeButton("Abbrechen", null)
                .setPositiveButton("Übernehmen", (d, w) -> applySetup(u))
                .show();
    }

    /** Übernimmt URL und Schlüssel und testet die Verbindung. */
    private boolean applySetup(Uri u) {
        if (u == null || !"screenshotknopf".equals(u.getScheme()) || !"drive".equals(u.getHost())) return false;
        String url = u.getQueryParameter("url"), key = u.getQueryParameter("key");
        if (url == null || key == null || !url.startsWith("https://")) return false;
        String folder = u.getQueryParameter("folder");
        SharedPreferences.Editor ed = prefs.edit().putString(Uploader.KEY_URL, url).putString(Uploader.KEY_TOKEN, key);
        if (folder != null) ed.putString(Uploader.KEY_FOLDER, folder);
        ed.apply();
        if (urlField != null) urlField.setText(url);
        if (keyField != null) keyField.setText(key);
        if (folderField != null && folder != null) folderField.setText(folder);
        showTab(true);
        driveStatus.setText("Übernommen. Teste …");
        driveStatus.setTextColor(MUTED);
        new Thread(() -> {
            Uploader.Result r = Uploader.ping(this);
            runOnUiThread(() -> {
                driveStatus.setText(r.message);
                driveStatus.setTextColor(r.ok ? GOOD : WARN);
                if (r.ok) Uploader.restart(this);
            });
        }).start();
        return true;
    }

    // ---------------------------------------------------------------- Galerie

    private View buildGalleryCard() {
        LinearLayout card = card("Screenshots auf dem Handy");
        galleryTitle = (TextView) card.getChildAt(0);

        TextView hint = text("Ordner „Bilder/Trainingsapp“, auch in der Galerie-App. "
                + "Tippen: öffnen · Lange drücken: teilen oder löschen", 13, false);
        hint.setTextColor(MUTED);
        hint.setPadding(0, dp(4), 0, dp(8));
        card.addView(hint);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        Button upload = button("Alle hochladen", v -> uploadAll());
        Button delete = button("Alle löschen", v -> deleteAll());
        delete.setTextColor(Color.rgb(0xFF, 0x8A, 0x8A));
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        buttons.addView(upload, half);
        buttons.addView(delete, new LinearLayout.LayoutParams(half));
        card.addView(buttons);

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
        galleryTitle.setText("Screenshots auf dem Handy (" + total + ")");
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

    private void uploadAll() {
        if (!Uploader.configured(this)) {
            Toast.makeText(this, "Google Drive ist noch nicht eingerichtet (Einstellungen).",
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (shownUris.isEmpty()) {
            Toast.makeText(this, "Keine Screenshots auf dem Handy.", Toast.LENGTH_SHORT).show();
            return;
        }
        for (Uri u : shownUris) Uploader.add(this, u);
        Toast.makeText(this, shownUris.size() + " Bilder zum Hochladen vorgemerkt.", Toast.LENGTH_SHORT).show();
    }

    private void deleteAll() {
        List<Uri> all = new ArrayList<>(shownUris);
        if (all.isEmpty()) {
            Toast.makeText(this, "Keine Screenshots auf dem Handy.", Toast.LENGTH_SHORT).show();
            return;
        }
        java.util.Set<String> pending = Uploader.pending(this);
        int notUploaded = 0;
        for (Uri u : all) if (pending.contains(u.toString())) notUploaded++;
        String msg = "Alle " + all.size() + " Screenshots in „Bilder/Trainingsapp“ vom Handy löschen?";
        if (notUploaded > 0) {
            msg += "\n\nAchtung: " + notUploaded + " davon sind noch nicht in Drive hochgeladen.";
        } else if (Uploader.configured(this)) {
            msg += "\n\nWas schon in Google Drive ist, bleibt dort.";
        }
        new AlertDialog.Builder(this)
                .setTitle("Alle löschen")
                .setMessage(msg)
                .setNegativeButton("Abbrechen", null)
                .setPositiveButton("Löschen", (d, w) -> new Thread(() -> {
                    for (Uri u : all) {
                        try {
                            getContentResolver().delete(u, null, null);
                        } catch (Exception ignored) {
                        }
                        Uploader.remove(this, u.toString());
                    }
                    runOnUiThread(() -> {
                        Toast.makeText(this, all.size() + " Screenshots gelöscht.", Toast.LENGTH_SHORT).show();
                        loadGallery();
                        refreshDrive();
                    });
                }).start())
                .show();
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
                        Uploader.remove(this, uri.toString());
                        loadGallery();
                    }
                })
                .show();
    }

    // ----------------------------------------------------------------- Update

    private LinearLayout updateBanner, reminderBanner;
    private TextView updateBannerText;

    /**
     * Großer Update-Kasten oben im Reiter „Bedienung“, nur wenn eine neue Version da ist.
     * Android lässt Apps aus unbekannter Quelle sich nicht selbst installieren, daher der Browser.
     */
    private View buildUpdateBanner() {
        updateBanner = card("Update verfügbar");
        updateBannerText = text("", 15, true);
        updateBannerText.setPadding(0, dp(6), 0, dp(6));
        updateBanner.addView(updateBannerText);
        TextView steps = text("1. Play Protect öffnen und „Apps mit Play Protect scannen“ kurz ausschalten.\n"
                + "2. Herunterladen, Datei öffnen, „Aktualisieren“ tippen.\n"
                + "3. Danach erinnert dich die App, Play Protect wieder einzuschalten.", 13, false);
        steps.setTextColor(Color.rgb(0xC8, 0xCC, 0xD8));
        steps.setLineSpacing(dp(2), 1f);
        updateBanner.addView(steps);
        updateBanner.addView(button("1. Play Protect öffnen", v -> AppUpdate.openPlayProtect(this)));
        updateBanner.addView(button("2. Herunterladen & installieren", v -> {
            prefs.edit().putBoolean("updateStarted", true).apply();
            AppUpdate.openDownload(this);
        }));
        updateBanner.setVisibility(View.GONE);
        return updateBanner;
    }

    /** Einmalige Erinnerung nach einem Update: Play Protect wieder einschalten. */
    private View buildReminderBanner() {
        reminderBanner = card("✓ Aktualisiert");
        TextView t = text("Falls du Play Protect für das Update ausgeschaltet hast: bitte wieder einschalten.",
                14, false);
        t.setPadding(0, dp(6), 0, dp(6));
        reminderBanner.addView(t);
        reminderBanner.addView(button("Play Protect öffnen", v -> {
            dismissReminder();
            AppUpdate.openPlayProtect(this);
        }));
        reminderBanner.addView(button("Erledigt", v -> dismissReminder()));
        reminderBanner.setVisibility(View.GONE);
        return reminderBanner;
    }

    private void dismissReminder() {
        prefs.edit().putLong(AppUpdate.KEY_SEEN, versionCode()).putBoolean("updateStarted", false).apply();
        refreshUpdateBanners();
    }

    private void refreshUpdateBanners() {
        if (updateBanner == null) return;
        long installed = versionCode();
        int latest = AppUpdate.knownLatest(this);
        boolean available = latest > installed;
        updateBannerText.setText("Version 1." + latest + " ist da (installiert: " + versionName() + ").");
        updateBanner.setVisibility(available ? View.VISIBLE : View.GONE);
        if (!available) AppUpdate.cancelNotification(this);
        // Nach einem Update über diesen Weg einmal an Play Protect erinnern.
        long seen = prefs.getLong(AppUpdate.KEY_SEEN, 0);
        if (seen == 0) prefs.edit().putLong(AppUpdate.KEY_SEEN, installed).apply();
        boolean updated = seen != 0 && installed > seen;
        reminderBanner.setVisibility(updated && prefs.getBoolean("updateStarted", false) ? View.VISIBLE : View.GONE);
        if (updated && !prefs.getBoolean("updateStarted", false)) {
            prefs.edit().putLong(AppUpdate.KEY_SEEN, installed).apply();
        }
    }

    private void handleUpdateIntent(Intent intent) {
        if (intent != null && intent.getBooleanExtra(AppUpdate.EXTRA_SHOW_UPDATE, false)) {
            intent.removeExtra(AppUpdate.EXTRA_SHOW_UPDATE);
            showTab(false);
        }
    }

    /** Für den Update-Hinweis einmal nach der Erlaubnis für Benachrichtigungen fragen. */
    private void askForNotifications() {
        if (android.os.Build.VERSION.SDK_INT < 33 || prefs.getBoolean("askedNotifications", false)) return;
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                == android.content.pm.PackageManager.PERMISSION_GRANTED) return;
        prefs.edit().putBoolean("askedNotifications", true).apply();
        requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 11);
    }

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
            if (AppUpdate.knownLatest(this) > versionCode()) {
                showTab(false);
            } else {
                checkForUpdate();
            }
        });
        card.addView(updateButton);

        TextView how = text("Die App sucht alle 6 Stunden selbst nach Updates und meldet sich mit einer "
                + "Benachrichtigung. Die Screenshots und Einstellungen bleiben beim Update erhalten.", 12, false);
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
                int latest = AppUpdate.fetchLatest(this);
                runOnUiThread(() -> {
                    boolean available = latest > versionCode();
                    showUpdateState(available ? "Neue Version 1." + latest + " verfügbar"
                            : "Die App ist aktuell.", available);
                    refreshUpdateBanners();
                });
            } catch (Exception e) {
                runOnUiThread(() -> showUpdateState("Keine Verbindung zum Update-Server.", false));
            }
        }).start();
    }

    private void showUpdateState(String status, boolean available) {
        updateStatus.setText(status);
        updateStatus.setTextColor(available ? WARN : MUTED);
        updateButton.setText(available ? "Zum Update (Reiter Bedienung)" : "Nach Updates suchen");
        updateButton.setEnabled(true);
        // Punkt am Reiter „Einstellungen“ zeigt ein Update an.
        updateAvailable = available;
        styleTab(tabSettings, pageSettings.getVisibility() == View.VISIBLE);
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
