package de.netzelch.screenshot;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.provider.Settings;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Updates: Android lässt Apps aus unbekannter Quelle sich nicht selbst installieren, daher lädt
 * der Browser die APK. Vereinfacht wird alles drumherum: Prüfung im Hintergrund, Benachrichtigung,
 * ein Update-Kasten in der App mit direktem Weg zu Play Protect und eine Erinnerung danach.
 */
final class AppUpdate {

    static final String RELEASE = "https://github.com/steffen-png/Netzelch/releases/download/screenshot/";
    static final String APK_URL = RELEASE + "Screenshot.apk";
    static final String KEY_LATEST = "updateLatest";
    static final String KEY_NOTIFIED = "updateNotified";
    static final String KEY_SEEN = "updateSeenVersion";
    static final String EXTRA_SHOW_UPDATE = "showUpdate";
    private static final String CHANNEL = "update";
    private static final int JOB_ID = 2;
    private static final int NOTIFICATION_ID = 2;

    private AppUpdate() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(ShotService.PREFS, Context.MODE_PRIVATE);
    }

    /** Neueste Versionsnummer auf GitHub. Blockiert, nicht im UI-Thread aufrufen. */
    static int fetchLatest(Context c) throws IOException {
        HttpURLConnection con = (HttpURLConnection) new URL(RELEASE + "version.txt").openConnection();
        con.setConnectTimeout(10_000);
        con.setReadTimeout(10_000);
        con.setUseCaches(false);
        try (BufferedReader in = new BufferedReader(new InputStreamReader(con.getInputStream()))) {
            int latest = Integer.parseInt(in.readLine().trim());
            prefs(c).edit().putInt(KEY_LATEST, latest).apply();
            return latest;
        } finally {
            con.disconnect();
        }
    }

    static long installed(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).getLongVersionCode();
        } catch (Exception e) {
            return 0;
        }
    }

    /** Zuletzt bekannte neueste Version (ohne Netz), 0 wenn unbekannt. */
    static int knownLatest(Context c) {
        return prefs(c).getInt(KEY_LATEST, 0);
    }

    /** Lädt die neue Version im Browser; danach die Datei öffnen und „Aktualisieren“ tippen. */
    static void openDownload(Context c) {
        c.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(APK_URL))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    /** Öffnet die Play-Protect-Einstellungen, sonst die Sicherheits-Einstellungen. */
    static void openPlayProtect(Context c) {
        Intent pp = new Intent().setComponent(new ComponentName("com.google.android.gms",
                "com.google.android.gms.security.settings.VerifyAppsSettingsActivity"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            c.startActivity(pp);
        } catch (Exception e) {
            c.startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
    }

    /** Prüft alle 6 Stunden im Hintergrund, sobald Internet da ist. */
    static void schedule(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js.getPendingJob(JOB_ID) != null) return;
        js.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(c, UpdateJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(6 * 3600_000L)
                .build());
    }

    /** Benachrichtigung „neue Version“ – pro Version nur einmal. */
    static void notifyIfNew(Context c, int latest) {
        if (latest <= installed(c) || prefs(c).getInt(KEY_NOTIFIED, 0) >= latest) return;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "App-Updates",
                NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent open = PendingIntent.getActivity(c, 2,
                new Intent(c, MainActivity.class).putExtra(EXTRA_SHOW_UPDATE, true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        nm.notify(NOTIFICATION_ID, new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_shutter)
                .setContentTitle("Screenshot-Knopf 1." + latest + " ist da")
                .setContentText("Tippen, um zu aktualisieren.")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build());
        prefs(c).edit().putInt(KEY_NOTIFIED, latest).apply();
    }

    static void cancelNotification(Context c) {
        c.getSystemService(NotificationManager.class).cancel(NOTIFICATION_ID);
    }
}
