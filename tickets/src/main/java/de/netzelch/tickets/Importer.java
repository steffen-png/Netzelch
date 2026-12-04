package de.netzelch.tickets;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Liest PDFs und Bilder ein: jede Seite wird als Bild im Ticket-Ordner gespeichert
 * und nach Codes durchsucht. Läuft im Hintergrund.
 */
final class Importer {

    /** Breite, in der PDF-Seiten gespeichert werden. Reicht für gestochen scharfe Codes. */
    private static final int PDF_WIDTH = 2000;
    private static final int MAX_SIDE = 3200;
    private static final int MAX_PAGES = 30;
    private static final int THUMB = 240;
    /** So viele Seiten werden nach dem Datum durchsucht. */
    private static final int TEXT_PAGES = 2;

    interface Progress {
        void update(String message);
    }

    private Importer() {}

    /** Liest alle Dateien in das Ticket ein (Seiten, Codes, Vorschlag für Name und Datum). */
    static void run(Context context, List<Uri> uris, Ticket ticket, File dir, Progress progress)
            throws IOException {
        if (!dir.mkdirs() && !dir.isDirectory()) throw new IOException("Kein Speicherplatz");
        ContentResolver resolver = context.getContentResolver();
        LocalDate fileDate = null;
        StringBuilder text = new StringBuilder();

        try (TextReader reader = new TextReader()) {
            for (int i = 0; i < uris.size(); i++) {
                Uri uri = uris.get(i);
                String name = displayName(resolver, uri);
                String type = resolver.getType(uri);
                boolean pdf = "application/pdf".equals(type)
                        || (name != null && name.toLowerCase(Locale.ROOT).endsWith(".pdf"));
                String prefix = uris.size() > 1 ? "Datei " + (i + 1) + " von " + uris.size() + ": " : "";

                if (ticket.title.isEmpty() && name != null) ticket.title = titleFromName(name);
                if (fileDate == null && name != null) fileDate = dateFromName(name);

                if (pdf) {
                    importPdf(context, uri, ticket, dir, progress, prefix, reader, text);
                } else {
                    progress.update(prefix + "Bild wird gelesen …");
                    Bitmap bmp = decodeImage(resolver, uri);
                    addPage(bmp, ticket, dir, false, reader, text);
                    bmp.recycle();
                }
                if (ticket.pages.size() >= MAX_PAGES) break;
            }
        }
        if (ticket.pages.isEmpty()) throw new IOException("Die Datei enthält keine Seiten.");

        // Datum aus dem Ticket-Text, sonst aus dem Dateinamen.
        DateFinder.Result found = DateFinder.find(text.toString(), LocalDate.now());
        if (found != null) {
            ticket.date = found.date;
            ticket.endDate = found.end;
            ticket.time = found.time;
            ticket.dateDetected = true;
        } else {
            ticket.date = fileDate;
        }
        writeThumbnail(ticket, dir);
    }

