package de.netzelch.tickets;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Ein Wallet-Pass: Apple-Format (.pkpass, ZIP mit pass.json, Bildern und Übersetzungen) oder
 * PassAndroid-Format (.espass, ZIP mit main.json und Bildern).
 * Liest Code, Datum, Name und die Felder aus. Ohne Android-Abhängigkeiten außer org.json.
 */
final class Pass {

    /** Schutz gegen riesige oder manipulierte Archive. */
    private static final long MAX_TOTAL = 40L * 1024 * 1024;

    static final class Field {
        final String label, value;

        Field(String label, String value) {
            this.label = label;
            this.value = value;
        }
    }

    /** Dateien im Archiv (Pfad → Inhalt). */
    final Map<String, byte[]> files;

    String style = "";
    String title = "";
    String organization = "";
    String logoText = "";

    /** ZXing-Formatname oder null, wenn der Pass keinen Code hat. */
    String codeFormat;
    /** Code-Inhalt als ISO-8859-1-Zeichenkette der Original-Bytes (siehe Codes.safeContent). */
    String codeContent;
    /** Code-Inhalt zum Anzeigen. */
    String codeText = "";
    String altText = "";

    LocalDate date, endDate;
    String time = "";

    /** Farben als ARGB, oder 0 = Standard. */
    int background, foreground, label;

    final List<Field> header = new ArrayList<>();
    final List<Field> primary = new ArrayList<>();
    final List<Field> secondary = new ArrayList<>();
    final List<Field> auxiliary = new ArrayList<>();
    final List<Field> back = new ArrayList<>();

    private Map<String, String> strings = new HashMap<>();
    /** Ordner im Archiv, in dem die Bilder liegen (bei .espass evtl. ein Unterordner). */
    private String imageDir = "";

    private Pass(Map<String, byte[]> files) {
        this.files = files;
    }

    // ---------------------------------------------------------------- Archiv

    /** Liest ein ZIP-Archiv in den Speicher. */
    static Map<String, byte[]> unzip(InputStream in) throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        long total = 0;
        try (ZipInputStream zip = new ZipInputStream(in)) {
            ZipEntry e;
            byte[] buf = new byte[32 * 1024];
            while ((e = zip.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                int n;
                while ((n = zip.read(buf)) > 0) {
                    total += n;
                    if (total > MAX_TOTAL) throw new IOException("Die Wallet-Datei ist zu groß.");
                    out.write(buf, 0, n);
                }
                files.put(e.getName().replace('\\', '/'), out.toByteArray());
            }
        }
        return files;
    }

    /**
     * Alle Pässe einer Datei: .pkpass liefert einen, .pkpasses (Bündel) mehrere.
     * Leere Liste, wenn das Archiv kein Wallet-Pass ist.
     */
    static List<Pass> read(byte[] archive) throws IOException {
        Map<String, byte[]> files = unzip(new ByteArrayInputStream(archive));
        List<Pass> passes = new ArrayList<>();
        Pass single = parseAny(files);
        if (single != null) {
            passes.add(single);
            return passes;
        }
        // Bündel: mehrere Pässe als Dateien im Archiv.
        for (Map.Entry<String, byte[]> e : files.entrySet()) {
            String name = e.getKey().toLowerCase(Locale.ROOT);
            if (name.endsWith(".pkpass") || name.endsWith(".espass")) {
                Pass p = parseAny(unzip(new ByteArrayInputStream(e.getValue())));
                if (p != null) passes.add(p);
            }
        }
        return passes;
    }

    /** Ein einzelner Pass in einem der beiden Formate, sonst null. */
    private static Pass parseAny(Map<String, byte[]> files) throws IOException {
        if (files.containsKey("pass.json")) return parse(files);
        // .espass: main.json ganz oben oder in einem Unterordner.
        String main = null;
        for (String name : files.keySet()) {
            if ((name.equals("main.json") || name.endsWith("/main.json"))
                    && (main == null || name.length() < main.length())) main = name;
        }
        return main == null ? null : parseEspass(files, main);
    }

    // ---------------------------------------------------------------- pass.json

