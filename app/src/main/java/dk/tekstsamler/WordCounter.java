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

    // Udtryk på 2 og 3 ord (tælles inden for samme sætning)
    private final Map<String, int[]> bigrams = new HashMap<>();
    private final Map<String, int[]> trigrams = new HashMap<>();
    private static final int MAX_PHRASES = 300000;
    /** Sætningsgrænser og pladsholdere fra anonymiseringen bryder et udtryk. */
    private static final Pattern BREAK = Pattern.compile("[.!?;:()\"«»\\n|]+|\\[(navn|telefon|link|mail)\\]");

    public void addText(String text) {
        for (String sentence : BREAK.split(text)) {
            String prev2 = null, prev1 = null;
            Matcher m = WORD.matcher(sentence);
            while (m.find()) {
                String w = m.group().toLowerCase(DA).replace('’', '\'');
                if (!HAS_LETTER.matcher(w).matches()) { prev1 = prev2 = null; continue; } // rene tal bryder udtryk
                total++;
                int[] c = counts.get(w);
                if (c == null) counts.put(w, new int[]{1}); else c[0]++;
                if (prev1 != null) {
                    add(bigrams, prev1 + " " + w);
                    if (prev2 != null) add(trigrams, prev2 + " " + prev1 + " " + w);
                }
                prev2 = prev1;
                prev1 = w;
            }
        }
    }

    private static void add(Map<String, int[]> map, String k) {
        int[] c = map.get(k);
        if (c == null) {
            if (map.size() >= MAX_PHRASES) prune(map);
            map.put(k, new int[]{1});
        } else {
            c[0]++;
        }
    }

    /** Holder hukommelsen nede: udtryk der kun er set én gang, fjernes når listen bliver meget lang. */
    private static void prune(Map<String, int[]> map) {
        map.values().removeIf(c -> c[0] <= 1);
        if (map.size() >= MAX_PHRASES * 0.8) map.values().removeIf(c -> c[0] <= 2);
    }

    public void addPages(List<Crawler.Page> pages) {
        for (Crawler.Page p : pages) for (Crawler.Block b : p.blocks) addText(b.text);
    }

    public void addAll(WordCounter other) {
        total += other.total;
        contentOnly = contentOnly || other.contentOnly;
        merge(counts, other.counts, false);
        merge(bigrams, other.bigrams, true);
        merge(trigrams, other.trigrams, true);
    }

    private static void merge(Map<String, int[]> into, Map<String, int[]> from, boolean limit) {
        for (Map.Entry<String, int[]> e : from.entrySet()) {
            int[] c = into.get(e.getKey());
            if (c != null) { c[0] += e.getValue()[0]; continue; }
            if (limit && into.size() >= MAX_PHRASES) prune(into);
            into.put(e.getKey(), new int[]{e.getValue()[0]});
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

    /**
     * Udtryk på n ord (2 eller 3), flest først. Udtryk der kun består af småord udelades, og
     * treordsudtryk skal begynde og slutte med et rigtigt ord. Kun udtryk set mindst 2 gange.
     */
    public List<Entry> phrases(int n) {
        Map<String, int[]> map = n == 2 ? bigrams : trigrams;
        List<Entry> list = new ArrayList<>();
        for (Map.Entry<String, int[]> e : map.entrySet()) {
            if (e.getValue()[0] < 2) continue;
            String[] w = e.getKey().split(" ");
            boolean firstStop = STOP_WORDS.contains(w[0]), lastStop = STOP_WORDS.contains(w[w.length - 1]);
            if (n == 2 && firstStop && lastStop) continue;
            if (n == 3 && (firstStop || lastStop)) continue;
            list.add(new Entry(e.getKey(), e.getValue()[0]));
        }
        list.sort((a, b) -> a.count != b.count ? Integer.compare(b.count, a.count) : a.word.compareTo(b.word));
        return list;
    }

    public byte[] phrasesCsv(int n) {
        StringBuilder sb = new StringBuilder("\uFEFFPlacering;Udtryk (" + n + " ord);Antal\n");
        int i = 1;
        for (Entry e : phrases(n)) sb.append(i++).append(';').append(e.word).append(';').append(e.count).append('\n');
        return sb.toString().getBytes(StandardCharsets.UTF_8);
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
