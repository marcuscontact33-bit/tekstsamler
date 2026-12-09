package dk.tekstsamler;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Finder hjemmesidens skabeloner og adskiller dem fra den tekst, der er skrevet på de enkelte sider.
 *
 * 1. Tekst der står på mange sider (menuer, sidebjælker, "Ring til os", sidefod …) er skabelontekst.
 * 2. Sider med (næsten) samme skabelontekst bruger samme skabelon – fx alle forumtråde eller alle annoncer.
 *    De samles som Skabelon 1, 2, 3 … (flest sider først).
 * 3. For hver skabelon laves én kopi af skabelonen, hvor den brugerskrevne tekst er markeret som en plads,
 *    og hver side beholder kun sin egen tekst.
 */
public class TemplateSplitter {

    public static class TemplateBlock {
        public final Crawler.Block block;
        public final int pageCount;
        TemplateBlock(Crawler.Block block, int pageCount) { this.block = block; this.pageCount = pageCount; }
    }

    /** Ét element i kopien af en skabelon: enten skabelontekst eller pladsen hvor brugerens tekst står. */
    public static class SkeletonItem {
        public final Crawler.Block block; // null = plads til brugerskrevet tekst
        SkeletonItem(Crawler.Block block) { this.block = block; }
        public boolean isSlot() { return block == null; }
    }

    public static class Layout {
        public int nr;
        /** Sider (kun deres eget indhold) der bruger skabelonen, i sitets rækkefølge. */
        public final List<Crawler.Page> pages = new ArrayList<>();
        /** Kopi af skabelonen. */
        public final List<SkeletonItem> skeleton = new ArrayList<>();
        public int templateBlocks;
        final Set<Long> signature;
        Layout(Set<Long> signature) { this.signature = signature; }
    }

    public static class Result {
        /** Siderne med kun deres eget indhold, i sitets rækkefølge. */
        public final List<Crawler.Page> pages;
        /** Skabelonerne, flest sider først. */
        public final List<Layout> layouts;
        /** Al skabelontekst, med antal sider den står på. */
        public final List<TemplateBlock> template;
        public final int threshold;
        public final long contentChars, templateChars;
        /** Skabelonnummer for hver side i {@link #pages}. */
        public final Map<Crawler.Page, Integer> layoutOf;
        Result(List<Crawler.Page> pages, List<Layout> layouts, List<TemplateBlock> template, int threshold,
               long contentChars, long templateChars, Map<Crawler.Page, Integer> layoutOf) {
            this.pages = pages; this.layouts = layouts; this.template = template; this.threshold = threshold;
            this.contentChars = contentChars; this.templateChars = templateChars; this.layoutOf = layoutOf;
        }
        public int templatePercent() {
            long all = contentChars + templateChars;
            return all == 0 ? 0 : (int) Math.round(templateChars * 100.0 / all);
        }
    }

    /** Mindste antal sider en tekst skal stå på for at tælle som skabelon på tværs af sitet. */
    static int threshold(int pageCount) {
        return Math.max(3, Math.min(10, (int) Math.ceil(pageCount * 0.2)));
    }

    static String key(String text) {
        return Txt.collapseSpaces(text.toLowerCase(Locale.ROOT));
    }

    /** Linjer der står på flere end så mange sider, er menuer o.l. – også inde i indlægsområder. */
    static final int REPEAT_LIMIT = 3;
    /** Reglen bruges kun på websites med mindst så mange sider (på små sites går for meget igen tilfældigt). */
    static final int REPEAT_MIN_PAGES = 20;

    /** Nøgle til at genkende gentagne linjer: korte linjer sammenlignes uden tal ("12 svar" = "345 svar"). */
    static String repeatKey(String key) {
        return Txt.letterWords(key) <= 8 ? Txt.digitsToHash(key) : key;
    }

