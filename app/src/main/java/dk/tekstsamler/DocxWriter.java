package dk.tekstsamler;

import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Skriver et Word-dokument (.docx) direkte som XML - ingen ekstra biblioteker. */
public class DocxWriter {

    public static void write(OutputStream os, String startUrl, List<Crawler.Page> pages) throws IOException {
        write(os, startUrl, pages, null, true, null);
    }

    /**
     * @param pages    siderne der skal skrives (ved skabelon-adskillelse: kun deres eget indhold)
     * @param words    ordoptælling der vises forrest (eller null)
     * @param template skabelontekst der vises samlet ét sted (eller null)
     */
    public static void write(OutputStream os, String startUrl, List<Crawler.Page> pages,
                             WordCounter words, boolean skipStopWords,
                             TemplateSplitter.Result template) throws IOException {
        write(os, startUrl, pages, words, skipStopWords, template, null, null, 0);
    }

    /**
     * @param subtitle  fx "Afsnit: forum/biler" når dokumentet kun er ét afsnit (eller null)
     * @param sections  afsnit → {hentet, sprunget over} der vises som tabel (eller null)
     * @param sectionCap grænsen pr. afsnit (0 = ingen)
     */
    public static void write(OutputStream os, String startUrl, List<Crawler.Page> pages,
                             WordCounter words, boolean skipStopWords,
                             TemplateSplitter.Result template, String subtitle,
                             java.util.Map<String, int[]> sections, int sectionCap) throws IOException {
        ZipOutputStream zip = new ZipOutputStream(os);
        Writer w = new OutputStreamWriter(zip, StandardCharsets.UTF_8);

        entry(zip, w, "[Content_Types].xml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"
                + "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>"
                + "</Types>");
        entry(zip, w, "_rels/.rels",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>"
                + "</Relationships>");
        entry(zip, w, "word/_rels/document.xml.rels",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>"
                + "</Relationships>");
        entry(zip, w, "word/styles.xml", styles());

        zip.putNextEntry(new ZipEntry("word/document.xml"));
        w.write("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>");

        String host = Crawler.siteKey(startUrl);
        String date = new SimpleDateFormat("dd-MM-yyyy HH:mm", Locale.ROOT).format(new Date());
        para(w, "Title", "Tekst fra " + host);
        if (subtitle != null) para(w, "Heading2", subtitle);
        para(w, null, "Hentet " + date + " fra " + startUrl);
        if (sections != null) {
            int total = 0;
            for (int[] c : sections.values()) total += c[0];
            para(w, null, "Antal sider: " + total + " i " + sections.size() + " afsnit");
        } else {
            para(w, null, "Antal sider: " + pages.size());
        }
        // Ved skabelon-adskillelse grupperes siderne efter skabelon
        java.util.LinkedHashMap<TemplateSplitter.Layout, List<Crawler.Page>> groups = null;
        if (template != null) {
            java.util.Set<Crawler.Page> wanted = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            wanted.addAll(pages);
            groups = new java.util.LinkedHashMap<>();
            for (TemplateSplitter.Layout lay : template.layouts) {
                List<Crawler.Page> ps = new java.util.ArrayList<>();
                for (Crawler.Page p : lay.pages) if (wanted.contains(p)) ps.add(p);
                if (!ps.isEmpty() || pages.isEmpty()) groups.put(lay, ps);
            }
        }

        para(w, "Heading1", "Indhold");
        if (sections != null) para(w, null, "Afsnit");
        if (words != null) para(w, null, "Ordoptælling");
        if (template != null) {
            para(w, null, "Skabeloner");
            for (java.util.Map.Entry<TemplateSplitter.Layout, List<Crawler.Page>> g : groups.entrySet()) {
                para(w, null, "Skabelon " + g.getKey().nr + " – " + (pages.isEmpty() ? g.getKey().pages.size() : g.getValue().size()) + " sider");
            }
        } else {
            for (int i = 0; i < pages.size(); i++) para(w, null, (i + 1) + ". " + pages.get(i).title);
        }

        if (sections != null) sectionsSection(w, sections, sectionCap);
        if (words != null) wordSection(w, words, skipStopWords, words.contentOnly);
        if (template != null) catalogueSection(w, template, groups.keySet());

        if (template == null) {
            for (int i = 0; i < pages.size(); i++) {
                w.write("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>");
                writePage(w, pages.get(i), (i + 1) + ". " + pages.get(i).title, 1);
            }
        } else {
            for (java.util.Map.Entry<TemplateSplitter.Layout, List<Crawler.Page>> g : groups.entrySet()) {
                TemplateSplitter.Layout lay = g.getKey();
                w.write("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>");
                para(w, "Heading1", "Skabelon " + lay.nr + " – brugt på " + lay.pages.size() + " sider");
                para(w, "Heading2", "Kopi af skabelonen");
                para(w, null, "Grå tekst er skabelonens faste tekst. ▶-markeringen viser, hvor den brugerskrevne tekst står på siderne.");
                for (TemplateSplitter.SkeletonItem it : lay.skeleton) {
                    if (it.isSlot()) para(w, "Plads", "▶  [Brugerskrevet tekst]");
                    else para(w, "Skabelon", (it.block.type.equals("li") ? "•\t" : "") + it.block.text);
                }
                if (g.getValue().isEmpty()) continue;
                para(w, "Heading2", "Brugerskrevet tekst på sider med skabelon " + lay.nr);
                int i = 1;
                for (Crawler.Page p : g.getValue()) {
                    writePage(w, p, "Skabelon " + lay.nr + " › " + (i++) + ". " + p.title, 3);
                }
            }
        }
        w.write("<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>"
                + "<w:pgMar w:top=\"1418\" w:right=\"1418\" w:bottom=\"1418\" w:left=\"1418\" w:header=\"709\" w:footer=\"709\" w:gutter=\"0\"/>"
                + "</w:sectPr></w:body></w:document>");
        w.flush();
        zip.closeEntry();
        zip.finish();
        zip.close(); // frigiver komprimeringens hukommelse (native) med det samme
        zip.flush();
    }

