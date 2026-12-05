package de.netzelch.tickets;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

/** Farben, Bausteine und Datumstexte, die beide Bildschirme nutzen. */
final class Ui {

    static final int BG = Color.rgb(0x12, 0x14, 0x1A);
    static final int CARD = Color.rgb(0x23, 0x27, 0x33);
    static final int LINE = Color.rgb(0x3A, 0x40, 0x50);
    static final int ACCENT = Color.rgb(0xF2, 0xA5, 0x41);
    static final int TODAY = Color.rgb(0x3D, 0xB8, 0x5A);
    static final int MUTED = Color.rgb(0x9A, 0xA0, 0xB0);
    static final int SOFT = Color.rgb(0xC8, 0xCC, 0xD8);

    private static final DateTimeFormatter DAY =
            DateTimeFormatter.ofPattern("EEE, d. MMM yyyy", Locale.GERMANY);
    private static final DateTimeFormatter DAY_SHORT =
            DateTimeFormatter.ofPattern("EEE, d. MMM", Locale.GERMANY);

    private Ui() {}

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static TextView text(Context c, String s, float sp, boolean bold, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    static GradientDrawable round(int color, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radiusPx);
        return d;
    }

    static Button button(Context c, String label, int bg, int fg) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(17);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(fg);
        b.setBackground(round(bg, dp(c, 14)));
        b.setStateListAnimator(null);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(c, 16), dp(c, 12), dp(c, 16), dp(c, 12));
        return b;
    }

    /**
     * Zeichnet unter Status- und Navigationsleiste und hält den Inhalt per Innenabstand frei.
     * Ab Android 15 ist das ohnehin Pflicht, so sieht es auf allen Versionen gleich aus.
     */
    @SuppressWarnings("deprecation")
    static void edgeToEdge(Activity a, View root, int basePad) {
        Window w = a.getWindow();
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
        } else {
            root.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int l, t, r, b;
            if (Build.VERSION.SDK_INT >= 30) {
                Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                l = i.left;
                t = i.top;
                r = i.right;
                b = i.bottom;
            } else {
                l = insets.getSystemWindowInsetLeft();
                t = insets.getSystemWindowInsetTop();
                r = insets.getSystemWindowInsetRight();
                b = insets.getSystemWindowInsetBottom();
            }
            v.setPadding(basePad + l, basePad + t, basePad + r, basePad + b);
            return insets;
        });
        root.requestApplyInsets();
    }

    /** „Sa., 12. Dez. 2026 · 20:00 Uhr“ bzw. „Fr., 3. Juli – So., 5. Juli 2026“. */
    static String dateLine(Ticket t) {
        StringBuilder sb = new StringBuilder();
        if (t.endDate != null && t.endDate.isAfter(t.date)) {
            sb.append(t.date.getYear() == t.endDate.getYear() ? DAY_SHORT.format(t.date) : DAY.format(t.date))
                    .append(" – ").append(DAY.format(t.endDate));
        } else {
            sb.append(DAY.format(t.date));
        }
        if (!t.time.isEmpty()) sb.append(" · ").append(t.time).append(" Uhr");
        return sb.toString();
    }

    /** Kurzer Hinweis, wann es soweit ist. */
    static String relative(Ticket t) {
        LocalDateTime now = LocalDateTime.now();
        LocalDate today = now.toLocalDate();
        if (t.isOver(now)) {
            long days = ChronoUnit.DAYS.between(today, t.expiresAt().toLocalDate());
            return "Vorbei · " + (days <= 0 ? "wird heute gelöscht"
                    : days == 1 ? "wird morgen gelöscht" : "wird in " + days + " Tagen gelöscht");
        }
        if (today.isAfter(t.lastDay())) return "Noch bis " + Ticket.EXPIRY_HOUR + " Uhr";
        if (!today.isBefore(t.date)) {
            return today.isEqual(t.date) ? "Heute" : "Läuft gerade";
        }
        long days = ChronoUnit.DAYS.between(today, t.date);
        if (days == 1) return "Morgen";
        return "In " + days + " Tagen";
    }

    /** Heute (oder gerade laufend) – wird grün hervorgehoben. */
    static boolean isCurrent(Ticket t) {
        return !LocalDate.now().isBefore(t.date) && !t.isOver(LocalDateTime.now());
    }
}