    /**
     * Hvor ens to sæt skabelontekst er (0..1). Tekst der kendetegner en sidetype (står på en del af siderne)
     * vægter mest. Tekst der står på næsten alle sider (sidehoved, sidefod) eller kun på få sider
     * (fx "På lager (19 stk.)" eller et kategorinavn) vægter lidt, så den hverken samler eller deler skabeloner.
     */
    private static double similarity(Set<Long> a, Set<Long> b, Map<Long, Double> weight) {
        if (a.isEmpty() && b.isEmpty()) return 1;
        double inter = 0, union = 0;
        for (Long x : a) {
            double w = weight.getOrDefault(x, MIN_WEIGHT);
            union += w;
            if (b.contains(x)) inter += w;
        }
        for (Long x : b) if (!a.contains(x)) union += weight.getOrDefault(x, MIN_WEIGHT);
        return union == 0 ? 1 : inter / union;
    }

    private static final double MIN_WEIGHT = 0.05;

    private static final double SAME_TEMPLATE = 0.6;  // mindst så ens for at være samme skabelon
    private static final double SMALL_ATTACH = 0.4;   // små grupper (1-2 sider) lægges til den mest ens skabelon

    /** Returnerer null hvis der er for få sider til at se, hvad der går igen. */
    public static Result split(List<Crawler.Page> pages) {
        if (pages.size() < 3) return null;
        int threshold = threshold(pages.size());

        // 1. På hvor mange sider står hver tekstblok?
        // Hver tekstlinje repræsenteres af et 64-bit fingeraftryk i stedet for en kopi af teksten – sparer hukommelse
        Map<Long, Integer> pageCounts = new HashMap<>();
        Map<Long, Crawler.Block> firstBlock = new LinkedHashMap<>();
        List<long[]> pageKeys = new ArrayList<>(pages.size());
        List<long[]> pageRepeatKeys = new ArrayList<>(pages.size());
        java.util.IdentityHashMap<String, long[]> cache = new java.util.IdentityHashMap<>(); // samme tekst-objekt → samme fingeraftryk
        for (Crawler.Page p : pages) {
            Set<Long> seenOnPage = new HashSet<>();
            long[] keys = new long[p.blocks.size()];
            long[] rkeys = new long[p.blocks.size()];
            for (int j = 0; j < p.blocks.size(); j++) {
                Crawler.Block b = p.blocks.get(j);
                long[] kr = cache.get(b.text);
                if (kr == null) {
                    String k = key(b.text);
                    kr = new long[]{Crawler.hash64(k), Crawler.hash64(repeatKey(k))};
                    cache.put(b.text, kr);
                }
                keys[j] = kr[0];
                rkeys[j] = kr[1];
                if (!b.visitor && seenOnPage.add(kr[0])) {
                    pageCounts.merge(kr[0], 1, Integer::sum);
                    firstBlock.putIfAbsent(kr[0], b);
                }
            }
            pageKeys.add(keys);
            pageRepeatKeys.add(rkeys);
        }
        cache = null;

        Map<Long, Double> weight = new HashMap<>();
        for (Map.Entry<Long, Integer> e : pageCounts.entrySet()) {
            double share = e.getValue() / (double) pages.size();
            weight.put(e.getKey(), Math.max(MIN_WEIGHT, Math.min(share, 1 - share)));
        }

        // Linjer der går igen på flere end REPEAT_LIMIT sider (korte linjer uden hensyn til tal)
        Set<Long> repeated = new HashSet<>();
        if (pages.size() >= REPEAT_MIN_PAGES) {
            Map<Long, Integer> rc = new HashMap<>();
            for (long[] rkeys : pageRepeatKeys) {
                Set<Long> seen = new HashSet<>();
                for (long k : rkeys) if (seen.add(k)) rc.merge(k, 1, Integer::sum);
            }
            for (Map.Entry<Long, Integer> e : rc.entrySet()) if (e.getValue() > REPEAT_LIMIT) repeated.add(e.getKey());
        }

        // 2. Saml sider med (næsten) samme skabelontekst
        List<Layout> layouts = new ArrayList<>();
        int[] layoutIdx = new int[pages.size()];
        for (int i = 0; i < pages.size(); i++) {
            Set<Long> sig = new HashSet<>();
            List<Crawler.Block> blocks = pages.get(i).blocks;
            for (int j = 0; j < blocks.size(); j++) {
                long k = pageKeys.get(i)[j];
                if (!blocks.get(j).visitor && pageCounts.getOrDefault(k, 0) >= threshold) sig.add(k);
            }
            int best = -1;
            double bestSim = SAME_TEMPLATE;
            for (int l = 0; l < layouts.size(); l++) {
                double sim = similarity(sig, layouts.get(l).signature, weight);
                if (sim >= bestSim) { bestSim = sim; best = l; }
            }
            if (best < 0) {
                layouts.add(new Layout(sig));
                best = layouts.size() - 1;
            }
            layoutIdx[i] = best;
        }

        // Små grupper (1-2 sider) lægges til den skabelon de ligner mest, hvis de ligner nok
        int[] size = new int[layouts.size()];
        for (int i = 0; i < pages.size(); i++) size[layoutIdx[i]]++;
        int[] moveTo = new int[layouts.size()];
        for (int l = 0; l < layouts.size(); l++) {
            moveTo[l] = l;
            if (size[l] > 2) continue;
            double bestSim = SMALL_ATTACH;
            for (int o = 0; o < layouts.size(); o++) {
                if (o == l || size[o] <= 2) continue;
                double sim = similarity(layouts.get(l).signature, layouts.get(o).signature, weight);
                if (sim >= bestSim) { bestSim = sim; moveTo[l] = o; }
            }
        }
        // Fjern tomme grupper og omnummerér
        List<Layout> kept = new ArrayList<>();
        int[] newIdx = new int[layouts.size()];
        for (int l = 0; l < layouts.size(); l++) {
            if (moveTo[l] == l) { newIdx[l] = kept.size(); kept.add(layouts.get(l)); }
        }
        for (int i = 0; i < pages.size(); i++) layoutIdx[i] = newIdx[moveTo[layoutIdx[i]]];
        layouts = kept;

        // 3. Hvilken tekst er skabelon i hver gruppe? (går igen på tværs af sitet, eller på mindst halvdelen af gruppens sider)
        List<Set<Long>> layoutTemplateKeys = new ArrayList<>();
        List<List<Integer>> members = new ArrayList<>();
        for (int l = 0; l < layouts.size(); l++) members.add(new ArrayList<>());
        for (int i = 0; i < pages.size(); i++) members.get(layoutIdx[i]).add(i);
        for (int l = 0; l < layouts.size(); l++) {
            List<Integer> m = members.get(l);
            Map<Long, Integer> local = new HashMap<>();
            for (int i : m) {
                Set<Long> seen = new HashSet<>();
                List<Crawler.Block> blocks = pages.get(i).blocks;
                for (int j = 0; j < blocks.size(); j++) {
                    long k = pageKeys.get(i)[j];
                    if (!blocks.get(j).visitor && seen.add(k)) local.merge(k, 1, Integer::sum);
                }
            }
            // Fast tekst skal stå på mindst 60 % af gruppens sider. Tekst der kun går igen af og til
            // (fx "Jens skrev:" fra en flittig bruger) er brugerskrevet, selv om den står på mange sider i alt.
            Set<Long> tk = new HashSet<>();
            if (m.size() >= 3) {
                int localMin = Math.max(2, (int) Math.ceil(m.size() * 0.6));
                for (Map.Entry<Long, Integer> e : local.entrySet()) if (e.getValue() >= localMin) tk.add(e.getKey());
            }
            layoutTemplateKeys.add(tk);
        }
        // Små grupper (1-2 sider): brug den faste tekst der også er skabelon i de andre grupper (fx sidehoved og sidefod)
        Set<Long> siteWide = new HashSet<>();
        for (int l = 0; l < layouts.size(); l++) if (members.get(l).size() >= 3) siteWide.addAll(layoutTemplateKeys.get(l));
        for (int l = 0; l < layouts.size(); l++) {
            if (members.get(l).size() >= 3) continue;
            Set<Long> tk = layoutTemplateKeys.get(l);
            for (int i : members.get(l)) for (long k : pageKeys.get(i)) if (siteWide.contains(k)) tk.add(k);
        }

        // 4. Hver side beholder kun sin egen tekst
        List<Crawler.Page> content = new ArrayList<>(pages.size());
        long contentChars = 0, templateChars = 0;
        Map<Long, Integer> templateUse = new HashMap<>();
        for (int i = 0; i < pages.size(); i++) {
            Crawler.Page p = pages.get(i);
            Set<Long> tk = layoutTemplateKeys.get(layoutIdx[i]);
            List<Crawler.Block> own = new ArrayList<>();
            Set<Long> seen = new HashSet<>();
            for (int j = 0; j < p.blocks.size(); j++) {
                Crawler.Block b = p.blocks.get(j);
                long k = pageKeys.get(i)[j];
                if ((!b.visitor && tk.contains(k)) || repeated.contains(pageRepeatKeys.get(i)[j])) {
                    templateChars += b.text.length();
                    if (seen.add(k)) templateUse.merge(k, 1, Integer::sum);
                    if (!firstBlock.containsKey(k)) firstBlock.put(k, b);
                } else {
                    own.add(b);
                    contentChars += b.text.length();
                }
            }
            Crawler.Page cp = p.withBlocks(own);
            content.add(cp);
            layouts.get(layoutIdx[i]).pages.add(cp);
        }

        // 5. Kopi af hver skabelon: tag den side der har mest af skabelonen, og erstat egen tekst med en plads
        for (int l = 0; l < layouts.size(); l++) {
            Layout lay = layouts.get(l);
            Set<Long> tk = layoutTemplateKeys.get(l);
            int rep = -1, repCount = -1;
            for (int i : members.get(l)) {
                Set<Long> s = new HashSet<>();
                for (long k : pageKeys.get(i)) if (tk.contains(k)) s.add(k);
                if (s.size() > repCount) { repCount = s.size(); rep = i; }
            }
            Set<Long> used = new HashSet<>();
            boolean lastSlot = false;
            List<Crawler.Block> blocks = pages.get(rep).blocks;
            for (int j = 0; j < blocks.size(); j++) {
                Crawler.Block b = blocks.get(j);
                long k = pageKeys.get(rep)[j];
                if (!b.visitor && tk.contains(k) && used.add(k)) {
                    lay.skeleton.add(new SkeletonItem(b));
                    lastSlot = false;
                } else if (!lastSlot) {
                    lay.skeleton.add(new SkeletonItem(null));
                    lastSlot = true;
                }
            }
            if (!hasSlot(lay.skeleton)) lay.skeleton.add(new SkeletonItem(null));
            lay.templateBlocks = used.size();
        }

        // Flest sider først, og nummerér 1, 2, 3 …
        List<Layout> sorted = new ArrayList<>(layouts);
        sorted.sort((a, b) -> Integer.compare(b.pages.size(), a.pages.size()));
        Map<Crawler.Page, Integer> layoutOf = new java.util.IdentityHashMap<>();
        for (int i = 0; i < sorted.size(); i++) {
            sorted.get(i).nr = i + 1;
            for (Crawler.Page p : sorted.get(i).pages) layoutOf.put(p, i + 1);
        }

        List<TemplateBlock> template = new ArrayList<>();
        for (Map.Entry<Long, Crawler.Block> e : firstBlock.entrySet()) {
            Integer n = templateUse.get(e.getKey());
            if (n != null) template.add(new TemplateBlock(e.getValue(), n));
        }
        return new Result(content, sorted, template, threshold, contentChars, templateChars, layoutOf);
    }

    private static boolean hasSlot(List<SkeletonItem> items) {
        for (SkeletonItem i : items) if (i.isSlot()) return true;
        return false;
    }
}
