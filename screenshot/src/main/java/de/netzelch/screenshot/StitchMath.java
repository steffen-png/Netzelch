package de.netzelch.screenshot;

/**
 * Rechenkern für lange Screenshots, ohne Android-Abhängigkeiten (am PC testbar).
 *
 * Jede Bildschirmzeile wird zu einer kurzen Signatur (Helligkeit in {@link #COLS} Spalten).
 * Daraus ergibt sich, um wie viele Zeilen der Inhalt zwischen zwei Aufnahmen nach oben
 * gewandert ist, und wie hoch die oben fest stehenden Elemente sind (Statusleiste,
 * schwebende Knöpfe). Unten fest klebende Leisten stören nicht, weil zum Vergleich nur
 * der mittlere Bereich dient und jede neuere Aufnahme die ältere überdeckt.
 */
final class StitchMath {

    static final int COLS = 64;

    /** Bereich, der zum Vergleichen benutzt wird (Anteil der Bildhöhe). */
    private static final double SAFE_TOP = 0.15, SAFE_BOTTOM = 0.72;
    /** Mittlere Helligkeitsabweichung pro Spalte, bis zu der zwei Zeilen gleich sind. */
    private static final int ROW_TOLERANCE = 8;
    /** Zeilen mit weniger Kontrast gelten als leerer Hintergrund. */
    private static final int MIN_CONTRAST = 12;

    private StitchMath() {}

