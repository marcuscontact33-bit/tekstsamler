package dk.tekstsamler;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Environment;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.MediaStore;

import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Kører gennemgangen i baggrunden, så den fortsætter når skærmen slukker. */
public class CrawlService extends Service {

    public static final String EXTRA_URL = "url";
    public static final String EXTRA_MAX = "max";
    public static final String EXTRA_DELAY = "delay";
    public static final String EXTRA_KEEP_MENUS = "keepMenus";
    public static final String DOCX_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    private static final String CHANNEL = "crawl";
    private static final int NOTIF_ID = 1;
    private static final int DONE_ID = 2;

    private PowerManager.WakeLock wakeLock;
    private long lastNotify;

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        createChannel();
        startForeground(NOTIF_ID, notification("Starter …", 0, 0, true),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);

        if (thread != null && thread.isAlive()) return START_NOT_STICKY; // kører allerede
        if (intent == null) {
            CrawlState.running = false;
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        final String url = intent.getStringExtra(EXTRA_URL);
        final int max = intent.getIntExtra(EXTRA_MAX, 1000);
        final long delay = intent.getLongExtra(EXTRA_DELAY, 500);
        final boolean keepMenus = intent.getBooleanExtra(EXTRA_KEEP_MENUS, false);

        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Tekstsamler:crawl");
        wakeLock.acquire(6 * 60 * 60 * 1000L);

        thread = new Thread(() -> run(url, max, delay, keepMenus), "crawler");
        thread.start();
        return START_NOT_STICKY;
    }

    private Thread thread;

    private void run(String url, int max, long delay, boolean keepMenus) {
        Crawler.Result result = null;
        try {
            CrawlState.log("Henter " + url);
            result = new Crawler(max, delay, keepMenus).crawl(url, new Crawler.Listener() {
                @Override public void onPage(int n, Crawler.Page p) {
                    CrawlState.count = n;
                    CrawlState.status = "Side " + n + " af højst " + max;
                    CrawlState.log("[" + n + "] " + p.title);
                    long now = SystemClock.elapsedRealtime();
                    if (now - lastNotify > 1000) {
                        lastNotify = now;
                        notifyManager().notify(NOTIF_ID, notification(n + " sider hentet", n, max, false));
                    }
                }
                @Override public void onLog(String m) { CrawlState.log(m); }
                @Override public boolean isCancelled() { return CrawlState.cancelRequested; }
            });
        } catch (Throwable e) {
            CrawlState.status = "Fejl: " + e.getMessage();
            CrawlState.log("Fejl: " + e);
        }

        if (result != null && !result.pages.isEmpty()) {
            try {
                CrawlState.status = "Gemmer dokument …";
                save(result);
                String msg = result.pages.size() + " sider gemt i Overførsler/Tekstsamler/" + CrawlState.resultName;
                if (CrawlState.cancelRequested) msg = "Stoppet – " + msg;
                else if (result.notFetched > 0) msg += " (grænsen på " + max + " sider blev nået)";
                CrawlState.status = msg;
                CrawlState.log(msg);
                doneNotification(msg);
            } catch (Throwable e) {
                CrawlState.status = "Kunne ikke gemme: " + e.getMessage();
                CrawlState.log("Kunne ikke gemme: " + e);
            }
        } else if (result != null) {
            CrawlState.status = "Ingen sider med tekst blev fundet.";
        }

        CrawlState.running = false;
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void save(Crawler.Result result) throws Exception {
        String host = Crawler.siteKey(result.startUrl).replace(':', '_');
        String name = "tekst_" + host + "_" + new SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.ROOT).format(new Date()) + ".docx";
        ContentResolver cr = getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.Downloads.DISPLAY_NAME, name);
        v.put(MediaStore.Downloads.MIME_TYPE, DOCX_MIME);
        v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Tekstsamler");
        v.put(MediaStore.Downloads.IS_PENDING, 1);
        Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (uri == null) throw new IllegalStateException("Kunne ikke oprette fil i Overførsler");
        try (OutputStream os = cr.openOutputStream(uri)) {
            DocxWriter.write(os, result.startUrl, result.pages);
        }
        v.clear();
        v.put(MediaStore.Downloads.IS_PENDING, 0);
        cr.update(uri, v, null, null);
        CrawlState.resultUri = uri;
        CrawlState.resultName = name;
    }

    /** Android 15 stopper datasynk-tjenester efter 6 timer – vi gemmer det hentede. */
    @Override
    public void onTimeout(int startId, int fgsType) {
        CrawlState.cancelRequested = true;
    }

    // ---------------------------------------------------------------- notifikationer

    private NotificationManager notifyManager() {
        return (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
    }

    private void createChannel() {
        NotificationChannel ch = new NotificationChannel(CHANNEL, "Hentning af tekst", NotificationManager.IMPORTANCE_LOW);
        notifyManager().createNotificationChannel(ch);
    }

    private PendingIntent openApp() {
        Intent i = new Intent(this, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification notification(String text, int progress, int max, boolean indeterminate) {
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("Tekstsamler henter sider")
                .setContentText(text)
                .setProgress(max, progress, indeterminate)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openApp())
                .build();
    }

    private void doneNotification(String text) {
        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Tekstsamler er færdig")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(openApp())
                .build();
        notifyManager().notify(DONE_ID, n);
    }
}
