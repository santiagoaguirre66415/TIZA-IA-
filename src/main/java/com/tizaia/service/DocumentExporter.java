package com.tizaia.service;

import com.lowagie.text.Chunk;
import com.lowagie.text.Document;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfWriter;
import com.tizaia.web.ApiException;
import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.springframework.stereotype.Service;

/**
 * Exporta una respuesta o un documento generado a PDF y a Word (.docx). El texto de la IA llega en un Markdown simple
 * (títulos #, listas -, numeradas, **negrita**) que se convierte a párrafos con formato. No requiere librerías pesadas:
 * el PDF usa OpenPDF y el .docx se arma como un paquete OOXML mínimo.
 */
@Service
public class DocumentExporter {

    static final String DISCLAIMER = "Borrador generado con Tiza IA. Es orientación general: revísalo con un abogado antes de firmarlo o usarlo.";
    private static final Charset CP1252 = Charset.forName("windows-1252");

    private enum Kind { TITLE, HEADING, BULLET, NUMBERED, PARAGRAPH, TABLE }
    private record Block(Kind kind, String text, List<List<String>> rows) {
        Block(Kind kind, String text) { this(kind, text, null); }
    }
    private record Run(String text, boolean bold) {}

    // ---------- Análisis del texto ----------

    static List<Block> parse(String text) {
        List<Block> blocks = new ArrayList<>();
        String[] lines = text.replace("\r", "").split("\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].strip();
            if (line.isEmpty()) continue;
            // Tabla de Markdown: fila de títulos + fila separadora (|---|---|) + filas
            if (line.startsWith("|") && i + 1 < lines.length && isSeparator(lines[i + 1].strip())) {
                List<List<String>> rows = new ArrayList<>();
                rows.add(splitRow(line));
                i += 2;
                while (i < lines.length && lines[i].strip().startsWith("|")) rows.add(splitRow(lines[i++].strip()));
                i--;
                blocks.add(new Block(Kind.TABLE, "", rows));
            }
            else if (line.matches("^#{1,4}\\s+.*")) blocks.add(new Block(Kind.HEADING, line.replaceFirst("^#{1,4}\\s+", "")));
            else if (line.matches("^[-*•]\\s+.*")) blocks.add(new Block(Kind.BULLET, line.replaceFirst("^[-*•]\\s+", "")));
            else if (line.matches("^\\d+[.)]\\s+.*")) blocks.add(new Block(Kind.NUMBERED, line));
            else blocks.add(new Block(Kind.PARAGRAPH, line));
        }
        return blocks;
    }

    private static boolean isSeparator(String line) {
        return line.matches("^\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?$");
    }

    private static List<String> splitRow(String line) {
        String inner = line.strip();
        if (inner.startsWith("|")) inner = inner.substring(1);
        if (inner.endsWith("|")) inner = inner.substring(0, inner.length() - 1);
        List<String> cells = new ArrayList<>();
        for (String c : inner.split("\\|", -1)) cells.add(c.strip());
        return cells;
    }
    /** Separa **negrita** y quita las comillas invertidas del Markdown. */
    static List<Run> runs(String text) {
        List<Run> out = new ArrayList<>();
        String t = text.replace("`", "");
        boolean bold = false;
        for (String part : t.split("\\*\\*", -1)) {
            if (!part.isEmpty()) out.add(new Run(part, bold));
            bold = !bold;
        }
        return out;
    }

    // ---------- PDF ----------

    public byte[] pdf(String title, String text) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Document doc = new Document(PageSize.A4, 56, 56, 64, 64);
            PdfWriter.getInstance(doc, out);
            doc.addTitle(clean(title));
            doc.addCreator("Tiza IA");
            doc.open();
            BaseFont regular = BaseFont.createFont(BaseFont.HELVETICA, BaseFont.WINANSI, BaseFont.NOT_EMBEDDED);
            BaseFont boldFont = BaseFont.createFont(BaseFont.HELVETICA_BOLD, BaseFont.WINANSI, BaseFont.NOT_EMBEDDED);
            Font normal = new Font(regular, 11);
            Font bold = new Font(boldFont, 11);

            Paragraph head = new Paragraph(clean(title), new Font(boldFont, 17));
            head.setSpacingAfter(14);
            doc.add(head);

