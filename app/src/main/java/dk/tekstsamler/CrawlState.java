package dk.tekstsamler;

import android.net.Uri;

import java.util.ArrayDeque;

/** Fælles status mellem baggrundstjenesten og skærmen. */
public final class CrawlState {
    private CrawlState() {}

    public static volatile boolean running;
    public static volatile boolean cancelRequested;
    public static volatile int count;
    public static volatile int max;
    public static volatile String status = "";
    public static volatile Uri resultUri;
    public static volatile String resultName;

    private static final ArrayDeque<String> LOG = new ArrayDeque<>();
    private static final int MAX_LOG = 300;

    public static synchronized void log(String line) {
        LOG.addLast(line);
        while (LOG.size() > MAX_LOG) LOG.removeFirst();
    }

    public static synchronized String logText() {
        StringBuilder sb = new StringBuilder();
        for (String s : LOG) sb.append(s).append('\n');
        return sb.toString();
    }

    public static synchronized void reset(int maxPages) {
        LOG.clear();
        running = true;
        cancelRequested = false;
        count = 0;
        max = maxPages;
        status = "Starter …";
        resultUri = null;
        resultName = null;
    }
}