    static String formatDate(String iso) {
        return iso.length() == 10 ? iso.substring(8, 10) + "-" + iso.substring(5, 7) + "-" + iso.substring(0, 4) : iso;
    }

    public static String sectionName(String section) {
        if (section.startsWith("»")) return section.substring(1);
        return section.isEmpty() ? "Forside og løse sider" : "/" + section + "/";
    }

    private static void sectionsSection(Writer w, java.util.Map<String, int[]> sections, int cap) throws IOException {
        w.write("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>");
        para(w, "Heading1", "Afsnit");
        para(w, null, "Sitet er delt op i afsnit ud fra adresserne (fx /forum/biler/ eller /annonce/)."
                + (cap > 0 ? " Der er hentet højst " + cap + " sider fra hvert afsnit; \"Sprunget over\" er sider appen fandt, men ikke hentede pga. grænsen." : ""));
        int[] widths = {5300, 1900, 1900};
        tableStart(w, widths);
        row(w, widths, true, 1, "Afsnit", "Sider hentet", "Sprunget over");
        for (java.util.Map.Entry<String, int[]> e : sections.entrySet()) {
            row(w, widths, false, 1, sectionName(e.getKey()), String.valueOf(e.getValue()[0]),
                    e.getValue()[1] > 0 ? String.valueOf(e.getValue()[1]) : "");
        }
        w.write("</w:tbl>");
    }

    private static void tableStart(Writer w, int[] widths) throws IOException {
        w.write("<w:tbl><w:tblPr><w:tblW w:w=\"0\" w:type=\"auto\"/><w:tblBorders>");
        for (String b : new String[]{"top", "left", "bottom", "right", "insideH", "insideV"}) {
            w.write("<w:" + b + " w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"BFBFBF\"/>");
        }
        w.write("</w:tblBorders><w:tblCellMar><w:left w:w=\"100\" w:type=\"dxa\"/><w:right w:w=\"100\" w:type=\"dxa\"/></w:tblCellMar></w:tblPr><w:tblGrid>");
        for (int x : widths) w.write("<w:gridCol w:w=\"" + x + "\"/>");
        w.write("</w:tblGrid>");
    }

    /** Skriver én side. level = overskriftsniveau for sidens titel. */
    /** Når true vises sidens adresse ikke (anonymiseret: ingen links forlader telefonen). */
    public static boolean hideUrls = false;

