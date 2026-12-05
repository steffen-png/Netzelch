package de.netzelch.tickets;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.RectF;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.zxing.BarcodeFormat;

import java.io.File;

/**
 * Zeigt ein Ticket zum Vorzeigen: zuerst groß den Code bei voller Helligkeit,
 * auf Knopfdruck das ganze Ticket mit Zoom. Funktioniert komplett offline.
 */
public class TicketActivity extends Activity {

    static final String EXTRA_ID = "id";

    private Ticket ticket;
    private File dir;
    private int codeIndex, pageIndex;
    private int loadedPage = -1;
    /** Größe des Codes als Anteil der Bildschirmbreite (0,25 … 1), wird gemerkt. */
    private float codeSize = 1f;
    private float renderedSize = -1f;
    private SharedPreferences prefs;
    private boolean showingPages;

    private View codePane, pagePane;
    private ImageView codeImage;
    private View codeCard;
    private Slider codeSlider, pageSlider;
    private TextView codeCaption, codeText, pageCaption, pageHint;
    private Button prevCode, nextCode, prevPage, nextPage, toggle, smaller, bigger;
    private Bitmap cropCache;
    private int cropCacheIndex = -1;
    private static final float MIN_CODE_SIZE = 0.25f;
    private ZoomView zoom;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TicketStore store = new TicketStore(this);
        ticket = store.get(getIntent().getStringExtra(EXTRA_ID));
        if (ticket == null) {
            finish();
            return;
        }
        dir = store.dir(ticket.id);
        prefs = getSharedPreferences("settings", MODE_PRIVATE);
        codeSize = prefs.getFloat("codeSize", 1f);

