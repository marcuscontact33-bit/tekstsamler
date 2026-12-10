package dk.tekstsamler;

import org.jsoup.Connection;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Comment;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.parser.Parser;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.HashMap;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Gennemgår en hjemmeside og henter teksten fra hver side.
 * Ren Java + jsoup, så den kan testes uden Android.
 */
public class Crawler {

    public static final String USER_AGENT = "Mozilla/5.0 (Linux; Android 15) TekstSamler/1.0";

    public static class Block {
        public final String type; // h1..h6, li, pre, p
        public final String text;
        public final boolean visitor; // kommentar/anmeldelse skrevet af en besøgende
        Block(String type, String text) { this(type, text, false); }
        Block(String type, String text, boolean visitor) { this.type = type; this.text = text; this.visitor = visitor; }
    }

    public static class Page {
        public final String url, title, section;
        public final List<Block> blocks;
        /** Sidens dato (yyyy-mm-dd) eller null, by, sprog og sidetype. */
        public String date, city, lang, type;
        public int linkCount;
        public Page(String url, String title, List<Block> blocks) { this(url, title, blocks, ""); }
        public Page(String url, String title, List<Block> blocks, String section) {
            this.url = url; this.title = title; this.blocks = blocks; this.section = section;
        }
        /** Kopi med andre tekstblokke, men samme oplysninger om siden. */
        public Page withBlocks(List<Block> newBlocks) {
            Page p = new Page(url, title, newBlocks, section);
            p.date = date; p.city = city; p.lang = lang; p.type = type; p.linkCount = linkCount;
            return p;
        }
    }

    public interface Listener {
        void onPage(int count, Page page);
        void onLog(String message);
        boolean isCancelled();
    }

    public static class Result {
        public final String startUrl;
        public final List<Page> pages;
        public final int notFetched;
        /** Afsnit → {sider hentet, sider sprunget over pga. grænsen pr. afsnit}, i den rækkefølge de blev fundet. */
        public final Map<String, int[]> sections;
        /** Sti appen holdt sig under, eller null for hele sitet. */
        public final String pathPrefix;
        /** Sider der blev hentet men ikke kom med: for gamle, oversigtssider (kun links), uden dato. */
        public int tooOld, listings, undated;
        /** true hvis hentningen stoppede tidligt, fordi hukommelsen var ved at være brugt. */
        public boolean memoryStopped;
        Result(String startUrl, List<Page> pages, int notFetched, Map<String, int[]> sections, String pathPrefix) {
            this.startUrl = startUrl; this.pages = pages; this.notFetched = notFetched;
            this.sections = sections; this.pathPrefix = pathPrefix;
        }
    }

    private static final Set<String> SKIP_EXT = new HashSet<>(Arrays.asList(
            "pdf", "jpg", "jpeg", "png", "gif", "webp", "svg", "ico", "bmp", "zip", "rar", "7z", "gz",
            "tar", "mp3", "mp4", "mov", "avi", "wmv", "webm", "doc", "docx", "xls", "xlsx", "ppt",
            "pptx", "css", "js", "json", "xml", "rss", "woff", "woff2", "ttf", "eot", "exe", "dmg", "apk"));

    private static final String REMOVE_ALWAYS =
            "script, style, noscript, template, svg, canvas, iframe, object, embed, button, select, input, textarea, option";
    // NB: <form> fjernes IKKE – mange forumsystemer (Invision, vBulletin …) lægger selve indlæggene inde i en formular
    private static final String MENUS = "nav, header, footer, aside";
    private static final String HIDDEN = "[hidden], [aria-hidden=true], [style*=display:none], [style*=display: none], [id*=cookie], [class*=cookie]";

    private static final Set<String> HEADING_LI_PRE = new HashSet<>(Arrays.asList("h1", "h2", "h3", "h4", "h5", "h6", "li", "pre"));

    private static final Set<String> BLOCK_TAGS = new HashSet<>(Arrays.asList(
            "address", "article", "blockquote", "dd", "details", "dialog", "div", "dl", "dt", "fieldset",
            "figcaption", "figure", "h1", "h2", "h3", "h4", "h5", "h6", "hgroup", "hr", "li", "main", "ol",
            "p", "pre", "section", "summary", "table", "tbody", "thead", "tfoot", "tr", "ul", "caption",
            "nav", "header", "footer", "aside"));

    /** Tråde med stor stak (16 MB): indviklede sider kan ellers løbe tør for stak inde i systemkode og få appen til at gå ned. */
    public static java.util.concurrent.ThreadFactory bigStackThreads(String name) {
        final java.util.concurrent.atomic.AtomicInteger n = new java.util.concurrent.atomic.AtomicInteger();
        return r -> {
            Thread t = new Thread(null, r, name + "-" + n.incrementAndGet(), 16L * 1024 * 1024);
            t.setDaemon(true);
            return t;
        };
    }

    private final int maxPages;
    private final long delayMs;
    private final boolean keepMenus;
    private final int threads;
    private final int timeoutMs = 20000;
    private int sectionCap = 0;            // 0 = ingen grænse pr. afsnit
    private boolean onlyUnderPath = false;
    private java.time.LocalDate minDate = null; // kun sider fra denne dato og frem (null = alle)
    private boolean anonymize = false;
    private boolean skipListings = true;
    private final java.util.Random random = new java.util.Random(42);

    /** Kun sider fra de seneste så mange måneder (0 = alle). */
    public Crawler monthsBack(int months) { this.minDate = months > 0 ? java.time.LocalDate.now().minusMonths(months) : null; return this; }

