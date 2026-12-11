package de.netzelch.vegan;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;

/**
 * Vegan-Scanner: Zutatenliste fotografieren, Claude prüft, ob das Produkt vegan ist.
 * Hauptansicht mit Scan-Knöpfen und Ergebniskarte, dazu eine Einstellungs-Ansicht
 * (API-Schlüssel, Version, Update).
 */
public class MainActivity extends Activity {

    private static final int REQ_CAMERA = 1;
    private static final int REQ_GALLERY = 2;

    private static final String KEY_API = "api_key";
    private static final String KEY_SELF_UPDATE_BLOCKED = "self_update_blocked";

    private static final int BG = Color.rgb(0x12, 0x14, 0x1A);
    private static final int CARD = Color.rgb(0x23, 0x27, 0x33);
    private static final int MUTED = Color.rgb(0x8A, 0x90, 0xA0);
    private static final int SOFT = Color.rgb(0xC8, 0xCC, 0xD8);
    private static final int GREEN = Color.rgb(0x2E, 0xA0, 0x43);
    private static final int RED = Color.rgb(0xD6, 0x28, 0x39);
    private static final int YELLOW = Color.rgb(0xE3, 0xB3, 0x41);
    private static final int WARN = Color.rgb(0xE8, 0x8B, 0x1A);
    private static final int LINK = Color.rgb(0x9E, 0xC5, 0xFF);

    private ScrollView mainView, settingsView;
    private Button scanButton, galleryButton;
    private LinearLayout progressBox;
    private TextView message;
    private LinearLayout resultBox;
    private ImageView preview;
    private TextView settingsDot;

    private EditText keyInput;
    private TextView keyStatus, settingsHint;
    private TextView updateStatus;
    private Button updateButton;

    private boolean scanning;
    private boolean updateBusy;
    private int latestVersion = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        mainView = buildMain();
        settingsView = buildSettings();
        root.addView(mainView);
        root.addView(settingsView);
        settingsView.setVisibility(View.GONE);
        setContentView(root);
        checkForUpdate();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (Updater.ACTION_INSTALL_STATUS.equals(intent.getAction())) {
            handleInstallStatus(intent);
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (settingsView.getVisibility() == View.VISIBLE) {
            showSettings(false, null);
        } else {
            super.onBackPressed();
        }
    }

    // ------------------------------------------------------------------ Hauptansicht

    private ScrollView buildMain() {
        LinearLayout col = column();
        int pad = dp(16);
        col.setPadding(pad, pad, pad, pad);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("Vegan-Scanner", 24, true);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        settingsDot = text("⚙", 26, false);
        settingsDot.setPadding(dp(12), dp(4), dp(4), dp(4));
        settingsDot.setOnClickListener(v -> showSettings(true, null));
        header.addView(settingsDot);
        col.addView(header);

        scanButton = new Button(this);
        scanButton.setText("Zutatenliste fotografieren");
        scanButton.setAllCaps(false);
        scanButton.setTextSize(20);
        scanButton.setTypeface(Typeface.DEFAULT_BOLD);
        scanButton.setTextColor(Color.WHITE);
        scanButton.setBackground(rounded(GREEN, 14));
        scanButton.setOnClickListener(v -> startScan(true));
        LinearLayout.LayoutParams big = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(96));
        big.topMargin = dp(18);
        col.addView(scanButton, big);

        galleryButton = new Button(this);
        galleryButton.setText("Bild aus Galerie");
        galleryButton.setAllCaps(false);
        galleryButton.setTextColor(SOFT);
        galleryButton.setBackground(rounded(CARD, 10));
        galleryButton.setOnClickListener(v -> startScan(false));
        LinearLayout.LayoutParams small = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        small.gravity = Gravity.CENTER_HORIZONTAL;
        small.topMargin = dp(10);
        col.addView(galleryButton, small);

        progressBox = new LinearLayout(this);
        progressBox.setOrientation(LinearLayout.HORIZONTAL);
        progressBox.setGravity(Gravity.CENTER);
        progressBox.setPadding(0, dp(20), 0, 0);
        progressBox.addView(new ProgressBar(this));
        TextView wait = text("Claude liest die Zutaten …", 16, false);
        wait.setPadding(dp(12), 0, 0, 0);
        progressBox.addView(wait);
        progressBox.setVisibility(View.GONE);
        col.addView(progressBox);

