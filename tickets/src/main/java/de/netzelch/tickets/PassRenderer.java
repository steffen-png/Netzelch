package de.netzelch.tickets;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;

import java.util.List;

/**
 * Zeichnet einen Wallet-Pass als Ticketseite: Farben, Logo, Felder, Code und die
 * Infos der Rückseite. Die Seite dient als „Ganzes Ticket“ und als Quelle für den Code-Ausschnitt.
 */
final class PassRenderer {

    static final class Result {
        Bitmap page;
        /** Lage der weißen Code-Fläche auf der Seite, oder null. */
        Rect codeBox;
    }

    private static final int W = 1080, M = 56, MAX_H = 4096;

    private final Pass pass;
    private final int bg, fg, lbl;
    private Canvas canvas;
    private int y;

    private PassRenderer(Pass pass) {
        this.pass = pass;
        bg = pass.background != 0 ? pass.background : Color.WHITE;
        fg = pass.foreground != 0 ? pass.foreground : (isDark(bg) ? Color.WHITE : Color.rgb(0x20, 0x20, 0x20));
        lbl = pass.label != 0 ? pass.label : (fg & 0x00FFFFFF) | 0xA0000000;
    }

    static Result render(Pass pass) {
        return new PassRenderer(pass).draw();
    }

    private Result draw() {
        Bitmap full = Bitmap.createBitmap(W, MAX_H, Bitmap.Config.ARGB_8888);
        full.eraseColor(bg);
        canvas = new Canvas(full);
        y = M;
        Result r = new Result();

        header();
        Bitmap strip = image("strip");
        if (strip != null) {
            int h = Math.round((float) strip.getHeight() * W / strip.getWidth());
            canvas.drawBitmap(strip, null, new Rect(0, y, W, y + h), new Paint(Paint.FILTER_BITMAP_FLAG));
            y += h + 24;
        }
        primary();
        row(pass.secondary);
        row(pass.auxiliary);
        r.codeBox = code();
        backFields();

        int h = Math.min(MAX_H, y + M);
        r.page = Bitmap.createBitmap(full, 0, 0, W, h);
        if (r.page != full) full.recycle();
        return r;
    }

    /** Logo, Logo-Text und Kopf-Felder rechts. */
    private void header() {
        int top = y, height = 96;
        int x = M;
        Bitmap logo = image("logo");
        if (logo != null) {
            int w = Math.min(W / 2, Math.round((float) logo.getWidth() * height / logo.getHeight()));
            int h = Math.round((float) logo.getHeight() * w / logo.getWidth());
            canvas.drawBitmap(logo, null, new Rect(x, top + (height - h) / 2, x + w, top + (height + h) / 2),
                    new Paint(Paint.FILTER_BITMAP_FLAG));
            x += w + 24;
        }
        int right = W - M;
        // Kopf-Felder rechtsbündig, von rechts nach links.
        for (int i = pass.header.size() - 1; i >= 0; i--) {
            Pass.Field f = pass.header.get(i);
            int w = Math.min(320, Math.max(textWidth(f.label, 26, false), textWidth(f.value, 34, true)) + 4);
            drawText(f.label, right - w, top + 8, w, 26, false, lbl, Layout.Alignment.ALIGN_OPPOSITE);
            drawText(f.value, right - w, top + 44, w, 34, true, fg, Layout.Alignment.ALIGN_OPPOSITE);
            right -= w + 28;
        }
        if (!pass.logoText.isEmpty() && right - x > 80) {
            drawText(pass.logoText, x, top + 24, right - x, 38, true, fg, Layout.Alignment.ALIGN_NORMAL);
        }
        y = top + height + 32;
    }

    private void primary() {
        if (pass.primary.isEmpty()) return;
        Bitmap thumb = image("thumbnail");
        int textW = W - 2 * M - (thumb != null ? 200 : 0);
        int top = y;
        for (Pass.Field f : pass.primary) {
            if (!f.label.isEmpty()) y += drawText(f.label, M, y, textW, 28, false, lbl, null);
            y += drawText(f.value, M, y, textW, 60, true, fg, null) + 20;
        }
        if (thumb != null) {
            int h = Math.min(240, Math.round((float) thumb.getHeight() * 180 / thumb.getWidth()));
            canvas.drawBitmap(thumb, null, new Rect(W - M - 180, top, W - M, top + h),
                    new Paint(Paint.FILTER_BITMAP_FLAG));
            y = Math.max(y, top + h + 20);
        }
        y += 8;
    }

