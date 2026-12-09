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
        para(w, "Heading1", "Indhold");
        if (sections != null) para(w, null, "Afsnit");
        if (words != null) para(w, null, "Ordoptælling");
        if (template != null) para(w, null, "Skabelontekst (går igen på mange sider)");
        for (int i = 0; i < pages.size(); i++) para(w, null, (i + 1) + ". " + pages.get(i).title);

        if (sections != null) sectionsSection(w, sections, sectionCap);
        if (words != null) wordSection(w, words, skipStopWords, template != null);
        if (template != null) templateSection(w, template);

        for (int i = 0; i < pages.size(); i++) {
            Crawler.Page p = pages.get(i);
            w.write("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>");
            para(w, "Heading1", (i + 1) + ". " + p.title);
            para(w, "Url", p.url);
            if (p.blocks.isEmpty()) para(w, null, "(Ingen tekst fundet på denne side)");
            for (Crawler.Block b : p.blocks) {
                if (b.visitor) {
                    para(w, "Besoegende", (b.type.equals("li") ? "•\t" : "") + b.text);
                    continue;
                }
                switch (b.type) {
                    case "h1": case "h2": case "h3": case "h4": case "h5": case "h6":
                        int lvl = Math.min(b.type.charAt(1) - '0' + 1, 6);
                        para(w, "Heading" + lvl, b.text);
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
        w.write("<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>"
                + "<w:pgMar w:top=\"1418\" w:right=\"1418\" w:bottom=\"1418\" w:left=\"1418\" w:header=\"709\" w:footer=\"709\" w:gutter=\"0\"/>"
                + "</w:sectPr></w:body></w:document>");
        w.flush();
        zip.closeEntry();
        zip.finish();
        zip.flush();
    }

    public static String sectionName(String section) {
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

    private static void templateSection(Writer w, TemplateSplitter.Result t) throws IOException {
        w.write("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>");
        para(w, "Heading1", "Skabelontekst (går igen på mange sider)");
        para(w, null, "Denne tekst står på mindst " + t.threshold + " af websitets sider og hører til hjemmesidens skabelon "
                + "(menuer, sidebjælker, kontaktbokse, sidefod o.l.). Den vises kun her én gang og er fjernet fra de enkelte sider. "
                + "Skabelonen udgør ca. " + t.templatePercent() + " % af al teksten.");
        if (t.template.isEmpty()) {
            para(w, null, "(Der blev ikke fundet tekst der går igen på mange sider.)");
            return;
        }
        for (TemplateSplitter.TemplateBlock tb : t.template) {
            String text = tb.block.text + "   [står på " + tb.pageCount + " sider]";
            if (tb.block.type.startsWith("h")) para(w, "Heading3", text);
            else if (tb.block.type.equals("li")) para(w, "Punkt", "•\t" + text);
            else para(w, null, text);
        }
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
                + (contentOnly ? " i sidernes eget indhold – skabelonteksten er ikke talt med." : " på websitet."));

        int[] widths = {1300, 4200, 1600, 2000};
        tableStart(w, widths);
        row(w, widths, true, 2, "Nr.", "Ord", "Antal", "Andel (%)");
        for (int i = 0; i < n; i++) {
            WordCounter.Entry e = list.get(i);
            row(w, widths, false, 2, String.valueOf(i + 1), e.word, String.valueOf(e.count), words.percent(e.count));
        }
        w.write("</w:tbl>");
    }

    private static final int TOP = 100;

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
         .append("<w:style w:type=\"paragraph\" w:styleId=\"Punkt\"><w:name w:val=\"Punkt\"/><w:basedOn w:val=\"Normal\"/>")
         .append("<w:pPr><w:spacing w:after=\"60\"/><w:ind w:left=\"720\" w:hanging=\"360\"/></w:pPr></w:style>")
         .append("<w:style w:type=\"paragraph\" w:styleId=\"Besoegende\"><w:name w:val=\"Besøgende\"/><w:basedOn w:val=\"Normal\"/>")
         .append("<w:pPr><w:pBdr><w:left w:val=\"single\" w:sz=\"18\" w:space=\"8\" w:color=\"70AD47\"/></w:pBdr><w:ind w:left=\"360\"/></w:pPr>")
         .append("<w:rPr><w:i/><w:color w:val=\"375623\"/></w:rPr></w:style>")
         .append("<w:style w:type=\"paragraph\" w:styleId=\"Kode\"><w:name w:val=\"Kode\"/><w:basedOn w:val=\"Normal\"/>")
         .append("<w:rPr><w:rFonts w:ascii=\"Consolas\" w:hAnsi=\"Consolas\"/><w:sz w:val=\"18\"/></w:rPr></w:style>")
         .append("</w:styles>");
        return s.toString();
    }
}