    private static void importPdf(Context context, Uri uri, Ticket ticket, File dir, Progress progress,
                                  String prefix, TextReader reader, StringBuilder text) throws IOException {
        // PdfRenderer braucht eine Datei, in der er springen kann: erst kopieren.
        File tmp = new File(context.getCacheDir(), "import.pdf");
        try (InputStream in = context.getContentResolver().openInputStream(uri);
             OutputStream out = new FileOutputStream(tmp)) {
            if (in == null) throw new IOException("Datei kann nicht geöffnet werden.");
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
        try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY);
             PdfRenderer renderer = new PdfRenderer(fd)) {
            int count = Math.min(renderer.getPageCount(), MAX_PAGES - ticket.pages.size());
            for (int p = 0; p < count; p++) {
                progress.update(prefix + "Seite " + (p + 1) + " von " + count + " wird gelesen …");
                try (PdfRenderer.Page page = renderer.openPage(p)) {
                    float scale = (float) PDF_WIDTH / page.getWidth();
                    // Höhe begrenzen: sehr große Bilder kann die Grafikkarte nicht zeichnen.
                    if (page.getHeight() * scale > 4096) scale = 4096f / page.getHeight();
                    int w = Math.max(1, Math.round(page.getWidth() * scale));
                    int h = Math.max(1, Math.round(page.getHeight() * scale));
                    Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                    bmp.eraseColor(Color.WHITE);
                    Matrix m = new Matrix();
                    m.setScale(scale, scale);
                    page.render(bmp, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                    addPage(bmp, ticket, dir, true, reader, text);
                    bmp.recycle();
                }
            }
        } catch (SecurityException e) {
            throw new IOException("Das PDF ist mit einem Passwort geschützt.");
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    /** Speichert die Seite und hängt die gefundenen Codes an. */
    private static void addPage(Bitmap bmp, Ticket ticket, File dir, boolean png,
                                TextReader reader, StringBuilder text) throws IOException {
        int index = ticket.pages.size();
        String file = "page" + index + (png ? ".png" : ".jpg");
        try (OutputStream out = new FileOutputStream(new File(dir, file))) {
            if (!bmp.compress(png ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, 95, out)) {
                throw new IOException("Seite konnte nicht gespeichert werden.");
            }
        }
        ticket.pages.add(file);

        // Text der ersten Seiten lesen: dort steht das Datum.
        if (index < TEXT_PAGES) text.append(reader.read(bmp)).append('\n');

        int w = bmp.getWidth(), h = bmp.getHeight();
        int[] px = new int[w * h];
        bmp.getPixels(px, 0, w, 0, 0, w, h);
        for (Codes.Found f : Codes.detect(px, w, h)) {
            Ticket.Code c = new Ticket.Code();
            c.page = index;
            c.format = f.format.name();
            c.text = f.text;
            c.content = f.content;
            c.ec = f.ec;
            c.left = f.left;
            c.top = f.top;
            c.right = f.right;
            c.bottom = f.bottom;
            ticket.codes.add(c);
        }
    }

    private static Bitmap decodeImage(ContentResolver resolver, Uri uri) throws IOException {
        if (Build.VERSION.SDK_INT >= 28) {
            // ImageDecoder dreht Handyfotos automatisch richtig herum.
            ImageDecoder.Source src = ImageDecoder.createSource(resolver, uri);
            return ImageDecoder.decodeBitmap(src, (decoder, info, s) -> {
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                int longSide = Math.max(w, h);
                if (longSide > MAX_SIDE) {
                    float f = (float) MAX_SIDE / longSide;
                    decoder.setTargetSize(Math.round(w * f), Math.round(h * f));
                }
            });
        }
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (InputStream in = resolver.openInputStream(uri)) {
            BitmapFactory.decodeStream(in, null, o);
        }
        int sample = 1;
        while (Math.max(o.outWidth, o.outHeight) / sample > MAX_SIDE) sample *= 2;
        BitmapFactory.Options d = new BitmapFactory.Options();
        d.inSampleSize = sample;
        d.inPreferredConfig = Bitmap.Config.ARGB_8888;
        try (InputStream in = resolver.openInputStream(uri)) {
            Bitmap b = BitmapFactory.decodeStream(in, null, d);
            if (b == null) throw new IOException("Das Bild kann nicht gelesen werden.");
            return b;
        }
    }

    /** Vorschau: der erste Code (neu gezeichnet oder als Ausschnitt), sonst der Seitenanfang. */
    static void writeThumbnail(Ticket ticket, File dir) {
        Bitmap thumb = null;
        try {
            if (!ticket.codes.isEmpty()) {
                Ticket.Code c = ticket.codes.get(0);
                thumb = c.content != null ? CodeImages.render(c, THUMB, THUMB) : CodeImages.crop(dir, ticket, c);
            }
            if (thumb == null) {
                Bitmap page = BitmapFactory.decodeFile(new File(dir, ticket.pages.get(0)).getPath());
                if (page != null) {
                    int side = Math.min(page.getWidth(), page.getHeight());
                    thumb = Bitmap.createBitmap(page, 0, 0, side, side);
                    if (thumb != page) page.recycle();
                }
            }
            if (thumb == null) return;
            Bitmap small = Bitmap.createScaledBitmap(thumb, THUMB, Math.max(1, THUMB * thumb.getHeight() / thumb.getWidth()), true);
            try (OutputStream out = new FileOutputStream(new File(dir, "thumb.png"))) {
                small.compress(Bitmap.CompressFormat.PNG, 100, out);
            }
            ticket.thumb = "thumb.png";
        } catch (IOException | RuntimeException ignored) {
            ticket.thumb = "";
        }
    }

    static String displayName(ContentResolver resolver, Uri uri) {
        try (Cursor c = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String n = c.getString(0);
                if (n != null && !n.isEmpty()) return n;
            }
        } catch (RuntimeException ignored) {
            // Manche Quellen kennen keinen Namen.
        }
        String last = uri.getLastPathSegment();
        return last == null ? null : last.substring(last.lastIndexOf('/') + 1);
    }

    /** „Konzert_Max-Mustermann_2026.pdf“ → „Konzert Max-Mustermann 2026“. */
    static String titleFromName(String name) {
        String t = name.replaceFirst("\\.[A-Za-z0-9]{2,4}$", "");
        String lower = t.toLowerCase(Locale.ROOT);
        if (lower.startsWith("screenshot") || lower.startsWith("img") || lower.startsWith("pxl")
                || lower.startsWith("image") || lower.startsWith("document") || lower.matches("[0-9_\\-. ]+")) {
            return "";
        }
        t = t.replace('_', ' ').replaceAll("\\s+", " ").trim();
        return t.length() > 60 ? t.substring(0, 60).trim() : t;
    }

    private static final Pattern DMY = Pattern.compile("(?<!\\d)(\\d{1,2})[._-](\\d{1,2})[._-](\\d{4})(?!\\d)");
    private static final Pattern YMD = Pattern.compile("(?<!\\d)(\\d{4})[._-](\\d{1,2})[._-](\\d{1,2})(?!\\d)");

    /** Datum im Dateinamen, falls es nicht in der Vergangenheit liegt. */
    static LocalDate dateFromName(String name) {
        LocalDate d = null;
        try {
            Matcher m = DMY.matcher(name);
            if (m.find()) {
                d = LocalDate.of(Integer.parseInt(m.group(3)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(1)));
            } else {
                m = YMD.matcher(name);
                if (m.find()) {
                    d = LocalDate.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
                }
            }
        } catch (RuntimeException ignored) {
            return null;
        }
        return d != null && !d.isBefore(LocalDate.now()) ? d : null;
    }
}
