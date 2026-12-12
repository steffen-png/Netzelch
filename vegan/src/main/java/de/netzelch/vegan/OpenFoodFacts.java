package de.netzelch.vegan;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Fragt die freie Produktdatenbank Open Food Facts nach einem Strichcode und
 * übersetzt deren Vegan-Angaben in dasselbe JSON-Format, das auch Claude liefert.
 */
final class OpenFoodFacts {

    private static final String API = "https://world.openfoodfacts.org/api/v2/product/";
    private static final String FIELDS = "product_name,product_name_de,brands,ingredients_text,"
            + "ingredients_text_de,ingredients_analysis_tags,labels_tags,ingredients";

    /** Ergebnis der Abfrage. */
    static final class Product {
        /** false: Strichcode nicht in der Datenbank. */
        boolean found;
        String name = "";
        String ingredientsText = "";
        /** Ergebnis im Claude-Format, oder null, wenn die Datenbank es nicht sicher weiß. */
        JSONObject result;
        /** Erklärung, warum kein sicheres Ergebnis vorliegt. */
        String unclearReason = "";
    }

    private OpenFoodFacts() {}

    /** Blockiert, nicht im UI-Thread aufrufen. */
    static Product lookup(String barcode, String userAgent) throws IOException, JSONException {
        HttpURLConnection conn = (HttpURLConnection) new URL(API + barcode + "?fields=" + FIELDS).openConnection();
        conn.setRequestProperty("User-Agent", userAgent);
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        try {
            int code = conn.getResponseCode();
            if (code == 404) return new Product();
            if (code != 200) throw new IOException("Open Food Facts antwortet mit " + code);
            try (InputStream in = conn.getInputStream()) {
                return parse(barcode, readAll(in));
            }
        } finally {
            conn.disconnect();
        }
    }

    static Product parse(String barcode, String body) throws JSONException {
        Product p = new Product();
        JSONObject root = new JSONObject(body);
        JSONObject prod = root.optJSONObject("product");
        if (root.optInt("status", 0) != 1 || prod == null) return p;
        p.found = true;

        String name = first(prod.optString("product_name_de"), prod.optString("product_name"));
        String brands = prod.optString("brands", "").trim();
        p.name = name.isEmpty() ? brands : (brands.isEmpty() ? name : name + " (" + brands + ")");
        if (p.name.isEmpty()) p.name = "Strichcode " + barcode;
        p.ingredientsText = first(prod.optString("ingredients_text_de"), prod.optString("ingredients_text"));

        boolean veganLabel = contains(prod.optJSONArray("labels_tags"), "en:vegan");
        JSONArray analysis = prod.optJSONArray("ingredients_analysis_tags");
        JSONArray critical = new JSONArray();
        JSONArray unsure = new JSONArray();
        collect(prod.optJSONArray("ingredients"), critical, unsure);

        String verdict = null;
        String why;
        if (contains(analysis, "en:non-vegan")) {
            verdict = "nicht_vegan";
            why = "Laut Open Food Facts enthält das Produkt tierische Zutaten.";
        } else if (veganLabel) {
            verdict = "vegan";
            why = "Das Produkt ist in Open Food Facts mit einem Vegan-Siegel eingetragen.";
            unsure = new JSONArray(); // Das Siegel klärt die offenen Zutaten.
        } else if (contains(analysis, "en:vegan") && unsure.length() == 0) {
            verdict = "vegan";
            why = "Laut der automatischen Zutaten-Auswertung von Open Food Facts sind alle Zutaten pflanzlich.";
        } else if (contains(analysis, "en:maybe-vegan") || unsure.length() > 0) {
            why = "Laut Open Food Facts sind einige Zutaten möglicherweise tierisch.";
            p.unclearReason = why;
        } else {
            why = p.ingredientsText.isEmpty()
                    ? "Open Food Facts kennt das Produkt, hat aber keine Zutatenliste."
                    : "Open Food Facts kann die Zutaten nicht sicher einordnen.";
            p.unclearReason = why;
        }
        if (verdict == null) return p;

        JSONObject r = new JSONObject();
        r.put("produkt", p.name);
        r.put("hersteller", brands);
        r.put("hersteller_email", "");
        r.put("verdict", verdict);
        r.put("kritische_zutaten", critical);
        r.put("unsichere_zutaten", unsure);
        r.put("spurenhinweis", "");
        r.put("erkannter_text", p.ingredientsText);
        r.put("erklaerung", why + " Die Daten stammen aus einer offenen Datenbank und können veraltet sein.");
        p.result = r;
        return p;
    }

    /** Geht die (verschachtelte) Zutatenliste durch und sammelt tierische bzw. fragliche Zutaten. */
    private static void collect(JSONArray ingredients, JSONArray critical, JSONArray unsure) throws JSONException {
        if (ingredients == null) return;
        for (int i = 0; i < ingredients.length(); i++) {
            JSONObject ing = ingredients.optJSONObject(i);
            if (ing == null) continue;
            JSONArray sub = ing.optJSONArray("ingredients");
            if (sub != null && sub.length() > 0) {
                collect(sub, critical, unsure);
                continue;
            }
            String name = first(ing.optString("text"), ing.optString("id"));
            String vegan = ing.optString("vegan", "");
            if ("no".equals(vegan)) {
                critical.put(item(name, "tierischen Ursprungs (laut Open Food Facts)"));
            } else if ("maybe".equals(vegan)) {
                unsure.put(item(name, "kann tierisch oder pflanzlich sein"));
            }
        }
    }

    private static JSONObject item(String name, String reason) throws JSONException {
        return new JSONObject().put("zutat", name).put("grund", reason);
    }

    private static boolean contains(JSONArray arr, String value) {
        if (arr == null) return false;
        for (int i = 0; i < arr.length(); i++) {
            if (value.equals(arr.optString(i))) return true;
        }
        return false;
    }

    private static String first(String a, String b) {
        a = a == null ? "" : a.trim();
        return a.isEmpty() ? (b == null ? "" : b.trim()) : a;
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toString(StandardCharsets.UTF_8.name());
    }
}
