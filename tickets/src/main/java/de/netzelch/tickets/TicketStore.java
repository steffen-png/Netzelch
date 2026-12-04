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
