package com.tizaia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.tizaia.ai.GeminiClient;
import java.io.ByteArrayOutputStream;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:tiza-test;DB_CLOSE_DELAY=-1",
        "tiza.jwt.secret=una-clave-jwt-de-prueba-de-al-menos-32-caracteres",
        "tiza.crypto.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "tiza.admin.password=Admin-de-prueba-123"
})
@AutoConfigureMockMvc
class AttachmentTest extends ApiTestBase {

    @MockitoBean GeminiClient gemini;
    @Autowired JdbcTemplate jdbc;

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0};

    @BeforeEach
    void setUp() {
        when(gemini.generate(anyString(), anyList())).thenReturn("Respuesta");
    }

    private static byte[] pdf(String text) throws Exception {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(50, 700);
                cs.showText(text);
                cs.endText();
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    /** Usuario con plan básico activo (asignado por el admin). */
    private String userWithPlan() throws Exception {
        String token = registerToken(uniqueEmail());
        long id = json.readTree(mvc.perform(get("/api/me").header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getContentAsString()).get("id").asLong();
        String admin = token(login("admin@tiza.local", "Admin-de-prueba-123", newIp()));
        mvc.perform(put("/api/admin/usuarios/" + id + "/plan").header("Authorization", "Bearer " + admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"plan\":\"BASICO\",\"days\":30}")).andExpect(status().isOk());
        return token;
    }

    private org.springframework.test.web.servlet.ResultActions upload(String token, String name, byte[] data) throws Exception {
        return mvc.perform(multipart("/api/adjuntos").file(new MockMultipartFile("file", name, "application/octet-stream", data))
                .header("Authorization", "Bearer " + token));
    }

    private long uploadOk(String token, String name, byte[] data) throws Exception {
        return json.readTree(upload(token, name, data).andExpect(status().isCreated()).andReturn()
                .getResponse().getContentAsString()).get("id").asLong();
    }

    @Test
    void sinPlanActivoNoSePuedeAdjuntar() throws Exception {
        String token = registerToken(uniqueEmail());
        upload(token, "a.pdf", pdf("hola")).andExpect(status().isPaymentRequired());
    }

    @Test
    void pdfAdjuntoViajaComoTextoEnmascaradoAlaIaYSeGuardaCifrado() throws Exception {
        String token = userWithPlan();
        String secretName = "acta-comite-secreta.pdf";
        byte[] file = pdf("El estudiante reporto a rector@colegio.edu.co el caso 123456789012");
        long id = uploadOk(token, secretName, file);

        String ask = mvc.perform(post("/api/consultas").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"prompt\":\"Resume el acta\",\"attachmentIds\":[" + id + "]}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        long convId = json.readTree(ask).get("conversationId").asLong();

        // A la IA llegó el texto del PDF, con el correo y el número largo enmascarados
        @SuppressWarnings("unchecked") ArgumentCaptor<List<GeminiClient.Turn>> turns = ArgumentCaptor.forClass(List.class);
        verify(gemini).generate(anyString(), turns.capture());
        String sent = turns.getValue().get(turns.getValue().size() - 1).text();
        assertThat(sent).contains("acta-comite-secreta.pdf").contains("El estudiante reporto a").contains("[correo]").contains("[número]")
                .doesNotContain("rector@colegio.edu.co").doesNotContain("123456789012");

        // El historial muestra el adjunto; lo guardado no incluye el texto del PDF
        JsonNode detail = json.readTree(mvc.perform(get("/api/conversaciones/" + convId).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        JsonNode first = detail.get("messages").get(0);
        assertThat(first.get("text").asText()).isEqualTo("Resume el acta");
        assertThat(first.get("attachments").get(0).get("name").asText()).isEqualTo(secretName);

        // Descarga: bytes idénticos, como archivo y sin que el navegador adivine el tipo
        byte[] back = mvc.perform(get("/api/adjuntos/" + id).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment")))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(back).isEqualTo(file);

        // En la base de datos ni el nombre ni el contenido están en claro
        String nameEnc = jdbc.queryForObject("select name_enc from attachments where id = ?", String.class, id);
        String contentEnc = jdbc.queryForObject("select content_enc from attachments where id = ?", String.class, id);
        assertThat(nameEnc).doesNotContain("acta").doesNotContain(secretName);
        assertThat(contentEnc).doesNotContain("JVBERi0"); // Base64 de "%PDF-"
    }

    @Test
    void soloElDuenoPuedeVerDescargarOUsarUnAdjunto() throws Exception {
        String a = userWithPlan();
        String b = userWithPlan();
        long id = uploadOk(a, "mio.pdf", pdf("privado"));

        mvc.perform(get("/api/adjuntos/" + id).header("Authorization", "Bearer " + b)).andExpect(status().isNotFound());
        mvc.perform(delete("/api/adjuntos/" + id).header("Authorization", "Bearer " + b)).andExpect(status().isNotFound());
        mvc.perform(post("/api/consultas").header("Authorization", "Bearer " + b).contentType(MediaType.APPLICATION_JSON)
                .content("{\"prompt\":\"hola\",\"attachmentIds\":[" + id + "]}")).andExpect(status().isNotFound());
        mvc.perform(get("/api/adjuntos/" + id)).andExpect(status().isUnauthorized());

        // Un adjunto ya enviado no se puede reutilizar en otra consulta
        mvc.perform(post("/api/consultas").header("Authorization", "Bearer " + a).contentType(MediaType.APPLICATION_JSON)
                .content("{\"prompt\":\"uno\",\"attachmentIds\":[" + id + "]}")).andExpect(status().isOk());
        mvc.perform(post("/api/consultas").header("Authorization", "Bearer " + a).contentType(MediaType.APPLICATION_JSON)
                .content("{\"prompt\":\"dos\",\"attachmentIds\":[" + id + "]}")).andExpect(status().isNotFound());
    }

    @Test
    void seRechazanArchivosQueNoSonPdfPngOJpg() throws Exception {
        String token = userWithPlan();
        upload(token, "virus.pdf", "MZ\u0090\u0000programa".getBytes()).andExpect(status().isBadRequest());
        upload(token, "script.pdf", "<script>alert(1)</script>".getBytes()).andExpect(status().isBadRequest());
        upload(token, "vacio.pdf", new byte[0]).andExpect(status().isBadRequest());
        upload(token, "roto.pdf", "%PDF-1.4 esto no es un pdf valido".getBytes()).andExpect(status().isBadRequest());
        uploadOk(token, "foto.png", PNG); // un PNG sí
    }

    @Test
    void sePermiteHasta5MbYSeRechazaMas() throws Exception {
        String token = userWithPlan();
        byte[] big = new byte[5_000_001];
        System.arraycopy(PNG, 0, big, 0, PNG.length);
        upload(token, "grande.png", big).andExpect(status().isPayloadTooLarge());

        byte[] huge = new byte[6_000_000]; // supera el límite del propio multipart
        System.arraycopy(PNG, 0, huge, 0, PNG.length);
        upload(token, "enorme.png", huge).andExpect(status().isPayloadTooLarge());
    }

    @Test
    void elNombreDelArchivoSeSaneaYSeCompletaLaExtension() throws Exception {
        String token = userWithPlan();
        long id = uploadOk(token, "..\\..\\carpeta/<img src=x>informe", PNG);
        mvc.perform(get("/api/adjuntos/" + id).header("Authorization", "Bearer " + token))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.containsString("informe.png"),
                        org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("..")),
                        org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("<")))));
    }

    @Test
    void borrarLaConversacionBorraSusAdjuntos() throws Exception {
        String token = userWithPlan();
        long id = uploadOk(token, "soporte.png", PNG);
        long convId = json.readTree(mvc.perform(post("/api/consultas").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"prompt\":\"con foto\",\"attachmentIds\":[" + id + "]}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("conversationId").asLong();

        mvc.perform(delete("/api/conversaciones/" + convId).header("Authorization", "Bearer " + token)).andExpect(status().isNoContent());
        mvc.perform(get("/api/adjuntos/" + id).header("Authorization", "Bearer " + token)).andExpect(status().isNotFound());
    }

    @Test
    void maximoTresAdjuntosPorConsulta() throws Exception {
        String token = userWithPlan();
        String ids = uploadOk(token, "1.png", PNG) + "," + uploadOk(token, "2.png", PNG) + ","
                + uploadOk(token, "3.png", PNG) + "," + uploadOk(token, "4.png", PNG);
        mvc.perform(post("/api/consultas").header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"prompt\":\"muchos\",\"attachmentIds\":[" + ids + "]}")).andExpect(status().isBadRequest());
    }

    @Test
    void unArchivoConLaFirmaEicarSeRechazaYNoSeGuarda() throws Exception {
        String token = userWithPlan();
        Long before = jdbc.queryForObject("SELECT COUNT(*) FROM attachments", Long.class);
        String eicar = "X5O!P%@AP[4\\PZX54(P^)7CC)7}$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*";
        byte[] data = new byte[PNG.length + eicar.length()];
        System.arraycopy(PNG, 0, data, 0, PNG.length);
        System.arraycopy(eicar.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1), 0, data, PNG.length, eicar.length());
        upload(token, "inofensivo.png", data).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.containsString("virus")));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM attachments", Long.class)).isEqualTo(before);
    }
}