    static Pass parse(Map<String, byte[]> files) throws IOException {
        Pass p = new Pass(files);
        JSONObject json;
        try {
            json = new JSONObject(decodeText(files.get("pass.json")));
        } catch (JSONException e) {
            throw new IOException("Die Wallet-Datei ist beschädigt.");
        }
        p.strings = p.loadStrings();

        p.organization = p.loc(json.optString("organizationName", ""));
        p.logoText = p.loc(json.optString("logoText", ""));
        p.background = parseColor(json.optString("backgroundColor", ""));
        p.foreground = parseColor(json.optString("foregroundColor", ""));
        p.label = parseColor(json.optString("labelColor", ""));

        for (String s : new String[]{"eventTicket", "boardingPass", "coupon", "storeCard", "generic"}) {
            JSONObject body = json.optJSONObject(s);
            if (body == null) continue;
            p.style = s;
            p.fields(body.optJSONArray("headerFields"), p.header);
            p.fields(body.optJSONArray("primaryFields"), p.primary);
            p.fields(body.optJSONArray("secondaryFields"), p.secondary);
            p.fields(body.optJSONArray("auxiliaryFields"), p.auxiliary);
            p.fields(body.optJSONArray("backFields"), p.back);
            break;
        }

        p.readBarcode(json);
        p.readDate(json, body(json, p.style));
        p.readTitle(json);
        return p;
    }

    private static JSONObject body(JSONObject json, String style) {
        return style.isEmpty() ? null : json.optJSONObject(style);
    }

    private void readBarcode(JSONObject json) {
        JSONObject code = null;
        JSONArray list = json.optJSONArray("barcodes");
        if (list != null) {
            // Den ersten Code nehmen, den die App zeichnen kann.
            for (int i = 0; i < list.length() && code == null; i++) {
                JSONObject c = list.optJSONObject(i);
                if (c != null && format(c.optString("format")) != null) code = c;
            }
        }
        if (code == null) code = json.optJSONObject("barcode");
        if (code == null) return;
        String format = format(code.optString("format"));
        String message = code.optString("message", "");
        if (format == null || message.isEmpty()) return;

        Charset cs = StandardCharsets.ISO_8859_1;
        try {
            String enc = code.optString("messageEncoding", "iso-8859-1");
            if (!enc.isEmpty()) cs = Charset.forName(enc);
        } catch (RuntimeException ignored) {
            // unbekannte Kodierung: ISO-8859-1 wie Wallet
        }
        codeFormat = format;
        codeText = message;
        // Genau die Bytes, die auch Wallet in den Code schreibt.
        codeContent = new String(message.getBytes(cs), StandardCharsets.ISO_8859_1);
        altText = loc(code.optString("altText", ""));
    }

    static String format(String passKitFormat) {
        switch (passKitFormat) {
            case "PKBarcodeFormatQR": return "QR_CODE";
            case "PKBarcodeFormatPDF417": return "PDF_417";
            case "PKBarcodeFormatAztec": return "AZTEC";
            case "PKBarcodeFormatCode128": return "CODE_128";
            default: return null;
        }
    }

    /** Veranstaltungsdatum: zuerst die eindeutigen Angaben, zuletzt Text in den Feldern. */
    private void readDate(JSONObject json, JSONObject body) {
        JSONObject sem = json.optJSONObject("semantics");
        if (sem != null && setDate(sem.optString("eventStartDate", ""), sem.optString("eventEndDate", ""))) return;
        JSONArray rel = json.optJSONArray("relevantDates");
        if (rel != null && rel.length() > 0) {
            JSONObject r = rel.optJSONObject(0);
            if (r != null && (setDate(r.optString("startDate", ""), r.optString("endDate", ""))
                    || setDate(r.optString("date", ""), ""))) return;
        }
        if (setDate(json.optString("relevantDate", ""), "")) return;

        // Felder mit Datumsangabe (dateStyle) – die Reihenfolge entspricht der Wichtigkeit.
        if (body != null) {
            for (String key : new String[]{"primaryFields", "secondaryFields", "auxiliaryFields", "headerFields"}) {
                JSONArray a = body.optJSONArray(key);
                for (int i = 0; a != null && i < a.length(); i++) {
                    JSONObject f = a.optJSONObject(i);
                    if (f != null && (f.has("dateStyle") || f.has("timeStyle"))
                            && setDate(f.optString("value", ""), "")) return;
                }
            }
        }

        dateFromFieldText();
    }

