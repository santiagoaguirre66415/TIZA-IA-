package com.tizaia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.tizaia.ai.GeminiClient;
import com.tizaia.model.KnowledgeEntry;
import com.tizaia.service.KnowledgeSearch;
import com.tizaia.service.KnowledgeText;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:tiza-test;DB_CLOSE_DELAY=-1",
        "tiza.jwt.secret=una-clave-jwt-de-prueba-de-al-menos-32-caracteres",
        "tiza.crypto.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "tiza.admin.password=Admin-de-prueba-123"
})
@AutoConfigureMockMvc
class KnowledgeExportTest extends ApiTestBase {

    @MockitoBean GeminiClient gemini;
    @Autowired KnowledgeSearch knowledge;

    private static final String ANSWER = "## Resolución rectoral\n- Primer punto con **negrita**\n1. Paso uno\nTexto con & y <etiqueta> y ñandú.";

    @BeforeEach
    void setUp() {
        when(gemini.generate(anyString(), anyList())).thenReturn(ANSWER);
    }

    private String admin() throws Exception { return token(login("admin@tiza.local", "Admin-de-prueba-123", newIp())); }

    private String userWithPlan(String plan) throws Exception {
        String token = registerToken(uniqueEmail());
        long id = json.readTree(mvc.perform(get("/api/me").header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getContentAsString()).get("id").asLong();
        mvc.perform(put("/api/admin/usuarios/" + id + "/plan").header("Authorization", "Bearer " + admin())
                .contentType(MediaType.APPLICATION_JSON).content("{\"plan\":\"" + plan + "\",\"days\":30}")).andExpect(status().isOk());
        return token;
    }

    private ResultActions importFile(String admin, String name, byte[] data, String title) throws Exception {
        return mvc.perform(multipart("/api/admin/conocimiento/importar").file(new MockMultipartFile("file", name, "application/octet-stream", data))
                .param("title", title).param("source", "Fuente de prueba").header("Authorization", "Bearer " + admin));
    }

    private static byte[] pdf(String... lines) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.setLeading(16);
                cs.newLineAtOffset(50, 700);
                for (String l : lines) { cs.showText(l); cs.newLine(); }
                cs.endText();
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    // ---------- Recuperación (BM25) ----------

    @Test
    void laBusquedaEncuentraLaNormaRelevanteSinPalabrasClaveManuales() {
        List<KnowledgeEntry> hits = knowledge.search("¿Qué ruta de atención debo seguir ante un caso de acoso escolar?", 3);
        assertThat(hits).isNotEmpty();
        assertThat(hits.get(0).getTitle()).contains("1620");
        assertThat(knowledge.search("quiero una receta de cocina con tomate", 3)).isEmpty();
    }

    @Test
    void laTokenizacionIgnoraTildesPluralesYPalabrasVacias() {
        assertThat(KnowledgeText.tokenize("Las NORMAS y rutas de atención")).containsExactly("norma", "ruta", "atencion");
    }

    @Test
    void elTroceadoRespetaTamanoYMantieneSolapeDeContexto() {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= 40; i++) sb.append("Artículo ").append(i).append(". Texto del artículo número ").append(i)
                .append(" con suficiente contenido para ocupar espacio en el fragmento actual.\n\n");
        List<String> chunks = KnowledgeText.chunk(sb.toString());
        assertThat(chunks.size()).isGreaterThan(2);
        assertThat(chunks).allSatisfy(c -> assertThat(c.length()).isLessThanOrEqualTo(1500));
        assertThat(String.join(" ", chunks)).contains("Artículo 1.").contains("Artículo 40.");
    }

    // ---------- Administración ----------

    @Test
    void elAdminImportaUnPdfYSusFragmentosSeEncuentran() throws Exception {
        String admin = admin();
        importFile(admin, "reglamento.pdf", pdf("El reglamento de cafeteria escolar exige lista de vinos pedagogicos",
                "y control de inventario de zanahorias organicas."), "Reglamento de cafetería")
                .andExpect(status().isOk()).andExpect(jsonPath("$.created").value(1));
        assertThat(knowledge.search("inventario de zanahorias organicas", 2)).anySatisfy(e -> assertThat(e.getTitle()).contains("cafetería"));
    }

    @Test
    void importarRechazaBinariosYSoloLoHaceUnAdmin() throws Exception {
        String admin = admin();
        byte[] png = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0};
        importFile(admin, "x.png", png, "No sirve").andExpect(status().isBadRequest());
        importFile(admin, "x.bin", new byte[] {'a', 0, 'b'}, "Binario").andExpect(status().isBadRequest());
        importFile(admin, "vacio.txt", new byte[0], "Vacío").andExpect(status().isBadRequest());

