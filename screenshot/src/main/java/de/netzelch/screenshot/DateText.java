package de.netzelch.screenshot;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Findet ein Datum wie „30. November 2026“ oder „30.11.2026“ in einem Text. */
final class DateText {

    private static final String[] MONTHS = {"jan", "feb", "mär", "apr", "mai", "jun",
            "jul", "aug", "sep", "okt", "nov", "dez"};

    private static final Pattern LONG = Pattern.compile(
            "(\\d{1,2})\\.\\s*(Jan(?:uar)?|Feb(?:ruar)?|M(?:ä|ae)r(?:z)?|Apr(?:il)?|Mai|Jun(?:i)?|"
                    + "Jul(?:i)?|Aug(?:ust)?|Sep(?:t(?:ember)?)?|Okt(?:ober)?|Nov(?:ember)?|Dez(?:ember)?)"
                    + "\\.?\\s+(\\d{4})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern NUMERIC = Pattern.compile("\\b(\\d{1,2})\\.(\\d{1,2})\\.(\\d{4})\\b");

    private DateText() {}

    /** Datum als „2026-11-30“ oder null. */
    static String find(CharSequence text) {
        if (text == null) return null;
        Matcher m = LONG.matcher(text);
        if (m.find()) {
            String month = m.group(2).toLowerCase(Locale.GERMAN).replace("ae", "ä");
            for (int i = 0; i < MONTHS.length; i++) {
                if (month.startsWith(MONTHS[i])) {
                    return format(Integer.parseInt(m.group(3)), i + 1, Integer.parseInt(m.group(1)));
                }
            }
        }
        m = NUMERIC.matcher(text);
        if (m.find()) {
            return format(Integer.parseInt(m.group(3)), Integer.parseInt(m.group(2)),
                    Integer.parseInt(m.group(1)));
        }
        return null;
    }

    private static String format(int year, int month, int day) {
        if (month < 1 || month > 12 || day < 1 || day > 31) return null;
        return String.format(Locale.ROOT, "%04d-%02d-%02d", year, month, day);
    }
}
