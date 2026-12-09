package dk.tekstsamler;

import android.net.Uri;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;

/** Fælles status mellem baggrundstjenesten og skærmen. */
public final class CrawlState {
    private CrawlState() {}

    public static volatile boolean running;
    public static volatile boolean cancelRequested;
    public static volatile int max;          // højst antal sider pr. website
    public static volatile int siteCount;
    public static volatile int sitesDone;
    public static volatile String status = "";
    public static volatile Uri resultUri;
    public static volatile String resultName;

    /** Websites der hentes lige nu → antal sider hentet. */
    private static final LinkedHashMap<String, Integer> ACTIVE = new LinkedHashMap<>();
    private static int finishedPages;

    private static final ArrayDeque<String> LOG = new ArrayDeque<>();
    private static final int MAX_LOG = 300;

    public static synchronized void log(String line) {
        android.util.Log.i("Tekstsamler", line);
        App.logToFile(line);
        LOG.addLast(line);
        while (LOG.size() > MAX_LOG) LOG.removeFirst();
    }

    public static synchronized String logText() {
        StringBuilder sb = new StringBuilder();
        for (String s : LOG) sb.append(s).append('\n');
        return sb.toString();
    }

    /** De seneste linjer – skærmen viser kun et udsnit, så den ikke bliver langsom. */
    public static synchronized String logTail(int lines) {
        StringBuilder sb = new StringBuilder();
        int skip = Math.max(0, LOG.size() - lines), i = 0;
        for (String s : LOG) if (i++ >= skip) sb.append(s.length() > 300 ? s.substring(0, 300) + " …" : s).append('\n');
        return sb.toString();
    }

    public static synchronized void siteStarted(String site) { ACTIVE.put(site, 0); }
    public static synchronized void sitePages(String site, int n) { ACTIVE.put(site, n); }

    public static synchronized void siteFinished(String site) {
        Integer n = ACTIVE.remove(site);
        if (n != null) finishedPages += n;
        sitesDone++;
    }

    /** Samlet antal hentede sider på alle websites. */
    public static synchronized int totalPages() {
        int t = finishedPages;
        for (int n : ACTIVE.values()) t += n;
        return t;
    }

    /** Fremskridt 0..1000 til statuslinjen. */
    public static synchronized int progress() {
        if (siteCount <= 0) return 0;
        double p = sitesDone;
        for (int n : ACTIVE.values()) p += Math.min(1.0, n / (double) Math.max(1, max));
        return (int) Math.round(p * 1000 / siteCount);
    }

    /** Tekst om hvad der hentes lige nu. */
    public static synchronized String activeText() {
        StringBuilder sb = new StringBuilder();
        if (siteCount > 1) sb.append(sitesDone).append(" af ").append(siteCount).append(" websites færdige");
        for (Map.Entry<String, Integer> e : ACTIVE.entrySet()) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(e.getKey().replaceFirst("^https?://", "")).append(": ").append(e.getValue()).append(" sider");
        }
        return sb.toString();
    }

    public static synchronized void reset(int maxPages, int sites) {
        LOG.clear();
        ACTIVE.clear();
        finishedPages = 0;
        running = true;
        cancelRequested = false;
        max = maxPages;
        siteCount = sites;
        sitesDone = 0;
        status = "Starter …";
        resultUri = null;
        resultName = null;
    }
}
