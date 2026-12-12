package de.netzelch.vegan;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Vegan-Scanner: Zutatenliste fotografieren (Claude prüft) oder Strichcode scannen
 * (Open Food Facts, kostenlos). Drei Ansichten: Hauptansicht, Verlauf, Einstellungen.
 */
public class MainActivity extends Activity {

    private static final int REQ_CAMERA = 1;
    private static final int REQ_GALLERY = 2;
    private static final int REQ_BARCODE = 3;
    private static final int MAX_PHOTOS = 4;

    private static final String KEY_API = "api_key";
    private static final String KEY_MODEL = "model";
    private static final String KEY_SENDER = "sender_name";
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
    private static final int DARK = Color.rgb(0x1B, 0x1F, 0x2A);

    // Ansichten
    private ScrollView mainView, historyView, settingsView;
    private Button scanButton, barcodeButton, galleryButton;
    private LinearLayout trayBox, trayThumbs;
    private TextView trayTitle, trayInfo;
    private LinearLayout trayActions;
    private Button trayCheck, trayAdd;
    private LinearLayout progressBox;
    private TextView progressText;
    private LinearLayout messageBox;
    private TextView messageText;
    private LinearLayout messageActions;
    private LinearLayout resultBox;
    private TextView settingsDot;
    private LinearLayout historyList;

    private EditText keyInput;
    private TextView keyStatus, settingsHint, costStatus;
    private RadioGroup modelGroup;
    private TextView updateStatus;
    private Button updateButton;