        // Volle Helligkeit und Display an: so lesen Scanner den Code zuverlässig.
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL;
        getWindow().setAttributes(lp);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);

        // Kopfzeile
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, 0, 0, dp(10));
        TextView back = Ui.text(this, "‹", 38, false, Color.WHITE);
        back.setPadding(dp(4), 0, dp(16), dp(4));
        back.setOnClickListener(v -> finish());
        header.addView(back);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView title = Ui.text(this, ticket.title.isEmpty() ? "Ticket" : ticket.title, 20, true, Color.WHITE);
        title.setMaxLines(2);
        titles.addView(title);
        titles.addView(Ui.text(this, Ui.dateLine(ticket), 14, false, Ui.SOFT));
        header.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(header);

        FrameLayout body = new FrameLayout(this);
        codePane = buildCodePane();
        pagePane = buildPagePane();
        body.addView(codePane, new FrameLayout.LayoutParams(-1, -1));
        body.addView(pagePane, new FrameLayout.LayoutParams(-1, -1));
        codeSlider = new Slider(codeCard, codeCaption, codeText);
        pageSlider = new Slider(zoom, pageCaption);
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

        toggle = Ui.button(this, "", Ui.CARD, Color.WHITE);
        toggle.setOnClickListener(v -> {
            finishAnimations();
            if (showingPages) showCode(codeIndex);
            else showPage(ticket.codes.isEmpty() ? 0 : ticket.codes.get(codeIndex).page);
        });
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, dp(56));
        tlp.topMargin = dp(12);
        root.addView(toggle, tlp);

        setContentView(root);
        Ui.edgeToEdge(this, root, dp(16));

        if (ticket.codes.isEmpty()) {
            toggle.setVisibility(View.GONE);
            showPage(0);
        } else {
            showCode(0);
        }
    }

    // ---------------------------------------------------------------- Code

    private View buildCodePane() {
        LinearLayout pane = new LinearLayout(this);
        pane.setOrientation(LinearLayout.VERTICAL);
        pane.setGravity(Gravity.CENTER);

        FrameLayout card = new FrameLayout(this);
        codeCard = card;
        card.setBackground(Ui.round(Color.WHITE, dp(20)));
        int pad = dp(22);
        card.setPadding(pad, pad, pad, pad);
        codeImage = new ImageView(this);
        codeImage.setScaleType(ImageView.ScaleType.CENTER);
        card.addView(codeImage, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        // Die weiße Karte wächst und schrumpft mit dem Code.
        pane.addView(card, new LinearLayout.LayoutParams(-2, -2));

        // Größe: „−“ / „+“ neben der Beschriftung, oder mit zwei Fingern ziehen.
        LinearLayout captionRow = new LinearLayout(this);
        captionRow.setGravity(Gravity.CENTER_VERTICAL);
        captionRow.setPadding(0, dp(14), 0, 0);
        smaller = sizeButton("−");
        bigger = sizeButton("+");
        smaller.setOnClickListener(v -> setCodeSize(codeSize / 1.25f));
        bigger.setOnClickListener(v -> setCodeSize(codeSize * 1.25f));
        codeCaption = Ui.text(this, "", 16, true, Color.WHITE);
        codeCaption.setGravity(Gravity.CENTER);
        captionRow.addView(smaller, new LinearLayout.LayoutParams(dp(48), dp(48)));
        captionRow.addView(codeCaption, new LinearLayout.LayoutParams(0, -2, 1));
        captionRow.addView(bigger, new LinearLayout.LayoutParams(dp(48), dp(48)));
        pane.addView(captionRow, new LinearLayout.LayoutParams(-1, -2));

        codeText = Ui.text(this, "", 13, false, Ui.MUTED);
        codeText.setGravity(Gravity.CENTER);
        // Immer zwei Zeilen hoch, auch ohne Text: so verschiebt sich beim Blättern nichts.
        codeText.setMinLines(2);
        codeText.setMaxLines(2);
        codeText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        codeText.setTextIsSelectable(true);
        codeText.setPadding(dp(8), dp(4), dp(8), 0);
        pane.addView(codeText, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout nav = new LinearLayout(this);
        nav.setPadding(0, dp(14), 0, 0);
        prevCode = Ui.button(this, "‹  Vorheriger", Ui.CARD, Color.WHITE);
        nextCode = Ui.button(this, "Nächster  ›", Ui.CARD, Color.WHITE);
        prevCode.setOnClickListener(v -> stepCode(-1));
        nextCode.setOnClickListener(v -> stepCode(1));
        LinearLayout.LayoutParams a = new LinearLayout.LayoutParams(0, dp(50), 1);
        a.rightMargin = dp(6);
        LinearLayout.LayoutParams b = new LinearLayout.LayoutParams(0, dp(50), 1);
        b.leftMargin = dp(6);
        nav.addView(prevCode, a);
        nav.addView(nextCode, b);
        pane.addView(nav, new LinearLayout.LayoutParams(-1, -2));

        // Wischen wechselt zwischen mehreren Codes (z. B. Tickets für mehrere Personen).
        GestureDetector swipe = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (Math.abs(vx) > Math.abs(vy) * 1.5f && Math.abs(vx) > 600) {
                    stepCode(vx < 0 ? 1 : -1);
                }
                return true;
            }
        });
        ScaleGestureDetector pinch = new ScaleGestureDetector(this,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScale(ScaleGestureDetector d) {
                        setCodeSize(codeSize * d.getScaleFactor());
                        return true;
                    }
                });
        boolean[] pinched = {false};
        pane.setOnTouchListener((v, e) -> {
            pinch.onTouchEvent(e);
            // Nach dem Ziehen mit zwei Fingern nicht versehentlich zum nächsten Code wischen.
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) pinched[0] = false;
            if (pinch.isInProgress() || e.getPointerCount() > 1) pinched[0] = true;
            if (!pinched[0]) swipe.onTouchEvent(e);
            return true;
        });
        return pane;
    }

    private Button sizeButton(String label) {
        Button b = Ui.button(this, label, Ui.CARD, Color.WHITE);
        b.setTextSize(22);
        b.setPadding(0, 0, 0, 0);
        b.setBackground(Ui.round(Ui.CARD, dp(24)));
        return b;
    }

    private void setCodeSize(float size) {
        codeSize = Math.max(MIN_CODE_SIZE, Math.min(1f, size));
        prefs.edit().putFloat("codeSize", codeSize).apply();
        // Neu zeichnen erst bei spürbarer Änderung, damit das Ziehen flüssig bleibt.
        if (Math.abs(codeSize - renderedSize) > 0.02f || codeSize == 1f || codeSize == MIN_CODE_SIZE) {
            renderCode();
        }
    }

    private void finishAnimations() {
        codeSlider.finish();
        pageSlider.finish();
    }

    /** Blättert mit Animation um {@code delta} Codes weiter (+1 / -1). */
    private void stepCode(int delta) {
        codeSlider.finish();
        int index = codeIndex + delta;
        if (index < 0 || index >= ticket.codes.size()) {
            codeSlider.bump(-delta, dp(28));
            return;
        }
        codeSlider.slide(delta, () -> showCode(index));
    }

    /** Blättert mit Animation um {@code delta} Seiten weiter; Zoom und Position bleiben erhalten. */
    private void stepPage(int delta) {
        pageSlider.finish();
        int index = pageIndex + delta;
        if (index < 0 || index >= ticket.pages.size()) {
            pageSlider.bump(-delta, dp(28));
            return;
        }
        pageSlider.slide(delta, () -> showPage(index));
    }

    private void showCode(int index) {
        if (ticket.codes.isEmpty()) return;
        index = Math.max(0, Math.min(ticket.codes.size() - 1, index));
        codeIndex = index;
        showingPages = false;
        codePane.setVisibility(View.VISIBLE);
        pagePane.setVisibility(View.GONE);
        toggle.setText("Ganzes Ticket anzeigen");

        Ticket.Code code = ticket.codes.get(index);
        renderCode();

        int n = ticket.codes.size();
        codeCaption.setText(n > 1 ? Codes.label(code.format) + " " + (index + 1) + " von " + n
                : Codes.label(code.format));
        boolean showText = code.text != null && code.text.length() <= 60 && Codes.printableAscii(code.text);
        codeText.setText(showText ? code.text : "");

        prevCode.setVisibility(n > 1 ? View.VISIBLE : View.GONE);
        nextCode.setVisibility(n > 1 ? View.VISIBLE : View.GONE);
        prevCode.setEnabled(index > 0);
        nextCode.setEnabled(index < n - 1);
        prevCode.setAlpha(index > 0 ? 1f : 0.35f);
        nextCode.setAlpha(index < n - 1 ? 1f : 0.35f);
    }

    /** Zeichnet den aktuellen Code in der gewählten Größe, immer mit scharfen Kanten. */
    private void renderCode() {
        Ticket.Code code = ticket.codes.get(codeIndex);
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int fullW = Math.max(dp(60), Math.round((dm.widthPixels - dp(32) - dp(44)) * codeSize));
        int fullH = Math.max(dp(60), Math.round(dm.heightPixels * 0.5f * codeSize));
        // Feste Kartengröße für alle Codes des Tickets: beim Blättern bleibt alles an seinem Platz,
        // nur der Code darin wechselt. Quadratisch, sobald ein flächiger Code dabei ist.
        boolean any2d = false, anyLinear = false;
        for (Ticket.Code c : ticket.codes) {
            if (Codes.isLinear(BarcodeFormat.valueOf(c.format))) anyLinear = true;
            else any2d = true;
        }
        int square = Math.min(fullW, fullH);
        int boxW = anyLinear ? fullW : square;
        int boxH = any2d ? square : Math.min(fullH, fullW * 2 / 5);
        boolean linear = Codes.isLinear(BarcodeFormat.valueOf(code.format));
        int maxW = linear ? boxW : square;
        int maxH = boxH;
        View card = (View) codeImage.getParent();
        int pad = card.getPaddingLeft();
        card.setLayoutParams(new LinearLayout.LayoutParams(boxW + 2 * pad, boxH + 2 * pad));

        Bitmap bmp = code.content != null ? CodeImages.render(code, maxW, maxH) : null;
        if (bmp == null) {
            if (cropCache == null || cropCacheIndex != codeIndex) {
                cropCache = CodeImages.crop(dir, ticket, code);
                cropCacheIndex = codeIndex;
            }
            bmp = fit(cropCache, maxW, maxH);
        }
        codeImage.setImageBitmap(bmp);
        renderedSize = codeSize;
        smaller.setEnabled(codeSize > MIN_CODE_SIZE);
        smaller.setAlpha(codeSize > MIN_CODE_SIZE ? 1f : 0.35f);
        bigger.setEnabled(codeSize < 1f);
        bigger.setAlpha(codeSize < 1f ? 1f : 0.35f);
    }

    /** Vergrößert den Ausschnitt mit harten Pixelkanten, damit der Code scharf bleibt. */
    private static Bitmap fit(Bitmap src, int maxW, int maxH) {
        if (src == null) return null;
        float f = Math.min((float) maxW / src.getWidth(), (float) maxH / src.getHeight());
        if (f >= 1f) {
            int k = (int) Math.floor(f);
            if (k <= 1) return src;
            return Bitmap.createScaledBitmap(src, src.getWidth() * k, src.getHeight() * k, false);
        }
        return Bitmap.createScaledBitmap(src, Math.max(1, Math.round(src.getWidth() * f)),
                Math.max(1, Math.round(src.getHeight() * f)), true);
    }

    // ---------------------------------------------------------------- Ganzes Ticket

    private View buildPagePane() {
        LinearLayout pane = new LinearLayout(this);
        pane.setOrientation(LinearLayout.VERTICAL);
        zoom = new ZoomView(this);
        zoom.setSwipeListener(this::stepPage);
        pane.addView(zoom, new LinearLayout.LayoutParams(-1, 0, 1));
        // Blättern: Pfeil-Knöpfe links und rechts, dazwischen die Seitenzahl.
        LinearLayout nav = new LinearLayout(this);
        nav.setGravity(Gravity.CENTER_VERTICAL);
        nav.setPadding(0, dp(10), 0, 0);
        prevPage = Ui.button(this, "‹  Zurück", Ui.CARD, Color.WHITE);
        nextPage = Ui.button(this, "Weiter  ›", Ui.CARD, Color.WHITE);
        prevPage.setOnClickListener(v -> stepPage(-1));
        nextPage.setOnClickListener(v -> stepPage(1));
        pageCaption = Ui.text(this, "", 15, true, Color.WHITE);
        pageCaption.setGravity(Gravity.CENTER);
        nav.addView(prevPage, new LinearLayout.LayoutParams(0, dp(50), 1));
        nav.addView(pageCaption, new LinearLayout.LayoutParams(dp(96), -2));
        nav.addView(nextPage, new LinearLayout.LayoutParams(0, dp(50), 1));
        pane.addView(nav, new LinearLayout.LayoutParams(-1, -2));

        pageHint = Ui.text(this, "Zum Vergrößern doppelt tippen oder mit zwei Fingern ziehen",
                12, false, Ui.MUTED);
        pageHint.setGravity(Gravity.CENTER);
        pageHint.setPadding(0, dp(6), 0, 0);
        pane.addView(pageHint, new LinearLayout.LayoutParams(-1, -2));
        return pane;
    }

    private void showPage(int index) {
        index = Math.max(0, Math.min(ticket.pages.size() - 1, index));
        boolean changed = index != loadedPage;
        pageIndex = index;
        showingPages = true;
        codePane.setVisibility(View.GONE);
        pagePane.setVisibility(View.VISIBLE);
        toggle.setText(ticket.codes.size() > 1 ? "Codes anzeigen" : "Code anzeigen");

        if (changed) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap page = BitmapFactory.decodeFile(new File(dir, ticket.pages.get(index)).getPath(), o);
            // Zoom und Position mitnehmen, wenn schon eine Seite zu sehen war. Ist ein Code im Bild,
            // wird der entsprechende Code der neuen Seite genau an dieselbe Stelle gelegt.
            if (loadedPage >= 0) {
                Ticket.Code from = codeInView(loadedPage);
                Ticket.Code to = from == null ? null : matchingCode(from, index);
                zoom.setBitmapKeepView(page, from == null ? null : center(from), to == null ? null : center(to));
            } else {
                zoom.setBitmap(page);
            }
            loadedPage = index;
        }
        int n = ticket.pages.size();
        boolean several = n > 1;
        prevPage.setVisibility(several ? View.VISIBLE : View.GONE);
        nextPage.setVisibility(several ? View.VISIBLE : View.GONE);
        pageCaption.setVisibility(several ? View.VISIBLE : View.GONE);
        pageCaption.setText((index + 1) + " / " + n);
        prevPage.setEnabled(index > 0);
        nextPage.setEnabled(index < n - 1);
        prevPage.setAlpha(index > 0 ? 1f : 0.35f);
        nextPage.setAlpha(index < n - 1 ? 1f : 0.35f);
    }

    /** Der Code der Seite, der am meisten im sichtbaren Ausschnitt liegt, oder null. */
    private Ticket.Code codeInView(int page) {
        RectF view = zoom.visibleRect();
        Ticket.Code best = null;
        float bestArea = 0;
        for (Ticket.Code c : ticket.codes) {
            if (c.page != page) continue;
            RectF r = new RectF(c.left, c.top, c.right, c.bottom);
            if (!r.intersect(view)) continue;
            float area = r.width() * r.height();
            if (area > bestArea) {
                bestArea = area;
                best = c;
            }
        }
        return best;
    }

    /** Auf der neuen Seite der Code an gleicher Reihenfolge-Stelle (1., 2., …), sonst der erste. */
    private Ticket.Code matchingCode(Ticket.Code from, int page) {
        int rank = 0;
        for (Ticket.Code c : ticket.codes) {
            if (c == from) break;
            if (c.page == from.page) rank++;
        }
        Ticket.Code first = null;
        int i = 0;
        for (Ticket.Code c : ticket.codes) {
            if (c.page != page) continue;
            if (first == null) first = c;
            if (i++ == rank) return c;
        }
        return first;
    }

    private static float[] center(Ticket.Code c) {
        return new float[]{(c.left + c.right) / 2f, (c.top + c.bottom) / 2f};
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        finishAnimations();
        if (showingPages && !ticket.codes.isEmpty()) {
            showCode(codeIndex);
        } else {
            super.onBackPressed();
        }
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }
}
