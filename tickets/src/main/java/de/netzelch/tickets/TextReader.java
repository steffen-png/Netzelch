package de.netzelch.tickets;

import android.graphics.Bitmap;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.util.concurrent.TimeUnit;

/**
 * Texterkennung mit ML Kit. Das Modell steckt in der App, es läuft komplett offline.
 * Fehler werden verschluckt: ohne Text muss das Datum eben von Hand gewählt werden.
 */
final class TextReader implements AutoCloseable {

    private TextRecognizer recognizer;

    TextReader() {
        try {
            recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
        } catch (RuntimeException | LinkageError e) {
            recognizer = null;
        }
    }

    /** Erkannter Text, Zeilen durch Zeilenumbrüche getrennt. Blockiert: nicht im UI-Thread aufrufen. */
    String read(Bitmap bitmap) {
        if (recognizer == null) return "";
        try {
            return Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0)), 30, TimeUnit.SECONDS)
                    .getText();
        } catch (Exception | LinkageError e) {
            return "";
        }
    }

    @Override
    public void close() {
        if (recognizer != null) {
            try {
                recognizer.close();
            } catch (RuntimeException ignored) {
                // egal
            }
        }
    }
}
