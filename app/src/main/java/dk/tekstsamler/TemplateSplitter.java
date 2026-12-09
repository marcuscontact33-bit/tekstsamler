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
 * Adskiller hjemmesidens skabelon fra sidernes eget indhold.
 *
 * Tekst der står på mange sider (menuer, sidebjælker, "Ring til os"-bokse, nyhedsbrev,
 * cookie-tekst, sidefod …) er skabelon. Tekst der kun står på én eller få sider er indhold.
 */
public class TemplateSplitter {

    public static class TemplateBlock {
        public final Crawler.Block block;
        public final int pageCount;
        TemplateBlock(Crawler.Block block, int pageCount) { this.block = block; this.pageCount = pageCount; }
    }

    public static class Result {
        /** Siderne med kun deres eget indhold. */
        public final List<Crawler.Page> pages;
        /** Skabelontekst i den rækkefølge den først optræder, med antal sider den står på. */
        public final List<TemplateBlock> template;
        public final int threshold;
        public final long contentChars, templateChars;
        Result(List<Crawler.Page> pages, List<TemplateBlock> template, int threshold, long contentChars, long templateChars) {
            this.pages = pages; this.template = template; this.threshold = threshold;
            this.contentChars = contentChars; this.templateChars = templateChars;
        }
        public int templatePercent() {
            long all = contentChars + templateChars;
            return all == 0 ? 0 : (int) Math.round(templateChars * 100.0 / all);
        }
    }

    /** Mindste antal sider en tekst skal stå på for at tælle som skabelon. */
    static int threshold(int pageCount) {
        return Math.max(3, Math.min(10, (int) Math.ceil(pageCount * 0.2)));
    }

    private static String key(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("[\\s\\u00a0]+", " ").trim();
    }

    /** Returnerer null hvis der er for få sider til at se, hvad der går igen. */
    public static Result split(List<Crawler.Page> pages) {
        if (pages.size() < 3) return null;
        int threshold = threshold(pages.size());

        // På hvor mange sider står hver tekstblok?
        Map<String, Integer> pageCounts = new HashMap<>();
        for (Crawler.Page p : pages) {
            Set<String> seenOnPage = new HashSet<>();
            for (Crawler.Block b : p.blocks) {
                String k = key(b.text);
                if (seenOnPage.add(k)) pageCounts.merge(k, 1, Integer::sum);
            }
        }

        LinkedHashMap<String, TemplateBlock> template = new LinkedHashMap<>();
        List<Crawler.Page> content = new ArrayList<>(pages.size());
        long contentChars = 0, templateChars = 0;
        for (Crawler.Page p : pages) {
            List<Crawler.Block> own = new ArrayList<>();
            for (Crawler.Block b : p.blocks) {
                String k = key(b.text);
                int n = pageCounts.get(k);
                if (n >= threshold && !b.visitor) {
                    if (!template.containsKey(k)) template.put(k, new TemplateBlock(b, n));
                    templateChars += b.text.length();
                } else {
                    own.add(b);
                    contentChars += b.text.length();
                }
            }
            content.add(new Crawler.Page(p.url, p.title, own, p.section));
        }
        return new Result(content, new ArrayList<>(template.values()), threshold, contentChars, templateChars);
    }
}
