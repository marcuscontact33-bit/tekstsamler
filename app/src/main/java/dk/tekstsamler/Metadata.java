package dk.tekstsamler;

import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Dato, by, sprog og sidetype for en side – og fjernelse af telefonnumre, mails, links og navne. */
public final class Metadata {
    private Metadata() {}

    // ================================================================ dato

    private static final String[] MONTHS = {"jan", "feb", "mar", "apr", "maj", "jun", "jul", "aug", "sep", "okt", "nov", "dec"};
    private static final Pattern ISO = Pattern.compile("(\\d{4})-(\\d{2})-(\\d{2})");
    private static final Pattern DMY = Pattern.compile("\\b(\\d{1,2})[./-](\\d{1,2})[./-](\\d{4})\\b");
    private static final Pattern D_MONTH_Y = Pattern.compile(
            "\\b(\\d{1,2})\\.?\\s+(januar|februar|marts|april|maj|juni|juli|august|september|oktober|november|december|"
            + "january|february|march|may|june|july|october|"
            + "jan|feb|mar|apr|jun|jul|aug|sep|sept|okt|oct|nov|dec)\\.?,?\\s+(\\d{4})\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern LD_JSON_DATE = Pattern.compile("\"(datePublished|dateCreated|uploadDate)\"\\s*:\\s*\"([^\"]+)\"");

    /** Finder sidens dato (fx hvornår en anmeldelse/tråd blev skrevet). Skal kaldes før scripts fjernes. */
    public static LocalDate findDate(Document doc) {
        for (String sel : new String[]{"meta[property=article:published_time]", "meta[itemprop=datePublished]",
                "meta[name=date]", "meta[name=pubdate]", "meta[name=publishdate]", "meta[name=DC.date]"}) {
            Element m = doc.selectFirst(sel);
            if (m != null) {
                LocalDate d = parse(m.attr("content"));
                if (d != null) return d;
            }
        }
        for (Element s : doc.select("script[type=application/ld+json]")) {
            Matcher mm = LD_JSON_DATE.matcher(s.data());
            if (mm.find()) {
                LocalDate d = parse(mm.group(2));
                if (d != null) return d;
            }
        }
        for (Element t : doc.select("[itemprop=datePublished], time[datetime]")) {
            String v = t.hasAttr("datetime") ? t.attr("datetime") : t.attr("content");
            LocalDate d = parse(v.isEmpty() ? t.text() : v);
            if (d != null) return d;
        }
        Element body = doc.body();
        if (body != null) {
            String text = body.text();
            return parse(text.length() > 4000 ? text.substring(0, 4000) : text);
        }
        return null;
    }

    /** Finder første gyldige dato i en tekst. */
    static LocalDate parse(String s) {
        if (s == null || s.isEmpty()) return null;
        Matcher m = ISO.matcher(s);
        if (m.find()) { LocalDate d = valid(m.group(1), m.group(2), m.group(3)); if (d != null) return d; }
        m = D_MONTH_Y.matcher(s);
        if (m.find()) {
            String mon = m.group(2).toLowerCase(Locale.ROOT);
            int mi = -1;
            for (int i = 0; i < MONTHS.length; i++) if (mon.startsWith(MONTHS[i])) mi = i;
            if (mon.startsWith("may")) mi = 4;
            if (mon.startsWith("oct")) mi = 9;
            if (mi >= 0) { LocalDate d = valid(m.group(3), String.valueOf(mi + 1), m.group(1)); if (d != null) return d; }
        }
        m = DMY.matcher(s);
        if (m.find()) return valid(m.group(3), m.group(2), m.group(1));
        return null;
    }

    private static LocalDate valid(String y, String mo, String d) {
        try {
            LocalDate date = LocalDate.of(Integer.parseInt(y), Integer.parseInt(mo), Integer.parseInt(d));
            if (date.getYear() < 1995 || date.isAfter(LocalDate.now().plusDays(2))) return null;
            return date;
        } catch (Exception e) {
            return null;
        }
    }

    // ================================================================ by

