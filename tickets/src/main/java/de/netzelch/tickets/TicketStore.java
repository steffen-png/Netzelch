package de.netzelch.tickets;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Speichert die Tickets im privaten App-Speicher: tickets/index.json und je Ticket
 * ein Ordner mit den Seitenbildern. Nichts liegt im Netz, alles geht offline.
 */
final class TicketStore {

    private final File root;
    private final File index;

    TicketStore(Context context) {
        root = new File(context.getFilesDir(), "tickets");
        //noinspection ResultOfMethodCallIgnored
        root.mkdirs();
        index = new File(root, "index.json");
    }

    File dir(String id) {
        return new File(root, id);
    }

    /** Alle Tickets, nach Datum sortiert. */
    synchronized List<Ticket> load() {
        List<Ticket> list = new ArrayList<>();
        if (!index.exists()) return list;
        try (InputStream in = new FileInputStream(index)) {
            byte[] data = readAll(in);
            JSONArray a = new JSONArray(new String(data, StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) {
                try {
                    list.add(Ticket.fromJson(a.getJSONObject(i)));
                } catch (JSONException | RuntimeException ignored) {
                    // Ein beschädigter Eintrag soll die anderen nicht verschwinden lassen.
                }
            }
        } catch (IOException | JSONException ignored) {
            // Liste bleibt leer.
        }
        sort(list);
        return list;
    }

    synchronized Ticket get(String id) {
        for (Ticket t : load()) {
            if (t.id.equals(id)) return t;
        }
        return null;
    }

    synchronized void put(Ticket ticket) throws IOException {
        List<Ticket> list = load();
        list.removeIf(t -> t.id.equals(ticket.id));
        list.add(ticket);
        save(list);
    }

    synchronized void delete(String id) throws IOException {
        List<Ticket> list = load();
        list.removeIf(t -> t.id.equals(id));
        save(list);
        deleteRecursive(dir(id));
    }

    /** Ergebnis von {@link #merge}: neu hinzugekommene und schon vorhandene Codes. */
    static final class MergeResult {
        int added, duplicates;
        boolean nothingNew;
    }

    /**
     * Hängt {@code source} an {@code target} an: Seitenbilder werden in den Ordner des Ziels
     * verschoben, Codes kommen hinten dazu. Codes, die das Ziel schon hat, werden übersprungen.
     * Bringt die Quelle gar nichts Neues (dasselbe Ticket noch einmal), wird sie nur verworfen.
     * Danach ist {@code source} gelöscht und {@code target} gespeichert.
     */
    synchronized MergeResult merge(Ticket target, Ticket source) throws IOException {
        MergeResult r = new MergeResult();
        java.util.Set<String> known = new HashSet<>();
        for (Ticket.Code c : target.codes) known.add(codeKey(c));
        for (Ticket.Code c : source.codes) {
            if (known.contains(codeKey(c))) r.duplicates++;
            else r.added++;
        }
        r.nothingNew = !source.codes.isEmpty() && r.added == 0;

        if (!r.nothingNew) {
            File from = dir(source.id), to = dir(target.id);
            int[] newIndex = new int[source.pages.size()];
            for (int i = 0; i < source.pages.size(); i++) {
                String name = source.pages.get(i);
                String ext = name.substring(name.lastIndexOf('.'));
                int n = target.pages.size();
                String fresh;
                do {
                    fresh = "page" + n++ + ext;
                } while (new File(to, fresh).exists());
                if (!new File(from, name).renameTo(new File(to, fresh))) {
                    throw new IOException("Seite konnte nicht übernommen werden.");
                }
                newIndex[i] = target.pages.size();
                target.pages.add(fresh);
            }
            for (Ticket.Code c : source.codes) {
                if (!known.add(codeKey(c))) continue;
                c.page = newIndex[c.page];
                target.codes.add(c);
            }
            if (target.thumb.isEmpty() && !source.thumb.isEmpty()
                    && new File(from, source.thumb).renameTo(new File(to, "thumb.png"))) {
                target.thumb = "thumb.png";
            }
            if (target.title.isEmpty()) target.title = source.title;
            if (target.time.isEmpty()) target.time = source.time;
            if (source.endDate != null && source.endDate.isAfter(target.lastDay())) target.endDate = source.endDate;
        }
        put(target);
        delete(source.id);
        return r;
    }

    private static String codeKey(Ticket.Code c) {
        return c.format + "\u0000" + (c.content != null ? c.content : c.text);
    }

    /**
     * Gleiche Veranstaltung? Namen werden vereinfacht verglichen (Groß-/Kleinschreibung,
     * Umlaute, Satzzeichen); es reicht, wenn einer im anderen steckt oder die Hälfte der Wörter passt.
     */
    static boolean sameEvent(String a, String b) {
        String x = normalize(a), y = normalize(b);
        if (x.isEmpty() || y.isEmpty()) return false;
        if (x.equals(y) || x.contains(y) || y.contains(x)) return true;
        Set<String> wx = words(x), wy = words(y);
        if (wx.isEmpty() || wy.isEmpty()) return false;
        int common = 0;
        for (String w : wx) if (wy.contains(w)) common++;
        return common * 2 >= Math.min(wx.size(), wy.size());
    }

    private static String normalize(String s) {
        if (s == null) return "";
        String t = s.toLowerCase(java.util.Locale.GERMANY)
                .replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss");
        return t.replaceAll("[^a-z0-9]+", " ").trim();
    }

    private static Set<String> words(String s) {
        Set<String> out = new HashSet<>();
        // Füllwörter zählen nicht, sonst wäre „Ticket für X“ gleich „Ticket für Y“.
        Set<String> filler = new HashSet<>(java.util.Arrays.asList(
                "ticket", "tickets", "eintrittskarte", "karte", "der", "die", "das", "und", "the", "and",
                "fuer", "for", "mit", "von", "im", "in", "am", "an", "e", "eticket", "pdf"));
        for (String w : s.split(" ")) {
            if (w.length() >= 2 && !filler.contains(w)) out.add(w);
        }
        return out;
    }

    /** Andere gespeicherte Tickets mit demselben ersten Tag. */
    synchronized List<Ticket> sameDay(Ticket t) {
        List<Ticket> out = new ArrayList<>();
        for (Ticket o : load()) {
            if (!o.id.equals(t.id) && o.date.equals(t.date)) out.add(o);
        }
        return out;
    }

    /**
     * Fasst gespeicherte Tickets zusammen, die am selben Tag stattfinden und gleich heißen
     * (z. B. aus einer älteren App-Version, als jedes Ticket einzeln gespeichert wurde).
     */
    synchronized int mergeExisting() {
        int merged = 0;
        boolean again = true;
        while (again) {
            again = false;
            List<Ticket> list = load();
            outer:
            for (int i = 0; i < list.size(); i++) {
                for (int j = i + 1; j < list.size(); j++) {
                    Ticket a = list.get(i), b = list.get(j);
                    if (a.date.equals(b.date) && sameEvent(a.title, b.title)) {
                        try {
                            merge(a, b);
                            merged++;
                            again = true;
                        } catch (IOException ignored) {
                            // dann bleiben sie eben getrennt
                        }
                        break outer;
                    }
                }
            }
        }
        return merged;
    }

    /** Löscht abgelaufene Tickets samt Bildern. Gibt die Anzahl zurück. */
    synchronized int removeExpired() {
        LocalDateTime now = LocalDateTime.now();
        List<Ticket> list = load();
        List<Ticket> keep = new ArrayList<>();
        int removed = 0;
        for (Ticket t : list) {
            if (t.isExpired(now)) {
                deleteRecursive(dir(t.id));
                removed++;
            } else {
                keep.add(t);
            }
        }
        if (removed > 0) {
            try {
                save(keep);
            } catch (IOException ignored) {
                // Beim nächsten Start erneut versuchen.
            }
        }
        return removed;
    }

    /** Entfernt Ordner ohne Eintrag, z. B. von abgebrochenen Importen. */
    synchronized void removeOrphans() {
        Set<String> ids = new HashSet<>();
        for (Ticket t : load()) ids.add(t.id);
        File[] files = root.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.isDirectory() && !ids.contains(f.getName())) deleteRecursive(f);
        }
    }

    private void save(List<Ticket> list) throws IOException {
        sort(list);
        JSONArray a = new JSONArray();
        try {
            for (Ticket t : list) a.put(t.toJson());
        } catch (JSONException e) {
            throw new IOException(e);
        }
        // Erst in eine Hilfsdatei schreiben, dann umbenennen: so geht nie alles verloren.
        File tmp = new File(root, "index.json.tmp");
        try (OutputStream out = new FileOutputStream(tmp)) {
            out.write(a.toString().getBytes(StandardCharsets.UTF_8));
            out.flush();
            ((FileOutputStream) out).getFD().sync();
        }
        if (!tmp.renameTo(index)) throw new IOException("Konnte Ticketliste nicht speichern");
    }

    static void sort(List<Ticket> list) {
        list.sort(Comparator.<Ticket, java.time.LocalDate>comparing(t -> t.date)
                .thenComparing(t -> t.time.isEmpty() ? "99:99" : t.time)
                .thenComparingLong(t -> t.created));
    }

    static void deleteRecursive(File f) {
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) deleteRecursive(c);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    static byte[] readAll(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[16 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }
}
