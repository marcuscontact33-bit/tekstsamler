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
        para(w, null, "Hentet " + date + " fra " + startUrl);
        para(w, null, "Antal sider: " + pages.size());
        para(w, "Heading1", "Indhold");
        for (int i = 0; i < pages.size(); i++) para(w, null, (i + 1) + ". " + pages.get(i).title);

        for (int i = 0; i < pages.size(); i++) {
            Crawler.Page p = pages.get(i);
            w.write("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>");
            para(w, "Heading1", (i + 1) + ". " + p.title);
            para(w, "Url", p.url);
            if (p.blocks.isEmpty()) para(w, null, "(Ingen tekst fundet på denne side)");
            for (Crawler.Block b : p.blocks) {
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
         .append("<w:style w:type=\"paragraph\" w:styleId=\"Kode\"><w:name w:val=\"Kode\"/><w:basedOn w:val=\"Normal\"/>")
         .append("<w:rPr><w:rFonts w:ascii=\"Consolas\" w:hAnsi=\"Consolas\"/><w:sz w:val=\"18\"/></w:rPr></w:style>")
         .append("</w:styles>");
        return s.toString();
    }
}
