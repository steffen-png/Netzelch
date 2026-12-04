package de.netzelch.tickets;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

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
    private boolean showingPages;

    private View codePane, pagePane;
    private ImageView codeImage;
    private TextView codeCaption, codeText, pageCaption, pageHint;
    private Button prevCode, nextCode, prevPage, nextPage, toggle;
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
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

        toggle = Ui.button(this, "", Ui.CARD, Color.WHITE);
        toggle.setOnClickListener(v -> {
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
        card.setBackground(Ui.round(Color.WHITE, dp(20)));
        int pad = dp(22);
        card.setPadding(pad, pad, pad, pad);
        codeImage = new ImageView(this);
        codeImage.setScaleType(ImageView.ScaleType.CENTER);
        card.addView(codeImage, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        pane.addView(card, new LinearLayout.LayoutParams(-1, -2));

        codeCaption = Ui.text(this, "", 16, true, Color.WHITE);
        codeCaption.setGravity(Gravity.CENTER);
        codeCaption.setPadding(0, dp(16), 0, 0);
        pane.addView(codeCaption, new LinearLayout.LayoutParams(-1, -2));

        codeText = Ui.text(this, "", 13, false, Ui.MUTED);
        codeText.setGravity(Gravity.CENTER);
        codeText.setTextIsSelectable(true);
        codeText.setPadding(dp(8), dp(4), dp(8), 0);
        pane.addView(codeText, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout nav = new LinearLayout(this);
        nav.setPadding(0, dp(14), 0, 0);
        prevCode = Ui.button(this, "‹  Vorheriger", Ui.CARD, Color.WHITE);
        nextCode = Ui.button(this, "Nächster  ›", Ui.CARD, Color.WHITE);
        prevCode.setOnClickListener(v -> showCode(codeIndex - 1));
        nextCode.setOnClickListener(v -> showCode(codeIndex + 1));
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
                    showCode(codeIndex + (vx < 0 ? 1 : -1));
                }
                return true;
            }
        });
        pane.setOnTouchListener((v, e) -> swipe.onTouchEvent(e));
        return pane;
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
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int maxW = dm.widthPixels - dp(32) - dp(44);
        int maxH = Math.round(dm.heightPixels * 0.5f);

        Bitmap bmp = code.content != null ? CodeImages.render(code, maxW, maxH) : null;
        if (bmp == null) bmp = fit(CodeImages.crop(dir, ticket, code), maxW, maxH);
        codeImage.setImageBitmap(bmp);

        int n = ticket.codes.size();
        codeCaption.setText(n > 1 ? Codes.label(code.format) + " " + (index + 1) + " von " + n
                : Codes.label(code.format));
        boolean showText = code.text != null && code.text.length() <= 60 && Codes.printableAscii(code.text);
        codeText.setText(showText ? code.text : "");
        codeText.setVisibility(showText ? View.VISIBLE : View.GONE);

        prevCode.setVisibility(n > 1 ? View.VISIBLE : View.GONE);
        nextCode.setVisibility(n > 1 ? View.VISIBLE : View.GONE);
        prevCode.setEnabled(index > 0);
        nextCode.setEnabled(index < n - 1);
        prevCode.setAlpha(index > 0 ? 1f : 0.35f);
        nextCode.setAlpha(index < n - 1 ? 1f : 0.35f);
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
        zoom.setSwipeListener(dir -> showPage(pageIndex + dir));
        pane.addView(zoom, new LinearLayout.LayoutParams(-1, 0, 1));
        // Blättern: Pfeil-Knöpfe links und rechts, dazwischen die Seitenzahl.
        LinearLayout nav = new LinearLayout(this);
        nav.setGravity(Gravity.CENTER_VERTICAL);
        nav.setPadding(0, dp(10), 0, 0);
        prevPage = Ui.button(this, "‹  Zurück", Ui.CARD, Color.WHITE);
        nextPage = Ui.button(this, "Weiter  ›", Ui.CARD, Color.WHITE);
        prevPage.setOnClickListener(v -> showPage(pageIndex - 1));
        nextPage.setOnClickListener(v -> showPage(pageIndex + 1));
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
        boolean changed = index != pageIndex || !showingPages || zoom == null;
        pageIndex = index;
        showingPages = true;
        codePane.setVisibility(View.GONE);
        pagePane.setVisibility(View.VISIBLE);
        toggle.setText(ticket.codes.size() > 1 ? "Codes anzeigen" : "Code anzeigen");

        if (changed) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.RGB_565;
            zoom.setBitmap(BitmapFactory.decodeFile(new File(dir, ticket.pages.get(index)).getPath(), o));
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

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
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