        String user = registerToken(uniqueEmail());
        importFile(user, "a.txt", "hola".getBytes(StandardCharsets.UTF_8), "Intento").andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/conocimiento").header("Authorization", "Bearer " + user)).andExpect(status().isForbidden());
    }

    @Test
    void altaEdicionDesactivacionYBajaCambianLosResultados() throws Exception {
        String admin = admin();
        String body = "{\"title\":\"Circular sobre uniformes\",\"source\":\"Circular 7\",\"content\":\"El uniforme de gala se usa los lunes de formación aeroespacial.\",\"keywords\":\"\",\"active\":false}";
        long id = json.readTree(mvc.perform(post("/api/admin/conocimiento").header("Authorization", "Bearer " + admin)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()).get("id").asLong();

        assertThat(knowledge.search("uniforme de gala formación aeroespacial", 3)).isEmpty(); // inactivo: no se usa

        mvc.perform(put("/api/admin/conocimiento/" + id).header("Authorization", "Bearer " + admin).contentType(MediaType.APPLICATION_JSON)
                .content(body.replace("\"active\":false", "\"active\":true"))).andExpect(status().isOk());
        assertThat(knowledge.search("uniforme de gala formación aeroespacial", 3)).extracting(KnowledgeEntry::getTitle).contains("Circular sobre uniformes");

        mvc.perform(delete("/api/admin/conocimiento/" + id).header("Authorization", "Bearer " + admin)).andExpect(status().isNoContent());
        assertThat(knowledge.search("uniforme de gala formación aeroespacial", 3)).isEmpty();
        mvc.perform(get("/api/admin/conocimiento/" + id).header("Authorization", "Bearer " + admin)).andExpect(status().isNotFound());
    }

    // ---------- Uso del RAG ----------

    @SuppressWarnings("unchecked")
    private String lastPromptSent() {
        ArgumentCaptor<List<GeminiClient.Turn>> turns = ArgumentCaptor.forClass(List.class);
        org.mockito.Mockito.verify(gemini, org.mockito.Mockito.atLeastOnce()).generate(anyString(), turns.capture());
        List<GeminiClient.Turn> last = turns.getValue();
        return last.get(last.size() - 1).text();
    }

    @Test
    void soloElPlanAvanzadoConsultaLaBaseDeConocimiento() throws Exception {
        String question = "{\"prompt\":\"¿Cuál es la ruta de atención ante acoso escolar y convivencia?\"}";
        String advanced = userWithPlan("AVANZADO");
        mvc.perform(post("/api/consultas").header("Authorization", "Bearer " + advanced).contentType(MediaType.APPLICATION_JSON).content(question))
                .andExpect(status().isOk());
        assertThat(lastPromptSent()).contains("Fragmentos de la base de conocimiento").contains("1620");

        org.mockito.Mockito.clearInvocations(gemini);
        String basic = userWithPlan("BASICO");
        mvc.perform(post("/api/consultas").header("Authorization", "Bearer " + basic).contentType(MediaType.APPLICATION_JSON).content(question))
                .andExpect(status().isOk());
        assertThat(lastPromptSent()).doesNotContain("Fragmentos de la base de conocimiento");
    }

    // ---------- Exportación ----------

    private long modelMessageId(String token) throws Exception {
        long conv = json.readTree(mvc.perform(post("/api/consultas").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"prompt\":\"Redacta la resolución\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("conversationId").asLong();
        JsonNode msgs = json.readTree(mvc.perform(get("/api/conversaciones/" + conv).header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getContentAsString()).get("messages");
        return msgs.get(1).get("id").asLong(); // 0 = usuario, 1 = IA
    }

    @Test
    void laRespuestaSeExportaAPdfConElTextoLegible() throws Exception {
        String token = userWithPlan("BASICO");
        long id = modelMessageId(token);
        byte[] bytes = mvc.perform(get("/api/mensajes/" + id + "/exportar").param("formato", "pdf").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(header().string("Content-Type", "application/pdf"))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment")))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(bytes, 0, 5, StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");
        try (PDDocument doc = Loader.loadPDF(bytes)) {
            String text = new PDFTextStripper().getText(doc);
            assertThat(text).contains("Resolución rectoral").contains("Primer punto con negrita").contains("ñandú")
                    .contains("& y <etiqueta>").contains("revísalo con un abogado");
        }
    }

    @Test
    void laRespuestaSeExportaAWordConXmlValido() throws Exception {
        String token = userWithPlan("BASICO");
        long id = modelMessageId(token);
        byte[] bytes = mvc.perform(get("/api/mensajes/" + id + "/exportar").param("formato", "docx").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
                .andReturn().getResponse().getContentAsByteArray();

        String documentXml = null;
        List<String> names = new java.util.ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                names.add(e.getName());
                if (e.getName().equals("word/document.xml")) documentXml = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
        assertThat(names).containsExactly("[Content_Types].xml", "_rels/.rels", "word/document.xml");
        assertThat(documentXml).contains("&amp; y &lt;etiqueta&gt;").contains("ñandú").contains("Resolución rectoral");
        // El XML está bien formado
        var db = DocumentBuilderFactory.newInstance();
        db.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        db.newDocumentBuilder().parse(new ByteArrayInputStream(documentXml.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void laExportacionEsSoloDelDuenoYSoloDeRespuestasDeLaIa() throws Exception {
        String a = userWithPlan("BASICO");
        String b = userWithPlan("BASICO");
        long id = modelMessageId(a);

        mvc.perform(get("/api/mensajes/" + id + "/exportar").param("formato", "pdf").header("Authorization", "Bearer " + b))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/mensajes/" + id + "/exportar").param("formato", "exe").header("Authorization", "Bearer " + a))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/mensajes/" + (id - 1) + "/exportar").param("formato", "pdf").header("Authorization", "Bearer " + a))
                .andExpect(status().isBadRequest()); // el mensaje anterior es del usuario
        mvc.perform(get("/api/mensajes/" + id + "/exportar").param("formato", "pdf")).andExpect(status().isUnauthorized());
    }

    @Test
    void limpiezaDeCaracteresFueraDeWinAnsi() {
        assertThat(com.tizaia.service.DocumentExporter.clean("Paso → listo ✓ 😀 ñ é")).isEqualTo("Paso -> listo * ? ñ é");
    }
}
