package com.tizaia;

import static org.assertj.core.api.Assertions.assertThat;

import com.tizaia.service.DocumentExporter;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

/** Las tablas de Markdown de la IA salen como tablas reales en el PDF y en el Word. */
class ExporterTablesTest {

    private static final String TEXT = """
            ## Comparación de medidas

            Antes de la tabla hay un párrafo.

            | Tipo de situación | Responsable | Plazo |
            |---|:---:|---|
            | **Tipo I** | Docente | 24 horas |
            | Tipo II & III | Comité de <convivencia> | 48 horas |

            Después de la tabla sigue otro párrafo.
            """;

    private final DocumentExporter exporter = new DocumentExporter();

    @Test
    void elPdfContieneLaTablaConSusCeldas() throws Exception {
        byte[] pdf = exporter.pdf("Medidas", TEXT);
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            String text = new PDFTextStripper().getText(doc);
            assertThat(text).contains("Comparación de medidas").contains("Antes de la tabla")
                    .contains("Tipo de situación").contains("Responsable").contains("Plazo")
                    .contains("Tipo I").contains("Docente").contains("24 horas")
                    .contains("Tipo II & III").contains("<convivencia>").contains("48 horas")
                    .contains("Después de la tabla");
            // La fila separadora (|---|) no debe verse como texto
            assertThat(text).doesNotContain("---");
        }
    }

    @Test
    void elWordContieneUnaTablaRealConXmlValidoYEscapado() throws Exception {
        byte[] docx = exporter.docx("Medidas", TEXT);
        String xml = null;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                if (e.getName().equals("word/document.xml")) xml = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
        assertThat(xml).isNotNull();
        assertThat(xml).contains("<w:tbl>").contains("<w:tblGrid>");
        assertThat(xml.split("<w:tr>", -1).length - 1).isEqualTo(3);            // título + 2 filas
        assertThat(xml.split("<w:tc>", -1).length - 1).isEqualTo(9);            // 3 filas x 3 columnas
        assertThat(xml).contains("Tipo II &amp; III").contains("&lt;convivencia&gt;").doesNotContain("---");

        // Los títulos van en negrita y con fondo; el documento sigue siendo XML bien formado
        assertThat(xml).contains("w:fill=\"E6EFE9\"");
        var db = DocumentBuilderFactory.newInstance();
        db.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        db.newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void unaLineaConBarrasQueNoEsTablaSeTrataComoTexto() throws Exception {
        byte[] pdf = exporter.pdf("Nota", "El horario es | de lunes a viernes | y sábados.\n\n| solo una fila sin separador |");
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            String text = new PDFTextStripper().getText(doc);
            assertThat(text).contains("El horario es").contains("solo una fila sin separador");
        }
        // sin errores ni tablas inventadas en el Word
        byte[] docx = exporter.docx("Nota", "| solo una fila sin separador |");
        assertThat(docx).isNotEmpty();
    }
}
