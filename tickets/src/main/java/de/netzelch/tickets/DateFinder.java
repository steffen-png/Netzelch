package de.netzelch.tickets;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sucht im erkannten Text eines Tickets das Veranstaltungsdatum (und wenn möglich die Uhrzeit).
 * Ohne Android-Abhängigkeiten.
 *
 * Tickets enthalten oft mehrere Daten (Kauf, Druck, Veranstaltung). Jedes Datum bekommt Punkte:
 * Wochentag davor, Uhrzeit in derselben Zeile und Wörter wie „Beginn“ oder „Datum“ sprechen dafür,
 * Wörter wie „Bestellung“ oder „Kauf“ dagegen. Vergangene Daten scheiden aus.
 */
final class DateFinder {

    private DateFinder() {}

    static final class Result {
        LocalDate date;
        LocalDate end;
        String time = "";
    }

    private static final String MONTHS =
            "januar|jan|februar|feb|märz|maerz|marz|mär|mrz|april|apr|mai|juni|jun|juli|jul|august|aug"
                    + "|september|sept|sep|oktober|okt|november|nov|dezember|dez"
                    + "|january|february|march|mar|may|june|july|october|oct|december|dec";

    private static final String WEEKDAYS =
            "montag|dienstag|mittwoch|donnerstag|freitag|samstag|sonnabend|sonntag"
                    + "|mo|di|mi|do|fr|sa|so|monday|tuesday|wednesday|thursday|friday|saturday|sunday"
                    + "|mon|tue|tues|wed|thu|thur|thurs|fri|sat|sun";

