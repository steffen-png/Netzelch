package de.netzelch.vegan;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Verlauf der Scans (im privaten App-Speicher) und Kostenzähler pro Monat.
 * Alle Methoden sind synchronisiert, weil Hintergrund-Threads schreiben.
 */
final class History {

    static final int MAX_ENTRIES = 100;
    private static final int THUMB_EDGE = 480;

    static final String SOURCE_CLAUDE = "claude";
    static final String SOURCE_TEXT = "text";
    static final String SOURCE_OFF = "off";

    /** Ein gespeicherter Scan. */
    static final class Entry {
        long id;
        String source = SOURCE_CLAUDE;
        String model = "";
        double cost;
        String barcode = "";
        String product = "";
        JSONObject result;
        int thumbs;
        /** Zeitpunkt der Hersteller-Anfrage (0 = keine). */
        long inquiryAt;
        /**
         * Ausgewertete Hersteller-Antwort oder null:
         * {urteil, zusammenfassung, details[], at, text, model, cost}.
         */
        JSONObject reply;

        /** Urteil aus dem Scan. */
        String verdict() {
            return result == null ? "unklar" : result.optString("verdict", "unklar");
        }

        /** Hersteller-Antwort mit klarem Urteil, sonst null. */
        String replyVerdict() {
            if (reply == null) return null;
            String v = reply.optString("urteil", "unklar");
            return "unklar".equals(v) ? null : v;
        }

        /** Bestes bekanntes Urteil: Hersteller-Antwort vor Scan. */
        String effectiveVerdict() {
            String r = replyVerdict();
            return r != null ? r : verdict();
        }

        boolean inquiryOpen() {
            return inquiryAt > 0 && reply == null;
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject()
                    .put("id", id).put("source", source).put("model", model).put("cost", cost)
                    .put("barcode", barcode).put("product", product).put("result", result)
                    .put("thumbs", thumbs).put("inquiryAt", inquiryAt).put("reply", reply);
        }

        static Entry fromJson(JSONObject o) {
            Entry e = new Entry();
            e.id = o.optLong("id");
            e.source = o.optString("source", SOURCE_CLAUDE);
            e.model = o.optString("model", "");
            e.cost = o.optDouble("cost", 0);
            e.barcode = o.optString("barcode", "");
            e.product = o.optString("product", "");
            e.result = o.optJSONObject("result");
            e.thumbs = o.optInt("thumbs", 0);
            e.inquiryAt = o.optLong("inquiryAt", 0);
            e.reply = o.optJSONObject("reply");
            return e;
        }
    }

    private History() {}

    // ------------------------------------------------------------------ Verlauf

