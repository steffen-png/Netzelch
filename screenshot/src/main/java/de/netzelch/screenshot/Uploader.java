package de.netzelch.screenshot;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;

/**
 * Lädt Screenshots über ein Google-Apps-Skript des Nutzers in sein Google Drive.
 * Das Skript läuft im Google-Konto des Nutzers und legt die Bilder im Ordner „Trainingsapp“ ab.
 * Wartende Bilder stehen in den Einstellungen; ein Hintergrundauftrag lädt sie hoch,
 * sobald Internet da ist.
 */
final class Uploader {

    static final String KEY_URL = "driveUrl";
    static final String KEY_TOKEN = "driveToken";
    static final String KEY_AUTO = "driveAuto";
    static final String KEY_PENDING = "drivePending";
    static final String KEY_STATUS = "driveStatus";
    static final String KEY_DELETE = "driveDelete";
    /** Zustand für die Anzeige am Knopf: uploading, waiting, error oder done. */
    static final String KEY_STATE = "driveState";
    static final String KEY_STATE_AT = "driveStateAt";
    private static final int JOB_ID = 1;

    private Uploader() {}

    /** Google hat geantwortet, aber nicht mit der Antwort des Skripts. */
    static final class ScriptException extends Exception {
        ScriptException(String message) {
            super(message);
        }
    }

    /** Ergebnis eines Uploads. */
    static final class Result {
        final boolean ok, retry;
        final String message;

        Result(boolean ok, boolean retry, String message) {
            this.ok = ok;
            this.retry = retry;
            this.message = message;
        }
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(ShotService.PREFS, Context.MODE_PRIVATE);
    }

    static boolean configured(Context c) {
        return !prefs(c).getString(KEY_URL, "").isEmpty();
    }

    /** Geheimer Schlüssel, der App und Skript verbindet. Wird beim ersten Mal erzeugt. */
    static synchronized String token(Context c) {
        String t = prefs(c).getString(KEY_TOKEN, "");
        if (t.isEmpty()) {
            byte[] b = new byte[18];
            new SecureRandom().nextBytes(b);
            t = Base64.getUrlEncoder().withoutPadding().encodeToString(b);
            prefs(c).edit().putString(KEY_TOKEN, t).apply();
        }
        return t;
    }

    /** Neues Bild vormerken (falls automatisch hochladen an ist) und den Auftrag starten. */
    static void enqueue(Context c, Uri uri) {
        SharedPreferences p = prefs(c);
        if (!p.getBoolean(KEY_AUTO, false) || !configured(c)) return;
        add(c, uri);
    }

    /** Bild auf jeden Fall vormerken, z. B. „Bisherige hochladen“. */
    static synchronized void add(Context c, Uri uri) {
        Set<String> pending = new HashSet<>(prefs(c).getStringSet(KEY_PENDING, new HashSet<>()));
        pending.add(uri.toString());
        prefs(c).edit().putStringSet(KEY_PENDING, pending).apply();
        schedule(c);
    }

    static synchronized void remove(Context c, String uri) {
        Set<String> pending = new HashSet<>(prefs(c).getStringSet(KEY_PENDING, new HashSet<>()));
        pending.remove(uri);
        prefs(c).edit().putStringSet(KEY_PENDING, pending).apply();
    }

    static synchronized Set<String> pending(Context c) {
        return new HashSet<>(prefs(c).getStringSet(KEY_PENDING, new HashSet<>()));
    }

    /** Startet den Hintergrundauftrag, falls etwas wartet und er nicht schon läuft. */
    static void schedule(Context c) {
        if (pending(c).isEmpty() || !configured(c)) return;
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js.getPendingJob(JOB_ID) != null) return;
        js.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(c, UploadJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setBackoffCriteria(30_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .build());
    }

    /** Neu starten, z. B. nach geänderter URL, statt die Wartezeit abzuwarten. */
    static void restart(Context c) {
        c.getSystemService(JobScheduler.class).cancel(JOB_ID);
        schedule(c);
    }

    static void state(Context c, String state) {
        prefs(c).edit().putString(KEY_STATE, state)
                .putLong(KEY_STATE_AT, System.currentTimeMillis()).apply();
    }

    static void status(Context c, String text) {
        prefs(c).edit().putString(KEY_STATUS, text).apply();
    }

