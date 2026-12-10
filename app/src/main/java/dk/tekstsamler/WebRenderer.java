package dk.tekstsamler;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Usynlig indbygget browser (WebView) til sider, der først får deres tekst, når JavaScript har kørt.
 * Siden åbnes, får tid til at bygge sig selv, rulles ned et par gange (så "hent mere ved rulning" også
 * kommer med), og den færdige HTML hentes ud. Browseren skal styres fra hovedtråden, så arbejdstrådene
 * venter her, mens det sker.
 */
public class WebRenderer implements Crawler.Renderer {

    private static final long FIRST_WAIT_MS = 2000;   // tid til at JavaScript bygger siden
    private static final long SCROLL_WAIT_MS = 800;   // tid efter hver rulning
    private static final int SCROLLS = 3;
    private static final long PAGE_TIMEOUT_S = 40;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final BlockingQueue<WebView> free = new LinkedBlockingQueue<>();
    private final List<WebView> all = new ArrayList<>();

    private WebRenderer() {}

    /** Opretter browsere (kaldes fra en baggrundstråd). Returnerer null, hvis telefonen ikke kan lave en WebView. */
    public static WebRenderer create(Context context, int count) {
        final Context app = context.getApplicationContext();
        final WebRenderer r = new WebRenderer();
        final CountDownLatch ready = new CountDownLatch(1);
        final boolean[] ok = {true};
        r.main.post(() -> {
            try {
                for (int i = 0; i < count; i++) {
                    WebView w = new WebView(app);
                    WebSettings s = w.getSettings();
                    s.setJavaScriptEnabled(true);
                    s.setDomStorageEnabled(true);
                    s.setLoadsImagesAutomatically(false);   // billeder er ikke nødvendige – hurtigere
                    s.setBlockNetworkImage(true);
                    s.setMediaPlaybackRequiresUserGesture(true);
                    w.measure(1080, 2400);
                    w.layout(0, 0, 1080, 2400);
                    w.onResume();
                    w.resumeTimers();
                    r.all.add(w);
                    r.free.add(w);
                }
            } catch (Throwable e) {
                ok[0] = false;
                CrawlState.log("Den indbyggede browser kunne ikke startes: " + e.getMessage());
            }
            ready.countDown();
        });
        try {
            if (!ready.await(15, TimeUnit.SECONDS)) return null;
        } catch (InterruptedException e) {
            return null;
        }
        return ok[0] && !r.all.isEmpty() ? r : null;
    }

    @Override
    public String render(String url) throws Exception {
        WebView w = free.poll(120, TimeUnit.SECONDS);
        if (w == null) return null; // alle browsere optaget for længe – brug siden som den er
        final String[] result = {null};
        final CountDownLatch done = new CountDownLatch(1);
        try {
            main.post(() -> {
                w.setWebViewClient(new WebViewClient() {
                    private boolean started;

                    @Override
                    public void onPageFinished(WebView view, String u) {
                        if (started || u == null || u.startsWith("about:")) return;
                        started = true;
                        grabLater(view, SCROLLS, FIRST_WAIT_MS, result, done);
                    }

                    @Override
                    public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                        return false; // følg viderestillinger inde i browseren
                    }
                });
                w.loadUrl(url);
            });
            if (!done.await(PAGE_TIMEOUT_S, TimeUnit.SECONDS)) return null;
            return result[0];
        } finally {
            main.post(() -> {
                w.stopLoading();
                w.setWebViewClient(new WebViewClient());
                free.add(w);
            });
        }
    }

    /** Venter, ruller ned et par gange og henter så sidens færdige HTML. */
    private void grabLater(WebView v, int scrollsLeft, long delay, String[] result, CountDownLatch done) {
        main.postDelayed(() -> {
            if (done.getCount() == 0) return;
            if (scrollsLeft > 0) {
                v.evaluateJavascript("window.scrollTo(0, document.body ? document.body.scrollHeight : 0);", null);
                grabLater(v, scrollsLeft - 1, SCROLL_WAIT_MS, result, done);
                return;
            }
            v.evaluateJavascript("(function(){return document.documentElement.outerHTML;})()", value -> {
                try {
                    // Svaret er en JSON-tekststreng ("…") – pak den ud
                    result[0] = value == null || "null".equals(value) ? null : new org.json.JSONArray("[" + value + "]").getString(0);
                } catch (Exception e) {
                    result[0] = null;
                }
                done.countDown();
            });
        }, delay);
    }

    /** Lukker browserne, når kørslen er slut. */
    public void destroy() {
        main.post(() -> {
            for (WebView w : all) {
                try {
                    w.stopLoading();
                    w.destroy();
                } catch (Throwable ignored) {
                }
            }
            all.clear();
            free.clear();
        });
    }
}