    /** Datum im Text der Felder suchen, wie bei PDFs. */
    private void dateFromFieldText() {
        StringBuilder sb = new StringBuilder();
        for (List<Field> list : allFields()) {
            for (Field f : list) sb.append(f.label).append(' ').append(f.value).append('\n');
        }
        DateFinder.Result r = DateFinder.find(sb.toString(), LocalDate.now());
        if (r != null) {
            date = r.date;
            endDate = r.end;
            time = r.time;
        }
    }

    private boolean setDate(String start, String end) {
        LocalDateTime s = parseDateTime(start);
        if (s == null) return false;
        date = s.toLocalDate();
        boolean hasTime = start.contains("T") && (s.getHour() != 0 || s.getMinute() != 0);
        time = hasTime ? String.format(Locale.ROOT, "%02d:%02d", s.getHour(), s.getMinute()) : "";
        LocalDateTime e = parseDateTime(end);
        if (e != null) {
            // Ein Ende in der Nacht (vor 6 Uhr) gehört noch zum Vortag.
            LocalDate last = e.getHour() < Ticket.EXPIRY_HOUR ? e.toLocalDate().minusDays(1) : e.toLocalDate();
            if (last.isAfter(date)) endDate = last;
        }
        return true;
    }

    private static final Pattern ISO = Pattern.compile(
            "(\\d{4})-(\\d{2})-(\\d{2})(?:[T ](\\d{2}):(\\d{2})(?::(\\d{2})(?:\\.\\d+)?)?)?\\s*(Z|[+-]\\d{2}:?\\d{2})?");

