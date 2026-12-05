package de.netzelch.tickets;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.EncodeHintType;
import com.google.zxing.LuminanceSource;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.Result;
import com.google.zxing.ResultMetadataType;
import com.google.zxing.ResultPoint;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.common.GlobalHistogramBinarizer;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.multi.GenericMultipleBarcodeReader;
import com.google.zxing.multi.qrcode.QRCodeMultiReader;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Findet Barcodes in Seitenbildern und zeichnet sie neu.
 * Ohne Android-Abhängigkeiten, arbeitet auf ARGB-Pixeln.
 *
 * Neu gezeichnet wird ein Code nur, wenn der Inhalt garantiert byte-genau gleich bleibt
 * (normaler Text oder die Original-Bytes eines QR-Codes) und der neue Code beim Probelesen
 * denselben Inhalt liefert. Sonst zeigt die App den Ausschnitt aus dem Original.
 */
final class Codes {

    private Codes() {}

    private static final List<BarcodeFormat> FORMATS = Arrays.asList(
            BarcodeFormat.QR_CODE,
            BarcodeFormat.AZTEC,
            BarcodeFormat.PDF_417,
            BarcodeFormat.DATA_MATRIX,
            BarcodeFormat.CODE_128,
            BarcodeFormat.CODE_39,
            BarcodeFormat.EAN_13,
            BarcodeFormat.ITF);

    /** Formate, deren Erkennung von der Bildmitte ausgeht. */
    private static final List<BarcodeFormat> CENTERED_FORMATS =
            Arrays.asList(BarcodeFormat.AZTEC, BarcodeFormat.DATA_MATRIX);

    /** Ein gefundener Code mit Lage in Pixeln des übergebenen Bildes. */
    static final class Found {
        BarcodeFormat format;
        String text;
        String content;
        String ec = "";
        int left, top, right, bottom;
    }

    // ---------------------------------------------------------------- Erkennen

    /** Sucht alle Codes im Bild, oben nach unten sortiert. */
    static List<Found> detect(int[] argb, int width, int height) {
        byte[] lum = luminance(argb);
        int longSide = Math.max(width, height);

        Map<String, Found> found = new LinkedHashMap<>();
        // Mehrere Auflösungen: kleine Codes brauchen viele Pixel, große lesen sich verkleinert besser.
        // Zuletzt noch einmal mit einfacherer Schwarz-Weiß-Umsetzung (hilft bei Fotos).
        int[] targets = {1600, 2400, 1000, -1600};
        float lastScale = -1;
        for (int target : targets) {
            boolean global = target < 0;
            float s = Math.min(1f, (float) Math.abs(target) / longSide);
            if (s == lastScale && !global) continue;
            lastScale = s;
            int w = Math.max(1, Math.round(width * s));
            int h = Math.max(1, Math.round(height * s));
            byte[] scaled = s < 1f ? downscale(lum, width, height, w, h) : lum;
            for (Result r : decodeAll(scaled, w, h, 0, 0, w, h, global, true)) {
                add(found, r, s, 0, 0, width, height);
            }
            // Aztec und Data Matrix sucht ZXing nur von der Bildmitte aus: deshalb zusätzlich
            // überlappende quadratische Ausschnitte durchsuchen, in zwei Größen.
            for (int size : new int[]{Math.min(w, h) / 2, Math.min(w, h) / 3}) {
                if (size < 60) continue;
                int step = size / 2;
                for (int ty = 0; ty + size <= h; ty += step) {
                    for (int tx = 0; tx + size <= w; tx += step) {
                        for (Result r : decodeAll(scaled, w, h, tx, ty, size, size, global, false)) {
                            add(found, r, s, tx, ty, width, height);
                        }
                    }
                }
            }
            if (!found.isEmpty()) break;
        }

        List<Found> list = new ArrayList<>(found.values());
        list.sort((a, b) -> a.top != b.top ? Integer.compare(a.top, b.top) : Integer.compare(a.left, b.left));
        return list;
    }

    private static List<Result> decodeAll(byte[] lum, int w, int h, int left, int top, int cw, int ch,
                                          boolean globalBinarizer, boolean multiple) {
        Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, FORMATS);
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        hints.put(DecodeHintType.ALSO_INVERTED, Boolean.TRUE);