    // Zustand
    private final List<ImageUtil.Prepared> tray = new ArrayList<>();
    /** Strichcode, der zum nächsten Claude-Ergebnis gespeichert wird (aus Foto oder Strichcode-Scan). */
    private String pendingBarcode = "";
    private String pendingProduct = "";
    private History.Entry shownEntry;
    /** Fotos liegen verdeckt in der Ablage, weil der Strichcode schon ein Ergebnis lieferte. */
    private boolean trayParked;
    private long parkedEntryId;
    private boolean busy;
    private boolean updateBusy;
    private int latestVersion = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        mainView = buildMain();
        historyView = buildHistory();
        settingsView = buildSettings();
        root.addView(mainView);
        root.addView(historyView);
        root.addView(settingsView);
        showMain();
        if (Build.VERSION.SDK_INT >= 30) {
            // Ab Android 15 zeichnet die App bis unter Status- und Navigationsleiste.
            // Inhalt darum herum anordnen (auch um Kamera-Aussparung und Tastatur).
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return WindowInsets.CONSUMED;
            });
        }
        setContentView(root);
        checkForUpdate();
        handleShare(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (Updater.ACTION_INSTALL_STATUS.equals(intent.getAction())) {
            handleInstallStatus(intent);
        } else {
            handleShare(intent);
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (mainView.getVisibility() != View.VISIBLE) {
            showMain();
        } else {
            super.onBackPressed();
        }
    }

    private void showMain() {
        mainView.setVisibility(View.VISIBLE);
        historyView.setVisibility(View.GONE);
        settingsView.setVisibility(View.GONE);
    }

    // ================================================================== Hauptansicht

    private ScrollView buildMain() {
        LinearLayout col = column();
        int pad = dp(16);
        col.setPadding(pad, pad, pad, pad);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(text("Vegan-Scanner", 24, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView historyIcon = text("☰", 24, false);
        historyIcon.setPadding(dp(12), dp(4), dp(8), dp(4));
        historyIcon.setOnClickListener(v -> showHistory());
        header.addView(historyIcon);
        settingsDot = text("⚙", 26, false);
        settingsDot.setPadding(dp(8), dp(4), dp(4), dp(4));
        settingsDot.setOnClickListener(v -> showSettings(null));
        header.addView(settingsDot);
        col.addView(header);

        scanButton = new Button(this);
        scanButton.setText("Zutatenliste fotografieren");
        scanButton.setAllCaps(false);
        scanButton.setTextSize(20);
        scanButton.setTypeface(Typeface.DEFAULT_BOLD);
        scanButton.setTextColor(Color.WHITE);
        scanButton.setBackground(rounded(GREEN, 14));
        scanButton.setOnClickListener(v -> takeIngredientPhoto());
        LinearLayout.LayoutParams big = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(96));
        big.topMargin = dp(18);
        col.addView(scanButton, big);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        barcodeButton = smallButton("Strichcode scannen");
        barcodeButton.setOnClickListener(v -> takeBarcodePhoto());
        galleryButton = smallButton("Bild aus Galerie");
        galleryButton.setOnClickListener(v -> pickFromGallery());
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, dp(52), 1f);
        row.addView(barcodeButton, half);
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(0, dp(52), 1f);
        half2.leftMargin = dp(10);
        row.addView(galleryButton, half2);
        LinearLayout.LayoutParams rowLp = matchWrap();
        rowLp.topMargin = dp(10);
        col.addView(row, rowLp);

        TextView free = text("Ist auf dem Foto ein Strichcode, schaut die App zuerst kostenlos in "
                + "deinem Verlauf und bei Open Food Facts nach.", 12, false);
        free.setTextColor(MUTED);
        free.setGravity(Gravity.CENTER);
        free.setPadding(0, dp(6), 0, 0);
        col.addView(free, matchWrap());

        // Ablage für ein oder mehrere Fotos vor dem Prüfen
        trayBox = column();
        trayBox.setBackground(rounded(CARD, 14));
        trayBox.setPadding(dp(14), dp(12), dp(14), dp(14));
        trayTitle = text("", 16, true);
        trayBox.addView(trayTitle);
        trayInfo = text("", 14, false);
        trayInfo.setTextColor(WARN);
        trayInfo.setPadding(0, dp(6), 0, 0);
        trayInfo.setVisibility(View.GONE);
        trayBox.addView(trayInfo);
        trayActions = column();
        trayBox.addView(trayActions, matchWrap());
        HorizontalScrollView hs = new HorizontalScrollView(this);
        trayThumbs = new LinearLayout(this);
        trayThumbs.setOrientation(LinearLayout.HORIZONTAL);
        hs.addView(trayThumbs);
        LinearLayout.LayoutParams hsLp = matchWrap();
        hsLp.topMargin = dp(10);
        trayBox.addView(hs, hsLp);
        trayCheck = new Button(this);
        trayCheck.setAllCaps(false);
        trayCheck.setTextSize(18);
        trayCheck.setTypeface(Typeface.DEFAULT_BOLD);
        trayCheck.setTextColor(Color.WHITE);
        trayCheck.setBackground(rounded(GREEN, 12));
        trayCheck.setOnClickListener(v -> checkTray());
        LinearLayout.LayoutParams tcLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(60));
        tcLp.topMargin = dp(12);
        trayBox.addView(trayCheck, tcLp);
        LinearLayout trayRow = new LinearLayout(this);
        trayRow.setOrientation(LinearLayout.HORIZONTAL);
        trayAdd = smallButton("+ Weiteres Foto");
        trayAdd.setOnClickListener(v -> takeIngredientPhoto());
        Button trayDrop = smallButton("Verwerfen");
        trayDrop.setOnClickListener(v -> clearTray());
        trayRow.addView(trayAdd, new LinearLayout.LayoutParams(0, dp(48), 1f));
        LinearLayout.LayoutParams dropLp = new LinearLayout.LayoutParams(0, dp(48), 1f);
        dropLp.leftMargin = dp(10);
        trayRow.addView(trayDrop, dropLp);
        LinearLayout.LayoutParams trLp = matchWrap();
        trLp.topMargin = dp(8);
        trayBox.addView(trayRow, trLp);
        TextView trayHint = text("Geht die Zutatenliste um eine Ecke? Einfach ein weiteres Foto "
                + "hinzufügen (bis zu " + MAX_PHOTOS + "). Alle Fotos werden zusammen geprüft.", 12, false);
        trayHint.setTextColor(MUTED);
        trayHint.setPadding(0, dp(8), 0, 0);
        trayBox.addView(trayHint);
        trayBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams tbLp = matchWrap();
        tbLp.topMargin = dp(18);
        col.addView(trayBox, tbLp);

        progressBox = new LinearLayout(this);
        progressBox.setOrientation(LinearLayout.HORIZONTAL);
        progressBox.setGravity(Gravity.CENTER);
        progressBox.setPadding(0, dp(20), 0, 0);
        progressBox.addView(new ProgressBar(this));
        progressText = text("", 16, false);
        progressText.setPadding(dp(12), 0, 0, 0);
        progressBox.addView(progressText);
        progressBox.setVisibility(View.GONE);
        col.addView(progressBox);

        messageBox = column();
        messageBox.setBackground(rounded(CARD, 10));
        messageBox.setPadding(dp(14), dp(12), dp(14), dp(12));
        messageText = text("", 15, false);
        messageText.setTextColor(SOFT);
        messageBox.addView(messageText);
        messageActions = column();
        messageBox.addView(messageActions, matchWrap());
        messageBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams mlp = matchWrap();
        mlp.topMargin = dp(18);
        col.addView(messageBox, mlp);

        resultBox = column();
        resultBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams rlp = matchWrap();
        rlp.topMargin = dp(18);
        col.addView(resultBox, rlp);

        TextView hint = text("KI-Einschätzung, im Zweifel Verpackung prüfen.", 12, false);
        hint.setTextColor(MUTED);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, dp(20), 0, 0);
        col.addView(hint, matchWrap());

        return scroll(col);
    }

    // ------------------------------------------------------------------ Fotos aufnehmen

    private void takeIngredientPhoto() {
        if (busy) return;
        unparkTray();
        if (tray.size() >= MAX_PHOTOS) {
            showMessage("Mehr als " + MAX_PHOTOS + " Fotos pro Produkt gehen nicht. Bitte jetzt prüfen.");
            return;
        }
        launchCamera(REQ_CAMERA);
    }

    private void takeBarcodePhoto() {
        if (busy) return;
        launchCamera(REQ_BARCODE);
    }

    private void launchCamera(int request) {
        File f = ScanFileProvider.file(this);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
        Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        i.putExtra(MediaStore.EXTRA_OUTPUT, ScanFileProvider.uri());
        i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(i, request);
        } catch (ActivityNotFoundException e) {
            showMessage("Keine Kamera-App gefunden. Bitte „Bild aus Galerie“ nutzen.");
        }
    }

    private void pickFromGallery() {
        if (busy) return;
        unparkTray();
        int free = MAX_PHOTOS - tray.size();
        if (free <= 0) {
            showMessage("Mehr als " + MAX_PHOTOS + " Fotos pro Produkt gehen nicht. Bitte jetzt prüfen.");
            return;
        }
        Intent i;
        if (Build.VERSION.SDK_INT >= 33) {
            i = new Intent(MediaStore.ACTION_PICK_IMAGES);
            if (free > 1) i.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, free);
        } else {
            i = new Intent(Intent.ACTION_GET_CONTENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        }
        i.setType("image/*");
        try {
            startActivityForResult(i, REQ_GALLERY);
        } catch (ActivityNotFoundException e) {
            showMessage("Keine Galerie-App gefunden.");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK) return;
        List<Uri> uris = new ArrayList<>();
        if (requestCode == REQ_CAMERA || requestCode == REQ_BARCODE) {
            File f = ScanFileProvider.file(this);
            if (f.length() > 0) uris.add(Uri.fromFile(f));
        } else if (requestCode == REQ_GALLERY && data != null) {
            ClipData clip = data.getClipData();
            if (clip != null) {
                for (int k = 0; k < clip.getItemCount(); k++) uris.add(clip.getItemAt(k).getUri());
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
        }
        if (uris.isEmpty()) {
            showMessage("Es kam kein Foto an. Bitte noch einmal versuchen.");
            return;
        }
        if (requestCode == REQ_BARCODE) {
            readBarcode(uris.get(0));
        } else {
            addToTray(uris);
        }
    }

    /**
     * Fotos aufbereiten und in die Ablage legen. Ist auf einem Foto ein Strichcode, wird zuerst
     * im Verlauf und bei Open Food Facts nachgesehen. Gibt es dort ein klares Ergebnis, wird es
     * ohne Claude-Aufruf gezeigt; sonst bleiben die Fotos zum Prüfen in der Ablage.
     */
    private void addToTray(List<Uri> uris) {
        boolean firstPhotos = tray.isEmpty();
        setBusy(true, "Foto wird vorbereitet …");
        new Thread(() -> {
            List<ImageUtil.Prepared> added = new ArrayList<>();
            String code = null;
            for (Uri u : uris) {
                if (tray.size() + added.size() >= MAX_PHOTOS) break;
                try {
                    ImageUtil.Prepared p = ImageUtil.prepare(getContentResolver(), u);
                    added.add(p);
                    if (code == null) code = BarcodeUtil.decode(p.preview);
                } catch (Exception ignored) {
                    // Unlesbares Bild überspringen
                }
            }
            if (code == null && !added.isEmpty()) {
                // Kleiner Strichcode im Bild: in höherer Auflösung noch einmal suchen.
                runOnUiThread(() -> progressText.setText("Suche Strichcode …"));
                try {
                    Bitmap big = ImageUtil.decodeLarge(getContentResolver(), uris.get(0), 2560);
                    code = BarcodeUtil.decode(big);
                    big.recycle();
                } catch (Exception | OutOfMemoryError ignored) {
                    // dann eben ohne Strichcode
                }
            }
            Lookup look = null;
            if (code != null && firstPhotos) {
                look = lookupBarcode(code);
            }
            String foundCode = code;
            Lookup result = look;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                setBusy(false, null);
                if (added.isEmpty()) {
                    showMessage("Das Foto konnte nicht gelesen werden. Bitte erneut versuchen.");
                    return;
                }
                if (foundCode != null) pendingBarcode = foundCode;
                tray.addAll(added);
                resultBox.setVisibility(View.GONE);
                messageBox.setVisibility(View.GONE);
                trayActions.removeAllViews();
                trayInfo.setVisibility(View.GONE);

                if (result != null && result.entry != null
                        && !"unklar".equals(result.entry.effectiveVerdict())) {
                    // Klares Ergebnis über den Strichcode: kein Claude-Aufruf nötig.
                    trayParked = true;
                    parkedEntryId = result.entry.id;
                    trayBox.setVisibility(View.GONE);
                    List<Bitmap> photos = new ArrayList<>();
                    for (ImageUtil.Prepared p : tray) photos.add(p.preview);
                    String note = result.fromHistory
                            ? "Strichcode erkannt – aus deinem Verlauf vom " + date(result.entry.id)
                            : "Strichcode erkannt – Ergebnis ohne Claude-Aufruf";
                    showResult(result.entry, photos, note);
                    return;
                }
                if (result != null) {
                    pendingProduct = result.product != null && result.product.found ? result.product.name : "";
                    trayInfo.setText("Strichcode " + result.barcode + " erkannt. " + unclearText(result)
                            + " Darum lohnt sich hier die Prüfung der Zutaten.");
                    trayInfo.setVisibility(View.VISIBLE);
                    addTextCheckAction(result, trayActions);
                }
                refreshTray();
            });
        }).start();
    }

    /** Ergebnis einer Strichcode-Suche. */
    private static final class Lookup {
        String barcode;
        /** Gespeichertes Ergebnis (Verlauf oder neu aus Open Food Facts), sonst null. */
        History.Entry entry;
        boolean fromHistory;
        /** Antwort von Open Food Facts (auch ohne klares Ergebnis), null wenn nicht gefragt/offline. */
        OpenFoodFacts.Product product;
        boolean offline;
    }

    /** Sucht erst im Verlauf, dann bei Open Food Facts. Blockiert, nur im Hintergrund aufrufen. */
    private Lookup lookupBarcode(String barcode) {
        Lookup l = new Lookup();
        l.barcode = barcode;
        History.Entry known = History.findBarcode(this, barcode);
        if (known != null) {
            l.entry = known;
            l.fromHistory = true;
            return l;
        }
        runOnUiThread(() -> progressText.setText("Strichcode erkannt – suche in Open Food Facts …"));
        try {
            l.product = OpenFoodFacts.lookup(barcode,
                    "VeganScanner/" + BuildConfigInfo.versionName(this) + " (private Android app)");
        } catch (Exception e) {
            l.offline = true;
            return l;
        }
        if (l.product.result != null) {
            History.Entry entry = new History.Entry();
            entry.id = System.currentTimeMillis();
            entry.source = History.SOURCE_OFF;
            entry.barcode = barcode;
            entry.product = l.product.name;
            entry.result = l.product.result;
            History.add(this, entry, new ArrayList<>());
            l.entry = entry;
        }
        return l;
    }

    private static String unclearText(Lookup l) {
        if (l.entry != null) return "Auch im Verlauf ist das Produkt als unklar vermerkt.";
        if (l.offline) return "Open Food Facts ist gerade nicht erreichbar.";
        if (l.product != null && l.product.found) {
            return "„" + l.product.name + "“: " + l.product.unclearReason;
        }
        return "Das Produkt ist nicht in Open Food Facts.";
    }

    /** Knopf „Zutatentext von Claude prüfen lassen“, wenn die Datenbank einen Zutatentext hat. */
    private void addTextCheckAction(Lookup l, LinearLayout target) {
        if (l.product == null || !l.product.found || l.product.ingredientsText.isEmpty()) return;
        String ingredients = l.product.ingredientsText;
        Button b = action("Nur Zutatentext aus der Datenbank prüfen (günstiger)",
                () -> runClaude(new ArrayList<>(), ingredients, new ArrayList<>(), History.SOURCE_TEXT));
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(8);
        target.addView(b, lp);
    }

    /** Verdeckt abgelegte Fotos verwerfen, bevor ein neues Produkt fotografiert wird. */
    private void unparkTray() {
        if (trayParked) {
            trayParked = false;
            clearTray();
        }
    }

    private void refreshTray() {
        trayThumbs.removeAllViews();
        for (int k = 0; k < tray.size(); k++) {
            trayThumbs.addView(thumbView(tray.get(k).preview, 120));
        }
        int n = tray.size();
        trayTitle.setText(n == 1 ? "1 Foto bereit" : n + " Fotos bereit");
        trayCheck.setText(n == 1 ? "Jetzt prüfen" : "Jetzt prüfen (" + n + " Fotos)");
        trayAdd.setEnabled(n < MAX_PHOTOS);
        trayBox.setVisibility(n == 0 ? View.GONE : View.VISIBLE);
        if (n > 0) mainView.post(() -> mainView.smoothScrollTo(0, trayBox.getTop()));
    }

    private void clearTray() {
        for (ImageUtil.Prepared p : tray) p.preview.recycle();
        tray.clear();
        trayInfo.setVisibility(View.GONE);
        trayActions.removeAllViews();
        pendingBarcode = "";
        pendingProduct = "";
        refreshTray();
    }

    private void checkTray() {
        if (busy || tray.isEmpty()) return;
        List<byte[]> jpegs = new ArrayList<>();
        List<Bitmap> photos = new ArrayList<>();
        for (ImageUtil.Prepared p : tray) {
            jpegs.add(p.jpeg);
            photos.add(p.preview);
        }
        runClaude(jpegs, null, photos, History.SOURCE_CLAUDE);
    }

    // ------------------------------------------------------------------ Claude

    private void runClaude(List<byte[]> jpegs, String text, List<Bitmap> photos, String source) {
        String key = apiKey();
        if (key.isEmpty()) {
            showSettings("Bitte zuerst deinen Anthropic-API-Schlüssel eintragen.");
            return;
        }
        String model = model();
        String barcode = pendingBarcode;
        String productHint = pendingProduct;
        setBusy(true, "Claude liest die Zutaten …");
        trayBox.setVisibility(View.GONE);
        new Thread(() -> {
            VeganCheck.Result r = VeganCheck.analyze(key, model, jpegs, text);
            if (r.costUsd > 0) History.addCost(this, r.costUsd);
            History.Entry entry = null;
            if (r.json != null) {
                try {
                    entry = new History.Entry();
                    entry.id = System.currentTimeMillis();
                    entry.source = source;
                    entry.model = r.model;
                    entry.cost = r.costUsd;
                    entry.barcode = barcode;
                    entry.result = new JSONObject(r.json);
                    String product = entry.result.optString("produkt", "").trim();
                    entry.product = product.isEmpty() ? productHint : product;
                    History.add(this, entry, photos);
                } catch (JSONException e) {
                    entry = null;
                }
            }
            History.Entry done = entry;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                setBusy(false, null);
                if (done != null) {
                    tray.clear();
                    pendingBarcode = "";
                    pendingProduct = "";
                    refreshTray();
                    showResult(done, photos, null);
                } else if (r.json != null) {
                    trayBox.setVisibility(tray.isEmpty() ? View.GONE : View.VISIBLE);
                    showMessage("Die Antwort von Claude war nicht lesbar. Bitte erneut versuchen.");
                } else {
                    trayBox.setVisibility(tray.isEmpty() ? View.GONE : View.VISIBLE);
                    showMessage(r.error);
                    if (r.keyProblem) showSettings(r.error);
                }
            });
        }).start();
    }

    // ------------------------------------------------------------------ Strichcode

    private void readBarcode(Uri uri) {
        setBusy(true, "Strichcode wird gelesen …");
        new Thread(() -> {
            String code = null;
            try {
                ImageUtil.Prepared p = ImageUtil.prepare(getContentResolver(), uri);
                code = BarcodeUtil.decode(p.preview);
                p.preview.recycle();
            } catch (Exception ignored) {
                // wie „kein Strichcode“ behandeln
            }
            if (code == null) {
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    setBusy(false, null);
                    showMessage("Kein Strichcode erkannt. Bitte näher herangehen, den Strichcode "
                            + "waagerecht und scharf fotografieren.",
                            action("Noch einmal versuchen", this::takeBarcodePhoto),
                            action("Zutatenliste fotografieren", this::takeIngredientPhoto));
                });
                return;
            }
            Lookup l = lookupBarcode(code);
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                setBusy(false, null);
                if (l.entry != null) {
                    showResult(l.entry, loadThumbs(l.entry),
                            l.fromHistory ? "Aus deinem Verlauf vom " + date(l.entry.id) : null);
                    return;
                }
                // Kein sicheres Ergebnis: Strichcode für den nächsten Claude-Scan merken.
                pendingBarcode = l.barcode;
                pendingProduct = l.product != null && l.product.found ? l.product.name : "";
                List<View> actions = new ArrayList<>();
                LinearLayout holder = column();
                addTextCheckAction(l, holder);
                while (holder.getChildCount() > 0) {
                    View v = holder.getChildAt(0);
                    holder.removeViewAt(0);
                    actions.add(v);
                }
                actions.add(action("Zutatenliste fotografieren", this::takeIngredientPhoto));
                showMessage("Strichcode " + l.barcode + ": " + unclearText(l)
                        + "\n\nDas Ergebnis wird mit dem Strichcode gespeichert, "
                        + "beim nächsten Scan ist es dann sofort da.", actions.toArray(new View[0]));
            });
        }).start();
    }

    // ------------------------------------------------------------------ Anzeige

    private void setBusy(boolean on, String text) {
        busy = on;
        scanButton.setEnabled(!on);
        barcodeButton.setEnabled(!on);
        galleryButton.setEnabled(!on);
        trayCheck.setEnabled(!on);
        scanButton.setAlpha(on ? 0.5f : 1f);
        progressBox.setVisibility(on ? View.VISIBLE : View.GONE);
        if (on) {
            progressText.setText(text);
            messageBox.setVisibility(View.GONE);
            resultBox.setVisibility(View.GONE);
            mainView.post(() -> mainView.smoothScrollTo(0, progressBox.getTop()));
        }
    }

    private void showMessage(String text, View... actions) {
        messageText.setText(text);
        messageActions.removeAllViews();
        for (View a : actions) {
            LinearLayout.LayoutParams lp = matchWrap();
            lp.topMargin = dp(8);
            messageActions.addView(a, lp);
        }
        messageBox.setVisibility(View.VISIBLE);
        resultBox.setVisibility(View.GONE);
        mainView.post(() -> mainView.smoothScrollTo(0, messageBox.getTop()));
    }

    private Button action(String label, Runnable r) {
        Button b = smallButton(label);
        b.setOnClickListener(v -> r.run());
        return b;
    }

    /** Zeigt ein Ergebnis (neu oder aus dem Verlauf) als große Karte. */
    private void showResult(History.Entry e, List<Bitmap> photos, String note) {
        shownEntry = e;
        showMain();
        messageBox.setVisibility(View.GONE);
        resultBox.removeAllViews();
        JSONObject o = e.result;

        int color;
        String label;
        int fg = Color.WHITE;
        switch (e.effectiveVerdict()) {
            case "vegan": color = GREEN; label = "✓ Vegan"; break;
            case "nicht_vegan": color = RED; label = "✗ Nicht vegan"; break;
            default: color = YELLOW; label = "? Unklar"; fg = DARK; break;
        }
        boolean byManufacturer = e.replyVerdict() != null;

        LinearLayout card = column();
        card.setBackground(rounded(color, 16));
        card.setPadding(dp(18), dp(18), dp(18), dp(18));
        if (!e.product.isEmpty()) {
            TextView p = text(e.product, 15, true);
            p.setTextColor(fg);
            p.setAlpha(0.85f);
            card.addView(p);
        }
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
        if (byManufacturer) {
            TextView by = text("laut Hersteller", 15, true);
            by.setTextColor(fg);
            card.addView(by);
        }
        resultBox.addView(card, matchWrap());

        addReplySection(e);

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

        // Herkunft, Kosten, Datum
        TextView meta = text(metaLine(e, note), 13, false);
        meta.setTextColor(MUTED);
        meta.setPadding(dp(4), dp(12), dp(4), 0);
        resultBox.addView(meta, matchWrap());

        if (trayParked && e.id == parkedEntryId && !tray.isEmpty()) {
            Button claude = smallButton("Trotzdem Zutaten von Claude prüfen");
            claude.setOnClickListener(v -> {
                trayParked = false;
                resultBox.setVisibility(View.GONE);
                trayInfo.setText("Die Fotos werden zusammen mit dem Strichcode gespeichert.");
                trayInfo.setVisibility(View.VISIBLE);
                refreshTray();
            });
            LinearLayout.LayoutParams clp = matchWrap();
            clp.topMargin = dp(10);
            resultBox.addView(claude, clp);
        }

        Button share = smallButton("Ergebnis teilen");
        share.setOnClickListener(v -> share(e));
        LinearLayout.LayoutParams slp = matchWrap();
        slp.topMargin = dp(10);
        resultBox.addView(share, slp);

        Button ask = smallButton("Beim Hersteller nachfragen (E-Mail)");
        ask.setOnClickListener(v -> askManufacturer(e));
        LinearLayout.LayoutParams alp = matchWrap();
        alp.topMargin = dp(8);
        resultBox.addView(ask, alp);

        if (e.inquiryAt > 0) {
            Button paste = smallButton(e.reply == null ? "Hersteller-Antwort einfügen"
                    : "Neue Hersteller-Antwort einfügen");
            paste.setOnClickListener(v -> {
                String clip = clipboardText();
                if (clip.isEmpty()) {
                    showReplyHelp();
                } else {
                    evaluateReply(e, clip);
                }
            });
            LinearLayout.LayoutParams plp = matchWrap();
            plp.topMargin = dp(8);
            resultBox.addView(paste, plp);
        }

        if (!photos.isEmpty()) {
            HorizontalScrollView hs = new HorizontalScrollView(this);
            LinearLayout strip = new LinearLayout(this);
            strip.setOrientation(LinearLayout.HORIZONTAL);
            for (Bitmap b : photos) strip.addView(thumbView(b, 200));
            hs.addView(strip);
            LinearLayout.LayoutParams hlp = matchWrap();
            hlp.topMargin = dp(12);
            resultBox.addView(hs, hlp);
        }

        resultBox.setVisibility(View.VISIBLE);
        mainView.post(() -> mainView.smoothScrollTo(0, resultBox.getTop()));
    }

    private String metaLine(History.Entry e, String note) {
        StringBuilder s = new StringBuilder();
        if (note != null) s.append(note).append(" · kostenlos\n");
        switch (e.source) {
            case History.SOURCE_OFF:
                s.append("Quelle: Open Food Facts (Strichcode ").append(e.barcode).append(")");
                if (note == null) s.append(" · kostenlos");
                break;
            case History.SOURCE_TEXT:
                s.append("Quelle: Zutatentext aus Open Food Facts, geprüft von Claude ")
                        .append(modelName(e.model));
                break;
            default:
                s.append("Quelle: Claude ").append(modelName(e.model));
                break;
        }
        if (!History.SOURCE_OFF.equals(e.source) && note == null) {
            s.append(" · ca. ").append(History.formatUsd(e.cost));
        }
        if (note == null) s.append(" · ").append(date(e.id));
        if (!e.barcode.isEmpty() && !History.SOURCE_OFF.equals(e.source)) {
            s.append("\nGespeichert mit Strichcode ").append(e.barcode)
                    .append(" – beim nächsten Strichcode-Scan sofort da.");
        }
        return s.toString();
    }

    private void share(History.Entry e) {
        JSONObject o = e.result;
        StringBuilder s = new StringBuilder();
        if (!e.product.isEmpty()) s.append(e.product).append(": ");
        switch (e.effectiveVerdict()) {
            case "vegan": s.append("VEGAN ✓"); break;
            case "nicht_vegan": s.append("NICHT VEGAN ✗"); break;
            default: s.append("UNKLAR ?"); break;
        }
        s.append("\n\n").append(o.optString("erklaerung", "").trim());
        if (e.reply != null) {
            s.append("\n\nAntwort des Herstellers (").append(date(e.reply.optLong("at"))).append("): ")
                    .append(e.reply.optString("zusammenfassung", "").trim());
        }
        appendList(s, "Kritische Zutaten", o.optJSONArray("kritische_zutaten"));
        appendList(s, "Unsichere Zutaten", o.optJSONArray("unsichere_zutaten"));
        String traces = o.optString("spurenhinweis", "").trim();
        if (!traces.isEmpty()) s.append("\n\nSpurenhinweis: ").append(traces);
        s.append("\n\n(KI-Einschätzung vom Vegan-Scanner, im Zweifel Verpackung prüfen.)");
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_TEXT, s.toString());
        startActivity(Intent.createChooser(i, "Ergebnis teilen"));
    }

    /** Öffnet das Mail-Programm mit einer fertigen Anfrage an den Hersteller. */
    private void askManufacturer(History.Entry e) {
        String to = Inquiry.email(e.result);
        if (!to.isEmpty()) {
            composeMail(e, to);
            return;
        }
        String who = Inquiry.manufacturer(e);
        AlertDialog.Builder d = new AlertDialog.Builder(this)
                .setTitle("Keine E-Mail-Adresse gefunden")
                .setMessage("Auf der Packung steht keine E-Mail-Adresse des Herstellers. "
                        + "Meist findest du sie auf seiner Website unter „Kontakt“ oder im Impressum. "
                        + "Die Mail ist trotzdem fertig vorbereitet, du musst nur die Adresse eintragen.")
                .setPositiveButton("Mail schreiben", (di, w) -> composeMail(e, ""))
                .setNegativeButton("Abbrechen", null);
        if (!who.isEmpty()) {
            d.setNeutralButton("Adresse suchen", (di, w) -> openUrl(
                    "https://www.google.com/search?q=" + Uri.encode(who + " Kontakt E-Mail")));
        }
        d.show();
    }

    private void composeMail(History.Entry e, String to) {
        String uri = "mailto:" + Uri.encode(to)
                + "?subject=" + Uri.encode(Inquiry.subject(e))
                + "&body=" + Uri.encode(Inquiry.body(e, prefs().getString(KEY_SENDER, "")));
        try {
            startActivity(new Intent(Intent.ACTION_SENDTO, Uri.parse(uri)));
            // Anfrage merken, damit die Antwort später zugeordnet werden kann.
            e.inquiryAt = System.currentTimeMillis();
            new Thread(() -> History.update(this, e)).start();
        } catch (ActivityNotFoundException ex) {
            showMessage("Kein E-Mail-Programm gefunden. Bitte eine Mail-App installieren "
                    + "oder das Ergebnis über „Ergebnis teilen“ verschicken.");
        }
    }

    private static void appendList(StringBuilder s, String title, JSONArray list) {
        if (list == null || list.length() == 0) return;
        s.append("\n\n").append(title).append(":");
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item == null) continue;
            s.append("\n• ").append(item.optString("zutat"));
            String g = item.optString("grund", "").trim();
            if (!g.isEmpty()) s.append(" – ").append(g);
        }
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

    private ImageView thumbView(Bitmap b, int heightDp) {
        ImageView iv = new ImageView(this);
        iv.setImageBitmap(b);
        iv.setAdjustViewBounds(true);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(heightDp));
        lp.rightMargin = dp(8);
        iv.setLayoutParams(lp);
        return iv;
    }

    // ================================================================== Hersteller-Antworten

    private void addReplySection(History.Entry e) {
        if (e.reply == null) {
            if (e.inquiryOpen()) {
                TextView t = text("Anfrage an den Hersteller vom " + date(e.inquiryAt)
                        + ". Kommt eine Antwort, den Mailtext markieren und an den Vegan-Scanner "
                        + "teilen, oder kopieren und hier „Hersteller-Antwort einfügen“ tippen.", 13, false);
                t.setTextColor(WARN);
                t.setPadding(dp(4), dp(10), dp(4), 0);
                resultBox.addView(t, matchWrap());
            }
            return;
        }
        JSONObject r = e.reply;
        String v = r.optString("urteil", "unklar");
        int accent = "vegan".equals(v) ? GREEN : "nicht_vegan".equals(v) ? RED : YELLOW;
        String label = "vegan".equals(v) ? "bestätigt: vegan" : "nicht_vegan".equals(v)
                ? "sagt: nicht vegan" : "Antwort lässt es offen";
        LinearLayout box = addSection("Antwort des Herstellers – " + label, accent);
        box.addView(body(r.optString("zusammenfassung", "").trim()));
        JSONArray details = r.optJSONArray("details");
        if (details != null) {
            for (int i = 0; i < details.length(); i++) {
                String d = details.optString(i, "").trim();
                if (!d.isEmpty()) box.addView(body("• " + d));
            }
        }
        TextView meta = text("Eingetragen am " + date(r.optLong("at")) + " · ausgewertet von Claude "
                + modelName(r.optString("model")) + " · ca. " + History.formatUsd(r.optDouble("cost", 0)),
                12, false);
        meta.setTextColor(MUTED);
        meta.setPadding(0, dp(8), 0, 0);
        box.addView(meta);
        String original = r.optString("text", "").trim();
        if (!original.isEmpty()) {
            TextView head = text("Original-Mail ▸", 14, true);
            head.setTextColor(LINK);
            head.setPadding(0, dp(8), 0, 0);
            TextView content = body(original);
            content.setTextIsSelectable(true);
            content.setVisibility(View.GONE);
            head.setOnClickListener(x -> {
                boolean openNow = content.getVisibility() != View.VISIBLE;
                content.setVisibility(openNow ? View.VISIBLE : View.GONE);
                head.setText(openNow ? "Original-Mail ▾" : "Original-Mail ▸");
            });
            box.addView(head);
            box.addView(content);
        }
    }

    /** Text, der von einer anderen App (z. B. Mail) an den Vegan-Scanner geteilt wurde. */
    private void handleShare(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return;
        String type = intent.getType();
        if (type == null || !type.startsWith("text/")) return;
        CharSequence body = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        String subject = intent.getStringExtra(Intent.EXTRA_SUBJECT);
        String text = ((subject != null ? "Betreff: " + subject + "\n\n" : "")
                + (body != null ? body : "")).trim();
        // Nicht noch einmal auswerten, wenn die Activity neu erstellt wird.
        intent.setAction(Intent.ACTION_MAIN);
        if (text.isEmpty()) {
            showMessage("Es kam kein Text an. Bitte den Text der Mail markieren und teilen, "
                    + "oder kopieren und im Verlauf „Hersteller-Antwort einfügen“ tippen.");
            return;
        }
        receiveReply(text);
    }

    private String clipboardText() {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm == null || !cm.hasPrimaryClip()) return "";
        ClipData clip = cm.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) return "";
        CharSequence t = clip.getItemAt(0).coerceToText(this);
        return t == null ? "" : t.toString().trim();
    }

    private void showReplyHelp() {
        new AlertDialog.Builder(this)
                .setTitle("Hersteller-Antwort übernehmen")
                .setMessage("Die Zwischenablage ist leer.\n\n"
                        + "1. Die Antwort-Mail in deiner Mail-App öffnen.\n"
                        + "2. Den Text lange drücken und „Alles auswählen“ tippen.\n"
                        + "3. „Teilen“ → „Vegan-Scanner“ wählen, oder „Kopieren“ und hier erneut "
                        + "„Hersteller-Antwort einfügen“ tippen.")
                .setPositiveButton("OK", null)
                .show();
    }

    /** Ordnet eine Hersteller-Antwort einem Produkt im Verlauf zu. */
    private void receiveReply(String text) {
        List<History.Entry> all = History.load(this);
        if (all.isEmpty()) {
            showMain();
            showMessage("Im Verlauf ist noch kein Produkt, zu dem die Antwort gehören könnte.");
            return;
        }
        // 1. Eindeutige Zuordnung über die EAN im Text
        List<History.Entry> byEan = new ArrayList<>();
        for (History.Entry e : all) {
            if (!e.barcode.isEmpty() && text.contains(e.barcode) && !containsId(byEan, e.id)) byEan.add(e);
        }
        if (byEan.size() == 1) {
            evaluateReply(byEan.get(0), text);
            return;
        }
        // 2. Auswahl: passende zuerst, dann offene Anfragen, dann die neuesten
        String lower = text.toLowerCase(Locale.GERMANY);
        List<History.Entry> choices = new ArrayList<>(byEan);
        for (History.Entry e : all) {
            if (!containsId(choices, e.id) && nameMatches(e.product, lower)) choices.add(e);
        }
        for (History.Entry e : all) {
            if (!containsId(choices, e.id) && e.inquiryOpen()) choices.add(e);
        }
        for (History.Entry e : all) {
            if (choices.size() >= 30) break;
            if (!containsId(choices, e.id)) choices.add(e);
        }
        String[] labels = new String[choices.size()];
        for (int i = 0; i < choices.size(); i++) {
            History.Entry e = choices.get(i);
            String name = e.product.isEmpty() ? "Unbekanntes Produkt" : e.product;
            String extra = e.inquiryOpen() ? " (Anfrage vom " + day(e.inquiryAt) + ")"
                    : " (" + day(e.id) + ")";
            labels[i] = name + extra;
        }
        new AlertDialog.Builder(this)
                .setTitle("Zu welchem Produkt gehört die Antwort?")
                .setItems(labels, (d, which) -> evaluateReply(choices.get(which), text))
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    private static boolean containsId(List<History.Entry> list, long id) {
        for (History.Entry e : list) if (e.id == id) return true;
        return false;
    }

    /** true, wenn ein markantes Wort (mind. 5 Buchstaben) des Produktnamens im Text vorkommt. */
    private static boolean nameMatches(String product, String lowerText) {
        if (product.isEmpty()) return false;
        for (String w : product.toLowerCase(Locale.GERMANY).split("[^\\p{L}\\p{N}]+")) {
            if (w.length() >= 5 && lowerText.contains(w)) return true;
        }
        return false;
    }

    /** Lässt Claude die Antwort auswerten und speichert sie beim Produkt. */
    private void evaluateReply(History.Entry e, String text) {
        String key = apiKey();
        if (key.isEmpty()) {
            showSettings("Zum Auswerten der Antwort wird dein API-Schlüssel gebraucht.");
            return;
        }
        String mail = text.length() > 20000 ? text.substring(0, 20000) : text;
        StringBuilder info = new StringBuilder();
        info.append("Produkt: ").append(e.product.isEmpty() ? "unbekannt" : e.product);
        if (!e.barcode.isEmpty()) info.append("\nEAN: ").append(e.barcode);
        info.append("\nUrteil aus dem Scan: ").append(e.verdict());
        appendList(info, "Unsichere Zutaten", e.result.optJSONArray("unsichere_zutaten"));
        appendList(info, "Kritische Zutaten", e.result.optJSONArray("kritische_zutaten"));
        String model = model();
        showMain();
        setBusy(true, "Claude liest die Antwort des Herstellers …");
        new Thread(() -> {
            VeganCheck.Result r = VeganCheck.analyzeReply(key, model, info.toString(), mail);
            if (r.costUsd > 0) History.addCost(this, r.costUsd);
            JSONObject parsed = null;
            if (r.json != null) {
                try {
                    parsed = new JSONObject(r.json);
                    parsed.put("at", System.currentTimeMillis());
                    parsed.put("model", r.model);
                    parsed.put("cost", r.costUsd);
                    parsed.put("text", mail.length() > 6000 ? mail.substring(0, 6000) + " …" : mail);
                } catch (JSONException ex) {
                    parsed = null;
                }
            }
            JSONObject reply = parsed;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                setBusy(false, null);
                if (reply == null) {
                    showMessage(r.error != null ? r.error
                            : "Die Auswertung war nicht lesbar. Bitte erneut versuchen.");
                    if (r.keyProblem) showSettings(r.error);
                    return;
                }
                if (!reply.optBoolean("passt_zum_produkt", true)) {
                    new AlertDialog.Builder(this)
                            .setTitle("Anderes Produkt?")
                            .setMessage("Die Mail scheint nicht zu „" + (e.product.isEmpty()
                                    ? "diesem Produkt" : e.product) + "“ zu passen:\n\n"
                                    + reply.optString("zusammenfassung") + "\n\nTrotzdem speichern?")
                            .setPositiveButton("Speichern", (d, w) -> saveReply(e, reply))
                            .setNegativeButton("Verwerfen", null)
                            .show();
                } else {
                    saveReply(e, reply);
                }
            });
        }).start();
    }

    private void saveReply(History.Entry e, JSONObject reply) {
        e.reply = reply;
        if (e.inquiryAt == 0) e.inquiryAt = reply.optLong("at");
        new Thread(() -> History.update(this, e)).start();
        showResult(e, loadThumbs(e), null);
    }

    // ================================================================== Verlauf

    private ScrollView buildHistory() {
        LinearLayout col = column();
        int pad = dp(16);
        col.setPadding(pad, pad, pad, pad);
        TextView back = text("← Zurück", 17, true);
        back.setTextColor(LINK);
        back.setPadding(0, dp(4), 0, dp(12));
        back.setOnClickListener(v -> showMain());
        col.addView(back);
        col.addView(text("Verlauf", 24, true));
        TextView how = text("Antippen: Ergebnis ansehen · lange drücken: löschen", 12, false);
        how.setTextColor(MUTED);
        how.setPadding(0, dp(4), 0, dp(8));
        col.addView(how);
        Button pasteReply = smallButton("Hersteller-Antwort einfügen");
        pasteReply.setOnClickListener(v -> {
            String clip = clipboardText();
            if (clip.isEmpty()) showReplyHelp(); else receiveReply(clip);
        });
        LinearLayout.LayoutParams prl = matchWrap();
        prl.topMargin = dp(4);
        col.addView(pasteReply, prl);
        historyList = column();
        col.addView(historyList, matchWrap());
        Button clear = smallButton("Verlauf löschen");
        clear.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setMessage("Den ganzen Verlauf löschen?")
                .setPositiveButton("Löschen", (d, w) -> {
                    History.clear(this);
                    refreshHistory();
                })
                .setNegativeButton("Abbrechen", null)
                .show());
        LinearLayout.LayoutParams clp = matchWrap();
        clp.topMargin = dp(20);
        col.addView(clear, clp);
        return scroll(col);
    }

    private void showHistory() {
        refreshHistory();
        mainView.setVisibility(View.GONE);
        settingsView.setVisibility(View.GONE);
        historyView.setVisibility(View.VISIBLE);
        historyView.scrollTo(0, 0);
    }

    private void refreshHistory() {
        historyList.removeAllViews();
        List<History.Entry> list = History.load(this);
        if (list.isEmpty()) {
            TextView none = text("Noch keine Scans.", 15, false);
            none.setTextColor(SOFT);
            none.setPadding(0, dp(12), 0, 0);
            historyList.addView(none);
            return;
        }
        int open = 0;
        for (History.Entry e : list) if (e.inquiryOpen()) open++;
        if (open > 0) {
            TextView o = text(open == 1 ? "1 offene Hersteller-Anfrage"
                    : open + " offene Hersteller-Anfragen", 14, true);
            o.setTextColor(WARN);
            o.setPadding(0, dp(10), 0, 0);
            historyList.addView(o);
        }
        for (History.Entry e : list) historyList.addView(historyRow(e), rowParams());
    }

    private LinearLayout.LayoutParams rowParams() {
        LinearLayout.LayoutParams lp = matchWrap();
        lp.topMargin = dp(8);
        return lp;
    }

    private View historyRow(History.Entry e) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(rounded(CARD, 12));
        row.setPadding(dp(10), dp(10), dp(12), dp(10));

        int color;
        String label;
        switch (e.effectiveVerdict()) {
            case "vegan": color = GREEN; label = "Vegan"; break;
            case "nicht_vegan": color = RED; label = "Nicht vegan"; break;
            default: color = YELLOW; label = "Unklar"; break;
        }
        View stripe = new View(this);
        stripe.setBackground(rounded(color, 3));
        row.addView(stripe, new LinearLayout.LayoutParams(dp(6), dp(48)));

        Bitmap thumb = e.thumbs > 0 ? History.thumb(this, e.id, 0) : null;
        if (thumb != null) {
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(thumb);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(48), dp(48));
            ilp.leftMargin = dp(10);
            row.addView(iv, ilp);
        }

        LinearLayout texts = column();
        texts.setPadding(dp(12), 0, 0, 0);
        TextView name = text(e.product.isEmpty() ? "Unbekanntes Produkt" : e.product, 15, true);
        name.setMaxLines(2);
        texts.addView(name);
        String status = "";
        if (e.replyVerdict() != null) status = " (laut Hersteller)";
        else if (e.reply != null) status = " · Hersteller hat geantwortet";
        else if (e.inquiryOpen()) status = " · Anfrage offen seit " + day(e.inquiryAt);
        TextView sub = text(label + status + " · " + date(e.id)
                + (History.SOURCE_OFF.equals(e.source) ? " · Open Food Facts" : ""), 13, false);
        sub.setTextColor(color == YELLOW ? YELLOW : SOFT);
        texts.addView(sub);
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        row.setOnClickListener(v -> showResult(e, loadThumbs(e), "Aus deinem Verlauf vom " + date(e.id)));
        row.setOnLongClickListener(v -> {
            new AlertDialog.Builder(this)
                    .setMessage("Diesen Eintrag löschen?")
                    .setPositiveButton("Löschen", (d, w) -> {
                        History.delete(this, e.id);
                        refreshHistory();
                    })
                    .setNegativeButton("Abbrechen", null)
                    .show();
            return true;
        });
        return row;
    }

    private List<Bitmap> loadThumbs(History.Entry e) {
        List<Bitmap> list = new ArrayList<>();
        for (int i = 0; i < e.thumbs; i++) {
            Bitmap b = History.thumb(this, e.id, i);
            if (b != null) list.add(b);
        }
        return list;
    }

    // ================================================================== Einstellungen

    private ScrollView buildSettings() {
        LinearLayout col = column();
        int pad = dp(16);
        col.setPadding(pad, pad, pad, pad);

        TextView back = text("← Zurück", 17, true);
        back.setTextColor(LINK);
        back.setPadding(0, dp(4), 0, dp(12));
        back.setOnClickListener(v -> showMain());
        col.addView(back);

        col.addView(text("Einstellungen", 24, true));

        settingsHint = text("", 15, true);
        settingsHint.setTextColor(WARN);
        settingsHint.setPadding(0, dp(12), 0, 0);
        settingsHint.setVisibility(View.GONE);
        col.addView(settingsHint);

        // --- API-Schlüssel
        col.addView(sectionTitle("Anthropic-API-Schlüssel", GREEN));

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

        TextView how = text("Einen Schlüssel bekommst du unter console.anthropic.com → API Keys "
                + "(„Create Key“). Er wird nur auf diesem Handy gespeichert. Jeder Foto-Scan ist ein "
                + "bezahlter API-Aufruf über dein Anthropic-Konto.", 13, false);
        how.setTextColor(MUTED);
        how.setPadding(0, dp(10), 0, 0);
        col.addView(how);

        TextView open = text("console.anthropic.com öffnen", 15, true);
        open.setTextColor(LINK);
        open.setPadding(0, dp(10), 0, 0);
        open.setOnClickListener(v -> openUrl("https://console.anthropic.com/settings/keys"));
        col.addView(open);

        // --- Name für Hersteller-Anfragen
        col.addView(sectionTitle("Dein Name", GREEN));
        EditText senderInput = new EditText(this);
        senderInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        senderInput.setHint("Unterschrift für Hersteller-Anfragen (freiwillig)");
        senderInput.setSingleLine(true);
        senderInput.setTextColor(Color.WHITE);
        senderInput.setHintTextColor(MUTED);
        senderInput.setText(prefs().getString(KEY_SENDER, ""));
        senderInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int a, int b, int d) {}
            @Override public void onTextChanged(CharSequence c, int a, int b, int d) {}
            @Override public void afterTextChanged(Editable ed) {
                prefs().edit().putString(KEY_SENDER, ed.toString().trim()).apply();
            }
        });
        col.addView(senderInput, matchWrap());

        // --- Modell
        col.addView(sectionTitle("Genauigkeit und Kosten", GREEN));
        modelGroup = new RadioGroup(this);
        addModelOption(VeganCheck.MODEL_OPUS, "Gründlich – Claude Opus 5.5",
                "Beste Erkennung, auch bei schwierigen Fotos und seltenen Zutaten.");
        addModelOption(VeganCheck.MODEL_SONNET, "Ausgewogen – Claude Sonnet 5.5",
                "Etwa halb so teuer, meist genauso gut.");
        addModelOption(VeganCheck.MODEL_HAIKU, "Sparmodus – Claude Haiku 5.5",
                "Etwa 1/40 der Kosten. Bei unscharfen Fotos und kniffligen Zutaten etwas ungenauer.");
        modelGroup.setOnCheckedChangeListener((g, id) -> {
            View v = g.findViewById(id);
            if (v != null && v.getTag() != null) {
                prefs().edit().putString(KEY_MODEL, (String) v.getTag()).apply();
            }
        });
        col.addView(modelGroup, matchWrap());

        costStatus = text("", 14, false);
        costStatus.setTextColor(SOFT);
        costStatus.setPadding(0, dp(10), 0, 0);
        col.addView(costStatus);
        TextView costHow = text("Kosten werden aus dem gemeldeten Verbrauch geschätzt (US-$). "
                + "Maßgeblich ist die Abrechnung in der Anthropic-Console.", 12, false);
        costHow.setTextColor(MUTED);
        costHow.setPadding(0, dp(4), 0, 0);
        col.addView(costHow);

        // --- Update
        col.addView(sectionTitle("App-Update", WARN));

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

    private TextView sectionTitle(String s, int color) {
        TextView t = text(s, 17, true);
        t.setTextColor(color);
        t.setPadding(0, dp(26), 0, dp(6));
        return t;
    }

    private void addModelOption(String model, String title, String desc) {
        RadioButton rb = new RadioButton(this);
        rb.setId(View.generateViewId());
        rb.setTag(model);
        rb.setText(title + "\n" + desc);
        rb.setTextColor(Color.WHITE);
        rb.setTextSize(14);
        rb.setPadding(dp(6), dp(8), 0, dp(8));
        modelGroup.addView(rb);
    }

    private void showSettings(String hint) {
        mainView.setVisibility(View.GONE);
        historyView.setVisibility(View.GONE);
        settingsView.setVisibility(View.VISIBLE);
        settingsHint.setText(hint == null ? "" : hint);
        settingsHint.setVisibility(hint == null ? View.GONE : View.VISIBLE);
        keyInput.setText("");
        refreshKeyStatus();
        String model = model();
        for (int i = 0; i < modelGroup.getChildCount(); i++) {
            View v = modelGroup.getChildAt(i);
            if (model.equals(v.getTag())) modelGroup.check(v.getId());
        }
        double[] cost = History.monthCost(this);
        costStatus.setText("Diesen Monat: ca. " + History.formatUsd(cost[0])
                + " für " + (int) cost[1] + (cost[1] == 1 ? " Claude-Aufruf" : " Claude-Aufrufe"));
        settingsView.scrollTo(0, 0);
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

    private String model() {
        return prefs().getString(KEY_MODEL, VeganCheck.MODEL_OPUS);
    }

    private static String modelName(String id) {
        if (id == null || id.isEmpty()) return "";
        if (id.startsWith("claude-opus-5-5")) return "Opus 5.5";
        if (id.startsWith("claude-sonnet-5-5")) return "Sonnet 5.5";
        if (id.startsWith("claude-haiku-5-5")) return "Haiku 5.5";
        return id;
    }

    private SharedPreferences prefs() {
        return getSharedPreferences("settings", MODE_PRIVATE);
    }

    // ================================================================== Update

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

    // ================================================================== Hilfen

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            showMessage("Kein Browser gefunden: " + url);
        }
    }

    private static String day(long millis) {
        return new SimpleDateFormat("dd.MM.", Locale.GERMANY).format(new Date(millis));
    }

    private static String date(long millis) {
        return new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.GERMANY).format(new Date(millis));
    }

    private Button smallButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(SOFT);
        b.setBackground(rounded(CARD, 10));
        return b;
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