    private static void writePage(Writer w, Crawler.Page p, String heading, int level) throws IOException {
        para(w, "Heading" + level, heading);
        StringBuilder meta = new StringBuilder();
        if (p.type != null) meta.append("Sidetype: ").append(p.type);
        meta.append(meta.length() > 0 ? " · " : "").append("Dato: ").append(p.date != null ? formatDate(p.date) : "ukendt");
        meta.append(" · By: ").append(p.city != null ? p.city : "ukendt");
        meta.append(" · Sprog: ").append(p.lang != null ? p.lang : "ukendt");
        if (!p.section.isEmpty()) meta.append(" · Afsnit: ").append(sectionName(p.section));
        para(w, "Meta", meta.toString());
        if (!hideUrls) para(w, "Url", p.url);
        if (p.blocks.isEmpty()) para(w, null, "(Ingen brugerskrevet tekst på denne side)");
        for (Crawler.Block b : p.blocks) {
            if (b.visitor) {
                para(w, "Besoegende", (b.type.equals("li") ? "•\t" : "") + b.text);
                continue;
            }
            switch (b.type) {
                case "h1": case "h2": case "h3": case "h4": case "h5": case "h6":
                    para(w, "Heading" + Math.min(b.type.charAt(1) - '0' + level, 6), b.text);
                    break;
                case "li":
                    para(w, "Punkt", "•\t" + b.text);
                    break;
                case "pre":
                    para(w, "Kode", b.text);
                    break;
                default:
                    para(w, null, b.text);
            }
        }
    }

    private static void catalogueSection(Writer w, TemplateSplitter.Result t,
                                         java.util.Collection<TemplateSplitter.Layout> shown) throws IOException {
        w.write("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>");
        para(w, "Heading1", "Skabeloner");
        para(w, null, "Sider med (næsten) den samme faste tekst – menuer, sidebjælker, kontaktbokse, sidefod o.l. – "
                + "bruger samme skabelon. Hver skabelon vises én gang som kopi, og derefter kommer den brugerskrevne tekst "
                + "fra alle sider med den skabelon. Skabelonteksten udgør ca. " + t.templatePercent() + " % af al teksten på websitet.");
        int[] widths = {1400, 4900, 1300, 1500};
        tableStart(w, widths);
        row(w, widths, true, 2, "Skabelon", "Eksempel på side", "Sider", "Faste tekster");
        for (TemplateSplitter.Layout lay : shown) {
            String ex = lay.pages.isEmpty() ? "" : hideUrls
                    ? (lay.pages.get(0).section.isEmpty() ? "" : "afsnit " + sectionName(lay.pages.get(0).section))
                    : lay.pages.get(0).url.replaceFirst("^https?://[^/]+", "");
            row(w, widths, false, 2, String.valueOf(lay.nr), ex.isEmpty() ? "/" : ex,
                    String.valueOf(lay.pages.size()), String.valueOf(lay.templateBlocks));
        }
        w.write("</w:tbl>");
    }

    private static void wordSection(Writer w, WordCounter words, boolean skipStopWords, boolean contentOnly) throws IOException {
        w.write("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>");
        para(w, "Heading1", "Ordoptælling");
        para(w, null, "Ord i alt: " + String.format(Locale.forLanguageTag("da-DK"), "%,d", words.total())
                + "    Forskellige ord: " + String.format(Locale.forLanguageTag("da-DK"), "%,d", words.unique()));
        List<WordCounter.Entry> list = words.sorted(skipStopWords);
        int n = Math.min(TOP, list.size());
        para(w, null, "De " + n + " mest brugte ord" + (skipStopWords ? " (småord som og, i, at, the, and er udeladt)" : "")
                + ". Den fulde liste ligger som regneark (CSV) i zip-filen. Andel er beregnet af alle ord"
                + (contentOnly ? " i den brugerskrevne tekst – skabelonteksten (tekst der går igen på mange sider) er ikke talt med."
                               : " på websitet. (Websitet har for få sider til at skabelonteksten kunne findes, så al tekst er talt med.)"));

        int[] widths = {1300, 4200, 1600, 2000};
        tableStart(w, widths);
        row(w, widths, true, 2, "Nr.", "Ord", "Antal", "Andel (%)");
        for (int i = 0; i < n; i++) {
            WordCounter.Entry e = list.get(i);
            row(w, widths, false, 2, String.valueOf(i + 1), e.word, String.valueOf(e.count), words.percent(e.count));
        }
        w.write("</w:tbl>");

        for (int len = 2; len <= 3; len++) {
            List<WordCounter.Entry> ph = words.phrases(len);
            int m = Math.min(TOP_PHRASES, ph.size());
            para(w, "Heading2", "De " + m + " mest brugte udtryk på " + len + " ord");
            if (m == 0) { para(w, null, "(Ingen udtryk der går igen)"); continue; }
            int[] pw = {1300, 5800, 1600};
            tableStart(w, pw);
            row(w, pw, true, 2, "Nr.", "Udtryk", "Antal");
            for (int i = 0; i < m; i++) row(w, pw, false, 2, String.valueOf(i + 1), ph.get(i).word, String.valueOf(ph.get(i).count));
            w.write("</w:tbl>");
        }
    }