    private static final String[] CITIES = {
            "København", "Kbh", "Copenhagen", "Frederiksberg", "Aarhus", "Århus", "Odense", "Aalborg", "Ålborg", "Esbjerg",
            "Randers", "Kolding", "Horsens", "Vejle", "Roskilde", "Herning", "Hørsholm", "Helsingør", "Silkeborg", "Næstved",
            "Fredericia", "Viborg", "Køge", "Holstebro", "Taastrup", "Slagelse", "Hillerød", "Sønderborg", "Svendborg",
            "Holbæk", "Hjørring", "Frederikshavn", "Nørresundby", "Ringsted", "Haderslev", "Skive", "Ølstykke", "Stenløse",
            "Nykøbing Falster", "Nykøbing", "Greve", "Kalundborg", "Ballerup", "Rødovre", "Kongens Lyngby", "Lyngby",
            "Albertslund", "Hvidovre", "Glostrup", "Ishøj", "Brøndby", "Gentofte", "Gladsaxe", "Herlev", "Farum", "Birkerød",
            "Allerød", "Lillerød", "Frederikssund", "Nyborg", "Middelfart", "Thisted", "Varde", "Grenaa", "Ikast", "Brande",
            "Skanderborg", "Hedensted", "Aabenraa", "Tønder", "Ribe", "Grindsted", "Billund", "Struer", "Lemvig", "Skagen",
            "Brønderslev", "Hobro", "Nakskov", "Maribo", "Vordingborg", "Faxe", "Haslev", "Solrød", "Dragør", "Kastrup",
            "Tårnby", "Amager", "Nørrebro", "Vesterbro", "Østerbro", "Valby", "Vanløse", "Brønshøj", "Sydhavnen", "Nordvest",
            "Bornholm", "Rønne", "Nexø", "Odder", "Ebeltoft", "Bjerringbro", "Ringkøbing", "Skjern", "Vojens", "Rødekro",
            "Gråsten", "Assens", "Faaborg", "Bogense", "Kerteminde", "Sorø", "Korsør", "Skælskør", "Holte", "Virum",
            "Charlottenlund", "Hellerup", "Klampenborg", "Rungsted", "Espergærde", "Humlebæk", "Fredensborg", "Hundested",
            "Frederiksværk", "Helsinge", "Gilleleje", "Jyllinge", "Viby", "Højbjerg", "Risskov", "Brabrand", "Sæby",
            "Løgstør", "Aars", "Hadsund", "Støvring", "Slangerup", "Værløse", "Smørum", "Måløv", "Tåstrup", "Glostrup",
            "Nordsjælland", "Sjælland", "Fyn", "Jylland", "Midtjylland", "Nordjylland", "Sønderjylland", "Vestjylland",
            "Østjylland", "Lolland", "Falster", "Møn"};
    private static final Map<String, String> CITY_NORMAL = new HashMap<>();
    private static final Pattern CITY;
    static {
        CITY_NORMAL.put("kbh", "København");
        CITY_NORMAL.put("copenhagen", "København");
        CITY_NORMAL.put("århus", "Aarhus");
        CITY_NORMAL.put("ålborg", "Aalborg");
        CITY_NORMAL.put("tåstrup", "Taastrup");
        CITY_NORMAL.put("lyngby", "Kongens Lyngby");
        List<String> sorted = new ArrayList<>(new LinkedHashSet<>(Arrays.asList(CITIES)));
        sorted.sort((a, b) -> b.length() - a.length());
        StringBuilder sb = new StringBuilder("(?<![\\p{L}])(");
        for (int i = 0; i < sorted.size(); i++) { if (i > 0) sb.append('|'); sb.append(Pattern.quote(sorted.get(i))); }
        sb.append(")(?![\\p{L}])");
        CITY = Pattern.compile(sb.toString());
    }

    /** Den by der nævnes i titlen, ellers den der nævnes oftest i teksten. */
    public static String findCity(String title, List<Crawler.Block> blocks) {
        String inTitle = firstCity(title);
        if (inTitle != null) return inTitle;
        Map<String, Integer> counts = new HashMap<>();
        int chars = 0;
        for (Crawler.Block b : blocks) {
            Matcher m = CITY.matcher(b.text);
            while (m.find()) counts.merge(normalCity(m.group(1)), 1, Integer::sum);
            chars += b.text.length();
            if (chars > 20000) break;
        }
        String best = null;
        int bestN = 0;
        for (Map.Entry<String, Integer> e : counts.entrySet()) if (e.getValue() > bestN) { bestN = e.getValue(); best = e.getKey(); }
        return best;
    }

