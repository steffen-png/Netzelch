package de.netzelch.vegan;

import android.graphics.Bitmap;
import android.graphics.Matrix;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.NotFoundException;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;

/** Liest einen Produkt-Strichcode (EAN/UPC) aus einem Foto. */
final class BarcodeUtil {

    private BarcodeUtil() {}

    /** Strichcode-Ziffern oder null, wenn keiner gefunden wurde. */
    static String decode(Bitmap bmp) {
        String code = tryDecode(bmp);
        if (code != null) return code;
        // Quer fotografierte Strichcodes: um 90° gedreht noch einmal versuchen.
        Matrix m = new Matrix();
        m.postRotate(90);
        Bitmap rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, false);
        try {
            return tryDecode(rotated);
        } finally {
            rotated.recycle();
        }
    }

    private static String tryDecode(Bitmap bmp) {
        int w = bmp.getWidth(), h = bmp.getHeight();
        int[] pixels = new int[w * h];
        bmp.getPixels(pixels, 0, w, 0, 0, w, h);
        Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, EnumSet.of(
                BarcodeFormat.EAN_13, BarcodeFormat.EAN_8, BarcodeFormat.UPC_A, BarcodeFormat.UPC_E));
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        try {
            Result r = new MultiFormatReader().decode(
                    new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(w, h, pixels))), hints);
            return r.getText();
        } catch (NotFoundException e) {
            return null;
        }
    }
}
