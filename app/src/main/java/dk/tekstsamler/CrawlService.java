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
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.MediaStore;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Kører gennemgangen i baggrunden, så den fortsætter når skærmen slukker.
 * Henter hvert website for sig og lægger ét Word-dokument pr. website i en zip-fil.
 */
public class CrawlService extends Service {

    public static final String EXTRA_URLS = "urls";
    public static final String EXTRA_NAME = "name";
    public static final String EXTRA_MAX = "max";
    public static final String EXTRA_DELAY = "delay";
    public static final String EXTRA_KEEP_MENUS = "keepMenus";
    public static final String EXTRA_COUNT_WORDS = "countWords";
    public static final String EXTRA_SKIP_STOP = "skipStop";
    public static final String EXTRA_SPLIT_TEMPLATE = "splitTemplate";
    public static final String ZIP_MIME = "application/zip";

    private static final String CHANNEL = "crawl";
    private static final int NOTIF_ID = 1;
    private static final int DONE_ID = 2;

    private PowerManager.WakeLock wakeLock;
    private Thread thread;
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
        final ArrayList<String> urls = intent.getStringArrayListExtra(EXTRA_URLS);
        final String name = intent.getStringExtra(EXTRA_NAME);
        final int max = intent.getIntExtra(EXTRA_MAX, 1000);
        final long delay = intent.getLongExtra(EXTRA_DELAY, 500);
        final boolean keepMenus = intent.getBooleanExtra(EXTRA_KEEP_MENUS, false);
        final boolean countWords = intent.getBooleanExtra(EXTRA_COUNT_WORDS, true);
        final boolean skipStop = intent.getBooleanExtra(EXTRA_SKIP_STOP, true);
        final boolean splitTemplate = intent.getBooleanExtra(EXTRA_SPLIT_TEMPLATE, true);

        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Tekstsamler:crawl");
        wakeLock.acquire(6 * 60 * 60 * 1000L);