    /** Eine Zeile mit mehreren Feldern nebeneinander. */
    private void row(List<Pass.Field> fields) {
        if (fields.isEmpty()) return;
        int perRow = Math.min(4, fields.size());
        int colW = (W - 2 * M - (perRow - 1) * 24) / perRow;
        for (int start = 0; start < fields.size(); start += perRow) {
            int rowH = 0;
            for (int i = start; i < Math.min(fields.size(), start + perRow); i++) {
                Pass.Field f = fields.get(i);
                int x = M + (i - start) * (colW + 24);
                int h = drawText(f.label, x, y, colW, 26, false, lbl, null);
                h += drawText(f.value, x, y + h + 2, colW, 34, true, fg, null);
                rowH = Math.max(rowH, h);
            }
            y += rowH + 28;
        }
    }

    /** Weiße Fläche mit dem Code und dem Text darunter. */
    private Rect code() {
        if (pass.codeFormat == null) return null;
        Ticket.Code c = new Ticket.Code();
        c.format = pass.codeFormat;
        c.content = pass.codeContent;
        boolean linear = "PDF_417".equals(pass.codeFormat)
                || Codes.isLinear(com.google.zxing.BarcodeFormat.valueOf(pass.codeFormat));
        Bitmap code = CodeImages.render(c, linear ? 880 : 600, linear ? 300 : 600);
        if (code == null) return null;

        int pad = 40;
        int altH = pass.altText.isEmpty() ? 0 : textHeight(pass.altText, W - 2 * M - 2 * pad, 30, false) + 16;
        int boxW = code.getWidth() + 2 * pad, boxH = code.getHeight() + 2 * pad + altH;
        int left = (W - boxW) / 2, top = y + 16;
        Paint white = new Paint(Paint.ANTI_ALIAS_FLAG);
        white.setColor(Color.WHITE);
        canvas.drawRoundRect(new RectF(left, top, left + boxW, top + boxH), 28, 28, white);
        canvas.drawBitmap(code, left + pad, top + pad, null);
        if (altH > 0) {
            drawText(pass.altText, left + pad, top + pad + code.getHeight() + 12, boxW - 2 * pad, 30, false,
                    Color.rgb(0x40, 0x40, 0x40), Layout.Alignment.ALIGN_CENTER);
        }
        y = top + boxH + 40;
        // Ausschnitt nur um den Code (ohne den Text darunter), mit weißem Rand als Ruhezone.
        return new Rect(left, top, left + boxW, top + code.getHeight() + 2 * pad);
    }

    /** Infos von der Rückseite des Passes. */
    private void backFields() {
        if (pass.back.isEmpty()) return;
        Paint line = new Paint();
        line.setColor(lbl);
        line.setStrokeWidth(2);
        canvas.drawLine(M, y, W - M, y, line);
        y += 32;
        for (Pass.Field f : pass.back) {
            if (y > MAX_H - 200) break;
            if (!f.label.isEmpty()) y += drawText(f.label, M, y, W - 2 * M, 28, true, lbl, null) + 4;
            if (!f.value.isEmpty()) y += drawText(f.value, M, y, W - 2 * M, 32, false, fg, null);
            y += 28;
        }
    }

    // ---------------------------------------------------------------- Hilfen

    private Bitmap image(String name) {
        byte[] b = pass.image(name);
        return b == null ? null : BitmapFactory.decodeByteArray(b, 0, b.length);
    }

    private int drawText(String s, int x, int top, int width, int size, boolean bold, int color,
                         Layout.Alignment align) {
        if (s == null || s.isEmpty() || width <= 0) return 0;
        StaticLayout l = layout(s, width, size, bold, color, align);
        canvas.save();
        canvas.translate(x, top);
        l.draw(canvas);
        canvas.restore();
        return l.getHeight();
    }

    private int textHeight(String s, int width, int size, boolean bold) {
        return layout(s, width, size, bold, Color.BLACK, null).getHeight();
    }

    private static int textWidth(String s, int size, boolean bold) {
        return Math.round(paint(size, bold, Color.BLACK).measureText(s == null ? "" : s));
    }

    private static StaticLayout layout(String s, int width, int size, boolean bold, int color,
                                       Layout.Alignment align) {
        return StaticLayout.Builder.obtain(s, 0, s.length(), paint(size, bold, color), width)
                .setAlignment(align == null ? Layout.Alignment.ALIGN_NORMAL : align)
                .setMaxLines(40)
                .build();
    }

    private static TextPaint paint(int size, boolean bold, int color) {
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(size);
        p.setColor(color);
        p.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        return p;
    }

    private static boolean isDark(int c) {
        return (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000 < 140;
    }
}