            Font cellNormal = new Font(regular, 10), cellBold = new Font(boldFont, 10);
            for (Block b : parse(text)) {
                if (b.kind() == Kind.TABLE) { doc.add(pdfTable(b.rows(), cellNormal, cellBold)); continue; }
                Paragraph p = new Paragraph();
                p.setLeading(15);
                p.setSpacingAfter(b.kind() == Kind.HEADING ? 4 : 7);
                if (b.kind() == Kind.HEADING) {
                    p.setSpacingBefore(8);
                    p.add(new Chunk(clean(b.text()), new Font(boldFont, 13)));
                } else {
                    if (b.kind() == Kind.BULLET) { p.setIndentationLeft(16); p.setFirstLineIndent(-10); p.add(new Chunk("• ", normal)); }
                    if (b.kind() == Kind.NUMBERED) p.setIndentationLeft(8);
                    for (Run r : runs(b.text())) p.add(new Chunk(clean(r.text()), r.bold() ? bold : normal));
                }
                doc.add(p);
            }
            Paragraph note = new Paragraph(DISCLAIMER, new Font(regular, 9, Font.ITALIC, java.awt.Color.GRAY));
            note.setSpacingBefore(18);
            doc.add(note);
            doc.close();
            return out.toByteArray();
        } catch (Exception e) {
            throw new ApiException(500, "No se pudo generar el PDF");
        }
    }

    /** El PDF usa la codificación WinAnsi (cp1252): se sustituyen/eliminan los caracteres que no caben (emojis, flechas...). */
    public static String clean(String s) {
        String t = s.replace("→", "->").replace("←", "<-").replace("≥", ">=").replace("≤", "<=").replace("✓", "*")
                .replace(' ', ' ').replace("\t", "    ");
        StringBuilder sb = new StringBuilder();
        t.codePoints().forEach(cp -> {
            if (cp < 32 || cp == 127) return; // controles
            if (cp < 0x10000 && CP1252.newEncoder().canEncode((char) cp)) sb.appendCodePoint(cp);
            else sb.append('?');
        });
        return sb.toString();
    }

    // ---------- Word (.docx) ----------

    public byte[] docx(String title, String text) {
        StringBuilder body = new StringBuilder();
        body.append(paragraph(List.of(new Run(title, true)), 32, 0, 240));
        for (Block b : parse(text)) {
            switch (b.kind()) {
                case HEADING -> body.append(paragraph(List.of(new Run(b.text(), true)), 26, 0, 120));
                case BULLET -> {
                    List<Run> rs = new ArrayList<>(List.of(new Run("• ", false)));
                    rs.addAll(runs(b.text()));
                    body.append(paragraph(rs, 22, 360, 100));
                }
                case NUMBERED -> body.append(paragraph(runs(b.text()), 22, 180, 100));
                case TABLE -> body.append(docxTable(b.rows()));
                default -> body.append(paragraph(runs(b.text()), 22, 0, 140));
            }
        }
        body.append(paragraph(List.of(new Run(DISCLAIMER, false)), 18, 0, 0, true));

        String document = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
                + body
                + "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"1134\" w:right=\"1134\" w:bottom=\"1134\" "
                + "w:left=\"1134\" w:header=\"708\" w:footer=\"708\" w:gutter=\"0\"/></w:sectPr></w:body></w:document>";
        String contentTypes = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"
                + "</Types>";
        String rels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>"
                + "</Relationships>";

        try (ByteArrayOutputStream out = new ByteArrayOutputStream(); ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            put(zip, "[Content_Types].xml", contentTypes);
            put(zip, "_rels/.rels", rels);
            put(zip, "word/document.xml", document);
            zip.finish();
            return out.toByteArray();
        } catch (Exception e) {
            throw new ApiException(500, "No se pudo generar el documento de Word");
        }
    }

    // ---------- Tablas ----------

    private static int columns(List<List<String>> rows) { return rows.stream().mapToInt(List::size).max().orElse(1); }

    private static com.lowagie.text.pdf.PdfPTable pdfTable(List<List<String>> rows, Font normal, Font bold) {
        int cols = columns(rows);
        var table = new com.lowagie.text.pdf.PdfPTable(cols);
        table.setWidthPercentage(100);
        table.setSpacingBefore(4);
        table.setSpacingAfter(10);
        for (int r = 0; r < rows.size(); r++) {
            for (int c = 0; c < cols; c++) {
                String txt = c < rows.get(r).size() ? rows.get(r).get(c) : "";
                var phrase = new com.lowagie.text.Phrase();
                for (Run run : runs(txt)) phrase.add(new Chunk(clean(run.text()), (r == 0 || run.bold()) ? bold : normal));
                var cell = new com.lowagie.text.pdf.PdfPCell(phrase);
                cell.setPadding(5);
                if (r == 0) cell.setBackgroundColor(new java.awt.Color(0xE6, 0xEF, 0xE9));
                table.addCell(cell);
            }
        }
        table.setHeaderRows(1); // si la tabla salta de página, repite los títulos
        return table;
    }

    private static String docxTable(List<List<String>> rows) {
        int cols = columns(rows);
        int width = 9638 / cols;
        String line = "w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"999999\"";
        StringBuilder sb = new StringBuilder("<w:tbl><w:tblPr><w:tblW w:w=\"9638\" w:type=\"dxa\"/><w:tblBorders>");
        for (String side : new String[] {"top", "left", "bottom", "right", "insideH", "insideV"}) sb.append("<w:").append(side).append(' ').append(line).append("/>");
        sb.append("</w:tblBorders><w:tblCellMar><w:left w:w=\"100\" w:type=\"dxa\"/><w:right w:w=\"100\" w:type=\"dxa\"/></w:tblCellMar></w:tblPr><w:tblGrid>");
        for (int c = 0; c < cols; c++) sb.append("<w:gridCol w:w=\"").append(width).append("\"/>");
        sb.append("</w:tblGrid>");
        for (int r = 0; r < rows.size(); r++) {
            sb.append("<w:tr>");
            for (int c = 0; c < cols; c++) {
                String txt = c < rows.get(r).size() ? rows.get(r).get(c) : "";
                List<Run> rs = new ArrayList<>();
                for (Run run : runs(txt)) rs.add(r == 0 ? new Run(run.text(), true) : run);
                if (rs.isEmpty()) rs.add(new Run("", false));
                sb.append("<w:tc><w:tcPr><w:tcW w:w=\"").append(width).append("\" w:type=\"dxa\"/>");
                if (r == 0) sb.append("<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"E6EFE9\"/>");
                sb.append("</w:tcPr>").append(paragraph(rs, 20, 0, 40)).append("</w:tc>");
            }
            sb.append("</w:tr>");
        }
        return sb.append("</w:tbl>").append(paragraph(List.of(new Run("", false)), 12, 0, 60)).toString(); // Word exige un párrafo tras la tabla
    }
    private static String paragraph(List<Run> runs, int halfPoints, int indentLeft, int spaceAfter) {
        return paragraph(runs, halfPoints, indentLeft, spaceAfter, false);
    }

    private static String paragraph(List<Run> runs, int halfPoints, int indentLeft, int spaceAfter, boolean italic) {
        StringBuilder sb = new StringBuilder("<w:p><w:pPr><w:spacing w:after=\"").append(spaceAfter).append("\"/>");
        if (indentLeft > 0) sb.append("<w:ind w:left=\"").append(indentLeft).append("\" w:hanging=\"220\"/>");
        sb.append("</w:pPr>");
        for (Run r : runs) {
            sb.append("<w:r><w:rPr><w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\"/>");
            if (r.bold()) sb.append("<w:b/>");
            if (italic) sb.append("<w:i/><w:color w:val=\"666666\"/>");
            sb.append("<w:sz w:val=\"").append(halfPoints).append("\"/></w:rPr><w:t xml:space=\"preserve\">")
                    .append(xml(r.text())).append("</w:t></w:r>");
        }
        return sb.append("</w:p>").toString();
    }

    /** Escapa XML y elimina los caracteres de control que Word no admite. */
    static String xml(String s) {
        StringBuilder sb = new StringBuilder();
        s.codePoints().forEach(cp -> {
            if (cp < 32 && cp != '\t' && cp != '\n' && cp != '\r') return;
            switch (cp) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&apos;");
                default -> sb.appendCodePoint(cp);
            }
        });
        return sb.toString();
    }

    private static void put(ZipOutputStream zip, String name, String content) throws java.io.IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
