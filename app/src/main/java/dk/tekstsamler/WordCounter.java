package dk.tekstsamler;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Tæller hvor mange gange hvert ord bruges. */
public class WordCounter {

    private static final Locale DA = Locale.forLanguageTag("da-DK");
    // Et ord = bogstaver/tal, evt. med bindestreg eller apostrof inde i ordet (fx "e-mail", "it's")
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+(?:['’\\-][\\p{L}\\p{N}]+)*");
    private static final Pattern HAS_LETTER = Pattern.compile(".*\\p{L}.*");

    /** Almindelige småord på dansk og engelsk, som kan udelades fra listen. */
    public static final Set<String> STOP_WORDS = new HashSet<>(Arrays.asList(
            // dansk
            "og", "i", "at", "er", "en", "et", "det", "den", "de", "til", "på", "af", "med", "for", "som",
            "har", "vi", "du", "jeg", "der", "ikke", "kan", "om", "fra", "var", "men", "så", "sig", "han",
            "hun", "man", "vil", "skal", "også", "eller", "være", "være", "blev", "bliver", "blive", "ved",
            "hvor", "hvad", "hvis", "når", "nu", "her", "alle", "andre", "efter", "over", "under", "op",
            "ud", "ind", "mod", "uden", "os", "jer", "dem", "din", "dit", "dine", "min", "mit", "mine",
            "vores", "jeres", "deres", "sin", "sit", "sine", "hans", "hendes", "dens", "dets", "mig", "dig",
            "ham", "hende", "have", "havde", "haft", "kunne", "ville", "skulle", "må", "mange", "meget",
            "mere", "mest", "noget", "nogle", "nogen", "ingen", "intet", "hver", "hvert", "hvilke",
            "hvilken", "hvilket", "hvem", "hvorfor", "hvordan", "fordi", "da", "dog", "jo", "bare", "kun",
            "end", "både", "dette", "disse", "denne", "selv", "samt", "sådan", "ja", "nej", "hos", "gennem",
            "mellem", "før", "igen", "allerede", "altid", "aldrig", "får", "fik", "få", "gør", "gjorde",
            "gøre", "går", "gik", "gå", "lige", "godt", "helt", "inden", "langt", "lidt", "måske", "nok",
            "ny", "nye", "nyt", "se", "ser", "sammen", "via", "pr", "mv", "fx", "bl.a", "osv", "ca",
            // engelsk
            "the", "and", "a", "an", "of", "to", "in", "is", "it", "that", "for", "on", "with", "as", "are",
            "was", "be", "by", "at", "this", "from", "or", "have", "has", "had", "not", "but", "we", "you",
            "your", "our", "they", "their", "he", "she", "his", "her", "its", "will", "can", "all", "more",
            "if", "about", "so", "do", "does", "did", "what", "which", "who", "when", "where", "how", "there",
            "than", "then", "them", "these", "those", "would", "could", "should", "been", "were", "also",
            "into", "out", "up", "no", "yes", "my", "me", "us", "i", "any", "some", "other", "only", "just",
            "s", "t"));

    private final Map<String, int[]> counts = new HashMap<>();
    private long total;
    /** true når skabelonteksten er holdt ude, så kun brugerskrevet tekst er talt. */
    public boolean contentOnly;

    public void addText(String text) {
        Matcher m = WORD.matcher(text);
        while (m.find()) {
            String w = m.group().toLowerCase(DA).replace('’', '\'');
            if (!HAS_LETTER.matcher(w).matches()) continue; // spring rene tal over (årstal, priser …)
            total++;
            int[] c = counts.get(w);
            if (c == null) counts.put(w, new int[]{1}); else c[0]++;
        }
    }

    public void addPages(List<Crawler.Page> pages) {
        for (Crawler.Page p : pages) for (Crawler.Block b : p.blocks) addText(b.text);
    }

    public void addAll(WordCounter other) {
        total += other.total;
        contentOnly = contentOnly || other.contentOnly;
        for (Map.Entry<String, int[]> e : other.counts.entrySet()) {
            int[] c = counts.get(e.getKey());
            if (c == null) counts.put(e.getKey(), new int[]{e.getValue()[0]}); else c[0] += e.getValue()[0];
        }
    }

    public long total() { return total; }
    public int unique() { return counts.size(); }

    public static class Entry {
        public final String word;
        public final int count;
        Entry(String word, int count) { this.word = word; this.count = count; }
    }

    /** Ordene sorteret efter antal (flest først), evt. uden småord. */
    public List<Entry> sorted(boolean skipStopWords) {
        List<Entry> list = new ArrayList<>(counts.size());
        for (Map.Entry<String, int[]> e : counts.entrySet()) {
            if (skipStopWords && STOP_WORDS.contains(e.getKey())) continue;
            list.add(new Entry(e.getKey(), e.getValue()[0]));
        }
        list.sort((a, b) -> a.count != b.count ? Integer.compare(b.count, a.count) : a.word.compareTo(b.word));
        return list;
    }

    public String percent(int count) {
        return total == 0 ? "0" : String.format(DA, "%.2f", count * 100.0 / total);
    }

    /** CSV med semikolon og BOM, så Excel på dansk åbner den korrekt. */
    public byte[] toCsv(boolean skipStopWords) {
        StringBuilder sb = new StringBuilder("﻿Placering;Ord;Antal;Andel af alle ord (%)\n");
        int i = 1;
        for (Entry e : sorted(skipStopWords)) {
            sb.append(i++).append(';').append(e.word).append(';').append(e.count).append(';')
              .append(percent(e.count)).append('\n');
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }
}