    private static String firstCity(String s) {
        if (s == null) return null;
        Matcher m = CITY.matcher(s);
        return m.find() ? normalCity(m.group(1)) : null;
    }

    private static String normalCity(String c) {
        String n = CITY_NORMAL.get(c.toLowerCase(Locale.ROOT));
        return n != null ? n : c;
    }

    // ================================================================ sprog

    private static final Map<String, Set<String>> LANG_WORDS = new HashMap<>();
    static {
        LANG_WORDS.put("dansk", set("og", "ikke", "det", "jeg", "af", "hun", "meget", "nogen", "noget", "efter", "hvad", "også", "være", "blev", "hvor", "kan", "skal", "fordi", "hende", "mig", "dig", "tak", "rigtig",
                "der", "når", "hvis", "godt", "lidt", "kun", "sådan", "eller", "man", "min", "mit", "sin", "sit", "til", "på", "med", "er", "en", "et", "den", "har", "var", "fik", "helt", "igen", "aldrig", "altid"));
        LANG_WORDS.put("norsk", set("ikke", "av", "hun", "veldig", "noen", "noe", "etter", "hva", "hvordan", "bare", "ble", "fra", "henne", "meg", "deg", "jeg", "eller", "også", "være", "kjempe", "takk"));
        LANG_WORDS.put("svensk", set("och", "att", "är", "inte", "jag", "som", "för", "med", "på", "av", "mycket", "också", "hon", "henne", "mig", "dig", "tack", "bara", "kan", "var"));
        LANG_WORDS.put("engelsk", set("the", "and", "is", "was", "with", "for", "you", "this", "she", "her", "very", "not", "but", "have", "had", "will", "would", "thanks", "nice"));
        LANG_WORDS.put("tysk", set("und", "ist", "nicht", "ich", "das", "mit", "sie", "auf", "sehr", "aber", "auch", "war", "ein", "eine", "danke"));
    }

    private static Set<String> set(String... w) { return new HashSet<>(Arrays.asList(w)); }

    private static final Pattern WORD = Pattern.compile("[\\p{L}]+");

    /** Gætter sproget ud fra almindelige småord (dansk, norsk, svensk, engelsk, tysk) eller skrifttegn (thai). */
    public static String findLanguage(List<Crawler.Block> blocks) {
        Map<String, Integer> score = new HashMap<>();
        int thai = 0, letters = 0, words = 0;
        for (Crawler.Block b : blocks) {
            for (int i = 0; i < b.text.length(); i++) {
                char c = b.text.charAt(i);
                if (Character.isLetter(c)) { letters++; if (c >= '฀' && c <= '๿') thai++; }
            }
            Matcher m = WORD.matcher(b.text.toLowerCase(Locale.ROOT));
            while (m.find() && words < 3000) {
                words++;
                String w = m.group();
                for (Map.Entry<String, Set<String>> e : LANG_WORDS.entrySet()) if (e.getValue().contains(w)) score.merge(e.getKey(), 1, Integer::sum);
            }
        }
        if (letters > 0 && thai * 3 > letters) return "thai";
        String best = null;
        int bestN = 2;
        for (Map.Entry<String, Integer> e : score.entrySet()) if (e.getValue() > bestN) { bestN = e.getValue(); best = e.getKey(); }
        // Dansk og norsk deler mange ord: norsk kun hvis norske kendeord klart dominerer
        if ("norsk".equals(best) && score.getOrDefault("dansk", 0) * 1.3 >= bestN) best = "dansk";
        return best == null ? "ukendt" : best;
    }

    // ================================================================ brødkrummer (hvilken del af sitet siden hører til)

    /** Den del af sitet siden hører til ifølge brødkrummestien, fx "Anmeldelser København", eller null. */
    public static String findCrumb(Document doc, String title) {
        List<String> crumbs = new ArrayList<>();
        for (Element e : doc.select("[itemtype*=BreadcrumbList] [itemprop=name], [class*=breadcrumb] li, [class*=Breadcrumb] li, "
                + "nav[aria-label*=breadcrumb] a, nav[aria-label*=Breadcrumb] a, [class*=crumbs] a, ol.breadcrumb li")) {
            String t = e.text().trim();
            if (!t.isEmpty() && t.length() <= 60 && (crumbs.isEmpty() || !crumbs.get(crumbs.size() - 1).equals(t))) crumbs.add(t);
        }
        if (crumbs.size() < 2) return null;
        String last = crumbs.get(crumbs.size() - 1);
        if (title != null && (title.startsWith(last) || last.startsWith(title) || title.contains(last))) crumbs.remove(crumbs.size() - 1);
        if (crumbs.size() < 2) return null; // kun "Forside"
        return crumbs.get(crumbs.size() - 1);
    }