    static synchronized List<Entry> load(Context c) {
        List<Entry> list = new ArrayList<>();
        File f = file(c);
        if (!f.exists()) return list;
        try {
            JSONArray arr = new JSONArray(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) list.add(Entry.fromJson(o));
            }
        } catch (IOException | JSONException ignored) {
            // Beschädigte Datei: mit leerem Verlauf weitermachen.
        }
        return list;
    }

    /** Speichert einen neuen Eintrag (neueste zuerst) samt kleinen Vorschaubildern. */
    static synchronized void add(Context c, Entry e, List<Bitmap> photos) {
        List<Entry> list = load(c);
        e.thumbs = 0;
        for (Bitmap b : photos) {
            if (saveThumb(c, e.id, e.thumbs, b)) e.thumbs++;
        }
        list.add(0, e);
        while (list.size() > MAX_ENTRIES) {
            deleteThumbs(c, list.remove(list.size() - 1));
        }
        save(c, list);
    }

    /** Ersetzt einen vorhandenen Eintrag (gleiche id), z. B. nach Anfrage oder Antwort. */
    static synchronized void update(Context c, Entry e) {
        List<Entry> list = load(c);
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id == e.id) {
                list.set(i, e);
                save(c, list);
                return;
            }
        }
    }

    static synchronized void delete(Context c, long id) {
        List<Entry> list = load(c);
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id == id) {
                deleteThumbs(c, list.remove(i));
                break;
            }
        }
        save(c, list);
    }

    static synchronized void clear(Context c) {
        for (Entry e : load(c)) deleteThumbs(c, e);
        //noinspection ResultOfMethodCallIgnored
        file(c).delete();
    }

    /** Neuester Eintrag mit Ergebnis zu diesem Strichcode, oder null. */
    static synchronized Entry findBarcode(Context c, String barcode) {
        for (Entry e : load(c)) {
            if (barcode.equals(e.barcode) && e.result != null) return e;
        }
        return null;
    }

    static Bitmap thumb(Context c, long id, int index) {
        File f = thumbFile(c, id, index);
        return f.exists() ? BitmapFactory.decodeFile(f.getPath()) : null;
    }

    private static void save(Context c, List<Entry> list) {
        JSONArray arr = new JSONArray();
        try {
            for (Entry e : list) arr.put(e.toJson());
        } catch (JSONException ignored) {
            return;
        }
        File f = file(c);
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(arr.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            return;
        }
        //noinspection ResultOfMethodCallIgnored
        tmp.renameTo(f);
    }

    private static boolean saveThumb(Context c, long id, int index, Bitmap b) {
        int longEdge = Math.max(b.getWidth(), b.getHeight());
        Bitmap small = b;
        if (longEdge > THUMB_EDGE) {
            float f = (float) THUMB_EDGE / longEdge;
            small = Bitmap.createScaledBitmap(b, Math.round(b.getWidth() * f),
                    Math.round(b.getHeight() * f), true);
        }
        try (FileOutputStream out = new FileOutputStream(thumbFile(c, id, index))) {
            small.compress(Bitmap.CompressFormat.JPEG, 80, out);
            return true;
        } catch (IOException e) {
            return false;
        } finally {
            if (small != b) small.recycle();
        }
    }

    private static void deleteThumbs(Context c, Entry e) {
        for (int i = 0; i < Math.max(e.thumbs, 8); i++) {
            //noinspection ResultOfMethodCallIgnored
            thumbFile(c, e.id, i).delete();
        }
    }

    private static File file(Context c) {
        return new File(c.getFilesDir(), "history.json");
    }

    private static File thumbFile(Context c, long id, int index) {
        File dir = new File(c.getFilesDir(), "thumbs");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return new File(dir, id + "_" + index + ".jpg");
    }

    // ------------------------------------------------------------------ Kosten

    /** Zählt einen bezahlten API-Aufruf zum laufenden Monat dazu. */
    static synchronized void addCost(Context c, double usd) {
        SharedPreferences p = costPrefs(c);
        String month = month();
        double sum = month.equals(p.getString("month", "")) ? Double.longBitsToDouble(p.getLong("sum", 0)) : 0;
        int count = month.equals(p.getString("month", "")) ? p.getInt("count", 0) : 0;
        p.edit().putString("month", month)
                .putLong("sum", Double.doubleToLongBits(sum + usd))
                .putInt("count", count + 1)
                .apply();
    }

    /** {Summe in US-$, Anzahl bezahlter Scans} für den laufenden Monat. */
    static synchronized double[] monthCost(Context c) {
        SharedPreferences p = costPrefs(c);
        if (!month().equals(p.getString("month", ""))) return new double[]{0, 0};
        return new double[]{Double.longBitsToDouble(p.getLong("sum", 0)), p.getInt("count", 0)};
    }

    static String formatUsd(double usd) {
        if (usd < 0.01) return String.format(Locale.GERMANY, "%.4f $", usd);
        return String.format(Locale.GERMANY, "%.2f $", usd);
    }

    private static SharedPreferences costPrefs(Context c) {
        return c.getSharedPreferences("costs", Context.MODE_PRIVATE);
    }

    private static String month() {
        return new SimpleDateFormat("yyyy-MM", Locale.US).format(new Date());
    }
}