    /** Fjern telefonnumre, mails, links og navne fra teksten, før den gemmes. */
    public Crawler anonymize(boolean on) { this.anonymize = on; return this; }
    private static final int MAX_QUEUE = 50000;
    /** Højst så mange varianter (?…) af samme adresse – filter-søgninger kan give uendeligt mange. */
    private static final int MAX_QUERY_VARIANTS = 20;
    /** Stop pænt og gem, når så stor en del af appens hukommelse er brugt. */
    private static final double MEMORY_STOP = 0.6; // resten skal bruges til skabeloner, ordtælling og dokument
    private static volatile boolean memoryLow = false;

    /** Parametre der kun sporer/sorterer og ikke giver nyt indhold – fjernes fra adressen. */
    private static final Set<String> DROP_PARAMS = new HashSet<>(Arrays.asList(
            "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content", "fbclid", "gclid", "sid", "phpsessid",
            "csrfkey", "sortby", "sortdirection", "sort", "order", "orderby", "dir", "advancedsearchform", "ref", "replytocom"));
    /** Adresser med disse dele giver ikke brugerskrevet indhold (søgning, log ind, aktivitet, profiler …). */
    private static final String[] JUNK_PATH = {"/search", "/soeg", "/søg", "/login", "/logout", "/log-ind", "/register",
            "/signup", "/opret", "/lostpassword", "/glemt", "/cart", "/kurv", "/checkout", "/account", "/konto", "/discover",
            "/notifications", "/messenger", "/badges", "/followers", "/following", "/reputation", "/feed", "/rss",
            "/print", "/share", "/del-", "/cdn-cgi/", "/wp-json", "/xmlrpc", "/calendar", "/kalender", "/online", "/staff",
            "/leaderboard", "/clubs", "/gallery", "/galleri", "/tags/", "/tag/"};
    private static final String[] JUNK_PARAM = {"do=", "csrfkey=", "advancedsearchform", "share=", "print=", "action=login",
            "action=register", "mode=login", "mode=register", "q=", "query=", "search=", "s="};

    /**
     * Gør en fundet adresse klar til køen: fjerner sporings-/sorteringsparametre og afviser adresser der aldrig
     * giver brugerskrevet tekst. Returnerer null hvis adressen skal springes over.
     */
    static String cleanUrl(String url) {
        if (url == null) return null;
        String lower = url.toLowerCase(Locale.ROOT);
        int q = url.indexOf('?');
        String pathPart = q >= 0 ? lower.substring(0, q) : lower;
        for (String j : JUNK_PATH) if (pathPart.contains(j)) return null;
        if (q < 0) return url;
        String query = url.substring(q + 1);
        String lq = lower.substring(q + 1);
        for (String j : JUNK_PARAM) {
            if (lq.startsWith(j) || lq.contains("&" + j)) return null;
        }
        StringBuilder kept = new StringBuilder();
        for (String param : query.split("&")) {
            if (param.isEmpty()) continue;
            int eq = param.indexOf('=');
            String name = (eq >= 0 ? param.substring(0, eq) : param).toLowerCase(Locale.ROOT);
            if (DROP_PARAMS.contains(name) || name.startsWith("utm_")) continue;
            if (kept.length() > 0) kept.append('&');
            kept.append(param);
        }
        return kept.length() == 0 ? url.substring(0, q) : url.substring(0, q) + "?" + kept;
    }

    /** 64-bit fingeraftryk af en adresse – fylder langt mindre i hukommelsen end selve teksten. */
    static long hash64(String s) {
        long h = 0xcbf29ce484222325L;
        for (int i = 0; i < s.length(); i++) {
            h ^= s.charAt(i);
            h *= 0x100000001b3L;
        }
        return h;
    }

    /** Mængde af 64-bit tal uden objekter pr. element (ca. 16 byte pr. adresse i stedet for flere hundrede). */
    static final class LongSet {
        private long[] table = new long[1 << 12];
        private int size;
        private boolean hasZero;

        boolean add(long v) {
            if (v == 0) { if (hasZero) return false; hasZero = true; size++; return true; }
            if ((size + 1) * 2 > table.length) grow();
            int mask = table.length - 1, i = (int) (v ^ (v >>> 32)) & mask;
            while (table[i] != 0) { if (table[i] == v) return false; i = (i + 1) & mask; }
            table[i] = v;
            size++;
            return true;
        }

        boolean contains(long v) {
            if (v == 0) return hasZero;
            int mask = table.length - 1, i = (int) (v ^ (v >>> 32)) & mask;
            while (table[i] != 0) { if (table[i] == v) return true; i = (i + 1) & mask; }
            return false;
        }

        private void grow() {
            long[] old = table;
            table = new long[old.length * 2];
            int mask = table.length - 1;
            for (long v : old) {
                if (v == 0) continue;
                int i = (int) (v ^ (v >>> 32)) & mask;
                while (table[i] != 0) i = (i + 1) & mask;
                table[i] = v;
            }
        }
    }

    /** Kaldes når en ny kørsel starter. */
    public static void resetMemoryFlag() { memoryLow = false; }

    /** Er appens hukommelse ved at være brugt op? */
    static boolean memoryNearlyFull() {
        Runtime rt = Runtime.getRuntime();
        return (rt.totalMemory() - rt.freeMemory()) > rt.maxMemory() * MEMORY_STOP;
    }

    /** Højst så mange sider fra hvert afsnit af sitet (0 = ingen grænse). */
    public Crawler sectionCap(int cap) { this.sectionCap = Math.max(0, cap); return this; }

    /** Hent kun sider under start-adressens sti, fx forum.dk/biler/. */
    public Crawler onlyUnderPath(boolean on) { this.onlyUnderPath = on; return this; }