    /** Brugernavnet på en profilside: fra adressen (/profile/123-navn/) og sidens overskrift. */
    public static Set<String> profileNames(String url, Document doc) {
        Set<String> names = new HashSet<>();
        String path = url;
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q);
        String[] parts = path.split("/");
        for (int i = 0; i < parts.length - 1; i++) {
            String seg = parts[i].toLowerCase(Locale.ROOT);
            if (seg.equals("profile") || seg.equals("profil") || seg.equals("member") || seg.equals("members")
                    || seg.equals("user") || seg.equals("users") || seg.equals("bruger") || seg.equals("brugere") || seg.equals("u")) {
                String slug = parts[i + 1];
                int dash = slug.indexOf('-');
                if (dash > 0 && slug.substring(0, dash).chars().allMatch(Character::isDigit)) slug = slug.substring(dash + 1);
                try { slug = java.net.URLDecoder.decode(slug, "UTF-8"); } catch (Exception ignored) { }
                if (slug.length() >= 2 && !slug.chars().allMatch(Character::isDigit)) {
                    names.add(slug);
                    names.add(slug.replace('-', ' '));
                    names.add(slug.replace('-', '_'));
                }
            }
        }
        Element h1 = doc.selectFirst("h1");
        if (h1 != null) {
            String t = Txt.collapseSpaces(h1.text());
            if (t.length() >= 2 && t.length() <= 40 && Txt.letterWords(t) <= 3) names.add(t);
        }
        return names;
    }

    /** Ligner adressen en profil-/brugerside? */
    public static boolean isProfileUrl(String url) {
        return Txt.containsAny(url.toLowerCase(Locale.ROOT), "/profile/", "/profil/", "/profiler/", "/member/", "/members/",
                "/user/", "/users/", "/bruger/", "/brugere/", "memberlist.php", "/u/");
    }

    // ================================================================ sidetype

    /** Sidetype ud fra adresse, titel og indhold. */
    public static String pageType(Crawler.Page p) {
        String s = (p.url + " " + p.title).toLowerCase(Locale.ROOT);
        int visitor = 0, chars = 0;
        for (Crawler.Block b : p.blocks) { if (b.visitor) visitor++; chars += b.text.length(); }
        boolean thread = visitor >= 1 || Txt.containsAny(s, "/topic/", "/thread", "/t/", "viewtopic", "showthread", "/traad", "/tråd")
                || (s.contains("/forum/") && s.indexOf('/', s.indexOf("/forum/") + 7) > 0);
        if (Txt.containsAny(s, "anmeld", "review", "erfaring")) return thread ? "Anmeldelse (forumtråd)" : "Anmeldelse";
        if (Txt.containsAny(s, "annonce", "/ad/", "/ads/", "classified", "/listing")) return "Annonce";
        if (Txt.containsAny(s, "/profile/", "/profil", "/member", "/user/", "/users/", "/bruger")) return "Profil";
        if (thread) return "Forumtråd";
        if (chars < 400 && p.linkCount > 25) return "Oversigt/liste";
        return "Side";
    }

    // ================================================================ anonymisering

    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+");
    private static final Pattern URL = Pattern.compile("(?i)\\b((https?://|www\\.)\\S+|[\\w-]+(\\.[\\w-]+)*\\.(dk|com|net|org|se|no|de|eu|info|biz|nu|io|co|me|tv)\\b(/\\S*)?)");
    private static final Pattern PHONE = Pattern.compile("(?<![\\d])(\\+\\d{1,3}[\\s.-]?)?(\\d{2}[\\s.-]?){3}\\d{2}(?![\\d])|(?<![\\d])\\+\\d[\\d\\s.-]{7,14}\\d(?![\\d])");
    private static final Pattern DATE_LIKE = Pattern.compile("\\d{1,2}[.-]\\d{1,2}[.-]\\d{4}|\\d{4}[.-]\\d{2}[.-]\\d{2}");
    private static final Pattern WROTE = Pattern.compile("(?i)(^|\\s)([\\p{L}\\d_.-]{2,30})\\s+(skrev|skriver|wrote|said|sagde)\\s*:");
    private static final Pattern QUOTE = Pattern.compile("(?i)(citat fra|citér|quote from|quoting|på vegne af)\\s+([\\p{L}\\d_.-]{2,30})");
    private static final Pattern SIGN = Pattern.compile("(?i)(mvh|hilsen|kh|vh|kram)\\.?,?\\s+([\\p{Lu}][\\p{L}-]{1,20})");

    private static final Pattern NAME_TOKEN = Pattern.compile("(?<![\\p{L}\\[])([\\p{Lu}][\\p{L}]+)(?![\\p{L}])");

    /** Almindelige fornavne (danske og nogle udenlandske). Ord der også er almindelige danske ord er udeladt. */
    private static final Set<String> FIRST_NAMES = set(
            "Anna", "Anne", "Annette", "Anja", "Agnes", "Alberte", "Alma", "Amalie", "Andrea", "Astrid", "Asta", "Benedikte", "Bente", "Berit",
            "Birgit", "Birgitte", "Britt", "Camilla", "Caroline", "Cecilie", "Charlotte", "Christina", "Christine", "Clara", "Connie", "Dorte",
            "Dorthe", "Ella", "Ellen", "Emilie", "Emma", "Eva", "Freja", "Frida", "Gitte", "Grete", "Hanne", "Hannah", "Heidi", "Helle",
            "Helene", "Henriette", "Ida", "Inge", "Inger", "Isabella", "Jane", "Janne", "Jeanette", "Jette", "Josefine", "Julie", "Karen",
            "Karina", "Kirsten", "Kristina", "Laura", "Lea", "Lene", "Lilly", "Linda", "Lis", "Lisa", "Lisbeth", "Liselotte", "Lone", "Louise",
            "Maja", "Malene", "Marianne", "Maria", "Marie", "Mathilde", "Mette", "Mia", "Michelle", "Nadia", "Nanna", "Natasja", "Nicoline",
            "Nina", "Olivia", "Pernille", "Pia", "Rikke", "Sanne", "Sara", "Sarah", "Signe", "Silje", "Simone", "Sofia", "Sofie", "Stine",
            "Susanne", "Sussi", "Tanja", "Tina", "Trine", "Tove", "Ulla", "Vibeke", "Victoria", "Winnie", "Yvonne",
            "Adam", "Albert", "Alexander", "Allan", "Anders", "Andreas", "Benjamin", "Bjarne", "Brian", "Carl", "Carsten", "Casper", "Christian",
            "Claus", "Daniel", "David", "Emil", "Erik", "Esben", "Finn", "Flemming", "Frank", "Frederik", "Hans", "Henrik", "Jacob", "Jakob",
            "Jan", "Jens", "Jesper", "Johan", "Johannes", "John", "Jonas", "Jørgen", "Kasper", "Kenneth", "Kim", "Kristian", "Lars", "Lasse",
            "Lucas", "Magnus", "Mads", "Martin", "Mathias", "Michael", "Mikkel", "Morten", "Niels", "Nikolaj", "Noah", "Oliver", "Ole",
            "Oscar", "Palle", "Peter", "Poul", "Rasmus", "René", "Rune", "Søren", "Steen", "Sten", "Thomas", "Tobias", "Torben", "Troels",
            "Ulrik", "Viktor", "William",
            // udenlandske navne der ofte ses i anmeldelser
            "Nok", "Ploy", "Lek", "Noi", "Nong", "Pim", "Fon", "Nan", "Ning", "Jenny", "Lily", "Angel", "Kitty", "Lucy", "Mimi", "Natalia",
            "Olga", "Svetlana", "Elena", "Irina", "Katja", "Anastasia", "Ana", "Bianca", "Monica", "Sabrina", "Vanessa", "Jessica",
            "Lorena", "Claudia", "Lizbeth", "Melinda", "Emily", "Stella", "Bella", "Luna", "Nicole", "Sandra", "Jasmine", "Lola", "Lana",
            "Sophia", "Valentina", "Gabriela", "Daniela", "Paula", "Carla", "Alexa", "Alice", "Amanda", "Barbara", "Diana", "Kate", "Kira",
            "Lara", "Lina", "Maya", "Megan", "Rita", "Rosa", "Sasha", "Vera", "Yasmin", "Zara", "Monika", "Mila", "Jade", "Ruby",
            "Scarlett", "Chloe", "Julia", "Lucia", "Marta", "Natasha", "Nikki", "Penny", "Roxy", "Sally", "Tanya", "Tiffany", "Vicky",
            "Wendy", "Ashley", "Brenda", "Candy", "Carmen", "Cindy", "Crystal", "Erika", "Esther", "Fiona", "Gina", "Isabel", "Jenna",
            "Jessie", "Joanna", "Karla", "Kelly", "Leila", "Lena", "Leona", "Mandy", "Marina", "Melanie", "Mira", "Naomi", "Natalie",
            "Patricia", "Rebecca", "Sabina", "Samantha", "Selena", "Silvia", "Sonia", "Stephanie", "Tamara", "Teresa", "Valeria",
            "Veronica", "Viktoria", "Yolanda", "Zoe", "Malu", "Elyda", "Katty", "Alina", "Adriana", "Bruna", "Fernanda", "Juliana",
            "Larissa", "Leticia", "Mariana", "Priscila", "Raquel", "Thais", "Yuki", "Mei", "Linh", "Lan", "Hoa", "Anh", "Ngoc");

    /** Brugernavne fra sidens opmærkning (forfatterfelter, profillinks). Kaldes før menuer fjernes. */
    public static Set<String> findAuthors(Document doc) {
        Set<String> names = new HashSet<>();
        for (Element e : doc.select("[itemprop=author], [rel=author], .author, .username, .user-name, .post-author, .poster, "
                + ".cAuthorPane_author, [data-role=commentAuthor], [data-author], a[href*=/profile/], a[href*=/members/], "
                + "a[href*=/member/], a[href*=/user/], a[href*=/users/], a[href*=/u/], a[href*=memberlist.php], blockquote cite")) {
            String n = e.hasAttr("data-author") ? e.attr("data-author") : e.text();
            n = n.trim();
            n = Txt.collapseSpaces(n);
            if (n.length() >= 2 && n.length() <= 40 && Txt.letterWords(n) <= 4) names.add(n);
        }
        return names;
    }

    /** Fjerner telefonnumre, mails, links og navne. */
    public static String scrub(String text, Collection<String> authors) {
        if (text == null || text.isEmpty()) return text;
        String t = EMAIL.matcher(text).replaceAll("[mail]");
        t = URL.matcher(t).replaceAll("[link]");
        Matcher pm = PHONE.matcher(t);
        StringBuffer sb = new StringBuffer();
        while (pm.find()) {
            String hit = pm.group();
            pm.appendReplacement(sb, DATE_LIKE.matcher(hit.trim()).matches() ? Matcher.quoteReplacement(hit) : "[telefon]");
        }
        pm.appendTail(sb);
        t = sb.toString();
        if (authors != null) {
            for (String a : authors) {
                if (a.length() < 2) continue;
                t = Txt.replaceWord(t, a, "[navn]");
            }
        }
        t = WROTE.matcher(t).replaceAll("$1[navn] $3:");
        t = QUOTE.matcher(t).replaceAll("$1 [navn]");
        t = SIGN.matcher(t).replaceAll("$1 [navn]");
        // Fornavne med stort begyndelsesbogstav eller kun store bogstaver ("Mette", "METTE")
        Matcher nm = NAME_TOKEN.matcher(t);
        sb = new StringBuffer();
        while (nm.find()) {
            String w = nm.group(1);
            String cap = w.substring(0, 1) + w.substring(1).toLowerCase(Locale.ROOT);
            nm.appendReplacement(sb, FIRST_NAMES.contains(cap) ? "[navn]" : Matcher.quoteReplacement(w));
        }
        nm.appendTail(sb);
        return sb.toString();
    }

    public static List<Crawler.Block> scrub(List<Crawler.Block> blocks, Collection<String> authors) {
        List<Crawler.Block> out = new ArrayList<>(blocks.size());
        for (Crawler.Block b : blocks) out.add(new Crawler.Block(b.type, scrub(b.text, authors), b.visitor));
        return out;
    }
}
