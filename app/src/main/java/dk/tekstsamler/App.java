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

    @Override
    public void onCreate() {
        super.onCreate();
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