        List<Result> results = new ArrayList<>();
        LuminanceSource src = new PlanarYUVLuminanceSource(lum, w, h, left, top, cw, ch, false);
        if (!multiple) {
            hints.put(DecodeHintType.POSSIBLE_FORMATS, CENTERED_FORMATS);
            try {
                results.add(new MultiFormatReader().decode(bitmap(src, globalBinarizer), hints));
            } catch (ReaderException | RuntimeException ignored) {
                // nichts gefunden
            }
            return results;
        }
        try {
            results.addAll(Arrays.asList(new QRCodeMultiReader().decodeMultiple(bitmap(src, globalBinarizer), hints)));
        } catch (ReaderException | RuntimeException ignored) {
            // kein QR-Code
        }
        try {
            results.addAll(Arrays.asList(new GenericMultipleBarcodeReader(new MultiFormatReader())
                    .decodeMultiple(bitmap(src, globalBinarizer), hints)));
        } catch (ReaderException | RuntimeException ignored) {
            // nichts gefunden
        }
        return results;
    }

    private static BinaryBitmap bitmap(LuminanceSource src, boolean global) {
        return new BinaryBitmap(global ? new GlobalHistogramBinarizer(src) : new HybridBinarizer(src));
    }

    private static void add(Map<String, Found> found, Result r, float scale, int offX, int offY,
                            int width, int height) {
        String key = r.getBarcodeFormat() + "\u0000" + r.getText();
        if (found.containsKey(key)) return;
        ResultPoint[] pts = r.getResultPoints();
        if (pts == null || pts.length == 0) return;

        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, maxX = -1, maxY = -1;
        for (ResultPoint p : pts) {
            if (p == null) continue;
            float x = (p.getX() + offX) / scale, y = (p.getY() + offY) / scale;
            minX = Math.min(minX, x);
            maxX = Math.max(maxX, x);
            minY = Math.min(minY, y);
            maxY = Math.max(maxY, y);
        }
        if (maxX < 0) return;
        float bw = maxX - minX, bh = maxY - minY, spread = Math.max(bw, bh);
        float padX, padY;
        switch (r.getBarcodeFormat()) {
            case QR_CODE:
                // Punkte sind die Mitten der Ecken-Quadrate: bis zum Rand plus Ruhezone.
                padX = padY = spread * 0.6f;
                break;
            case CODE_128:
            case CODE_39:
            case EAN_13:
            case ITF:
                // Strichcodes liefern nur eine Linie: Höhe schätzen.
                padX = bw * 0.1f;
                padY = Math.max(bh, bw * 0.25f);
                break;
            default:
                padX = padY = spread * 0.1f;
                break;
        }

        Found f = new Found();
        f.format = r.getBarcodeFormat();
        f.text = r.getText();
        f.left = clamp(Math.round(minX - padX), 0, width - 1);
        f.top = clamp(Math.round(minY - padY), 0, height - 1);
        f.right = clamp(Math.round(maxX + padX), f.left + 1, width);
        f.bottom = clamp(Math.round(maxY + padY), f.top + 1, height);
        Object ec = r.getResultMetadata() == null ? null
                : r.getResultMetadata().get(ResultMetadataType.ERROR_CORRECTION_LEVEL);
        if (f.format == BarcodeFormat.QR_CODE && ec != null) f.ec = ec.toString();

        String content = safeContent(r);
        if (content != null && roundTrip(content, f.format, f.ec)) f.content = content;
        found.put(key, f);
    }

    /** Inhalt, der sich ohne Bedeutungsänderung neu kodieren lässt, sonst null. */
    @SuppressWarnings("unchecked")
    static String safeContent(Result r) {
        String text = r.getText();
        if (text == null || text.isEmpty()) return null;
        if (r.getBarcodeFormat() == BarcodeFormat.QR_CODE && r.getResultMetadata() != null) {
            List<byte[]> segments = (List<byte[]>) r.getResultMetadata().get(ResultMetadataType.BYTE_SEGMENTS);
            if (segments != null && !segments.isEmpty()) {
                ByteArrayOutputStream all = new ByteArrayOutputStream();
                for (byte[] s : segments) all.write(s, 0, s.length);
                byte[] bytes = all.toByteArray();
                // Bestand der Code nur aus Bytes, werden genau diese Bytes übernommen.
                for (Charset cs : new Charset[]{StandardCharsets.UTF_8, StandardCharsets.ISO_8859_1,
                        Charset.forName("Shift_JIS")}) {
                    if (new String(bytes, cs).equals(text)) return new String(bytes, StandardCharsets.ISO_8859_1);
                }
            }
        }
        return printableAscii(text) ? text : null;
    }

    static boolean printableAscii(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c < 0x20 || c > 0x7E) && c != '\n' && c != '\r' && c != '\t') return false;
        }
        return true;
    }

    /** Zeichnet den Code neu und liest ihn wieder: nur wenn das klappt, wird neu gezeichnet. */
    static boolean roundTrip(String content, BarcodeFormat format, String ec) {
        try {
            BitMatrix m = encode(content, format, ec);
            int scale = 4, pad = 40;
            int w = m.getWidth() * scale + 2 * pad;
            int rowsPerModule = m.getHeight() == 1 ? 120 : scale;
            int h = m.getHeight() * rowsPerModule + 2 * pad;
            byte[] lum = new byte[w * h];
            Arrays.fill(lum, (byte) 0xFF);
            for (int y = 0; y < h - 2 * pad; y++) {
                int my = y / rowsPerModule;
                for (int x = 0; x < w - 2 * pad; x++) {
                    if (m.get(x / scale, my)) lum[(y + pad) * w + x + pad] = 0;
                }
            }
            Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
            hints.put(DecodeHintType.POSSIBLE_FORMATS, Collections.singletonList(format));
            hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
            Result r = new MultiFormatReader().decode(new BinaryBitmap(new HybridBinarizer(
                    new PlanarYUVLuminanceSource(lum, w, h, 0, 0, w, h, false))), hints);
            if (content.equals(r.getText())) return true;
            String bytes = safeContent(r);
            return format == BarcodeFormat.QR_CODE && content.equals(bytes);
        } catch (WriterException | ReaderException | RuntimeException e) {
            return false;
        }
    }

    // ---------------------------------------------------------------- Zeichnen

    /** Code mit einem Pixel je Modul, ohne Rand. Strichcodes haben die Höhe 1. */
    static BitMatrix encode(String content, BarcodeFormat format, String ec) throws WriterException {
        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.MARGIN, 0);
        if (format == BarcodeFormat.QR_CODE) {
            ErrorCorrectionLevel level = ErrorCorrectionLevel.M;
            try {
                if (ec != null && !ec.isEmpty()) level = ErrorCorrectionLevel.valueOf(ec);
            } catch (IllegalArgumentException ignored) {
                // Standard behalten
            }
            hints.put(EncodeHintType.ERROR_CORRECTION, level);
        }
        // Kein CHARACTER_SET: ZXing schreibt dann ISO-8859-1-Bytes ohne ECI-Kennung,
        // also genau die Bytes aus safeContent().
        return new MultiFormatWriter().encode(content, format, 0, 0, hints);
    }

    static boolean isLinear(BarcodeFormat f) {
        return f == BarcodeFormat.CODE_128 || f == BarcodeFormat.CODE_39
                || f == BarcodeFormat.EAN_13 || f == BarcodeFormat.EAN_8 || f == BarcodeFormat.ITF;
    }

    static String label(String format) {
        switch (format) {
            case "QR_CODE": return "QR-Code";
            case "AZTEC": return "Aztec-Code";
            case "PDF_417": return "PDF417-Code";
            case "DATA_MATRIX": return "Data-Matrix-Code";
            default: return "Strichcode";
        }
    }

    // ---------------------------------------------------------------- Bildhilfen

    static byte[] luminance(int[] argb) {
        byte[] out = new byte[argb.length];
        for (int i = 0; i < argb.length; i++) {
            int c = argb[i];
            int a = c >>> 24;
            int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
            int l = (r * 77 + g * 150 + b * 29) >> 8;
            // Durchsichtige Stellen gelten als weiß.
            if (a < 255) l = (l * a + 255 * (255 - a)) / 255;
            out[i] = (byte) l;
        }
        return out;
    }

    /** Verkleinert durch Mitteln über die Quellpixel. */
    static byte[] downscale(byte[] src, int sw, int sh, int dw, int dh) {
        byte[] out = new byte[dw * dh];
        for (int y = 0; y < dh; y++) {
            int y0 = y * sh / dh, y1 = Math.max(y0 + 1, (y + 1) * sh / dh);
            for (int x = 0; x < dw; x++) {
                int x0 = x * sw / dw, x1 = Math.max(x0 + 1, (x + 1) * sw / dw);
                int sum = 0;
                for (int yy = y0; yy < y1; yy++) {
                    int row = yy * sw;
                    for (int xx = x0; xx < x1; xx++) sum += src[row + xx] & 0xFF;
                }
                out[y * dw + x] = (byte) (sum / ((y1 - y0) * (x1 - x0)));
            }
        }
        return out;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