    /**
     * ISO-8601-Datum wie in Wallet-Pässen („2026-12-12T20:00+01:00“). Mit Zeitzone wird die
     * Ortszeit der Veranstaltung genommen, bei „Z“ (UTC) die Zeit auf diesem Handy.
     */
    static LocalDateTime parseDateTime(String s) {
        if (s == null) return null;
        Matcher m = ISO.matcher(s.trim());
        if (!m.lookingAt()) return null;
        try {
            LocalDateTime t = LocalDateTime.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                    Integer.parseInt(m.group(3)),
                    m.group(4) == null ? 0 : Integer.parseInt(m.group(4)),
                    m.group(5) == null ? 0 : Integer.parseInt(m.group(5)));
            if ("Z".equals(m.group(7))) {
                t = OffsetDateTime.of(t, ZoneOffset.UTC).atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
            }
            return t;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void readTitle(JSONObject json) {
        JSONObject sem = json.optJSONObject("semantics");
        String t = sem == null ? "" : sem.optString("eventName", "");
        if (t.isEmpty() && "eventTicket".equals(style) && !primary.isEmpty()
                && parseDateTime(primary.get(0).value) == null && !primary.get(0).value.matches("[\\d ,.:-]*")) {
            t = primary.get(0).value;
        }
        if (t.isEmpty()) t = logoText;
        if (t.isEmpty()) t = loc(json.optString("description", ""));
        if (t.isEmpty()) t = organization;
        title = t.replaceAll("\\s+", " ").trim();
        if (title.length() > 60) title = title.substring(0, 60).trim();
    }

    // ---------------------------------------------------------------- .espass (PassAndroid)

    /**
     * main.json von PassAndroid: description, barCode {format, message, alternativeText},
     * fields [{label, value, hide}], calendarTimespan / validTimespans {from, to} als
     * ISO-Datum mit Zeitzone, accentColor als „#rrggbb“, creator.
     */
    static Pass parseEspass(Map<String, byte[]> files, String mainPath) throws IOException {
        Pass p = new Pass(files);
        p.style = "espass";
        p.imageDir = mainPath.substring(0, mainPath.length() - "main.json".length());
        JSONObject json;
        try {
            json = new JSONObject(decodeText(files.get(mainPath)));
        } catch (JSONException e) {
            throw new IOException("Die espass-Datei ist beschädigt.");
        }
        p.organization = json.optString("creator", "");
        p.background = parseColor(json.optString("accentColor", ""));

        JSONArray fields = json.optJSONArray("fields");
        List<Field> hidden = new ArrayList<>();
        for (int i = 0; fields != null && i < fields.length(); i++) {
            JSONObject f = fields.optJSONObject(i);
            if (f == null) continue;
            String label = f.optString("label", ""), value = stripHtml(f.optString("value", ""));
            if (label.equals("null")) label = "";
            if (value.equals("null")) value = "";
            if (label.isEmpty() && value.isEmpty()) continue;
            (f.optBoolean("hide", false) ? hidden : p.back).add(new Field(label, value));
        }
        p.back.addAll(hidden);

        JSONObject code = json.optJSONObject("barCode");
        if (code != null) {
            String format = espassFormat(code.optString("format", ""));
            String message = code.optString("message", "");
            if (format != null && !message.isEmpty() && !message.equals("null")) {
                p.codeFormat = format;
                p.codeText = message;
                // Wie ZXing in PassAndroid: ISO-8859-1, sonst UTF-8.
                boolean latin1 = true;
                for (int i = 0; i < message.length(); i++) if (message.charAt(i) > 0xFF) latin1 = false;
                byte[] bytes = message.getBytes(latin1 ? StandardCharsets.ISO_8859_1 : StandardCharsets.UTF_8);
                p.codeContent = new String(bytes, StandardCharsets.ISO_8859_1);
                String alt = code.optString("alternativeText", "");
                p.altText = alt.equals("null") ? "" : alt;
            }
        }

        JSONObject cal = json.optJSONObject("calendarTimespan");
        boolean dated = cal != null && p.setDate(cal.optString("from", ""), cal.optString("to", ""));
        JSONArray valid = json.optJSONArray("validTimespans");
        for (int i = 0; !dated && valid != null && i < valid.length(); i++) {
            JSONObject v = valid.optJSONObject(i);
            if (v != null) dated = p.setDate(v.optString("from", ""), v.optString("to", ""));
        }
        if (!dated) p.dateFromFieldText();

        String t = json.optString("description", "");
        if (t.isEmpty() || t.equals("null")) t = p.organization;
        p.title = t.replaceAll("\\s+", " ").trim();
        if (p.title.length() > 60) p.title = p.title.substring(0, 60).trim();
        return p;
    }

    /** PassAndroid nutzt die ZXing-Namen; nur Formate, die die App zeichnen kann. */
    static String espassFormat(String f) {
        switch (f) {
            case "QR_CODE": case "AZTEC": case "PDF_417": case "DATA_MATRIX":
            case "CODE_128": case "CODE_39": case "EAN_13": case "EAN_8": case "ITF":
                return f;
            default:
                return null;
        }
    }

    // ---------------------------------------------------------------- Felder

    List<List<Field>> allFields() {
        List<List<Field>> all = new ArrayList<>();
        all.add(header);
        all.add(primary);
        all.add(secondary);
        all.add(auxiliary);
        all.add(back);
        return all;
    }

    private void fields(JSONArray a, List<Field> out) {
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject f = a.optJSONObject(i);
            if (f == null) continue;
            String value = value(f);
            String lbl = loc(f.optString("label", ""));
            if (!value.isEmpty() || !lbl.isEmpty()) out.add(new Field(lbl, value));
        }
    }

