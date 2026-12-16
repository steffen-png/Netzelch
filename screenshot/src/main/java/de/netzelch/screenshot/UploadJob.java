package de.netzelch.screenshot;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.net.Uri;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Set;

/** Hintergrundauftrag: lädt alle wartenden Screenshots hoch, sobald Internet da ist. */
public class UploadJob extends JobService {

    private volatile boolean stopped;

    @Override
    public boolean onStartJob(JobParameters params) {
        stopped = false;
        new Thread(() -> {
            boolean retry = false;
            String time = new SimpleDateFormat("HH:mm", Locale.GERMANY).format(new Date());
            // Neue Bilder, die währenddessen dazukommen, werden gleich mit erledigt.
            while (!stopped) {
                // Läuft gerade eine Aufnahme, später weitermachen (die Aufnahme startet uns neu).
                if (Uploader.paused) break;
                Set<String> pending = Uploader.pending(this);
                if (pending.isEmpty()) break;
                String uri = pending.iterator().next();
                Uploader.state(this, "uploading");
                Uploader.Result r = Uploader.upload(this, Uri.parse(uri));
                Uploader.status(this, time + " " + r.message);
                if (r.ok) {
                    Uploader.remove(this, uri);
                    // Liegt das Bild sicher in Drive, wird es auf dem Handy gelöscht.
                    if (Uploader.prefs(this).getBoolean(Uploader.KEY_DELETE, true)) {
                        try {
                            getContentResolver().delete(Uri.parse(uri), null, null);
                        } catch (RuntimeException ignored) {
                        }
                    }
                } else {
                    // Netzfehler: später erneut. Andere Fehler (z. B. falscher Schlüssel): auch
                    // später erneut, damit nach dem Beheben nichts verloren geht.
                    retry = true;
                    Uploader.state(this, r.retry ? "waiting" : "error");
                    break;
                }
            }
            if (!retry && !stopped && Uploader.pending(this).isEmpty()) Uploader.state(this, "done");
            jobFinished(params, retry);
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        stopped = true;
        return true;
    }
}
