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
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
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
    public static final String EXTRA_THREADS = "threads";
    public static final String EXTRA_PARALLEL_SITES = "parallelSites";
    public static final String EXTRA_SECTION_CAP = "sectionCap";
    public static final String EXTRA_ONLY_UNDER_PATH = "onlyUnderPath";
    public static final String EXTRA_MONTHS = "months";
    public static final String EXTRA_ANONYMIZE = "anonymize";
    public static final String EXTRA_BROWSER = "browser";
    /** Over så mange sider deles et website op i ét dokument pr. afsnit. */
    private static final int SPLIT_OVER = 1000;
    /** Højst så mange sider i ét dokument, når en skabelon bruges på rigtig mange sider. */
    private static final int PART_SIZE = 2000;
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
        final Options o = new Options();
        o.fileName = intent.getStringExtra(EXTRA_NAME);
        o.max = intent.getIntExtra(EXTRA_MAX, 1000);
        o.delay = intent.getLongExtra(EXTRA_DELAY, 500);
        o.keepMenus = intent.getBooleanExtra(EXTRA_KEEP_MENUS, false);
        o.countWords = intent.getBooleanExtra(EXTRA_COUNT_WORDS, true);
        o.skipStop = intent.getBooleanExtra(EXTRA_SKIP_STOP, true);
        o.splitTemplate = intent.getBooleanExtra(EXTRA_SPLIT_TEMPLATE, true);
        o.threads = intent.getIntExtra(EXTRA_THREADS, 4);
        o.parallelSites = intent.getIntExtra(EXTRA_PARALLEL_SITES, 2);
        o.sectionCap = intent.getIntExtra(EXTRA_SECTION_CAP, 5000);
        o.onlyUnderPath = intent.getBooleanExtra(EXTRA_ONLY_UNDER_PATH, true);
        o.months = intent.getIntExtra(EXTRA_MONTHS, 24);
        o.anonymize = intent.getBooleanExtra(EXTRA_ANONYMIZE, true);
        o.useBrowser = intent.getBooleanExtra(EXTRA_BROWSER, true);
        DocxWriter.hideUrls = o.anonymize;

        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Tekstsamler:crawl");
        wakeLock.acquire(6 * 60 * 60 * 1000L);

        thread = new Thread(() -> run(urls == null ? new ArrayList<>() : urls, o), "crawler");
        thread.start();
        return START_NOT_STICKY;
    }

    private static class Options {
        String fileName;
        int max, threads, parallelSites, sectionCap, months;
        long delay;
        boolean keepMenus, countWords, skipStop, splitTemplate, onlyUnderPath, anonymize, useBrowser;
    }

    /** Fælles for alle websites i én kørsel. */
    private class Job {
        final Options o;
        final ZipOutputStream zip;
        final WordCounter allWords = new WordCounter();
        final Set<String> usedNames = new HashSet<>();
        final String[] summaries;
        final AtomicInteger docs = new AtomicInteger(), pages = new AtomicInteger();
        WebRenderer browser;
        Crawler.CookieSource cookies;
        String userAgent;
        Job(Options o, ZipOutputStream zip, int sites) { this.o = o; this.zip = zip; this.summaries = new String[sites]; }
    }

    private void run(ArrayList<String> urls, Options o) {
        ContentResolver cr = getContentResolver();
        Uri uri = null;
        Job job = null;
        StringBuilder summary = new StringBuilder();
        summary.append("Tekstsamling hentet ")
               .append(new SimpleDateFormat("dd-MM-yyyy HH:mm", Locale.ROOT).format(new Date()))
               .append("\nHøjst ").append(o.max).append(" sider pr. website")
               .append(o.sectionCap > 0 ? ", højst " + o.sectionCap + " pr. afsnit (jævnt udsnit)" : "")
               .append(o.months > 0 ? ", kun sider fra de seneste " + o.months + " måneder" : "")
               .append(o.anonymize ? "\nTelefonnumre, mails, links og navne er fjernet fra teksten." : "")
               .append("\n\n");

        // Zip-filen skrives først i appens egen mappe og flyttes til Overførsler, når den er færdig.
        // Så efterlades der aldrig en halvfærdig fil i Overførsler, hvis appen bliver lukket undervejs.
        java.io.File tmp = new java.io.File(getFilesDir(), "igang.zip");
        App.runStarted(this);
        Crawler.resetMemoryFlag();
        startMemoryLog();
        try {
            try (OutputStream os = new java.io.FileOutputStream(tmp);
                 ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(os))) {
                job = new Job(o, zip, urls.size());
                // Cookies fra den indbyggede browser (svar på "over 18", cookie-accept, login) sendes med
                try {
                    final android.webkit.CookieManager cm = onMain(android.webkit.CookieManager::getInstance);
                    job.cookies = u -> cm.getCookie(u);
                    job.userAgent = android.webkit.WebSettings.getDefaultUserAgent(this);
                } catch (Throwable e) {
                    CrawlState.log("Kunne ikke læse gemte cookies: " + e.getMessage());
                }
                if (o.useBrowser) {
                    job.browser = WebRenderer.create(this, 3);
                    if (job.browser == null) CrawlState.log("Den indbyggede browser er ikke tilgængelig – sider der kræver JavaScript hentes uden");
                }

                // Flere websites på én gang
                ExecutorService sitePool = Executors.newFixedThreadPool(Math.max(1, Math.min(o.parallelSites, urls.size())),
                        Crawler.bigStackThreads("website"));
                List<Future<?>> futures = new ArrayList<>();
                for (int s = 0; s < urls.size(); s++) {
                    final int idx = s;
                    final Job j = job;
                    futures.add(sitePool.submit(() -> doSite(j, idx, urls.get(idx))));
                }
                for (Future<?> f : futures) {
                    try { f.get(); } catch (Exception ignored) { }
                }
                sitePool.shutdown();
                if (job.browser != null) job.browser.destroy();

                for (String line : job.summaries) if (line != null) summary.append(line);
                if (o.countWords && job.docs.get() > 1) {
                    zip.putNextEntry(new ZipEntry("alle_websites_ordliste.csv"));
                    zip.write(job.allWords.toCsv(o.skipStop));
                    zip.closeEntry();
                    zip.putNextEntry(new ZipEntry("alle_websites_udtryk_2_ord.csv"));
                    zip.write(job.allWords.phrasesCsv(2));
                    zip.closeEntry();
                    zip.putNextEntry(new ZipEntry("alle_websites_udtryk_3_ord.csv"));
                    zip.write(job.allWords.phrasesCsv(3));
                    zip.closeEntry();
                    summary.append("\nAlle websites samlet: ").append(job.allWords.total()).append(" ord, ")
                           .append(job.allWords.unique()).append(" forskellige. Mest brugt: ")
                           .append(topWords(job.allWords, o.skipStop, 10)).append('\n');
                }
                zip.putNextEntry(new ZipEntry("oversigt.txt"));
                zip.write(summary.toString().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }

            int docs = job.docs.get();
            if (docs == 0) {
                CrawlState.status = "Ingen tekst blev fundet – der er ikke gemt nogen fil.";
            } else {
                uri = createDownload(cr, o.fileName);
                try (OutputStream out = cr.openOutputStream(uri);
                     java.io.InputStream in = new java.io.FileInputStream(tmp)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.IS_PENDING, 0);
                cr.update(uri, v, null, null);
                CrawlState.resultUri = uri;
                CrawlState.resultName = displayName(cr, uri, o.fileName);
                String msg = docs + (docs == 1 ? " dokument" : " dokumenter") + " (" + job.pages.get()
                        + " sider) gemt i Overførsler/Tekstsamler/" + CrawlState.resultName;
                if (CrawlState.cancelRequested) msg = "Stoppet – " + msg;
                CrawlState.status = msg;
                CrawlState.log(msg);
                doneNotification(msg);
            }
        } catch (Throwable e) {
            CrawlState.status = "Kunne ikke gemme: " + e.getMessage();
            CrawlState.log("Kunne ikke gemme: " + e);
            if (uri != null) {
                try { cr.delete(uri, null, null); } catch (Exception ignored) { }
            }
        }
        //noinspection ResultOfMethodCallIgnored
        tmp.delete();
        App.runFinished(this);

        CrawlState.running = false;
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    /** Henter ét website og lægger dokument + ordliste i zip-filen. Kører i sin egen tråd. */
    private void doSite(Job job, int idx, String url) {
        Options o = job.o;
        String label = CrawlState.label(url);
        if (CrawlState.cancelRequested || CrawlState.isSiteStopped(label)) {
            job.summaries[idx] = "–  " + url + ": ikke hentet (stoppet)\n";
            CrawlState.siteFinished(label);
            return;
        }
        CrawlState.siteStarted(label);
        CrawlState.log("=== Starter " + label);
        StringBuilder summary = new StringBuilder();
        try {
            Crawler.Result r = new Crawler(o.max, o.delay, o.keepMenus, o.threads)
                    .sectionCap(o.sectionCap).onlyUnderPath(o.onlyUnderPath)
                    .monthsBack(o.months).anonymize(o.anonymize).renderer(job.browser)
                    .cookies(job.cookies).userAgent(job.userAgent)
                    .crawl(url, listener(label));
            if (r.pages.isEmpty()) {
                summary.append("–  ").append(url).append(": ingen tekst fundet\n");
                CrawlState.log("Ingen tekst fundet på " + label);
                return;
            }
            // Skabelonteksten findes altid, så den kan holdes ude af ordoptællingen –
            // også når den ikke skal vises adskilt i dokumentet.
            TemplateSplitter.Result found = (o.splitTemplate || o.countWords) ? TemplateSplitter.split(r.pages) : null;
            TemplateSplitter.Result tpl = o.splitTemplate ? found : null;
            List<Crawler.Page> pages = tpl != null ? tpl.pages : r.pages;
            // Sidetype ud fra den brugerskrevne tekst
            for (Crawler.Page p : (found != null ? found.pages : r.pages)) p.type = Metadata.pageType(p);
            if (found != null && tpl == null) {
                for (int i = 0; i < r.pages.size(); i++) r.pages.get(i).type = found.pages.get(i).type;
            }
            WordCounter words = null;
            if (o.countWords) {
                words = new WordCounter();
                words.addPages(found != null ? found.pages : r.pages);
                words.contentOnly = found != null;
            }
            String siteName = Crawler.siteKey(r.startUrl) + (r.pathPrefix != null ? r.pathPrefix : "");
            String base;
            synchronized (job) {
                base = uniqueName(safeName(siteName.replace('/', '_').replace(':', '_')), job.usedNames);
            }
            final WordCounter wordsF = words;
            final boolean showSections = r.sections.size() > 1 || o.sectionCap > 0;
            boolean split = r.pages.size() > SPLIT_OVER && (tpl != null || r.sections.size() > 1);
            String entry;
            if (!split) {
                entry = base + ".docx";
                addDocToZip(job, entry, os -> DocxWriter.write(os, r.startUrl, pages, wordsF, o.skipStop, tpl, null,
                        showSections ? r.sections : null, o.sectionCap));
                if (words != null) {
                    addToZip(job, base + "_ordliste.csv", words.toCsv(o.skipStop));
                    addToZip(job, base + "_udtryk_2_ord.csv", words.phrasesCsv(2));
                    addToZip(job, base + "_udtryk_3_ord.csv", words.phrasesCsv(3));
                }
                addToZip(job, base + "_sider.csv", pagesCsv(found != null ? found.pages : r.pages, tpl, o.anonymize));
            } else {
                // Stort website: én mappe med et overblik og ét dokument pr. afsnit
                String folder = base + "/";
                entry = folder;
                addDocToZip(job, folder + "00_overblik.docx", os -> DocxWriter.write(os, r.startUrl, new ArrayList<>(), wordsF, o.skipStop, tpl,
                        "Overblik – " + r.pages.size() + " sider i " + r.sections.size() + " afsnit", r.sections, o.sectionCap));
                if (words != null) {
                    addToZip(job, folder + "00_ordliste.csv", words.toCsv(o.skipStop));
                    addToZip(job, folder + "00_udtryk_2_ord.csv", words.phrasesCsv(2));
                    addToZip(job, folder + "00_udtryk_3_ord.csv", words.phrasesCsv(3));
                }
                addToZip(job, folder + "00_sider.csv", pagesCsv(found != null ? found.pages : r.pages, tpl, o.anonymize));

                if (tpl != null) {
                    // Ét dokument pr. skabelon (store skabeloner deles i dele á højst PART_SIZE sider)
                    int docsMade = 0;
                    for (TemplateSplitter.Layout lay : tpl.layouts) {
                        int parts = (lay.pages.size() + PART_SIZE - 1) / PART_SIZE;
                        for (int part = 0; part < Math.max(1, parts); part++) {
                            List<Crawler.Page> chunk = lay.pages.subList(part * PART_SIZE,
                                    Math.min(lay.pages.size(), (part + 1) * PART_SIZE));
                            String file = folder + String.format(Locale.ROOT, "skabelon_%02d", lay.nr)
                                    + (parts > 1 ? "_del" + (part + 1) : "") + ".docx";
                            final String subtitle = "Skabelon " + lay.nr + (parts > 1 ? " – del " + (part + 1) + " af " + parts : "");
                            addDocToZip(job, file, os -> DocxWriter.write(os, r.startUrl, chunk, null, o.skipStop, tpl,
                                    subtitle, null, 0));
                            docsMade++;
                        }
                    }
                    CrawlState.log(label + " – " + tpl.layouts.size() + " skabeloner, delt i " + docsMade + " dokumenter");
                } else {
                java.util.LinkedHashMap<String, List<Crawler.Page>> bySection = new java.util.LinkedHashMap<>();
                for (String sec : r.sections.keySet()) bySection.put(sec, new ArrayList<>());
                for (Crawler.Page p : pages) bySection.computeIfAbsent(p.section, k -> new ArrayList<>()).add(p);
                int nr = 1;
                Set<String> used = new HashSet<>();
                for (java.util.Map.Entry<String, List<Crawler.Page>> e : bySection.entrySet()) {
                    if (e.getValue().isEmpty()) continue;
                    String secName = e.getKey().isEmpty() ? "forside" : e.getKey().replace("»", "").replace('/', '_');
                    String file = folder + String.format(Locale.ROOT, "%02d_", nr++)
                            + uniqueName(safeName(secName), used) + ".docx";
                    addDocToZip(job, file, os -> DocxWriter.write(os, r.startUrl, e.getValue(), null, o.skipStop, null,
                            "Afsnit: " + DocxWriter.sectionName(e.getKey()) + " (" + e.getValue().size() + " sider)", null, 0));
                }
                CrawlState.log(label + " – delt op i " + (nr - 1) + " dokumenter (ét pr. afsnit)");
                }
            }
            if (words != null) synchronized (job) { job.allWords.addAll(words); }
            job.docs.incrementAndGet();
            job.pages.addAndGet(r.pages.size());

            summary.append("✓  ").append(entry).append(": ").append(r.pages.size()).append(" sider fra ").append(r.startUrl);
            if (r.pathPrefix != null) summary.append(" (kun under ").append(r.pathPrefix).append("/)");
            if (r.notFetched > 0) summary.append(" (grænsen for websitet blev nået)");
            if (r.memoryStopped) summary.append(" (stoppet tidligt: telefonens hukommelse til appen var ved at være brugt)");
            if (CrawlState.isSiteStopped(label)) summary.append(" (stoppet af dig før tid)");
            summary.append('\n');
            if (r.tooOld > 0 || r.listings > 0 || r.undated > 0) {
                summary.append("   ");
                if (r.tooOld > 0) summary.append(r.tooOld).append(" for gamle sider sprunget over. ");
                if (r.listings > 0) summary.append(r.listings).append(" oversigtssider kun brugt til at finde sider. ");
                if (r.undated > 0) summary.append(r.undated).append(" gemte sider uden dato. ");
                summary.append('\n');
            }
            java.util.Map<String, Integer> types = new java.util.TreeMap<>();
            for (Crawler.Page p : pages) types.merge(p.type == null ? "Side" : p.type, 1, Integer::sum);
            summary.append("   Sidetyper: ").append(types).append('\n');
            int skipped = 0, fullSections = 0;
            for (int[] c : r.sections.values()) { skipped += c[1]; if (c[1] > 0) fullSections++; }
            if (r.sections.size() > 1 || skipped > 0) {
                summary.append("   ").append(r.sections.size()).append(" afsnit");
                if (skipped > 0) summary.append(", ").append(fullSections).append(" nåede grænsen på ").append(o.sectionCap)
                       .append(" sider (").append(skipped).append(" sider sprunget over)");
                summary.append('\n');
            }
            if (tpl != null) {
                summary.append("   ").append(tpl.layouts.size()).append(" skabeloner:");
                for (TemplateSplitter.Layout lay : tpl.layouts) {
                    summary.append(" nr. ").append(lay.nr).append(" (").append(lay.pages.size()).append(" sider)");
                    if (lay.nr >= 10 && tpl.layouts.size() > 10) { summary.append(" …"); break; }
                }
                summary.append(". Skabelontekst ca. ").append(tpl.templatePercent()).append(" % af teksten\n");
                CrawlState.log(label + " – " + tpl.layouts.size() + " skabeloner fundet (skabelontekst ca. "
                        + tpl.templatePercent() + " % af teksten)");
            }
            if (words != null) {
                summary.append("   ").append(words.total()).append(" ord, ").append(words.unique())
                       .append(" forskellige. Mest brugt: ").append(topWords(words, o.skipStop, 10)).append('\n');
                CrawlState.log(label + " – mest brugte ord: " + topWords(words, o.skipStop, 10));
            }
            CrawlState.log("Gemt: " + entry + " (" + r.pages.size() + " sider)");
        } catch (Throwable e) {
            summary.append("✗  ").append(url).append(": fejl – ").append(e.getMessage()).append('\n');
            CrawlState.log("Fejl på " + label + ": " + e.getMessage());
        } finally {
            job.summaries[idx] = summary.toString();
            CrawlState.siteFinished(label);
        }
    }

    /** Én linje pr. side: nr, sidetype, dato, by, sprog, skabelon, afsnit, antal ord, titel (og adresse hvis ikke anonymiseret). */
    private static byte[] pagesCsv(List<Crawler.Page> pages, TemplateSplitter.Result tpl, boolean anonymize) {
        StringBuilder sb = new StringBuilder("\uFEFFNr;Sidetype;Dato;By;Sprog;Skabelon;Afsnit;Ord (brugerskrevet);Titel" + (anonymize ? "" : ";Adresse") + "\n");
        int nr = 1;
        for (Crawler.Page p : pages) {
            WordCounter wc = new WordCounter();
            for (Crawler.Block b : p.blocks) wc.addText(b.text);
            Integer lay = tpl != null ? tpl.layoutOf.get(p) : null;
            sb.append(nr++).append(';').append(csv(p.type)).append(';').append(p.date != null ? DocxWriter.formatDate(p.date) : "")
              .append(';').append(csv(p.city)).append(';').append(csv(p.lang)).append(';').append(lay != null ? lay : "")
              .append(';').append(csv(DocxWriter.sectionName(p.section))).append(';').append(wc.total())
              .append(';').append(csv(p.title));
            if (!anonymize) sb.append(';').append(csv(p.url));
            sb.append('\n');
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String csv(String s) {
        if (s == null) return "";
        String t = s.replace('\n', ' ').replace('\r', ' ');
        return t.contains(";") || t.contains("\"") ? "\"" + t.replace("\"", "\"\"") + "\"" : t;
    }

    /** Kører noget på hovedtråden og venter på svaret (WebView-ting skal startes derfra). */
    private static <T> T onMain(java.util.concurrent.Callable<T> task) throws Exception {
        java.util.concurrent.FutureTask<T> ft = new java.util.concurrent.FutureTask<>(task);
        new android.os.Handler(android.os.Looper.getMainLooper()).post(ft);
        return ft.get(15, java.util.concurrent.TimeUnit.SECONDS);
    }

    private interface DocWriter { void write(OutputStream os) throws java.io.IOException; }

    /** Skriver et Word-dokument direkte ind i zip-filen (uden først at bygge det hele i hukommelsen). */
    private static void addDocToZip(Job job, String name, DocWriter writer) throws java.io.IOException {
        synchronized (job) {
            job.zip.putNextEntry(new ZipEntry(name));
            writer.write(new java.io.FilterOutputStream(job.zip) {
                @Override public void write(byte[] b, int off, int len) throws java.io.IOException { out.write(b, off, len); }
                @Override public void close() throws java.io.IOException { flush(); } // luk ikke selve zip-filen
            });
            job.zip.closeEntry();
        }
    }

    /** Kun én tråd må skrive i zip-filen ad gangen. */
    private static void addToZip(Job job, String name, byte[] data) throws java.io.IOException {
        synchronized (job) {
            job.zip.putNextEntry(new ZipEntry(name));
            job.zip.write(data);
            job.zip.closeEntry();
        }
    }

    private static String topWords(WordCounter words, boolean skipStop, int n) {
        StringBuilder sb = new StringBuilder();
        List<WordCounter.Entry> list = words.sorted(skipStop);
        for (int i = 0; i < Math.min(n, list.size()); i++) {
            if (i > 0) sb.append(", ");
            sb.append(list.get(i).word).append(" (").append(list.get(i).count).append(')');
        }
        return sb.toString();
    }

    /** Skriver hukommelsesforbruget i loggen hvert 20. sekund, så en fejlrapport viser om hukommelsen var ved at slippe op. */
    private void startMemoryLog() {
        Thread t = new Thread(() -> {
            while (CrawlState.running) {
                Runtime rt = Runtime.getRuntime();
                long java = (rt.totalMemory() - rt.freeMemory()) / 1048576;
                long nat = android.os.Debug.getNativeHeapAllocatedSize() / 1048576;
                CrawlState.log("Hukommelse: " + java + " MB Java (højst " + rt.maxMemory() / 1048576 + "), " + nat + " MB native, "
                        + CrawlState.totalPages() + " sider");
                try { Thread.sleep(20000); } catch (InterruptedException e) { return; }
            }
        }, "hukommelse");
        t.setDaemon(true);
        t.start();
    }

    private Crawler.Listener listener(String label) {
        return new Crawler.Listener() {
            @Override public void onPage(int n, Crawler.Page p) {
                CrawlState.sitePages(label, n);
                CrawlState.log(label + " [" + n + "] " + p.title);
                long now = SystemClock.elapsedRealtime();
                synchronized (CrawlService.this) {
                    if (now - lastNotify < 1000) return;
                    lastNotify = now;
                }
                String text = CrawlState.totalPages() + " sider hentet"
                        + (CrawlState.siteCount > 1 ? " · " + CrawlState.sitesDone + "/" + CrawlState.siteCount + " websites færdige" : "");
                notifyManager().notify(NOTIF_ID, notification(text, CrawlState.progress(), 1000, false));
            }
            @Override public void onLog(String m) { CrawlState.log(m); }
            @Override public boolean isCancelled() { return CrawlState.cancelRequested || CrawlState.isSiteStopped(label); }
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
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = Character.isLetterOrDigit(c) || c == ' ' || c == '.' || c == '_' || c == '-';
            if (ok) sb.append(c);
            else if (sb.length() == 0 || sb.charAt(sb.length() - 1) != '_') sb.append('_');
        }
        String n = sb.toString().trim();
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