    private static final DateTimeFormatter DATE_LONG =
            DateTimeFormatter.ofPattern("EEE, d. MMMM yyyy", Locale.GERMANY);
    private static final DateTimeFormatter DATE_SHORT =
            DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.GERMANY);

    /** Feldwert als lesbarer Text: Daten und Beträge deutsch formatiert, HTML entfernt. */
    private String value(JSONObject f) {
        Object v = f.opt(f.has("attributedValue") ? "attributedValue" : "value");
        if (v == null || v == JSONObject.NULL) v = f.opt("value");
        if (v == null || v == JSONObject.NULL) return "";
        if (v instanceof Number) {
            String currency = f.optString("currencyCode", "");
            double d = ((Number) v).doubleValue();
            if (!currency.isEmpty()) return String.format(Locale.GERMANY, "%,.2f %s", d, currency);
            return d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d);
        }
        String s = loc(v.toString());
        String ds = f.optString("dateStyle", ""), ts = f.optString("timeStyle", "");
        if (!ds.isEmpty() || !ts.isEmpty()) {
            LocalDateTime t = parseDateTime(s);
            if (t != null) {
                StringBuilder sb = new StringBuilder();
                if (!ds.isEmpty() && !"PKDateStyleNone".equals(ds)) {
                    sb.append(("PKDateStyleShort".equals(ds) ? DATE_SHORT : DATE_LONG).format(t));
                }
                if (!ts.isEmpty() && !"PKDateStyleNone".equals(ts)) {
                    if (sb.length() > 0) sb.append(", ");
                    sb.append(String.format(Locale.ROOT, "%02d:%02d Uhr", t.getHour(), t.getMinute()));
                }
                if (sb.length() > 0) return sb.toString();
            }
        }
        return stripHtml(s);
    }

    static String stripHtml(String s) {
        return s.replaceAll("(?i)<br\\s*/?>", "\n")
                .replaceAll("<[^>]+>", "")
                .replace("&amp;", "&").replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">")
                .trim();
    }

    // ---------------------------------------------------------------- Übersetzungen

    /** Text übersetzen, falls der Pass dafür einen Eintrag hat (deutsch bevorzugt). */
    private String loc(String s) {
        if (s == null) return "";
        String t = strings.get(s);
        return t != null ? t : s;
    }

    private Map<String, String> loadStrings() {
        String[] langs = {"de", "de-DE", "de_DE", "en", "en-US", "en_US", "Base"};
        for (String lang : langs) {
            byte[] data = files.get(lang + ".lproj/pass.strings");
            if (data != null) return parseStrings(decodeText(data));
        }
        for (Map.Entry<String, byte[]> e : files.entrySet()) {
            if (e.getKey().endsWith(".lproj/pass.strings")) return parseStrings(decodeText(e.getValue()));
        }
        return new HashMap<>();
    }

    private static final Pattern STRING_ENTRY = Pattern.compile(
            "\"((?:[^\"\\\\]|\\\\.)*)\"\\s*=\\s*\"((?:[^\"\\\\]|\\\\.)*)\"\\s*;");

    static Map<String, String> parseStrings(String text) {
        Map<String, String> map = new HashMap<>();
        Matcher m = STRING_ENTRY.matcher(text);
        while (m.find()) map.put(unescape(m.group(1)), unescape(m.group(2)));
        return map;
    }

    private static String unescape(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                sb.append(n == 'n' ? '\n' : n == 't' ? '\t' : n);
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** Text mit Byte-Order-Mark richtig lesen (Apple-Dateien sind oft UTF-16). */
    static String decodeText(byte[] data) {
        if (data == null) return "";
        if (data.length >= 2 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xFE) {
            return new String(data, 2, data.length - 2, StandardCharsets.UTF_16LE);
        }
        if (data.length >= 2 && (data[0] & 0xFF) == 0xFE && (data[1] & 0xFF) == 0xFF) {
            return new String(data, 2, data.length - 2, StandardCharsets.UTF_16BE);
        }
        if (data.length >= 3 && (data[0] & 0xFF) == 0xEF && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF) {
            return new String(data, 3, data.length - 3, StandardCharsets.UTF_8);
        }
        // UTF-16 ohne Kennung: jedes zweite Byte ist 0.
        if (data.length >= 4 && data[1] == 0 && data[3] == 0) return new String(data, StandardCharsets.UTF_16LE);
        return new String(data, StandardCharsets.UTF_8);
    }

    // ---------------------------------------------------------------- Farben und Bilder

    /** „rgb(12, 34, 56)“ oder „#0C2238“ → ARGB, sonst 0. */
    static int parseColor(String s) {
        if (s == null) return 0;
        s = s.trim();
        Matcher m = Pattern.compile("rgba?\\(\\s*(\\d+)\\s*,\\s*(\\d+)\\s*,\\s*(\\d+)").matcher(s);
        if (m.find()) {
            return 0xFF000000 | (clamp(m.group(1)) << 16) | (clamp(m.group(2)) << 8) | clamp(m.group(3));
        }
        if (s.matches("#[0-9a-fA-F]{6}")) return 0xFF000000 | Integer.parseInt(s.substring(1), 16);
        return 0;
    }

    private static int clamp(String n) {
        return Math.max(0, Math.min(255, Integer.parseInt(n)));
    }

    /** Bild aus dem Pass, höchste Auflösung zuerst, auch aus Sprachordnern. */
    byte[] image(String name) {
        String[] dirs = {imageDir, "", "de.lproj/", "en.lproj/"};
        for (String suffix : new String[]{"@3x", "@2x", ""}) {
            for (String d : dirs) {
                byte[] b = files.get(d + name + suffix + ".png");
                if (b != null) return b;
            }
        }
        return null;
    }
}