    private static final int TOP = 100;
    private static final int TOP_PHRASES = 50;

    private static void row(Writer w, int[] widths, boolean header, int rightFrom, String... cells) throws IOException {
        w.write("<w:tr>");
        if (header) w.write("<w:trPr><w:tblHeader/></w:trPr>");
        for (int i = 0; i < cells.length; i++) {
            w.write("<w:tc><w:tcPr><w:tcW w:w=\"" + widths[i] + "\" w:type=\"dxa\"/>");
            if (header) w.write("<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"D9E2F3\"/>");
            w.write("</w:tcPr><w:p><w:pPr><w:spacing w:after=\"0\"/>");
            if (i >= rightFrom) w.write("<w:jc w:val=\"right\"/>");
            w.write("</w:pPr><w:r>");
            if (header) w.write("<w:rPr><w:b/></w:rPr>");
            w.write("<w:t xml:space=\"preserve\">" + esc(cells[i]) + "</w:t></w:r></w:p></w:tc>");
        }
        w.write("</w:tr>");
    }

    private static void entry(ZipOutputStream zip, Writer w, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        w.write(content);
        w.flush();
        zip.closeEntry();
    }

    private static void para(Writer w, String style, String text) throws IOException {
        w.write("<w:p>");
        if (style != null) w.write("<w:pPr><w:pStyle w:val=\"" + style + "\"/></w:pPr>");
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            w.write("<w:r>");
            if (i > 0) w.write("<w:br/>");
            String[] tabs = lines[i].split("\t", -1);
            for (int j = 0; j < tabs.length; j++) {
                if (j > 0) w.write("<w:tab/>");
                if (!tabs[j].isEmpty()) w.write("<w:t xml:space=\"preserve\">" + esc(tabs[j]) + "</w:t>");
            }
            w.write("</w:r>");
        }
        w.write("</w:p>");
    }

    static String esc(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': sb.append("&amp;"); break;
                case '<': sb.append("&lt;"); break;
                case '>': sb.append("&gt;"); break;
                case '"': sb.append("&quot;"); break;
                default:
                    // Fjern tegn der er ugyldige i XML
                    if (c == 0x9 || c == 0xA || c == 0xD || (c >= 0x20 && c <= 0xD7FF) || (c >= 0xE000 && c <= 0xFFFD)) {
                        sb.append(c);
                    } else if (Character.isHighSurrogate(c) && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) {
                        sb.append(c).append(s.charAt(++i));
                    }
            }
        }
        return sb.toString();
    }

    private static String styles() {
        String font = "<w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\" w:cs=\"Calibri\"/>";
        StringBuilder s = new StringBuilder();
        s.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
         .append("<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">")
         .append("<w:docDefaults><w:rPrDefault><w:rPr>").append(font)
         .append("<w:sz w:val=\"22\"/><w:lang w:val=\"da-DK\"/></w:rPr></w:rPrDefault>")
         .append("<w:pPrDefault><w:pPr><w:spacing w:after=\"120\" w:line=\"264\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>")
         .append("<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/><w:qFormat/></w:style>")
         .append("<w:style w:type=\"paragraph\" w:styleId=\"Title\"><w:name w:val=\"Title\"/><w:basedOn w:val=\"Normal\"/><w:next w:val=\"Normal\"/><w:qFormat/>")
         .append("<w:pPr><w:spacing w:after=\"240\"/></w:pPr><w:rPr><w:b/><w:color w:val=\"1F3864\"/><w:sz w:val=\"52\"/></w:rPr></w:style>");
        int[] sizes = {32, 28, 26, 24, 22, 22};
        for (int i = 1; i <= 6; i++) {
            s.append("<w:style w:type=\"paragraph\" w:styleId=\"Heading").append(i).append("\">")
             .append("<w:name w:val=\"heading ").append(i).append("\"/><w:basedOn w:val=\"Normal\"/><w:next w:val=\"Normal\"/><w:qFormat/>")
             .append("<w:pPr><w:keepNext/><w:spacing w:before=\"").append(i == 1 ? 0 : 240).append("\" w:after=\"120\"/>")
             .append("<w:outlineLvl w:val=\"").append(i - 1).append("\"/></w:pPr>")
             .append("<w:rPr><w:b/><w:color w:val=\"").append(i == 1 ? "1F3864" : "2F5496").append("\"/>")
             .append("<w:sz w:val=\"").append(sizes[i - 1]).append("\"/></w:rPr></w:style>");
        }
        s.append("<w:style w:type=\"paragraph\" w:styleId=\"Url\"><w:name w:val=\"Url\"/><w:basedOn w:val=\"Normal\"/>")
         .append("<w:pPr><w:spacing w:after=\"240\"/></w:pPr><w:rPr><w:i/><w:color w:val=\"666666\"/><w:sz w:val=\"18\"/></w:rPr></w:style>")
         .append("<w:style w:type=\"paragraph\" w:styleId=\"Meta\"><w:name w:val=\"Meta\"/><w:basedOn w:val=\"Normal\"/>")
         .append("<w:pPr><w:spacing w:after=\"60\"/></w:pPr><w:rPr><w:color w:val=\"2F5496\"/><w:sz w:val=\"18\"/></w:rPr></w:style>")
         .append("<w:style w:type=\"paragraph\" w:styleId=\"Punkt\"><w:name w:val=\"Punkt\"/><w:basedOn w:val=\"Normal\"/>")
         .append("<w:pPr><w:spacing w:after=\"60\"/><w:ind w:left=\"720\" w:hanging=\"360\"/></w:pPr></w:style>")
         .append("<w:style w:type=\"paragraph\" w:styleId=\"Besoegende\"><w:name w:val=\"Besøgende\"/><w:basedOn w:val=\"Normal\"/>")
         .append("<w:pPr><w:pBdr><w:left w:val=\"single\" w:sz=\"18\" w:space=\"8\" w:color=\"70AD47\"/></w:pBdr><w:ind w:left=\"360\"/></w:pPr>")
         .append("<w:rPr><w:i/><w:color w:val=\"375623\"/></w:rPr></w:style>")
         .append("<w:style w:type=\"paragraph\" w:styleId=\"Skabelon\"><w:name w:val=\"Skabelon\"/><w:basedOn w:val=\"Normal\"/>")
         .append("<w:pPr><w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"F2F2F2\"/><w:spacing w:after=\"40\"/></w:pPr>")
         .append("<w:rPr><w:color w:val=\"808080\"/></w:rPr></w:style>")
         .append("<w:style w:type=\"paragraph\" w:styleId=\"Plads\"><w:name w:val=\"Plads\"/><w:basedOn w:val=\"Normal\"/>")
         .append("<w:pPr><w:pBdr><w:top w:val=\"dashed\" w:sz=\"6\" w:space=\"4\" w:color=\"2F5496\"/><w:left w:val=\"dashed\" w:sz=\"6\" w:space=\"4\" w:color=\"2F5496\"/>")
         .append("<w:bottom w:val=\"dashed\" w:sz=\"6\" w:space=\"4\" w:color=\"2F5496\"/><w:right w:val=\"dashed\" w:sz=\"6\" w:space=\"4\" w:color=\"2F5496\"/></w:pBdr>")
         .append("<w:spacing w:before=\"80\" w:after=\"120\"/></w:pPr><w:rPr><w:b/><w:color w:val=\"2F5496\"/></w:rPr></w:style>")
         .append("<w:style w:type=\"paragraph\" w:styleId=\"Kode\"><w:name w:val=\"Kode\"/><w:basedOn w:val=\"Normal\"/>")
         .append("<w:rPr><w:rFonts w:ascii=\"Consolas\" w:hAnsi=\"Consolas\"/><w:sz w:val=\"18\"/></w:rPr></w:style>")
         .append("</w:styles>");
        return s.toString();
    }
}
