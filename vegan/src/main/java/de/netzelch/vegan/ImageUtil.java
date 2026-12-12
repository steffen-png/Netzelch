package de.netzelch.vegan;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Bereitet ein Foto für Claude auf: EXIF-Drehung, lange Kante max. 1568 px, JPEG 85 %. */
final class ImageUtil {

    static final int MAX_EDGE = 1568;

    private ImageUtil() {}

    /** Fertig aufbereitetes Bild: JPEG-Bytes für die API und Bitmap für die Vorschau. */
    static final class Prepared {
        final byte[] jpeg;
        final Bitmap preview;

        Prepared(byte[] jpeg, Bitmap preview) {
            this.jpeg = jpeg;
            this.preview = preview;
        }
    }

    static Prepared prepare(ContentResolver resolver, Uri uri) throws IOException {
        // 1. Nur die Größe lesen, um grob herunterzurechnen (spart Speicher bei 50-MP-Fotos).
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = open(resolver, uri)) {
            BitmapFactory.decodeStream(in, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw new IOException("Das Bild konnte nicht gelesen werden.");
        }
        int sample = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_EDGE) {
            sample *= 2;
        }

        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        Bitmap bmp;
        try (InputStream in = open(resolver, uri)) {
            bmp = BitmapFactory.decodeStream(in, null, opts);
        }
        if (bmp == null) throw new IOException("Das Bild konnte nicht gelesen werden.");

        // 2. Drehung laut EXIF und genaue Verkleinerung in einem Schritt.
        int orientation = ExifInterface.ORIENTATION_NORMAL;
        try (InputStream in = open(resolver, uri)) {
            orientation = new ExifInterface(in).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        } catch (IOException | RuntimeException ignored) {
            // Ohne EXIF-Daten bleibt das Bild, wie es ist.
        }
        Matrix m = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_ROTATE_90: m.postRotate(90); break;
            case ExifInterface.ORIENTATION_ROTATE_180: m.postRotate(180); break;
            case ExifInterface.ORIENTATION_ROTATE_270: m.postRotate(270); break;
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL: m.postScale(-1, 1); break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL: m.postScale(1, -1); break;
            case ExifInterface.ORIENTATION_TRANSPOSE: m.postRotate(90); m.postScale(-1, 1); break;
            case ExifInterface.ORIENTATION_TRANSVERSE: m.postRotate(270); m.postScale(-1, 1); break;
            default: break;
        }
        int longEdge = Math.max(bmp.getWidth(), bmp.getHeight());
        if (longEdge > MAX_EDGE) {
            float f = (float) MAX_EDGE / longEdge;
            m.postScale(f, f);
        }
        if (!m.isIdentity()) {
            Bitmap t = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
            if (t != bmp) bmp.recycle();
            bmp = t;
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, out);
        return new Prepared(out.toByteArray(), bmp);
    }

    /**
     * Bild in höherer Auflösung (lange Kante höchstens etwa maxEdge) und sparsamem Farbformat,
     * um kleine Strichcodes zu finden. Ohne Drehung, die Strichcode-Suche dreht selbst.
     */
    static Bitmap decodeLarge(ContentResolver resolver, Uri uri, int maxEdge) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = open(resolver, uri)) {
            BitmapFactory.decodeStream(in, null, bounds);
        }
        int sample = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / sample > maxEdge) sample *= 2;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        opts.inPreferredConfig = Bitmap.Config.RGB_565;
        Bitmap bmp;
        try (InputStream in = open(resolver, uri)) {
            bmp = BitmapFactory.decodeStream(in, null, opts);
        }
        if (bmp == null) throw new IOException("Das Bild konnte nicht gelesen werden.");
        return bmp;
    }

    private static InputStream open(ContentResolver resolver, Uri uri) throws IOException {
        InputStream in = resolver.openInputStream(uri);
        if (in == null) throw new IOException("Das Bild konnte nicht geöffnet werden.");
        return in;
    }
}
