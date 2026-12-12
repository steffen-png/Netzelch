package de.netzelch.vegan;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Baut eine höfliche Anfrage an den Hersteller, ob ein Produkt vegan ist (ohne API-Aufruf). */
final class Inquiry {

    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");

    private Inquiry() {}

    /** Gültig aussehende E-Mail-Adresse des Herstellers aus dem Ergebnis, sonst "". */
    static String email(JSONObject result) {
        String raw = result.optString("hersteller_email", "").trim();
        Matcher m = EMAIL.matcher(raw);
        if (m.find()) return m.group();
        // Manchmal steht die Adresse nur im Hersteller-Feld.
        m = EMAIL.matcher(result.optString("hersteller", ""));
        return m.find() ? m.group() : "";
    }

    /** Name des Herstellers bzw. der Marke für eine Websuche, sonst "". */
    static String manufacturer(History.Entry e) {
        String h = e.result.optString("hersteller", "").trim();
        if (!h.isEmpty()) {
            // Nur die erste Zeile / der Name vor der Anschrift
            h = h.split("[,\\n]")[0].trim();
        }
        return h.isEmpty() ? e.product : h;
    }

    static String subject(History.Entry e) {
        return e.product.isEmpty() ? "Anfrage: Ist Ihr Produkt vegan?"
                : "Anfrage: Ist „" + e.product + "“ vegan?";
    }

    static String body(History.Entry e, String senderName) {
        JSONObject r = e.result;
        StringBuilder s = new StringBuilder();
        s.append("Sehr geehrte Damen und Herren,\n\n");

        String product = e.product.isEmpty() ? "Ihr Produkt" : "Ihr Produkt „" + e.product + "“";
        String ean = e.barcode.isEmpty() ? "" : " (EAN " + e.barcode + ")";

        JSONArray critical = r.optJSONArray("kritische_zutaten");
        JSONArray unsure = r.optJSONArray("unsichere_zutaten");

        if ("nicht_vegan".equals(e.verdict()) && critical != null && critical.length() > 0) {
            s.append("ich interessiere mich für ").append(product).append(ean)
                    .append(". Laut Zutatenliste enthält es Zutaten tierischen Ursprungs:\n");
            appendList(s, critical);
            s.append("\nGibt es von diesem Produkt eine vegane Variante, oder ist eine geplant?\n");
            if (unsure != null && unsure.length() > 0) {
                s.append("\nAußerdem wüsste ich gern, woraus folgende Zutaten gewonnen werden:\n");
                appendList(s, unsure);
            }
        } else {
            s.append("ich interessiere mich für ").append(product).append(ean)
                    .append(" und möchte gern wissen, ob es vegan ist, also ohne Zutaten, Zusatz- ")
                    .append("oder Hilfsstoffe tierischen Ursprungs hergestellt wird.\n");
            if (unsure != null && unsure.length() > 0) {
                s.append("\nInsbesondere bei folgenden Zutaten ist mir die Herkunft unklar:\n");
                appendList(s, unsure);
                s.append("\nSind diese pflanzlichen, mikrobiellen oder synthetischen Ursprungs?\n");
            }
            s.append("\nWerden bei der Herstellung tierische Hilfsstoffe verwendet, die nicht in der ")
                    .append("Zutatenliste stehen müssen (z. B. Gelatine oder Hausenblase zum Klären, ")
                    .append("Schellack oder Bienenwachs als Überzug, tierische Trägerstoffe für Aromen ")
                    .append("oder Vitamine)?\n");
        }

        s.append("\nVielen Dank im Voraus für Ihre Antwort!\n\nMit freundlichen Grüßen\n");
        if (senderName != null && !senderName.trim().isEmpty()) s.append(senderName.trim()).append('\n');
        return s.toString();
    }

    private static void appendList(StringBuilder s, JSONArray list) {
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item == null) continue;
            String name = item.optString("zutat", "").trim();
            if (name.isEmpty()) continue;
            s.append("- ").append(name).append('\n');
        }
    }
}
