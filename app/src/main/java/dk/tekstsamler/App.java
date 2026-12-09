package dk.tekstsamler;

import android.app.Application;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Gemmer en fejlrapport, hvis appen lukker pga. en fejl, så den kan vises og deles næste gang. */
public class App extends Application {

    private static final String CRASH_FILE = "fejlrapport.txt";
    private static final String RUN_MARKER = "koerer.txt";
    private static final String LOG_FILE = "sidste_koersel.log";

    private static App instance;
    private static java.io.Writer logWriter;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, e) -> {
            try {
                saveCrash(this, thread, e);
            } catch (Throwable ignored) {
            }
            if (previous != null) previous.uncaughtException(thread, e);
        });
    }

    static void saveCrash(Context c, Thread thread, Throwable e) throws Exception {
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        String version = "?";
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            version = pi.versionName + " (" + pi.getLongVersionCode() + ")";
        } catch (Exception ignored) {
        }
        pw.println("Tekstsamler fejlrapport " + new SimpleDateFormat("dd-MM-yyyy HH:mm:ss", Locale.ROOT).format(new Date()));
        pw.println("Version: " + version);
        pw.println("Telefon: " + Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
        Runtime rt = Runtime.getRuntime();
        pw.println("Hukommelse: " + (rt.totalMemory() - rt.freeMemory()) / 1048576 + " MB brugt af højst " + rt.maxMemory() / 1048576 + " MB");
        pw.println("Tråd: " + thread.getName());
        pw.println();
        e.printStackTrace(pw);
        pw.println();
        pw.println("--- Seneste log ---");
        String log = CrawlState.logText();
        String[] lines = log.split("\n");
        for (int i = Math.max(0, lines.length - 40); i < lines.length; i++) pw.println(lines[i]);
        pw.flush();
        try (FileOutputStream fo = new FileOutputStream(new File(c.getFilesDir(), CRASH_FILE))) {
            fo.write(sw.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    // ------------------------------------------------------------ kørsel og log på disk

    /** Kaldes når en hentning starter: markér at den kører og start en ny logfil. */
    static synchronized void runStarted(Context c) {
        try {
            new File(c.getFilesDir(), RUN_MARKER).createNewFile();
            if (logWriter != null) logWriter.close();
            logWriter = new java.io.OutputStreamWriter(new FileOutputStream(new File(c.getFilesDir(), LOG_FILE), false), StandardCharsets.UTF_8);
            logWriter.write("Start " + new SimpleDateFormat("dd-MM-yyyy HH:mm:ss", Locale.ROOT).format(new Date()) + "\n");
            logWriter.flush();
        } catch (Exception ignored) {
        }
    }

    /** Kaldes når hentningen er slut på normal vis. */
    static synchronized void runFinished(Context c) {
        try {
            if (logWriter != null) { logWriter.close(); logWriter = null; }
        } catch (Exception ignored) {
        }
        //noinspection ResultOfMethodCallIgnored
        new File(c.getFilesDir(), RUN_MARKER).delete();
    }

    /** Hver loglinje gemmes også på disk, så den kan ses, hvis Android lukker appen. */
    static synchronized void logToFile(String line) {
        if (logWriter == null) return;
        try {
            logWriter.write(new SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date()) + " " + line + "\n");
            logWriter.flush();
        } catch (Exception ignored) {
        }
    }

    private static final String[] REASONS = {"ukendt", "appen stoppede sig selv", "dræbt af signal", "for lidt hukommelse (low memory killer)",
            "fejl i Java-kode", "fejl i systemkode (native)", "svarede ikke (ANR)", "fejl ved opstart", "tilladelse ændret",
            "brugte for mange ressourcer", "lukket af brugeren", "tvunget stop af brugeren", "afhængighed døde", "anden årsag",
            "frosset af systemet", "pakke ændret", "app opdateret"};

    /** Rapport hvis sidste kørsel blev afbrudt uden at appen selv opdagede det (fx lukket af Android), ellers null. */
    static String interruptedRunReport(Context c) {
        File marker = new File(c.getFilesDir(), RUN_MARKER);
        if (!marker.exists()) return null;
        StringBuilder sb = new StringBuilder();
        sb.append("Tekstsamler: sidste kørsel blev afbrudt\n");
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            sb.append("Version: ").append(pi.versionName).append(" (").append(pi.getLongVersionCode()).append(")\n");
        } catch (Exception ignored) {
        }
        sb.append("Telefon: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
          .append(", Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        Runtime rt = Runtime.getRuntime();
        sb.append("Højst hukommelse til appen: ").append(rt.maxMemory() / 1048576).append(" MB\n\n");
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) c.getSystemService(ACTIVITY_SERVICE);
            java.util.List<android.app.ApplicationExitInfo> list = am.getHistoricalProcessExitReasons(c.getPackageName(), 0, 3);
            sb.append("Androids årsager til at appen sidst blev lukket:\n");
            for (android.app.ApplicationExitInfo i : list) {
                int r = i.getReason();
                sb.append("- ").append(new SimpleDateFormat("dd-MM HH:mm:ss", Locale.ROOT).format(new Date(i.getTimestamp())))
                  .append(": ").append(r >= 0 && r < REASONS.length ? REASONS[r] : "kode " + r)
                  .append(" (kode ").append(r).append(", status ").append(i.getStatus())
                  .append(", vigtighed ").append(i.getImportance())
                  .append(", hukommelse ").append(i.getPss() / 1024).append(" MB)");
                if (i.getDescription() != null) sb.append(" – ").append(i.getDescription());
                sb.append('\n');
                if (r == android.app.ApplicationExitInfo.REASON_CRASH_NATIVE || r == android.app.ApplicationExitInfo.REASON_ANR
                        || r == android.app.ApplicationExitInfo.REASON_SIGNALED) {
                    String trace = traceSummary(i);
                    if (!trace.isEmpty()) sb.append("  Spor:\n").append(trace);
                }
            }
        } catch (Throwable e) {
            sb.append("(Kunne ikke læse Androids årsag: ").append(e).append(")\n");
        }
        sb.append("\n--- Sidste linjer i loggen ---\n");
        try {
            File f = new File(c.getFilesDir(), LOG_FILE);
            String[] lines = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).split("\n");
            for (int i = Math.max(0, lines.length - 60); i < lines.length; i++) sb.append(lines[i]).append('\n');
        } catch (Exception e) {
            sb.append("(ingen log)\n");
        }
        //noinspection ResultOfMethodCallIgnored
        marker.delete();
        return sb.toString();
    }

    /** Læsbare linjer fra Androids nedbrudsspor (tombstone/ANR): biblioteker, funktioner, årsag. */
    private static String traceSummary(android.app.ApplicationExitInfo info) {
        try (java.io.InputStream in = info.getTraceInputStream()) {
            if (in == null) return "";
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n, total = 0;
            while ((n = in.read(buf)) > 0 && total < 2_000_000) { bo.write(buf, 0, n); total += n; }
            byte[] data = bo.toByteArray();
            StringBuilder out = new StringBuilder();
            java.util.Set<String> seen = new java.util.LinkedHashSet<>();
            StringBuilder cur = new StringBuilder();
            for (int k = 0; k <= data.length; k++) {
                int c = k < data.length ? data[k] & 0xff : 0;
                if (c >= 32 && c < 127) { cur.append((char) c); continue; }
                String s = cur.toString().trim();
                cur.setLength(0);
                if (s.length() < 6 || s.length() > 300) continue;
                if (s.matches(".*(\\.so|::|Abort|abort|signal|SIG|Cause|fault|java\\.|dk\\.tekstsamler|art_|libicu|icu|regex|libz|ssl|crypto|stack|overflow|OutOfMemory|alloc|JNI|at ).*")) seen.add(s);
                if (seen.size() >= 70) break;
            }
            for (String s : seen) out.append("    ").append(s).append('\n');
            return out.toString();
        } catch (Throwable e) {
            return "    (kunne ikke læse spor: " + e + ")\n";
        }
    }

    /** Fjerner halvfærdige filer i Overførsler fra tidligere versioner, der blev lukket undervejs. */
    static void removePendingDownloads(Context c) {
        try {
            android.content.ContentResolver cr = c.getContentResolver();
            android.os.Bundle q = new android.os.Bundle();
            q.putInt(android.provider.MediaStore.QUERY_ARG_MATCH_PENDING, android.provider.MediaStore.MATCH_ONLY);
            try (android.database.Cursor cur = cr.query(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    new String[]{android.provider.MediaStore.Downloads._ID}, q, null)) {
                if (cur == null) return;
                while (cur.moveToNext()) {
                    cr.delete(android.content.ContentUris.withAppendedId(
                            android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cur.getLong(0)), null, null);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /** Fejlrapport fra sidst appen lukkede, eller null. */
    static String readCrash(Context c) {
        File f = new File(c.getFilesDir(), CRASH_FILE);
        if (!f.exists()) return null;
        try {
            return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    static void clearCrash(Context c) {
        //noinspection ResultOfMethodCallIgnored
        new File(c.getFilesDir(), CRASH_FILE).delete();
    }
}