    // „03.–05.07.2026“
    private static final Pattern SHORT_RANGE = Pattern.compile(
            "(?<![\\d.])(\\d{1,2})\\.?\\s*[-–—]\\s*(\\d{1,2})\\.\\s?(\\d{1,2})\\.\\s?(\\d{4}|\\d{2})(?![\\d:])");
    // „12. Dezember 2026“, „12 Dec 2026“, „12. Dez.“
    private static final Pattern DAY_MONTH = Pattern.compile(
            "(?<![\\d])(\\d{1,2})(?:\\.|st|nd|rd|th)?\\s*(" + MONTHS + ")\\.?,?(?:\\s+(\\d{4}))?(?![\\p{L}])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    // „December 12, 2026“
    private static final Pattern MONTH_DAY = Pattern.compile(
            "(?<![\\p{L}])(" + MONTHS + ")\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?,?\\s+(\\d{4})(?!\\d)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    // „12.12.2026“, „12.12.26“, „12/12/2026“, „12-12-2026“
    private static final Pattern NUMERIC = Pattern.compile(
            "(?<![\\d.])(\\d{1,2})\\s?([./-])\\s?(\\d{1,2})\\s?\\2\\s?(\\d{4}|\\d{2})(?![\\d:])");
    // „2026-12-12“
    private static final Pattern ISO = Pattern.compile("(?<!\\d)(\\d{4})-(\\d{2})-(\\d{2})(?!\\d)");
    // „12.12.“ ohne Jahr
    private static final Pattern NO_YEAR = Pattern.compile("(?<![\\d.])(\\d{1,2})\\.(\\d{1,2})\\.(?![\\d])");

    private static final Pattern TIME = Pattern.compile(
            "(?<![\\d.:])([01]?\\d|2[0-3])[:.]([0-5]\\d)(?![\\d])(?:\\s*([ap])\\.?\\s?m\\.?(?![\\p{L}]))?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern HOUR_UHR = Pattern.compile("(?<![\\d.:])([01]?\\d|2[0-3])\\s?Uhr",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern WEEKDAY_BEFORE = Pattern.compile(
            "(?:^|[^\\p{L}])(" + WEEKDAYS + ")\\.?,?\\s*(?:den\\s+)?$",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern RANGE_JOIN = Pattern.compile("^\\s*(?:[-–—]|bis|to|until)\\s*$",
            Pattern.CASE_INSENSITIVE);

    private static final String[] GOOD = {
            "beginn", "start", "einlass", "datum", "date", "veranstaltung", "event", "konzert", "show",
            "vorstellung", "spieltag", "anstoß", "anstoss", "kick-off", "kickoff", "abfahrt", "reisedatum",
            "termin", "wann", "spiel", "match", "doors", "when", "gültig am", "gueltig am", "fahrt am",
    };
    private static final String[] BAD = {
            "bestell", "kauf", "gekauft", "rechnung", "erstellt", "gedruckt", "druck", "buchung",
            "gebucht", "order", "purchase", "bought", "issued", "ausgestellt", "geburt", "birth",
            "zahlung", "bezahlt", "payment", "invoice", "transaktion", "transaction", "storno",
            "erworben", "verkauf", "booking", "created", "printed", "generiert", "abgerufen",
    };
    private static final String[] START_WORDS = {
            "beginn", "start", "anstoß", "anstoss", "kick-off", "kickoff", "showtime", "vorstellung",
            "abfahrt", "ab ", "spielbeginn", "konzertbeginn", "show",
    };

    private static final class Candidate {
        LocalDate date, end;
        int line, start, endPos;
        int score;
        boolean hasYear;
    }

    static Result find(String text, LocalDate today) {
        if (text == null || text.trim().isEmpty()) return null;
        String[] lines = text.split("\\r?\\n");
        List<Candidate> all = new ArrayList<>();
        for (int i = 0; i < lines.length; i++) collect(lines[i], i, today, all);
        if (all.isEmpty()) return null;

        Map<LocalDate, Integer> count = new HashMap<>();
        for (Candidate c : all) count.merge(c.date, 1, Integer::sum);

        for (Candidate c : all) {
            String line = lines[c.line];
            String lower = line.toLowerCase(Locale.GERMANY);
            String prev = c.line > 0 ? lines[c.line - 1].toLowerCase(Locale.GERMANY) : "";
            int s = 1;
            if (c.hasYear) s += 1;
            if (c.end != null) s += 3;
            if (WEEKDAY_BEFORE.matcher(line.substring(0, c.start)).find()) s += 3;
            if (!timesIn(line).isEmpty()
                    || (c.line + 1 < lines.length && !timesIn(lines[c.line + 1]).isEmpty())) s += 2;
            if (containsAny(lower, GOOD)) s += 4;
            else if (containsAny(prev, GOOD) && !containsAny(prev, BAD)) s += 3;
            if (containsAny(lower, BAD)) s -= 8;
            else if (containsAny(prev, BAD) && timesIn(line).isEmpty() && line.trim().length() < 24) s -= 5;
            s += Math.min(3, count.get(c.date) - 1);
            c.score = s;
        }

        Candidate best = null;
        for (Candidate c : all) {
            if (best == null || c.score > best.score
                    || (c.score == best.score && c.date.isBefore(best.date))) best = c;
        }
        if (best.score < 0) return null;

        Result r = new Result();
        r.date = best.date;
        r.end = best.end;
        r.time = findTime(lines, best);
        return r;
    }

    /** Findet alle Daten in einer Zeile, ohne dass sich Treffer überlappen. */
    private static void collect(String line, int index, LocalDate today, List<Candidate> out) {
        boolean[] used = new boolean[line.length() + 1];
        List<Candidate> found = new ArrayList<>();

        Matcher m = SHORT_RANGE.matcher(line);
        while (m.find()) {
            int year = year(m.group(4));
            LocalDate end = date(year, num(m.group(3)), num(m.group(2)));
            LocalDate start = date(year, num(m.group(3)), num(m.group(1)));
            if (start != null && end != null && end.isAfter(start)) {
                add(found, used, m, index, start, end, true);
            }
        }
        m = DAY_MONTH.matcher(line);
        while (m.find()) {
            int month = month(m.group(2));
            if (month == 0) continue;
            boolean hasYear = m.group(3) != null;
            LocalDate d = hasYear ? date(num(m.group(3)), month, num(m.group(1)))
                    : withoutYear(month, num(m.group(1)), today);
            // „Mai“ allein ist auch ein Wort: ohne Jahr nur mit Punkt nach dem Tag zählen.
            if (d != null && (hasYear || m.group(0).matches("(?s)\\d{1,2}\\..*"))) {
                add(found, used, m, index, d, null, hasYear);
            }
        }
        m = MONTH_DAY.matcher(line);
        while (m.find()) {
            int month = month(m.group(1));
            LocalDate d = month == 0 ? null : date(num(m.group(3)), month, num(m.group(2)));
            if (d != null) add(found, used, m, index, d, null, true);
        }
        m = NUMERIC.matcher(line);
        while (m.find()) {
            int a = num(m.group(1)), b = num(m.group(3)), y = year(m.group(4));
            LocalDate d = date(y, b, a);
            // 12/25/2026 ist amerikanisch: Monat zuerst.
            if (d == null && "/".equals(m.group(2))) d = date(y, a, b);
            if (d != null) add(found, used, m, index, d, null, true);
        }
        m = ISO.matcher(line);
        while (m.find()) {
            LocalDate d = date(num(m.group(1)), num(m.group(2)), num(m.group(3)));
            if (d != null) add(found, used, m, index, d, null, true);
        }
        m = NO_YEAR.matcher(line);
        while (m.find()) {
            LocalDate d = withoutYear(num(m.group(2)), num(m.group(1)), today);
            if (d != null) add(found, used, m, index, d, null, false);
        }

        // „03.07.2026 – 05.07.2026“ oder „3. Juli bis 5. Juli 2026“: zu einem Zeitraum zusammenfassen.
        found.sort((x, y) -> Integer.compare(x.start, y.start));
        for (int i = 0; i + 1 < found.size(); i++) {
            Candidate a = found.get(i), b = found.get(i + 1);
            if (a.end == null && b.end == null
                    && RANGE_JOIN.matcher(line.substring(a.endPos, b.start)).matches()) {
                LocalDate start = a.hasYear ? a.date : a.date.withYear(b.date.getYear());
                if (b.date.isAfter(start) && b.date.isBefore(start.plusDays(32))) {
                    a.date = start;
                    a.end = b.date;
                    a.endPos = b.endPos;
                    a.hasYear = true;
                    found.remove(i + 1);
                }
            }
        }

        for (Candidate c : found) {
            LocalDate last = c.end != null ? c.end : c.date;
            // Vergangenes (bis auf gestern Nacht) und weit Entferntes ist kein Veranstaltungstag.
            if (last.isBefore(today.minusDays(1)) || c.date.isAfter(today.plusYears(2))) continue;
            out.add(c);
        }
    }

    private static void add(List<Candidate> found, boolean[] used, Matcher m, int line,
                            LocalDate date, LocalDate end, boolean hasYear) {
        for (int i = m.start(); i < m.end(); i++) if (used[i]) return;
        for (int i = m.start(); i < m.end(); i++) used[i] = true;
        Candidate c = new Candidate();
        c.date = date;
        c.end = end;
        c.line = line;
        c.start = m.start();
        c.endPos = m.end();
        c.hasYear = hasYear;
        found.add(c);
    }

    /** Beginn-Uhrzeit: zuerst hinter „Beginn“ o. Ä., sonst in der Datumszeile, sonst in der nächsten. */
    private static String findTime(String[] lines, Candidate best) {
        for (int i = 0; i < lines.length; i++) {
            String lower = lines[i].toLowerCase(Locale.GERMANY);
            if (containsAny(lower, BAD)) continue;
            for (String w : START_WORDS) {
                int at = lower.indexOf(w);
                if (at < 0) continue;
                List<String> t = timesIn(lines[i].substring(at));
                if (!t.isEmpty()) return t.get(0);
                if (i + 1 < lines.length && lines[i].trim().length() <= w.length() + 2) {
                    t = timesIn(lines[i + 1]);
                    if (!t.isEmpty()) return t.get(0);
                }
            }
        }
        for (int i = best.line; i <= Math.min(lines.length - 1, best.line + 1); i++) {
            String line = lines[i];
            if (containsAny(line.toLowerCase(Locale.GERMANY), BAD)) continue;
            List<String> t = timesIn(line);
            // Steht „Einlass“ vor der ersten Uhrzeit, ist die zweite meist der Beginn.
            if (t.size() > 1 && line.toLowerCase(Locale.GERMANY).contains("einlass")) return t.get(1);
            if (!t.isEmpty()) return t.get(0);
        }
        return "";
    }

    /** Uhrzeiten einer Zeile als „HH:mm“. Datumsangaben werden vorher ausgeblendet. */
    static List<String> timesIn(String line) {
        String s = line;
        for (Pattern p : new Pattern[]{SHORT_RANGE, NUMERIC, ISO, NO_YEAR}) {
            Matcher m = p.matcher(s);
            StringBuffer sb = new StringBuffer();
            while (m.find()) m.appendReplacement(sb, spaces(m.group().length()));
            m.appendTail(sb);
            s = sb.toString();
        }
        List<String> out = new ArrayList<>();
        Matcher m = TIME.matcher(s);
        while (m.find()) {
            int h = num(m.group(1)), min = num(m.group(2));
            if (m.group(3) != null) {
                boolean pm = m.group(3).equalsIgnoreCase("p");
                if (h > 12) continue;
                if (h == 12) h = pm ? 12 : 0;
                else if (pm) h += 12;
            } else if (m.group().contains(".") && !s.substring(m.end()).trim().toLowerCase(Locale.ROOT).startsWith("uhr")) {
                // „20.15“ nur mit „Uhr“ dahinter als Uhrzeit werten, sonst ist es oft ein Preis.
                continue;
            }
            out.add(String.format(Locale.ROOT, "%02d:%02d", h, min));
        }
        if (out.isEmpty()) {
            m = HOUR_UHR.matcher(s);
            while (m.find()) out.add(String.format(Locale.ROOT, "%02d:00", num(m.group(1))));
        }
        return out;
    }

    private static String spaces(int n) {
        char[] c = new char[n];
        java.util.Arrays.fill(c, ' ');
        return new String(c);
    }

    private static boolean containsAny(String s, String[] words) {
        for (String w : words) if (s.contains(w)) return true;
        return false;
    }

    private static int month(String name) {
        String n = name.toLowerCase(Locale.GERMANY);
        if (n.startsWith("jan")) return 1;
        if (n.startsWith("feb")) return 2;
        if (n.startsWith("mär") || n.startsWith("mar") || n.startsWith("mrz") || n.startsWith("mae")) return 3;
        if (n.startsWith("apr")) return 4;
        if (n.startsWith("mai") || n.equals("may")) return 5;
        if (n.startsWith("jun")) return 6;
        if (n.startsWith("jul")) return 7;
        if (n.startsWith("aug")) return 8;
        if (n.startsWith("sep")) return 9;
        if (n.startsWith("okt") || n.startsWith("oct")) return 10;
        if (n.startsWith("nov")) return 11;
        if (n.startsWith("dez") || n.startsWith("dec")) return 12;
        return 0;
    }

    private static int num(String s) {
        return Integer.parseInt(s.trim());
    }

    private static int year(String s) {
        int y = num(s);
        return y < 100 ? 2000 + y : y;
    }

    private static LocalDate date(int y, int m, int d) {
        if (y < 2000 || y > 2100 || m < 1 || m > 12 || d < 1 || d > 31) return null;
        try {
            return LocalDate.of(y, m, d);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Ohne Jahr: das nächste Vorkommen ab gestern. */
    private static LocalDate withoutYear(int m, int d, LocalDate today) {
        LocalDate x = date(today.getYear(), m, d);
        if (x == null) return null;
        return x.isBefore(today.minusDays(1)) ? date(today.getYear() + 1, m, d) : x;
    }
}