    /** Mapperne en side ligger i: /forum/biler/traad-1 → [forum, biler]; /bog_1/index.html → [] . */
    static List<String> dirParts(String url) {
        List<String> parts = new ArrayList<>();
        try {
            String path = new URI(url).getPath();
            if (path == null) return parts;
            for (String p : path.split("/")) if (!p.isEmpty()) parts.add(p.toLowerCase(Locale.ROOT));
        } catch (Exception e) {
            return parts;
        }
        if (!parts.isEmpty() && parts.get(parts.size() - 1).contains(".")) parts.remove(parts.size() - 1); // index.html o.l.
        if (!parts.isEmpty()) parts.remove(parts.size() - 1); // selve siden
        return parts;
    }

    /** Undermapper set under hver topmappe (højst MAX_SUB+1 gemmes). Kun brugt i koordinator-tråden. */
    private final Map<String, Set<String>> children = new HashMap<>();
    private static final int MAX_SUB = 20;

    private void register(String url) {
        List<String> d = dirParts(url);
        if (d.size() < 2) return;
        Set<String> c = children.computeIfAbsent(d.get(0), k -> new HashSet<>());
        if (c.size() <= MAX_SUB) c.add(d.get(1));
    }

    /**
     * Afsnittet en adresse hører til. /annonce/123 → "annonce", /forum/biler/traad-1 → "forum/biler".
     * Har en topmappe rigtig mange undermapper (fx /tag/love/, /tag/humor/ …), er topmappen ét afsnit.
     * Sider direkte i roden (/om-os) → "" (forside og løse sider).
     */
    String sectionOf(String url) {
        List<String> d = dirParts(url);
        if (d.isEmpty()) return "";
        if (d.size() == 1) return d.get(0);
        Set<String> c = children.get(d.get(0));
        return c != null && c.size() > MAX_SUB ? d.get(0) : d.get(0) + "/" + d.get(1);
    }

    /** Endelig afsnitsnøgle: et afsnit på 2 niveauer lægges sammen med topmappen, hvis den fik for mange undermapper. */
    private String finalSection(String key) {
        int slash = key.indexOf('/');
        if (slash < 0) return key;
        Set<String> c = children.get(key.substring(0, slash));
        return c != null && c.size() > MAX_SUB ? key.substring(0, slash) : key;
    }