        thread = new Thread(() -> run(urls == null ? new ArrayList<>() : urls, name, max, delay, keepMenus, countWords, skipStop, splitTemplate), "crawler");
        thread.start();
        return START_NOT_STICKY;
    }

    private void run(ArrayList<String> urls, String fileName, int max, long delay, boolean keepMenus,
                     boolean countWords, boolean skipStop, boolean splitTemplate) {
        WordCounter allWords = new WordCounter();
        ContentResolver cr = getContentResolver();
        Uri uri = null;
        int docs = 0, totalPages = 0;
        StringBuilder summary = new StringBuilder();
        summary.append("Tekstsamling hentet ")
               .append(new SimpleDateFormat("dd-MM-yyyy HH:mm", Locale.ROOT).format(new Date()))
               .append("\nHøjst ").append(max).append(" sider pr. website\n\n");

        try {
            uri = createDownload(cr, fileName);
            try (OutputStream os = cr.openOutputStream(uri);
                 ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(os))) {

                Set<String> usedNames = new HashSet<>();
                for (int s = 0; s < urls.size(); s++) {
                    String url = urls.get(s);
                    if (CrawlState.cancelRequested) {
                        summary.append("–  ").append(url).append(": ikke hentet (stoppet)\n");
                        continue;
                    }
                    CrawlState.siteIndex = s + 1;
                    CrawlState.count = 0;
                    CrawlState.status = "Website " + (s + 1) + " af " + urls.size() + ": " + url;
                    CrawlState.log("=== Website " + (s + 1) + " af " + urls.size() + ": " + url);
                    lastNotify = 0;
                    final int siteNo = s + 1;
                    try {
                        Crawler.Result r = new Crawler(max, delay, keepMenus).crawl(url, listener(siteNo, urls.size(), max));
                        if (r.pages.isEmpty()) {
                            summary.append("–  ").append(url).append(": ingen tekst fundet\n");
                            CrawlState.log("Ingen tekst fundet på " + url);
                            continue;
                        }
                        String base = uniqueName(safeName(Crawler.siteKey(r.startUrl)), usedNames);
                        String entry = base + ".docx";
                        TemplateSplitter.Result tpl = splitTemplate ? TemplateSplitter.split(r.pages) : null;
                        java.util.List<Crawler.Page> pages = tpl != null ? tpl.pages : r.pages;
                        if (tpl != null) {
                            CrawlState.log("Skabelon: " + tpl.template.size() + " tekstblokke går igen på mindst "
                                    + tpl.threshold + " sider (ca. " + tpl.templatePercent() + " % af teksten)");
                        }
                        WordCounter words = null;
                        if (countWords) {
                            words = new WordCounter();
                            words.addPages(pages);
                            allWords.addAll(words);
                        }
                        ByteArrayOutputStream doc = new ByteArrayOutputStream();
                        DocxWriter.write(doc, r.startUrl, pages, words, skipStop, tpl);
                        zip.putNextEntry(new ZipEntry(entry));
                        doc.writeTo(zip);
                        zip.closeEntry();
                        if (words != null) {
                            zip.putNextEntry(new ZipEntry(base + "_ordliste.csv"));
                            zip.write(words.toCsv(skipStop));
                            zip.closeEntry();
                            CrawlState.log("Mest brugte ord: " + topWords(words, skipStop, 10));
                        }
                        docs++;
                        totalPages += r.pages.size();
                        summary.append("✓  ").append(entry).append(": ").append(r.pages.size()).append(" sider fra ").append(r.startUrl);
                        if (r.notFetched > 0) summary.append(" (grænsen blev nået)");
                        summary.append('\n');
                        if (tpl != null) {
                            summary.append("   Skabelon: ").append(tpl.template.size()).append(" tekstblokke, ca. ")
                                   .append(tpl.templatePercent()).append(" % af teksten\n");
                        }
                        if (words != null) {
                            summary.append("   ").append(words.total()).append(" ord, ").append(words.unique())
                                   .append(" forskellige. Mest brugt: ").append(topWords(words, skipStop, 10)).append('\n');
                        }
                        CrawlState.log("Gemt: " + entry + " (" + r.pages.size() + " sider)");
                    } catch (Throwable e) {
                        summary.append("✗  ").append(url).append(": fejl – ").append(e.getMessage()).append('\n');
                        CrawlState.log("Fejl på " + url + ": " + e.getMessage());
                    }
                }
                if (countWords && docs > 1) {
                    zip.putNextEntry(new ZipEntry("alle_websites_ordliste.csv"));
                    zip.write(allWords.toCsv(skipStop));
                    zip.closeEntry();
                    summary.append("\nAlle websites samlet: ").append(allWords.total()).append(" ord, ")
                           .append(allWords.unique()).append(" forskellige. Mest brugt: ")
                           .append(topWords(allWords, skipStop, 10)).append('\n');
                }
                zip.putNextEntry(new ZipEntry("oversigt.txt"));
                zip.write(summary.toString().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }

            if (docs == 0) {
                cr.delete(uri, null, null);
                CrawlState.status = "Ingen tekst blev fundet – der er ikke gemt nogen fil.";
            } else {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.IS_PENDING, 0);
                cr.update(uri, v, null, null);
                CrawlState.resultUri = uri;
                CrawlState.resultName = displayName(cr, uri, fileName);
                String msg = docs + (docs == 1 ? " dokument" : " dokumenter") + " (" + totalPages + " sider) gemt i Overførsler/Tekstsamler/" + CrawlState.resultName;
                if (CrawlState.cancelRequested) msg = "Stoppet – " + msg;
                CrawlState.status = msg;
                CrawlState.log(msg);
                doneNotification(msg);
            }
        } catch (Throwable e) {
            CrawlState.status = "Kunne ikke gemme: " + e.getMessage();
            CrawlState.log("Kunne ikke gemme: " + e);
            if (uri != null && docs == 0) {
                try { cr.delete(uri, null, null); } catch (Exception ignored) { }
            }
        }

        CrawlState.running = false;
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private static String topWords(WordCounter words, boolean skipStop, int n) {
        StringBuilder sb = new StringBuilder();
        java.util.List<WordCounter.Entry> list = words.sorted(skipStop);
        for (int i = 0; i < Math.min(n, list.size()); i++) {
            if (i > 0) sb.append(", ");
            sb.append(list.get(i).word).append(" (").append(list.get(i).count).append(')');
        }
        return sb.toString();
    }

    private Crawler.Listener listener(int siteNo, int siteCount, int max) {
        return new Crawler.Listener() {
            @Override public void onPage(int n, Crawler.Page p) {
                CrawlState.count = n;
                CrawlState.status = "Website " + siteNo + " af " + siteCount + " – side " + n + " af højst " + max;
                CrawlState.log("[" + n + "] " + p.title);
                long now = SystemClock.elapsedRealtime();
                if (now - lastNotify > 1000) {
                    lastNotify = now;
                    notifyManager().notify(NOTIF_ID, notification(
                            "Website " + siteNo + " af " + siteCount + ": " + n + " sider", n, max, false));
                }
            }
            @Override public void onLog(String m) { CrawlState.log(m); }
            @Override public boolean isCancelled() { return CrawlState.cancelRequested; }
        };
    }

    private Uri createDownload(ContentResolver cr, String fileName) {
        ContentValues v = new ContentValues();
        v.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
        v.put(MediaStore.Downloads.MIME_TYPE, ZIP_MIME);
        v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Tekstsamler");
        v.put(MediaStore.Downloads.IS_PENDING, 1);
        Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (uri == null) throw new IllegalStateException("Kunne ikke oprette fil i Overførsler");
        return uri;
    }

    /** Android tilføjer selv " (1)" hvis navnet findes i forvejen – vis det rigtige navn. */
    private static String displayName(ContentResolver cr, Uri uri, String fallback) {
        try (Cursor c = cr.query(uri, new String[]{MediaStore.Downloads.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) { }
        return fallback;
    }

    static String safeName(String s) {
        String n = s.replaceAll("[^\\p{L}\\p{N} ._-]+", "_").trim();
        return n.isEmpty() ? "website" : n;
    }

    private static String uniqueName(String base, Set<String> used) {
        String n = base;
        for (int i = 2; !used.add(n.toLowerCase(Locale.ROOT)); i++) n = base + "_" + i;
        return n;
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
