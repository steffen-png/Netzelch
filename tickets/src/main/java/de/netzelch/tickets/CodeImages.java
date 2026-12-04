package de.netzelch.tickets;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Color;
import android.graphics.Rect;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;

import java.io.File;
import java.io.IOException;

/** Macht aus einem gespeicherten Code ein Bild: neu gezeichnet oder aus der Seite ausgeschnitten. */
final class CodeImages {

    private CodeImages() {}

    /**
     * Zeichnet den Code mit ganzzahliger Vergrößerung (scharfe Kanten), höchstens maxW × maxH.
     * Ohne Rand: die weiße Karte drumherum ist die Ruhezone.
     */
    static Bitmap render(Ticket.Code code, int maxW, int maxH) {
        try {
            BarcodeFormat format = BarcodeFormat.valueOf(code.format);
            BitMatrix m = Codes.encode(code.content, format, code.ec);
            int mw = m.getWidth(), mh = m.getHeight();
            boolean linear = mh == 1;
            int scale = Math.max(1, maxW / mw);
            if (!linear) scale = Math.max(1, Math.min(scale, maxH / mh));
            int w = mw * scale;
            int h = linear ? Math.min(maxH, Math.max(1, w * 2 / 5)) : mh * scale;

            int[] px = new int[w * h];
            for (int y = 0; y < h; y++) {
                int my = linear ? 0 : y / scale;
                int row = y * w;
                for (int x = 0; x < w; x++) {
                    px[row + x] = m.get(x / scale, my) ? Color.BLACK : Color.WHITE;
                }
            }
            return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        } catch (WriterException | RuntimeException e) {
            return null;
        }
    }

    /** Ausschnitt des Codes aus der gespeicherten Seite in voller Auflösung. */
    @SuppressWarnings("deprecation")
    static Bitmap crop(File dir, Ticket ticket, Ticket.Code code) {
        File page = new File(dir, ticket.pages.get(code.page));
        try {
            BitmapRegionDecoder d = BitmapRegionDecoder.newInstance(page.getPath(), false);
            try {
                Rect r = new Rect(code.left, code.top,
                        Math.min(code.right, d.getWidth()), Math.min(code.bottom, d.getHeight()));
                if (r.isEmpty()) return null;
                return d.decodeRegion(r, new BitmapFactory.Options());
            } finally {
                d.recycle();
            }
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