        message = text("", 15, false);
        message.setTextColor(SOFT);
        message.setPadding(dp(14), dp(12), dp(14), dp(12));
        message.setBackground(rounded(CARD, 10));
        message.setVisibility(View.GONE);
        LinearLayout.LayoutParams mlp = matchWrap();
        mlp.topMargin = dp(18);
        col.addView(message, mlp);

        resultBox = column();
        resultBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams rlp = matchWrap();
        rlp.topMargin = dp(18);
        col.addView(resultBox, rlp);

        preview = new ImageView(this);
        preview.setAdjustViewBounds(true);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setVisibility(View.GONE);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(240));
        plp.topMargin = dp(14);
        col.addView(preview, plp);

        TextView hint = text("KI-Einschätzung, im Zweifel Verpackung prüfen.", 12, false);
        hint.setTextColor(MUTED);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, dp(20), 0, 0);
        col.addView(hint, matchWrap());

        return scroll(col);
    }

    private void startScan(boolean camera) {
        if (scanning) return;
        if (apiKey().isEmpty()) {
            showSettings(true, "Bitte zuerst deinen Anthropic-API-Schlüssel eintragen.");
            return;
        }
        try {
            if (camera) {
                File f = ScanFileProvider.file(this);
                //noinspection ResultOfMethodCallIgnored
                f.delete();
                Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                i.putExtra(MediaStore.EXTRA_OUTPUT, ScanFileProvider.uri());
                i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivityForResult(i, REQ_CAMERA);
            } else {
                Intent i;
                if (Build.VERSION.SDK_INT >= 33) {
                    i = new Intent(MediaStore.ACTION_PICK_IMAGES);
                } else {
                    i = new Intent(Intent.ACTION_GET_CONTENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                }
                i.setType("image/*");
                startActivityForResult(i, REQ_GALLERY);
            }
        } catch (ActivityNotFoundException e) {
            showMessage(camera ? "Keine Kamera-App gefunden. Bitte „Bild aus Galerie“ nutzen."
                    : "Keine Galerie-App gefunden.");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK) return;
        Uri uri = null;
        if (requestCode == REQ_CAMERA) {
            File f = ScanFileProvider.file(this);
            if (f.length() > 0) uri = Uri.fromFile(f);
        } else if (requestCode == REQ_GALLERY && data != null) {
            uri = data.getData();
        }
        if (uri == null) {
            showMessage("Es kam kein Foto an. Bitte noch einmal versuchen.");
            return;
        }
        runScan(uri);
    }

    private void runScan(Uri uri) {
        String key = apiKey();
        setScanning(true);
        new Thread(() -> {
            ImageUtil.Prepared img;
            try {
                img = ImageUtil.prepare(getContentResolver(), uri);
            } catch (Exception e) {
                runOnUiThread(() -> {
                    setScanning(false);
                    showMessage("Das Foto konnte nicht gelesen werden. Bitte erneut versuchen.");
                });
                return;
            }
            Bitmap shown = img.preview;
            runOnUiThread(() -> {
                preview.setImageBitmap(shown);
                preview.setVisibility(View.VISIBLE);
            });
            VeganCheck.Result result = VeganCheck.analyze(key, img.jpeg);
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                setScanning(false);
                if (result.json != null) {
                    showResult(result.json);
                } else if (result.keyProblem) {
                    showMessage(result.error);
                    showSettings(true, result.error);
                } else {
                    showMessage(result.error);
                }
            });
        }).start();
    }

    private void setScanning(boolean on) {
        scanning = on;
        scanButton.setEnabled(!on);
        galleryButton.setEnabled(!on);
        scanButton.setAlpha(on ? 0.5f : 1f);
        progressBox.setVisibility(on ? View.VISIBLE : View.GONE);
        if (on) {
            message.setVisibility(View.GONE);
            resultBox.setVisibility(View.GONE);
        }
    }

    private void showMessage(String text) {
        message.setText(text);
        message.setVisibility(View.VISIBLE);
    }

    // ------------------------------------------------------------------ Ergebnis

    private void showResult(String json) {
        JSONObject o;
        try {
            o = new JSONObject(json);
        } catch (JSONException e) {
            showMessage("Die Antwort von Claude war nicht lesbar. Bitte erneut versuchen.");
            return;
        }
        resultBox.removeAllViews();

        String verdict = o.optString("verdict", "unklar");
        int color;
        String label;
        int fg = Color.WHITE;
        switch (verdict) {
            case "vegan": color = GREEN; label = "✓ Vegan"; break;
            case "nicht_vegan": color = RED; label = "✗ Nicht vegan"; break;
            default: color = YELLOW; label = "? Unklar"; fg = Color.rgb(0x1B, 0x1F, 0x2A); break;
        }

        LinearLayout card = column();
        card.setBackground(rounded(color, 16));
        card.setPadding(dp(18), dp(18), dp(18), dp(18));
        TextView big = text(label, 34, true);
        big.setTextColor(fg);
        card.addView(big);
        String why = o.optString("erklaerung", "").trim();
        if (!why.isEmpty()) {
            TextView w = text(why, 16, false);
            w.setTextColor(fg);
            w.setPadding(0, dp(8), 0, 0);
            card.addView(w);
        }
        resultBox.addView(card, matchWrap());

        addIngredients("Kritische Zutaten", o.optJSONArray("kritische_zutaten"), RED);
        addIngredients("Unsichere Zutaten", o.optJSONArray("unsichere_zutaten"), YELLOW);

        String traces = o.optString("spurenhinweis", "").trim();
        if (!traces.isEmpty()) {
            addSection("Spurenhinweis", SOFT).addView(body(traces + "\n(Spuren machen ein Produkt nicht unvegan.)"));
        }

        String read = o.optString("erkannter_text", "").trim();
        if (!read.isEmpty()) {
            LinearLayout box = addSection("Erkannter Text ▸", LINK);
            TextView head = (TextView) box.getChildAt(0);
            TextView content = body(read);
            content.setTextIsSelectable(true);
            content.setVisibility(View.GONE);
            box.addView(content);
            head.setOnClickListener(v -> {
                boolean open = content.getVisibility() != View.VISIBLE;
                content.setVisibility(open ? View.VISIBLE : View.GONE);
                head.setText(open ? "Erkannter Text ▾" : "Erkannter Text ▸");
            });
        }

        resultBox.setVisibility(View.VISIBLE);
        mainView.post(() -> mainView.smoothScrollTo(0, resultBox.getTop()));
    }

    private void addIngredients(String title, JSONArray list, int accent) {
        if (list == null || list.length() == 0) return;
        LinearLayout box = addSection(title, accent);
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item == null) continue;
            String name = item.optString("zutat", "").trim();
            String reason = item.optString("grund", "").trim();
            TextView t = body("• " + name + (reason.isEmpty() ? "" : " – " + reason));
            t.setPadding(0, dp(4), 0, 0);
            box.addView(t);
        }
    }

    private LinearLayout addSection(String title, int accent) {
        LinearLayout box = column();
        box.setBackground(rounded(CARD, 12));
        box.setPadding(dp(14), dp(12), dp(14), dp(12));
        TextView head = text(title, 16, true);
        head.setTextColor(accent);
        box.addView(head);
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(10);
        resultBox.addView(box, lp);
        return box;
    }

    private TextView body(String s) {
        TextView t = text(s, 15, false);
        t.setTextColor(SOFT);
        t.setPadding(0, dp(6), 0, 0);
        return t;
    }

    // ------------------------------------------------------------------ Einstellungen

    private ScrollView buildSettings() {
        LinearLayout col = column();
        int pad = dp(16);
        col.setPadding(pad, pad, pad, pad);

        TextView back = text("← Zurück", 17, true);
        back.setTextColor(LINK);
        back.setPadding(0, dp(4), 0, dp(12));
        back.setOnClickListener(v -> showSettings(false, null));
        col.addView(back);

        col.addView(text("Einstellungen", 24, true));

        settingsHint = text("", 15, true);
        settingsHint.setTextColor(WARN);
        settingsHint.setPadding(0, dp(12), 0, 0);
        settingsHint.setVisibility(View.GONE);
        col.addView(settingsHint);

        TextView keyTitle = text("Anthropic-API-Schlüssel", 17, true);
        keyTitle.setTextColor(GREEN);
        keyTitle.setPadding(0, dp(18), 0, dp(6));
        col.addView(keyTitle);

        keyInput = new EditText(this);
        keyInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        keyInput.setHint("sk-ant-…");
        keyInput.setSingleLine(true);
        keyInput.setTextColor(Color.WHITE);
        keyInput.setHintTextColor(MUTED);
        col.addView(keyInput, matchWrap());

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button save = new Button(this);
        save.setText("Speichern");
        save.setAllCaps(false);
        save.setOnClickListener(v -> saveKey(keyInput.getText().toString().trim()));
        row.addView(save);
        Button remove = new Button(this);
        remove.setText("Löschen");
        remove.setAllCaps(false);
        remove.setOnClickListener(v -> saveKey(""));
        row.addView(remove);
        col.addView(row);

        keyStatus = text("", 14, false);
        keyStatus.setTextColor(SOFT);
        keyStatus.setPadding(0, dp(4), 0, 0);
        col.addView(keyStatus);
        refreshKeyStatus();

        TextView how = text("Einen Schlüssel bekommst du unter console.anthropic.com → API Keys "
                + "(„Create Key“). Er wird nur auf diesem Handy gespeichert. Jeder Scan ist ein "
                + "bezahlter API-Aufruf über dein Anthropic-Konto.", 13, false);
        how.setTextColor(MUTED);
        how.setPadding(0, dp(10), 0, 0);
        col.addView(how);

        TextView open = text("console.anthropic.com öffnen", 15, true);
        open.setTextColor(LINK);
        open.setPadding(0, dp(10), 0, 0);
        open.setOnClickListener(v -> openUrl("https://console.anthropic.com/settings/keys"));
        col.addView(open);

        TextView upTitle = text("App-Update", 17, true);
        upTitle.setTextColor(WARN);
        upTitle.setPadding(0, dp(28), 0, 0);
        col.addView(upTitle);

        TextView version = text("Installiert: " + BuildConfigInfo.versionName(this), 14, false);
        version.setPadding(0, dp(6), 0, 0);
        col.addView(version);

        updateStatus = text("Suche nach Updates …", 14, false);
        updateStatus.setTextColor(SOFT);
        updateStatus.setPadding(0, dp(4), 0, dp(10));
        col.addView(updateStatus);

        updateButton = new Button(this);
        updateButton.setText("Nach Updates suchen");
        updateButton.setAllCaps(false);
        updateButton.setOnClickListener(v -> onUpdateClicked());
        col.addView(updateButton);

        return scroll(col);
    }

    private void showSettings(boolean show, String hint) {
        settingsView.setVisibility(show ? View.VISIBLE : View.GONE);
        mainView.setVisibility(show ? View.GONE : View.VISIBLE);
        if (show) {
            settingsHint.setText(hint == null ? "" : hint);
            settingsHint.setVisibility(hint == null ? View.GONE : View.VISIBLE);
            keyInput.setText("");
            refreshKeyStatus();
            settingsView.scrollTo(0, 0);
        }
    }

    private void saveKey(String key) {
        prefs().edit().putString(KEY_API, key).apply();
        keyInput.setText("");
        settingsHint.setVisibility(View.GONE);
        refreshKeyStatus();
        if (!key.isEmpty() && !key.startsWith("sk-ant-")) {
            keyStatus.setText("Gespeichert. Hinweis: Anthropic-Schlüssel beginnen normalerweise mit „sk-ant-“.");
        }
    }

    private void refreshKeyStatus() {
        String key = apiKey();
        if (key.isEmpty()) {
            keyStatus.setText("Kein Schlüssel gespeichert.");
        } else {
            // Nur die letzten 4 Zeichen zeigen, damit der Schlüssel nicht abgelesen werden kann.
            String tail = key.length() > 4 ? key.substring(key.length() - 4) : "";
            keyStatus.setText("Schlüssel gespeichert (…" + tail + ").");
        }
    }

    private String apiKey() {
        return prefs().getString(KEY_API, "");
    }

    private SharedPreferences prefs() {
        return getSharedPreferences("settings", MODE_PRIVATE);
    }

    // ------------------------------------------------------------------ Update

    private void checkForUpdate() {
        updateBusy = true;
        showUpdate("Suche nach Updates …", false);
        new Thread(() -> {
            try {
                int latest = Updater.fetchLatestVersion();
                int current = BuildConfigInfo.versionCode(this);
                runOnUiThread(() -> {
                    updateBusy = false;
                    latestVersion = latest;
                    boolean available = latest > current;
                    settingsDot.setText(available ? "⚙●" : "⚙");
                    settingsDot.setTextColor(available ? WARN : Color.WHITE);
                    showUpdate(available ? "Neue Version 1." + latest + " verfügbar"
                            : "Die App ist aktuell.", true);
                    updateStatus.setTextColor(available ? WARN : SOFT);
                    updateButton.setText(available ? "Jetzt aktualisieren" : "Erneut prüfen");
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    updateBusy = false;
                    showUpdate("Keine Verbindung zum Update-Server.", true);
                    updateButton.setText("Erneut prüfen");
                });
            }
        }).start();
    }

    private void onUpdateClicked() {
        if (updateBusy) return;
        if (latestVersion <= BuildConfigInfo.versionCode(this)) {
            checkForUpdate();
            return;
        }
        // Android verlangt einmalig die Erlaubnis, Apps aus dieser Quelle zu installieren.
        if (!getPackageManager().canRequestPackageInstalls()) {
            showUpdate("Bitte „Apps aus dieser Quelle erlauben“ einschalten und zurückkehren.", true);
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        // Manche Android-Versionen verbieten Apps außerhalb eines Stores, sich selbst
        // zu installieren. Dann laden wir die neue Version über den Browser.
        if (prefs().getBoolean(KEY_SELF_UPDATE_BLOCKED, false)) {
            openInBrowser();
            return;
        }
        updateBusy = true;
        showUpdate("Lade Update …", false);
        new Thread(() -> {
            try {
                Updater.downloadAndInstall(this, percent ->
                        runOnUiThread(() -> updateStatus.setText("Lade Update … " + percent + " %")));
                runOnUiThread(() -> updateStatus.setText("Installation wird gestartet …"));
            } catch (Exception e) {
                runOnUiThread(() -> {
                    updateBusy = false;
                    showUpdate("Download fehlgeschlagen: " + e.getMessage(), true);
                });
            }
        }).start();
    }

    private void handleInstallStatus(Intent intent) {
        int code = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (code == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            // Android zeigt jetzt den Dialog „Diese App aktualisieren?“.
            @SuppressWarnings("deprecation")
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) startActivity(confirm);
        } else if (code == PackageInstaller.STATUS_SUCCESS) {
            updateBusy = false;
            showUpdate("Update installiert.", true);
        } else {
            updateBusy = false;
            String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            if (msg != null && (msg.contains("Self update") || msg.contains("unknown source"))) {
                prefs().edit().putBoolean(KEY_SELF_UPDATE_BLOCKED, true).apply();
                openInBrowser();
                return;
            }
            showUpdate("Installation abgebrochen" + (msg != null ? ": " + msg : "."), true);
        }
    }

    private void openInBrowser() {
        showUpdate("Der Browser lädt die neue Version. Danach die Datei öffnen und "
                + "„Aktualisieren“ tippen.", true);
        openUrl(Updater.APK_URL);
    }

    private void showUpdate(String text, boolean buttonEnabled) {
        updateStatus.setText(text);
        updateButton.setEnabled(buttonEnabled);
    }

    // ------------------------------------------------------------------ Hilfen

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            showMessage("Kein Browser gefunden: " + url);
        }
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private ScrollView scroll(View content) {
        ScrollView s = new ScrollView(this);
        s.setFillViewport(true);
        s.setBackgroundColor(BG);
        s.addView(content);
        return s;
    }

    private TextView text(String s, int sp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(Color.WHITE);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
