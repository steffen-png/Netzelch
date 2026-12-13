package de.netzelch.screenshot;

import android.app.job.JobParameters;
import android.app.job.JobService;

/** Hintergrundprüfung auf eine neue Version (alle 6 Stunden). */
public class UpdateJob extends JobService {

    @Override
    public boolean onStartJob(JobParameters params) {
        new Thread(() -> {
            try {
                AppUpdate.notifyIfNew(this, AppUpdate.fetchLatest(this));
            } catch (Exception ignored) {
                // Ohne Internet: beim nächsten Mal.
            }
            jobFinished(params, false);
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return false;
    }
}