    /** Signatur aller Zeilen. Der rechte Rand (Scrollbalken) wird ignoriert. */
    static int[] signature(int[] argb, int w, int h) {
        int usable = (int) (w * 0.96);
        int[] sig = new int[h * COLS];
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int c = 0; c < COLS; c++) {
                int x0 = c * usable / COLS, x1 = (c + 1) * usable / COLS;
                int sum = 0;
                for (int x = x0; x < x1; x++) {
                    int p = argb[row + x];
                    sum += (((p >> 16) & 0xFF) * 77 + ((p >> 8) & 0xFF) * 150 + (p & 0xFF) * 29) >> 8;
                }
                sig[y * COLS + c] = sum / Math.max(1, x1 - x0);
            }
        }
        return sig;
    }

    static boolean informative(int[] s, int y) {
        int min = 255, max = 0;
        for (int c = 0; c < COLS; c++) {
            int v = s[y * COLS + c];
            if (v < min) min = v;
            if (v > max) max = v;
        }
        return max - min >= MIN_CONTRAST;
    }

    static boolean rowsMatch(int[] a, int ya, int[] b, int yb) {
        int limit = ROW_TOLERANCE * COLS, sum = 0;
        int ia = ya * COLS, ib = yb * COLS;
        for (int c = 0; c < COLS; c++) {
            sum += Math.abs(a[ia + c] - b[ib + c]);
            if (sum > limit) return false;
        }
        return true;
    }

    /** Anteil übereinstimmender Inhaltszeilen bei Verschiebung d, oder -1 bei zu wenig Daten. */
    static double score(int[] a, int[] b, int h, int d) {
        int top = (int) (h * SAFE_TOP), bottom = (int) (h * SAFE_BOTTOM);
        int count = 0, match = 0;
        for (int y = top; y + d < bottom; y++) {
            if (!informative(b, y) && !informative(a, y + d)) continue;
            count++;
            if (rowsMatch(a, y + d, b, y)) match++;
        }
        return count < Math.max(30, h / 60) ? -1 : (double) match / count;
    }

    /**
     * Um wie viele Zeilen der Inhalt von a nach b nach oben gewandert ist.
     * 0 = nichts hat sich bewegt (Seitenende), -1 = keine sichere Übereinstimmung.
     */
    static int findShift(int[] a, int[] b, int h) {
        double still = score(a, b, h, 0);
        if (still >= 0.95) return 0;
        int maxShift = (int) (h * (SAFE_BOTTOM - SAFE_TOP)) - Math.max(30, h / 60);
        int best = -1;
        double bestScore = 0;
        for (int d = 1; d <= maxShift; d++) {
            double s = score(a, b, h, d);
            if (s > bestScore + 1e-9) {
                bestScore = s;
                best = d;
            }
        }
        // Ein laufendes Video verändert das Bild, auch wenn nichts gescrollt hat: Passt
        // „keine Bewegung“ mindestens so gut wie jede Verschiebung, gilt es als Stillstand.
        if (still >= 0.6 && still + 0.05 >= bestScore) return 0;
        return bestScore >= 0.7 ? best : -1;
    }

    /**
     * Höhe der oben fest stehenden Elemente in b (Statusleiste, schwebende Knöpfe).
     * Eine Zeile gehört dazu, wenn sie nicht zum verschobenen Inhalt von a passt, die
     * abweichenden Stellen aber in a an derselben Bildschirmposition genauso aussehen.
     * So stören leicht versetzt gezeichnete Textkanten nicht.
     */
    static int fixedTop(int[] a, int[] b, int h, int d) {
        int limit = Math.min((int) (h * 0.3), (int) (h * SAFE_BOTTOM) - d);
        int last = -1;
        for (int y = 0; y < limit; y++) {
            int differ = 0, fixed = 0;
            for (int c = 0; c < COLS; c++) {
                int v = b[y * COLS + c];
                if (Math.abs(v - a[(y + d) * COLS + c]) > 2 * ROW_TOLERANCE) {
                    differ++;
                    if (Math.abs(v - a[y * COLS + c]) <= ROW_TOLERANCE) fixed++;
                }
            }
            if (differ >= 2 && fixed * 10 >= differ * 6) last = y;
        }
        return Math.min(last + 1 + h / 200, h - d);
    }

    /**
     * Oberkante der unten fest klebenden Leiste in b (z. B. „Übungen“ und „Start“):
     * die Zeilen ganz unten, die in a und b an derselben Stelle gleich aussehen.
     * Leere Zeilen über der Leiste zählen nicht dazu.
     */
    static int fixedBottom(int[] a, int[] b, int h) {
        int y = h;
        while (y > h / 2 && rowsMatch(a, y - 1, b, y - 1)) y--;
        while (y < h && !informative(b, y)) y++;
        return y;
    }

    /** Höhe der Vorlage für die klebende Leiste: nur deren oberer Rand mit der Überschrift. */
    static int footerTemplateRows(int h) {
        return Math.max(20, h / 24);
    }

    /** Signaturzeilen [from, to) als Vorlage, z. B. den Anfang der klebenden Leiste. */
    static int[] rows(int[] sig, int from, int to) {
        int[] out = new int[(to - from) * COLS];
        System.arraycopy(sig, from * COLS, out, 0, out.length);
        return out;
    }

    /**
     * Sucht die Vorlage in b zwischen den Zeilen from und to.
     * Liefert die Zeile, an der sie beginnt, oder -1.
     */
    static int find(int[] template, int[] b, int from, int to) {
        int n = template.length / COLS;
        int best = -1;
        double bestScore = 0.8;
        for (int y = Math.max(0, from); y < to; y++) {
            int match = 0;
            for (int r = 0; r < n; r++) {
                if (rowsMatch(template, r, b, y + r)) match++;
            }
            double score = (double) match / n;
            if (score > bestScore) {
                bestScore = score;
                best = y;
            }
        }
        return best;
    }

    /**
     * Oberkante des farbigen Felds, in dem eine Überschrift steht (z. B. „Übungen“).
     * Von knapp über der Überschrift nach oben, solange die Zeilen wie der Feldhintergrund
     * aussehen; dann noch etwas Abstand für die abgerundeten Ecken.
     *
     * @param titleTop Oberkante der Überschrift auf dem Bildschirm
     * @param titleHeight Höhe ihres Textfelds; ist es sehr hoch, ist es schon das ganze Feld
     */
    static int panelTop(int[] sig, int h, int titleTop, int titleHeight) {
        if (titleHeight > h / 10) return Math.max(0, titleTop);
        int ref = titleTop - h / 80;
        int fallback = Math.max(0, titleTop - h / 25);
        if (ref <= 0) return fallback;
        int limit = Math.max(0, titleTop - h / 12);
        int y = ref;
        while (y - 1 >= limit && rowsMatch(sig, y - 1, sig, ref)) y--;
        if (y <= limit) return fallback;
        return Math.max(0, y - h / 50);
    }

    /**
     * Oberkante eines farbigen Felds (z. B. „Übungen“, blau oder lila), das am linken Rand
     * ohne Unterbrechung bis in den unteren Bildschirmbereich reicht. Die Seite selbst ist dort
     * dunkelgrau oder schwarz. Liefert -1, wenn unten kein farbiger Rand ist.
     */
    static int coloredPanelTop(int[] argb, int w, int h) {
        int start = -1;
        for (int y = (int) (h * 0.96); y >= (int) (h * 0.75); y--) {
            if (coloredEdge(argb, w, y)) {
                start = y;
                break;
            }
        }
        if (start < 0) return -1;
        int y = start;
        while (y - 1 >= 0 && coloredEdge(argb, w, y - 1)) y--;
        return y;
    }

    /** Ist der linke Rand dieser Zeile deutlich farbig (nicht grau/schwarz)? */
    static boolean coloredEdge(int[] argb, int w, int y) {
        int x0 = Math.max(1, w / 120), x1 = Math.max(x0 + 1, w / 50);
        int r = 0, g = 0, b = 0, n = 0;
        for (int x = x0; x < x1; x++) {
            int p = argb[y * w + x];
            r += (p >> 16) & 0xFF;
            g += (p >> 8) & 0xFF;
            b += p & 0xFF;
            n++;
        }
        r /= n;
        g /= n;
        b /= n;
        int max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
        return max - min >= 35 && max >= 60;
    }

    /**
     * Oberkante des aufgeklappten Abschnitts (Kernwerk): ein Feld über die volle Breite, etwas
     * heller als der schwarze Hintergrund. Die Karten darüber sind zwar auch heller, haben aber
     * links und rechts schwarzen Rand. Gesucht wird die erste Zeile y, ab der die Mitte 30 Zeilen
     * lang hell ist und beide Ränder (wegen der runden Ecken etwas tiefer geprüft) ebenfalls.
     *
     * @param left  Pixel der Spalte x = 12 (eine pro Zeile)
     * @param mid   Pixel der Spalte x = Breite/2
     * @param right Pixel der Spalte x = Breite − 12
     * @param scale Pixeldichte relativ zu 1080 px Breite (für Ecken und Abstände)
     * @return Schnittzeile (y − 8 px) oder -1, wenn kein solcher Abschnitt da ist
     */
    static int sectionTop(int[] left, int[] mid, int[] right, int h, double scale) {
        int run = Math.max(10, (int) Math.round(30 * scale));
        int corner = Math.max(6, (int) Math.round(20 * scale));
        int margin = (int) Math.round(8 * scale);
        for (int y = 0; y + corner + run < h; y++) {
            boolean ok = true;
            for (int k = 0; k < run && ok; k++) {
                ok = luma(mid[y + k]) > 12
                        && luma(left[y + corner + k]) > 12 && luma(right[y + corner + k]) > 12;
            }
            if (ok) {
                // Bis zur Oberkante des Felds zurückgehen, aber nur über die Höhe der runden
                // Ecken: Sonst könnte eine direkt anschließende Karte mitgenommen werden.
                int limit = Math.max(0, y - 2 * corner);
                while (y > limit && luma(mid[y - 1]) > 12) y--;
                return Math.max(0, y - margin);
            }
        }
        return -1;
    }

    /**
     * Übermalt den Scrollbalken am rechten Rand mit der Farbe links daneben,
     * damit er im langen Bild nicht als Striche auftaucht.
     */
    static void eraseScrollbar(int[] argb, int w, int h) {
        int band = Math.max(4, w / 40);
        int ref = w - band - 3;
        int minRun = h / 20;
        for (int x = w - band; x < w; x++) {
            int run = 0;
            for (int y = 0; y <= h; y++) {
                boolean thumb = y < h && luma(argb[y * w + x]) >= 90
                        && luma(argb[y * w + x]) - luma(argb[y * w + ref]) >= 30;
                if (thumb) {
                    run++;
                } else {
                    if (run >= minRun) {
                        for (int yy = y - run; yy < y; yy++) argb[yy * w + x] = argb[yy * w + ref];
                    }
                    run = 0;
                }
            }
        }
    }

    private static int luma(int p) {
        return (((p >> 16) & 0xFF) * 77 + ((p >> 8) & 0xFF) * 150 + (p & 0xFF) * 29) >> 8;
    }
}
