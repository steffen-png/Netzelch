package de.netzelch.tickets;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** Ein gespeichertes Ticket: Name, Datum, Seitenbilder und die darin erkannten Codes. */
final class Ticket {

    /** Um diese Uhrzeit endet ein Veranstaltungstag (Nacht gehört noch dazu) und wird gelöscht. */
    static final int EXPIRY_HOUR = 6;
    /** So viele Tage nach dem letzten Veranstaltungstag wird das Ticket gelöscht. */
    static final int KEEP_DAYS = 7;

    String id;
    String title = "";
    LocalDate date;
    /** Letzter Tag bei mehrtägigen Veranstaltungen, sonst null. */
    LocalDate endDate;
    /** Beginn als „HH:mm“ oder leer. */
    String time = "";
    long created;

    /** Dateinamen der Seitenbilder im Ticket-Ordner. */
    final List<String> pages = new ArrayList<>();
    final List<Code> codes = new ArrayList<>();
    /** Vorschaubild im Ticket-Ordner, oder leer. */
    String thumb = "";
    /** Nur beim Import: Datum wurde aus dem Ticket gelesen (nicht gespeichert). */
    boolean dateDetected;

    LocalDate lastDay() {
        return endDate != null && endDate.isAfter(date) ? endDate : date;
    }

    LocalDateTime expiresAt() {
        return lastDay().plusDays(KEEP_DAYS).atTime(EXPIRY_HOUR, 0);
    }

    /** Veranstaltung ist vorbei (am Morgen nach dem letzten Tag), Ticket wird aber noch aufbewahrt. */
    boolean isOver(LocalDateTime now) {
        return !now.isBefore(lastDay().plusDays(1).atTime(EXPIRY_HOUR, 0));
    }

    boolean isExpired(LocalDateTime now) {
        return !now.isBefore(expiresAt());
    }

    /** Ein Barcode auf einer Seite. */
    static final class Code {
        int page;
        /** ZXing-Formatname, z. B. QR_CODE. */
        String format;
        /** Gelesener Inhalt (nur zur Anzeige). */
        String text;
        /** Was neu kodiert wird, oder null: dann wird der Original-Ausschnitt gezeigt. */
        String content;
        /** Fehlerkorrektur des Original-QR-Codes (L, M, Q, H) oder leer. */
        String ec = "";
        /** Lage auf dem Seitenbild in Pixeln. */
        int left, top, right, bottom;

        JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("page", page);
            o.put("format", format);
            o.put("text", text);
            if (content != null) o.put("content", content);
            o.put("ec", ec);
            o.put("box", new JSONArray().put(left).put(top).put(right).put(bottom));
            return o;
        }

        static Code fromJson(JSONObject o) throws JSONException {
            Code c = new Code();
            c.page = o.getInt("page");
            c.format = o.getString("format");
            c.text = o.optString("text", "");
            c.content = o.has("content") ? o.getString("content") : null;
            c.ec = o.optString("ec", "");
            JSONArray b = o.getJSONArray("box");
            c.left = b.getInt(0);
            c.top = b.getInt(1);
            c.right = b.getInt(2);
            c.bottom = b.getInt(3);
            return c;
        }
    }

    JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("id", id);
        o.put("title", title);
        o.put("date", date.toString());
        if (endDate != null) o.put("endDate", endDate.toString());
        o.put("time", time);
        o.put("created", created);
        o.put("thumb", thumb);
        JSONArray p = new JSONArray();
        for (String s : pages) p.put(s);
        o.put("pages", p);
        JSONArray c = new JSONArray();
        for (Code code : codes) c.put(code.toJson());
        o.put("codes", c);
        return o;
    }

    static Ticket fromJson(JSONObject o) throws JSONException {
        Ticket t = new Ticket();
        t.id = o.getString("id");
        t.title = o.optString("title", "");
        t.date = LocalDate.parse(o.getString("date"));
        t.endDate = o.has("endDate") ? LocalDate.parse(o.getString("endDate")) : null;
        t.time = o.optString("time", "");
        t.created = o.optLong("created", 0);
        t.thumb = o.optString("thumb", "");
        JSONArray p = o.getJSONArray("pages");
        for (int i = 0; i < p.length(); i++) t.pages.add(p.getString(i));
        JSONArray c = o.getJSONArray("codes");
        for (int i = 0; i < c.length(); i++) t.codes.add(Code.fromJson(c.getJSONObject(i)));
        return t;
    }
}