    /** Stien appen skal holde sig under, ud fra start-adressen ("/biler"), eller null. */
    static String pathPrefixOf(String url) {
        try {
            String path = new URI(url).getPath();
            if (path == null) return null;
            int slash = path.lastIndexOf('/');
            if (path.substring(slash + 1).contains(".")) path = path.substring(0, slash); // fx /biler/index.html
            path = Txt.stripTrailingSlashes(path);
            return path.isEmpty() ? null : path;
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean underPrefix(String url, String prefix) {
        if (prefix == null) return true;
        try {
            String path = new URI(url).getPath();
            if (path == null) return false;
            String lp = path.toLowerCase(Locale.ROOT), pp = prefix.toLowerCase(Locale.ROOT);
            return lp.equals(pp) || lp.startsWith(pp + "/");
        } catch (Exception e) {
            return false;
        }
    }

    public Crawler(int maxPages, long delayMs, boolean keepMenus) {
        this(maxPages, delayMs, keepMenus, 1);
    }

    /** @param threads antal sider der hentes samtidig fra samme website */
    public Crawler(int maxPages, long delayMs, boolean keepMenus, int threads) {
        this.maxPages = maxPages;
        this.delayMs = delayMs;
        this.keepMenus = keepMenus;
        this.threads = Math.max(1, threads);
    }

    // ---------------------------------------------------------------- URL'er

    static String normalize(String url) {
        try {
            URI u = new URI(url.trim()).normalize();
            String scheme = u.getScheme() == null ? null : u.getScheme().toLowerCase(Locale.ROOT);
            String host = u.getHost() == null ? null : u.getHost().toLowerCase(Locale.ROOT);
            if (scheme == null || host == null) return null;
            String path = u.getRawPath();
            if (path == null || path.isEmpty()) path = "/";
            if (path.length() > 1 && path.endsWith("/")) path = Txt.stripTrailingSlashes(path);
            if (path.isEmpty()) path = "/";
            String port = u.getPort() == -1 ? "" : ":" + u.getPort();
            String query = u.getRawQuery() == null ? "" : "?" + u.getRawQuery();
            return scheme + "://" + host + port + path + query;
        } catch (Exception e) {
            return null;
        }
    }

    public static String siteKey(String url) {
        try {
            URI u = new URI(url);
            String h = u.getHost().toLowerCase(Locale.ROOT);
            if (h.startsWith("www.")) h = h.substring(4);
            return u.getPort() == -1 ? h : h + ":" + u.getPort();
        } catch (Exception e) {
            return "";
        }
    }

    private static boolean isPageOnSite(String url, String site) {
        if (url == null) return false;
        if (!url.startsWith("http://") && !url.startsWith("https://")) return false;
        if (!siteKey(url).equals(site)) return false;
        try {
            String path = new URI(url).getPath();
            if (path == null) return true;
            String last = path.substring(path.lastIndexOf('/') + 1);
            int dot = last.lastIndexOf('.');
            if (dot >= 0 && SKIP_EXT.contains(last.substring(dot + 1).toLowerCase(Locale.ROOT))) return false;
        } catch (Exception e) {
            return false;
        }
        return true;
    }

    // ---------------------------------------------------------------- robots.txt

    private static class Robots {
        final List<String> disallow = new ArrayList<>();
        final List<String> allow = new ArrayList<>();
        final List<String> sitemaps = new ArrayList<>();

        static Robots parse(String text) {
            Robots r = new Robots();
            if (text == null) return r;
            boolean inStar = false, lastWasAgent = false;
            for (String raw : text.split("\n")) {
                int hash = raw.indexOf('#');
                String line = (hash >= 0 ? raw.substring(0, hash) : raw).trim();
                int c = line.indexOf(':');
                if (c < 0) continue;
                String key = line.substring(0, c).trim().toLowerCase(Locale.ROOT);
                String val = line.substring(c + 1).trim();
                switch (key) {
                    case "user-agent":
                        boolean star = val.equals("*");
                        inStar = lastWasAgent ? (inStar || star) : star;
                        lastWasAgent = true;
                        break;
                    case "disallow":
                        lastWasAgent = false;
                        if (inStar && !val.isEmpty()) r.disallow.add(val);
                        break;
                    case "allow":
                        lastWasAgent = false;
                        if (inStar && !val.isEmpty()) r.allow.add(val);
                        break;
                    case "sitemap":
                        r.sitemaps.add(line.substring(c + 1).trim());
                        break;
                    default:
                        lastWasAgent = false;
                }
            }
            return r;
        }

        boolean allowed(String url) {
            String path;
            try {
                URI u = new URI(url);
                path = (u.getRawPath() == null ? "/" : u.getRawPath()) + (u.getRawQuery() == null ? "" : "?" + u.getRawQuery());
            } catch (Exception e) {
                return true;
            }
            int bestDis = -1, bestAllow = -1;
            for (String d : disallow) if (matches(path, d)) bestDis = Math.max(bestDis, d.length());
            for (String a : allow) if (matches(path, a)) bestAllow = Math.max(bestAllow, a.length());
            return bestDis < 0 || bestAllow >= bestDis;
        }

        /** robots.txt-regel: præfiks med * som joker og $ som "slut her" – uden regex. */
        static boolean matches(String path, String rule) {
            boolean anchored = rule.endsWith("$");
            String r = anchored ? rule.substring(0, rule.length() - 1) : rule;
            return glob(path, 0, r, 0, anchored);
        }

        private static boolean glob(String s, int si, String p, int pi, boolean anchored) {
            while (pi < p.length()) {
                char c = p.charAt(pi);
                if (c == '*') {
                    while (pi < p.length() && p.charAt(pi) == '*') pi++;
                    if (pi == p.length()) return true;
                    for (int k = si; k <= s.length(); k++) if (glob(s, k, p, pi, anchored)) return true;
                    return false;
                }
                if (si >= s.length() || s.charAt(si) != c) return false;
                si++;
                pi++;
            }
            return !anchored || si == s.length();
        }
    }

    // ---------------------------------------------------------------- hentning

    /** Giver de cookies (fx "jeg er over 18" eller login), der skal sendes med til en adresse. */
    public interface CookieSource {
        String cookiesFor(String url);
    }

    private CookieSource cookieSource;
    private String userAgent = USER_AGENT;

    /** Send gemte cookies med (fra appens indbyggede browser). */
    public Crawler cookies(CookieSource c) { this.cookieSource = c; return this; }

    /** Præsentér appen som denne browser (samme som den indbyggede, så sites genkender svaret). */
    public Crawler userAgent(String ua) { if (ua != null && !ua.isEmpty()) this.userAgent = ua; return this; }

    private Connection.Response get(String url, boolean anyType) throws Exception {
        Connection c = Jsoup.connect(url);
        if (cookieSource != null) {
            try {
                String ck = cookieSource.cookiesFor(url);
                if (ck != null && !ck.isEmpty()) c.header("Cookie", ck);
            } catch (Throwable ignored) {
            }
        }
        return c
                .userAgent(userAgent)
                .header("Accept-Language", "da,en;q=0.8")
                .timeout(timeoutMs)
                .followRedirects(true)
                .ignoreHttpErrors(true)
                .ignoreContentType(anyType)
                .maxBodySize(anyType ? 60 * 1024 * 1024 : 5 * 1024 * 1024)
                .execute();
    }

    private static final Pattern SM_URL = Pattern.compile("(?s)<(?:url|sitemap)>(.*?)</(?:url|sitemap)>");
    private static final Pattern SM_LOC = Pattern.compile("(?s)<loc>\\s*(.*?)\\s*</loc>");
    private static final Pattern SM_MOD = Pattern.compile("(?s)<lastmod>\\s*(.*?)\\s*</lastmod>");
    private static final int MAX_SITEMAP_FILES = 100, MAX_SITEMAP_URLS = 100000;

    /** Adresser fra sitemap.xml (inkl. sitemap-index) med deres ændringsdato, hvis den står der. */
    private int sitemapTooOld;

    private List<String[]> sitemapUrls(String startUrl, Robots robots, Listener l) {
        sitemapTooOld = 0;
        Deque<String> queue = new ArrayDeque<>(robots.sitemaps);
        queue.add(URI.create(startUrl).resolve("/sitemap.xml").toString());
        Set<String> seen = new HashSet<>();
        List<String[]> urls = new ArrayList<>();
        while (!queue.isEmpty() && seen.size() < MAX_SITEMAP_FILES && urls.size() < MAX_SITEMAP_URLS && !l.isCancelled()) {
            String sm = queue.poll();
            if (!seen.add(sm)) continue;
            try {
                Connection.Response r = get(sm, true);
                if (r.statusCode() != 200) continue;
                String xml = r.body();
                boolean index = xml.contains("<sitemapindex");
                Matcher m = SM_URL.matcher(xml);
                while (m.find()) {
                    Matcher loc = SM_LOC.matcher(m.group(1));
                    if (!loc.find()) continue;
                    String u = org.jsoup.parser.Parser.unescapeEntities(loc.group(1), false);
                    if (index) { queue.add(u); continue; }
                    Matcher mod = SM_MOD.matcher(m.group(1));
                    if (minDate != null && mod.find()) {
                        java.time.LocalDate d = Metadata.parse(mod.group(1));
                        if (d != null && d.isBefore(minDate)) { sitemapTooOld++; urls.add(new String[]{u, "old"}); continue; } // for gammel
                    }
                    urls.add(new String[]{u, null});
                    if (urls.size() >= MAX_SITEMAP_URLS) break;
                }
                xml = null;
            } catch (Throwable ignored) {
            }
        }
        if (!urls.isEmpty()) l.onLog("Sitemap: " + urls.size() + " adresser fundet");
        return urls;
    }

    /** Resultatet af at hente én side (laves i en arbejdstråd). */
    private static class Fetched {
        final String url;
        final long order;          // rækkefølge siden blev fundet i
        String skip;               // besked hvis siden springes over
        String finalUrl, title, city, lang, crumb;
        java.time.LocalDate date;
        boolean tooOld, listing, profile, rendered;
        int linkCount;
        List<Block> blocks;
        List<String> links;
        final String section;
        Fetched(String url, long order, String section) { this.url = url; this.order = order; this.section = section; }
    }

    /** Henter titel, links, dato, tekst m.m. fra en side. Returnerer antal tegn tekst. */
    private int process(Fetched f, Document doc, String finalUrl, String site, String prefix) {
        String title = doc.title().trim();
        if (title.isEmpty()) {
            Element h1 = doc.selectFirst("h1");
            title = h1 != null && !h1.text().isEmpty() ? h1.text() : finalUrl;
        }
        List<String> links = new ArrayList<>();
        for (Element a : doc.select("a[href]")) {
            String href = a.attr("href").trim();
            if (href.isEmpty() || href.startsWith("#") || href.startsWith("mailto:") || href.startsWith("tel:") || href.startsWith("javascript:")) continue;
            String n = cleanUrl(normalize(a.absUrl("href")));   // søge-/filter-/profillinks tælles ikke med
            if (n != null && isPageOnSite(n, site) && underPrefix(n, prefix)) links.add(n);
        }
        f.finalUrl = finalUrl;
        f.links = links;
        f.date = Metadata.findDate(doc);                       // før scripts fjernes (JSON-LD)
        f.crumb = Metadata.findCrumb(doc, doc.selectFirst("h1") != null ? doc.selectFirst("h1").text() : title);
        f.profile = Metadata.isProfileUrl(finalUrl);
        Set<String> authors = anonymize ? Metadata.findAuthors(doc) : null; // før menuer fjernes
        if (anonymize && f.profile) authors.addAll(Metadata.profileNames(finalUrl, doc)); // profilens eget brugernavn
        List<Block> blocks = extract(doc, keepMenus);
        f.city = Metadata.findCity(title, blocks);
        f.lang = Metadata.findLanguage(blocks);
        if (anonymize) {
            blocks = Metadata.scrub(blocks, authors);
            title = Metadata.scrub(title, authors);
            if (f.crumb != null) f.crumb = Metadata.scrub(f.crumb, authors);
        }
        f.title = title;
        f.blocks = blocks;
        f.tooOld = minDate != null && f.date != null && f.date.isBefore(minDate);
        int chars = 0;
        for (Block b : blocks) chars += b.text.length();
        f.listing = links.size() >= 20 && chars < links.size() * 80; // mest links, lidt tekst
        return chars;
    }

    /** Åbner en side i en rigtig browser (med JavaScript) og returnerer den færdige HTML, eller null. */
    public interface Renderer {
        String render(String url) throws Exception;
    }

    private Renderer renderer;
    /** Sider med færre tegn tekst end dette, og med JavaScript, åbnes i browseren. */
    private static final int JS_MIN_CHARS = 400;

    /** Brug en browser til sider der kræver JavaScript (null = slået fra). */
    public Crawler renderer(Renderer r) { this.renderer = r; return this; }

    private Fetched fetch(String url, long order, String section, String site, String prefix) {
        Fetched f = new Fetched(url, order, section);
        try {
            Connection.Response r;
            try {
                r = get(url, false);
            } catch (org.jsoup.UnsupportedMimeTypeException e) {
                f.skip = ""; // ikke en webside – stille
                return f;
            } catch (Exception e) {
                f.skip = "Fejl: " + url + " (" + e.getMessage() + ")";
                return f;
            }
            if (r.statusCode() == 429 || r.statusCode() == 503) {
                // Serveren beder os sætte farten ned – vent og prøv én gang til
                Thread.sleep(3000 + delayMs * 4);
                r = get(url, false);
            }
            if (r.statusCode() != 200) {
                f.skip = r.statusCode() + ": " + url;
                return f;
            }
            String finalUrl = normalize(r.url().toString());
            if (finalUrl == null || !siteKey(finalUrl).equals(site) || !underPrefix(finalUrl, prefix)) {
                f.skip = "";
                return f;
            }
            Document doc = r.parse();
            int scripts = doc.select("script").size();
            int chars = process(f, doc, finalUrl, site, prefix);
            // Næsten ingen tekst, men JavaScript: siden bygges først i browseren – åbn den i den indbyggede browser
            if (renderer != null && scripts > 0 && chars < JS_MIN_CHARS) {
                String html = renderer.render(finalUrl);
                if (html != null && !html.isEmpty()) {
                    Document rendered = Jsoup.parse(html, finalUrl);
                    Fetched g = new Fetched(url, order, section);
                    int c2 = process(g, rendered, finalUrl, site, prefix);
                    if (c2 > chars) {
                        f.finalUrl = g.finalUrl; f.links = g.links; f.date = g.date; f.crumb = g.crumb; f.profile = g.profile;
                        f.city = g.city; f.lang = g.lang; f.title = g.title; f.blocks = g.blocks; f.tooOld = g.tooOld;
                        f.listing = g.listing; f.rendered = true;
                    }
                }
            }
        } catch (Throwable e) {
            f.skip = "Fejl: " + url + " (" + e.getMessage() + ")";
        } finally {
            if (delayMs > 0) {
                try { Thread.sleep(delayMs); } catch (InterruptedException ignored) { }
            }
        }
        return f;
    }

    /**
     * Adresser der venter på at blive hentet, delt op efter afsnit. Der hentes på skift fra hvert afsnit
     * (lige mange fra hver del af sitet), og inden for et afsnit vælges tilfældigt (et jævnt udsnit).
     */
    private class Pending {
        final Map<String, List<String>> bySection = new HashMap<>();
        final List<String> order = new ArrayList<>();
        int next = 0, size = 0;

        void add(String url) {
            String sec = sectionOf(url);
            List<String> list = bySection.get(sec);
            if (list == null) { list = new ArrayList<>(); bySection.put(sec, list); order.add(sec); }
            list.add(url);
            size++;
        }

        /** Næste adresse fra næste afsnit der ikke er fyldt op, eller null. */
        String poll(Map<String, Integer> taken) {
            for (int i = 0; i < order.size(); i++) {
                String sec = order.get((next + i) % order.size());
                List<String> list = bySection.get(sec);
                if (list.isEmpty()) continue;
                if (sectionCap > 0 && taken.getOrDefault(sec, 0) >= capFor(sec)) continue;
                next = (next + i + 1) % order.size();
                int idx = random.nextInt(list.size());
                String url = list.get(idx);
                list.set(idx, list.get(list.size() - 1));
                list.remove(list.size() - 1);
                size--;
                return url;
            }
            return null;
        }

        /** Adresser der aldrig blev hentet, fordi deres afsnit var fyldt op. */
        void countSkipped(Map<String, int[]> sections) {
            for (Map.Entry<String, List<String>> e : bySection.entrySet()) {
                if (!e.getValue().isEmpty()) sections.computeIfAbsent(e.getKey(), k -> new int[2])[1] += e.getValue().size();
            }
        }
    }

    /** Brødkrumme-dele set i hvert adresse-afsnit (fx /topic/ → {Anmeldelser København, Anmeldelser Jylland}). */
    private final Map<String, Set<String>> partsInSection = new HashMap<>();

    /** Grænsen for et adresse-afsnit: grænsen pr. del gange antal dele, der er set i det. */
    private int capFor(String urlSection) {
        Set<String> parts = partsInSection.get(urlSection);
        return sectionCap * Math.max(1, parts == null ? 1 : parts.size());
    }

    public Result crawl(String startUrl, Listener l) throws Exception {
        if (!startUrl.contains("://")) startUrl = "https://" + startUrl;

        Connection.Response first;
        try {
            first = get(startUrl, false);
        } catch (Exception e) {
            if (!startUrl.startsWith("https://")) throw e;
            first = get("http://" + startUrl.substring(8), false); // prøv uden https
        }
        startUrl = first.url().toString();
        final String site = siteKey(startUrl);
        final String prefix = onlyUnderPath ? pathPrefixOf(startUrl) : null;
        if (prefix != null) l.onLog("Henter kun sider under " + prefix + "/");
        if (minDate != null) l.onLog("Kun sider fra " + minDate + " og frem");

        Robots robots;
        try {
            Connection.Response rr = get(URI.create(startUrl).resolve("/robots.txt").toString(), true);
            robots = Robots.parse(rr.statusCode() == 200 ? rr.body() : null);
        } catch (Exception e) {
            robots = Robots.parse(null);
        }

        Pending pending = new Pending();
        LongSet seen = new LongSet();                         // adresser der er set (som 64-bit fingeraftryk)
        Map<String, Integer> queryVariants = new HashMap<>(); // sti → antal ?-varianter set
        long nextOrder = 0;
        int tooOldSitemap = 0;
        String n0 = normalize(startUrl);
        seen.add(hash64(n0));
        register(n0);
        pending.add(n0);
        // Sitemap giver et overblik over hele sitet, så udsnittet kan blive jævnt fra starten.
        // Sider der ifølge sitemap er ældre end grænsen springes over.
        for (String[] sm : sitemapUrls(startUrl, robots, l)) {
            String n = cleanUrl(normalize(sm[0]));
            if (n == null || !seen.add(hash64(n)) || !isPageOnSite(n, site) || !underPrefix(n, prefix)) continue;
            // også gamle sider huskes som set, så de ikke hentes via links
            if ("old".equals(sm[1])) continue;
            register(n);
            pending.add(n);
        }
        tooOldSitemap = sitemapTooOld;
        if (tooOldSitemap > 0) l.onLog(tooOldSitemap + " sider i sitemap er ældre end grænsen og springes over");

        List<Fetched> done = new ArrayList<>();
        Map<String, Integer> taken = new HashMap<>();            // afsnit → sider hentet eller i gang
        Map<String, Integer> partTaken = new HashMap<>();        // brødkrumme-del → sider gemt
        Map<String, Integer> partSkipped = new HashMap<>();
        int profiles = 0, renderedPages = 0;
        Map<String, int[]> sections = new java.util.LinkedHashMap<>(); // afsnit → {-, sprunget over}
        LongSet fingerprints = new LongSet();
        Map<String, Block> internBlocks = new HashMap<>(); // samme tekst på mange sider gemmes kun én gang
        int tooOld = tooOldSitemap, listings = 0, undated = 0, fetches = 0;
        // Højst så mange hentninger i alt, så et site med mest gamle sider ikke henter i det uendelige
        int maxFetches = maxPages * (minDate != null ? 5 : 3) + 200;
        ExecutorService pool = Executors.newFixedThreadPool(threads, bigStackThreads("hent"));
        ExecutorCompletionService<Fetched> ecs = new ExecutorCompletionService<>(pool);
        int inFlight = 0;
        try {
            while (!l.isCancelled()) {
                // Fyld arbejdstrådene op med nye sider – på skift fra hvert afsnit
                while (inFlight < threads && done.size() + inFlight < maxPages && fetches < maxFetches) {
                    String url = pending.poll(taken);
                    if (url == null) break;
                    if (!robots.allowed(url)) {
                        l.onLog("Spring over (robots.txt): " + url);
                        continue;
                    }
                    final long ord = nextOrder++;
                    final String sec = sectionOf(url);
                    taken.merge(sec, 1, Integer::sum);
                    ecs.submit(() -> fetch(url, ord, sec, site, prefix));
                    inFlight++;
                    fetches++;
                }
                if (inFlight == 0) break; // intet mere at hente (eller grænsen er nået)
                if (!memoryLow && memoryNearlyFull()) {
                    System.gc();
                    if (memoryNearlyFull()) {
                        memoryLow = true;
                        l.onLog("Hukommelsen er ved at være brugt – stopper hentningen og gemmer det hentede");
                    }
                }
                if (memoryLow) {
                    // Hent ikke flere sider; vent kun på dem der allerede er i gang
                    while (inFlight > 0) {
                        Future<Fetched> rest = ecs.poll(30, TimeUnit.SECONDS);
                        if (rest == null) break;
                        inFlight--;
                    }
                    break;
                }

                Future<Fetched> fut = ecs.poll(300, TimeUnit.MILLISECONDS);
                if (fut == null) continue;
                inFlight--;
                Fetched f = fut.get();
                if (f.skip != null) {
                    taken.merge(f.section, -1, Integer::sum); // pladsen i afsnittet bruges til en anden side
                    if (!f.skip.isEmpty()) l.onLog(f.skip);
                    continue;
                }
                seen.add(hash64(f.finalUrl));
                for (String link : f.links) {
                    String n = cleanUrl(link);
                    if (n == null || !seen.add(hash64(n))) continue;
                    int q = n.indexOf('?');
                    if (q >= 0 && queryVariants.merge(n.substring(0, q), 1, Integer::sum) > MAX_QUERY_VARIANTS) continue;
                    register(n);
                    if (pending.size >= MAX_QUEUE) continue;
                    pending.add(n);
                }
                f.linkCount = f.links.size();
                f.links = null; // linklisten skal ikke blive liggende i hukommelsen
                // Samme tekst (menuer, skabelon) på mange sider: gem kun ét eksemplar
                for (int bi = 0; bi < f.blocks.size(); bi++) {
                    Block b = f.blocks.get(bi);
                    if (b.text.length() > 4000) continue;
                    Block same = internBlocks.putIfAbsent(b.text, b); // nøglen er selve teksten (ingen kopi)
                    if (same != null && same != b && same.visitor == b.visitor && same.type.equals(b.type)) f.blocks.set(bi, same);
                }
                // Oversigtssider (mest links) og for gamle sider bruges kun til at finde andre sider
                boolean drop = false;
                String part = f.crumb != null ? "»" + f.crumb : null;
                if (part != null) partsInSection.computeIfAbsent(f.section, k -> new HashSet<>()).add(part);
                if (f.listing && skipListings) { listings++; drop = true; }
                else if (f.tooOld) { tooOld++; drop = true; }
                else if (sectionCap > 0 && part != null && partTaken.getOrDefault(part, 0) >= sectionCap) {
                    partSkipped.merge(part, 1, Integer::sum); drop = true;           // denne del af sitet er fyldt op
                }
                else if (!fingerprints.add(hash64(fingerprint(f.blocks))) || done.size() >= maxPages) drop = true;
                if (!drop && part != null) partTaken.merge(part, 1, Integer::sum);
                if (drop) {
                    taken.merge(f.section, -1, Integer::sum);
                    continue;
                }
                if (f.date == null) undated++;
                if (f.rendered) renderedPages++;
                done.add(f);
                Page p = new Page(f.finalUrl, f.title, f.blocks, f.section);
                l.onPage(done.size(), p);
            }
        } finally {
            pool.shutdownNow();
        }
        pending.countSkipped(sections);

        // Endelige afsnit (nu hvor vi ved, hvilke mapper der har mange undermapper)
        Map<String, int[]> finalSections = new java.util.LinkedHashMap<>();
        for (Fetched f : done) finalSections.computeIfAbsent(groupOf(f), k -> new int[2]);
        for (Map.Entry<String, Integer> e : partSkipped.entrySet()) finalSections.computeIfAbsent(e.getKey(), k -> new int[2])[1] += e.getValue();
        for (Map.Entry<String, int[]> e : sections.entrySet()) {
            String k = finalSection(e.getKey());
            Set<String> parts = partsInSection.get(e.getKey());
            if (parts != null && !parts.isEmpty()) continue; // sprunget over i et afsnit med dele: tælles under delene
            finalSections.computeIfAbsent(k, x -> new int[2])[1] += e.getValue()[1];
        }
        // Sorter: afsnit for afsnit, nyeste først, ellers i den rækkefølge siderne blev fundet
        List<String> secOrder = new ArrayList<>(finalSections.keySet());
        done.sort((a, b) -> {
            int c = Integer.compare(secOrder.indexOf(groupOf(a)), secOrder.indexOf(groupOf(b)));
            if (c != 0) return c;
            if (a.date != null && b.date != null && !a.date.equals(b.date)) return b.date.compareTo(a.date);
            if (a.date != null && b.date == null) return -1;
            if (a.date == null && b.date != null) return 1;
            return Long.compare(a.order, b.order);
        });
        List<Page> pages = new ArrayList<>(done.size());
        for (Fetched f : done) {
            String sec = groupOf(f);
            finalSections.get(sec)[0]++;
            Page p = new Page(f.finalUrl, f.title, f.blocks, sec);
            p.date = f.date == null ? null : f.date.toString();
            p.city = f.city;
            p.lang = f.lang;
            p.linkCount = f.linkCount;
            pages.add(p);
        }
        finalSections.values().removeIf(c -> c[0] == 0 && c[1] == 0);
        sections = finalSections;
        boolean limitReached = done.size() >= maxPages && pending.size > 0;
        int skippedBySection = 0;
        for (int[] c : sections.values()) skippedBySection += c[1];
        if (skippedBySection > 0) l.onLog(skippedBySection + " sider sprunget over pga. grænsen på " + sectionCap + " pr. afsnit");
        if (listings > 0) l.onLog(listings + " oversigtssider (mest links) brugt til at finde sider, men ikke gemt");
        if (tooOld > 0) l.onLog(tooOld + " sider var ældre end grænsen og er ikke gemt");
        if (memoryLow) l.onLog("Stoppede tidligt pga. hukommelsen – resultatet er det, der nåede at blive hentet");
        if (renderedPages > 0) l.onLog(renderedPages + " sider krævede JavaScript og blev åbnet i den indbyggede browser");
        Result res = new Result(startUrl, pages, limitReached ? Math.max(1, pending.size) : 0, sections, prefix);
        res.memoryStopped = memoryLow;
        res.tooOld = tooOld;
        res.listings = listings;
        res.undated = undated;
        return res;
    }

    /** Den del af sitet en side tælles under: brødkrummestien hvis den findes, ellers adressens afsnit. */
    private String groupOf(Fetched f) {
        return f.crumb != null ? "»" + f.crumb : finalSection(f.section);
    }

    /** Er afsnittet fyldt op? Så tælles siden som sprunget over. */
    private boolean sectionFull(String url, Map<String, Integer> taken, Map<String, int[]> sections) {
        if (sectionCap <= 0) return false;
        String sec = sectionOf(url);
        if (taken.getOrDefault(sec, 0) < sectionCap) return false;
        sections.computeIfAbsent(sec, k -> new int[2])[1]++;
        return true;
    }

    private static String fingerprint(List<Block> blocks) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-1");
        for (Block b : blocks) md.update((b.text + "\n").getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte x : md.digest()) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    // ---------------------------------------------------------------- tekstudtræk

    public static List<Block> extract(Document doc, boolean keepMenus) {
        doc.select(REMOVE_ALWAYS).remove();
        if (!keepMenus) {
            doc.select(MENUS).remove();
            doc.select(HIDDEN).remove();
        }
        Extractor ex = new Extractor();
        ex.walk(doc.body() != null ? doc.body() : doc);
        ex.flush();
        return ex.blocks;
    }

    /** Kendetegn for områder med kommentarer og anmeldelser fra besøgende. */
    private static final java.util.regex.Pattern VISITOR_AREA = java.util.regex.Pattern.compile(
            "(?i).*(comment|kommentar|review|anmeldelse|testimonial|udtalelse|feedback|disqus|wpdiscuz|trustpilot|guestbook|gæstebog|forum-post|bbpress).*");

    static boolean isVisitorArea(Element el) {
        String key = el.id() + " " + el.className() + " " + el.attr("itemtype");
        if (key.trim().isEmpty()) return false;
        String lk = key.toLowerCase(Locale.ROOT);
        if (Txt.containsAny(lk, "comment-count", "comments-count", "commentcount", "comment-link", "comments-link",
                "comment-number", "comments-number", "no-comments", "nocomments")) return false;
        return VISITOR_AREA.matcher(key).matches();
    }

    private static class Extractor {
        final List<Block> blocks = new ArrayList<>();
        final StringBuilder buf = new StringBuilder();
        final Deque<String> types = new ArrayDeque<>();
        int visitorDepth = 0;

        Extractor() { types.push("p"); }

        void flush() {
            String type = types.peek();
            String text = buf.toString();
            buf.setLength(0);
            if (!"pre".equals(type)) {
                StringBuilder out = new StringBuilder();
                for (String line : text.split("\n")) {
                    String t = Txt.collapseSpaces(line);
                    if (!t.isEmpty()) {
                        if (out.length() > 0) out.append('\n');
                        out.append(t);
                    }
                }
                text = out.toString();
            } else {
                int a = 0, b = text.length();
                while (a < b && text.charAt(a) == '\n') a++;
                while (b > a && text.charAt(b - 1) == '\n') b--;
                text = text.substring(a, b);
            }
            text = Txt.trimChars(text, "|");
            if (!text.isEmpty()) blocks.add(new Block(type, text, visitorDepth > 0));
        }

        void walk(Node node) {
            for (Node child : node.childNodes()) {
                if (child instanceof Comment) continue;
                if (child instanceof TextNode) {
                    buf.append(((TextNode) child).getWholeText());
                    continue;
                }
                if (!(child instanceof Element)) continue;
                Element el = (Element) child;
                String name = el.normalName();
                if (visitorDepth == 0 && isVisitorArea(el)) {
                    flush();
                    visitorDepth++;
                    walkElement(el, name);
                    flush();
                    visitorDepth--;
                } else {
                    walkElement(el, name);
                }
            }
        }

        void walkElement(Element el, String name) {
            {
                if (name.equals("br")) {
                    buf.append('\n');
                } else if (name.equals("td") || name.equals("th")) {
                    buf.append(" | ");
                    walk(el);
                } else if (name.equals("img")) {
                    // billeder springes over
                } else if (BLOCK_TAGS.contains(name)) {
                    flush();
                    String t;
                    if (HEADING_LI_PRE.contains(name)) t = name;
                    else if ("li".equals(types.peek()) || "pre".equals(types.peek())) t = types.peek();
                    else t = "p";
                    types.push(t);
                    walk(el);
                    flush();
                    types.pop();
                } else {
                    walk(el);
                }
            }
        }
    }
}