    /** Prüft URL und Schlüssel. Blockiert, nicht im UI-Thread aufrufen. */
    static Result ping(Context c) {
        try {
            JSONObject r = post(c, "{\"token\":" + JSONObject.quote(token(c)) + ",\"ping\":true}", null, 0);
            return r.optBoolean("ok")
                    ? new Result(true, false, "Verbunden. Ordner in Drive: Trainingsapp")
                    : new Result(false, false, "Skript meldet: " + r.optString("error", "Fehler"));
        } catch (ScriptException e) {
            return new Result(false, false, e.getMessage());
        } catch (IOException e) {
            return new Result(false, true, "Keine Verbindung: " + e.getMessage());
        } catch (Exception e) {
            return new Result(false, false, "Ungültige URL? Sie muss mit https:// beginnen und auf /exec enden.");
        }
    }

    /** Lädt ein Bild hoch. Blockiert. */
    static Result upload(Context c, Uri uri) {
        ContentResolver cr = c.getContentResolver();
        String name = null;
        try (Cursor cur = cr.query(uri, new String[]{MediaStore.Images.Media.DISPLAY_NAME},
                null, null, null)) {
            if (cur != null && cur.moveToFirst()) name = cur.getString(0);
        } catch (Exception ignored) {
        }
        if (name == null) return new Result(true, false, "Bild gelöscht, übersprungen.");

        try (ParcelFileDescriptor fd = cr.openFileDescriptor(uri, "r")) {
            long size = fd.getStatSize();
            String head = "{\"token\":" + JSONObject.quote(token(c))
                    + ",\"name\":" + JSONObject.quote(name)
                    + ",\"mime\":\"image/png\",\"data\":\"";
            try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(
                    ParcelFileDescriptor.dup(fd.getFileDescriptor()))) {
                JSONObject r = post(c, head, in, size);
                if (r.optBoolean("ok")) {
                    return new Result(true, false, "Hochgeladen: " + r.optString("name", name));
                }
                return new Result(false, false, "Skript meldet: " + r.optString("error", "Fehler"));
            }
        } catch (ScriptException e) {
            return new Result(false, false, e.getMessage());
        } catch (IOException e) {
            return new Result(false, true, "Wartet auf Verbindung (" + e.getMessage() + ")");
        } catch (Exception e) {
            return new Result(false, false, "Upload fehlgeschlagen: " + e.getMessage());
        }
    }

    /**
     * Schickt JSON an das Skript: head, dann die Bilddaten als Base64, dann das Ende.
     * Ohne Bild ist head das ganze JSON. Google antwortet mit einer Weiterleitung zur Antwort.
     */
    private static JSONObject post(Context c, String head, InputStream data, long size) throws Exception {
        byte[] start = head.getBytes(StandardCharsets.UTF_8);
        byte[] end = data == null ? new byte[0] : "\"}".getBytes(StandardCharsets.UTF_8);
        long b64 = data == null ? 0 : 4 * ((size + 2) / 3);

        HttpURLConnection con = (HttpURLConnection) new URL(prefs(c).getString(KEY_URL, "")).openConnection();
        con.setInstanceFollowRedirects(false);
        con.setConnectTimeout(20_000);
        con.setReadTimeout(120_000);
        con.setDoOutput(true);
        con.setRequestMethod("POST");
        con.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        con.setFixedLengthStreamingMode(start.length + b64 + end.length);
        try (OutputStream out = con.getOutputStream()) {
            out.write(start);
            if (data != null) {
                // Der Base64-Kodierer schließt seinen Ausgabestrom; der Verbindungsstrom muss offen bleiben.
                OutputStream keepOpen = new FilterOutputStream(out) {
                    @Override
                    public void write(byte[] b, int off, int len) throws IOException {
                        out.write(b, off, len);
                    }

                    @Override
                    public void close() throws IOException {
                        flush();
                    }
                };
                try (OutputStream enc = Base64.getEncoder().wrap(keepOpen)) {
                    byte[] buf = new byte[48 * 1024];
                    int n;
                    while ((n = data.read(buf)) > 0) enc.write(buf, 0, n);
                }
            }
            out.write(end);
        }
        int code = con.getResponseCode();
        String location = con.getHeaderField("Location");
        String body;
        if (code / 100 == 3 && location != null) {
            con.disconnect();
            if (location.contains("accounts.google.com")) throw new ScriptException(LOGIN);
            HttpURLConnection get = (HttpURLConnection) new URL(location).openConnection();
            get.setConnectTimeout(20_000);
            get.setReadTimeout(60_000);
            code = get.getResponseCode();
            body = read(get);
        } else {
            body = read(con);
        }
        try {
            return new JSONObject(body);
        } catch (org.json.JSONException e) {
            throw new ScriptException(explain(code, body));
        }
    }

    private static final String LOGIN = "Google verlangt eine Anmeldung. In Apps Script unter "
            + "„Bereitstellen“ → „Bereitstellungen verwalten“ → ✎ bei „Zugriff“ „Jeder“ wählen "
            + "(nicht „Jeder mit Google-Konto“), Version „Neue Version“, bereitstellen.";

    /** Übersetzt eine HTML-Antwort von Google in einen verständlichen Hinweis. */
    static String explain(int code, String body) {
        String b = body == null ? "" : body;
        if (b.contains("accounts.google.com") || b.contains("ServiceLogin")) return LOGIN;
        // Google lässt anonyme Aufrufe nicht durch: Zugriff steht nicht auf „Jeder“.
        if (code == 401 || code == 403) return "HTTP " + code + ": " + LOGIN;
        if (b.contains("doPost")) {
            return "Im bereitgestellten Skript fehlt doPost. Skript einfügen, speichern und unter "
                    + "„Bereitstellungen verwalten“ eine neue Version bereitstellen.";
        }
        if (b.toLowerCase(java.util.Locale.ROOT).contains("authoriz") || b.contains("Autorisierung")
                || b.contains("Berechtigung")) {
            return "Das Skript hat noch keine Erlaubnis für Drive. Im Editor oben „Ausführen“ "
                    + "tippen und den Zugriff erlauben, dann neu bereitstellen.";
        }
        String text = b.replaceAll("(?s)<(script|style)[^>]*>.*?</\\1>", " ")
                .replaceAll("<[^>]+>", " ").replaceAll("&nbsp;", " ").replaceAll("\\s+", " ").trim();
        if (text.length() > 160) text = text.substring(0, 160) + " …";
        return "Unerwartete Antwort (HTTP " + code + "): " + (text.isEmpty() ? "leer" : text);
    }

    private static String read(HttpURLConnection con) throws IOException {
        try (InputStream in = con.getResponseCode() < 400 ? con.getInputStream() : con.getErrorStream()) {
            if (in == null) throw new IOException("HTTP " + con.getResponseCode());
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bytes.write(buf, 0, n);
            return bytes.toString("UTF-8");
        } finally {
            con.disconnect();
        }
    }

    /** Das Skript, das der Nutzer in sein Google-Konto einfügt. */
    static String script(Context c) {
        return "// Screenshot-Knopf → Google Drive\n"
                + "// Legt hochgeladene Screenshots im Drive-Ordner FOLDER ab.\n"
                + "const TOKEN = '" + token(c) + "';\n"
                + "const FOLDER = 'Trainingsapp';\n"
                + "\n"
                + "function doPost(e) {\n"
                + "  const req = JSON.parse(e.postData.contents);\n"
                + "  if (req.token !== TOKEN) return reply({ ok: false, error: 'Falscher Schlüssel' });\n"
                + "  const dir = folder();\n"
                + "  if (req.ping) return reply({ ok: true });\n"
                + "  const name = freeName(dir, req.name);\n"
                + "  const blob = Utilities.newBlob(Utilities.base64Decode(req.data), req.mime, name);\n"
                + "  dir.createFile(blob);\n"
                + "  return reply({ ok: true, name: name });\n"
                + "}\n"
                + "\n"
                + "// Zum Testen im Browser: Die URL zeigt dann diesen Text.\n"
                + "function doGet() {\n"
                + "  return ContentService.createTextOutput('Screenshot-Knopf: Skript läuft.');\n"
                + "}\n"
                + "\n"
                + "function folder() {\n"
                + "  const it = DriveApp.getFoldersByName(FOLDER);\n"
                + "  return it.hasNext() ? it.next() : DriveApp.createFolder(FOLDER);\n"
                + "}\n"
                + "\n"
                + "// Gibt es den Namen schon, wird „ (2)“, „ (3)“ … angehängt.\n"
                + "function freeName(dir, name) {\n"
                + "  const dot = name.lastIndexOf('.');\n"
                + "  const base = dot > 0 ? name.slice(0, dot) : name;\n"
                + "  const ext = dot > 0 ? name.slice(dot) : '';\n"
                + "  let candidate = name;\n"
                + "  for (let i = 2; dir.getFilesByName(candidate).hasNext(); i++) {\n"
                + "    candidate = base + ' (' + i + ')' + ext;\n"
                + "  }\n"
                + "  return candidate;\n"
                + "}\n"
                + "\n"
                + "function reply(o) {\n"
                + "  return ContentService.createTextOutput(JSON.stringify(o))\n"
                + "      .setMimeType(ContentService.MimeType.JSON);\n"
                + "}\n";
    }
}
