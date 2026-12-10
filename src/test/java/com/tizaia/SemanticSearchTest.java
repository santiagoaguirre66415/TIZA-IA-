package com.tizaia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.tizaia.model.KnowledgeEntry;
import com.tizaia.repository.KnowledgeRepository;
import com.tizaia.service.Dto.KnowledgeRequest;
import com.tizaia.service.KnowledgeService;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Búsqueda por significado contra un servicio de embeddings simulado. El servicio falso asigna el mismo "tema" a palabras
 * distintas (acoso, bullying, matoneo), de modo que una consulta sin palabras en común con el fragmento solo se encuentra por
 * significado. Si el servicio falla, la búsqueda cae a BM25 sin romperse.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:tiza-semantic;DB_CLOSE_DELAY=-1",
        "tiza.jwt.secret=una-clave-jwt-de-prueba-de-al-menos-32-caracteres",
        "tiza.crypto.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "tiza.admin.password=Admin-de-prueba-123",
        "tiza.ai.provider=ollama",
        "tiza.rag.embeddings=true",
        "tiza.rag.embedding-model=modelo-falso"
})
@AutoConfigureMockMvc
class SemanticSearchTest extends ApiTestBase {

    static final HttpServer SERVER;
    static final String BASE;
    static volatile boolean FAIL = false;
    static final ObjectMapper OM = new ObjectMapper();

    static {
        try {
            SERVER = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            BASE = "http://127.0.0.1:" + SERVER.getAddress().getPort();
            SERVER.createContext("/v1/embeddings", ex -> {
                String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                if (FAIL) { ex.sendResponseHeaders(500, -1); ex.close(); return; }
                String text = OM.readTree(body).get("input").asText().toLowerCase();
                double[] v = new double[3];
                if (text.contains("acoso") || text.contains("bullying") || text.contains("matoneo")) v[0] = 1;
                if (text.contains("uniforme") || text.contains("vestimenta")) v[1] = 1;
                if (text.contains("tutela") || text.contains("amparo")) v[2] = 1;
                if (v[0] + v[1] + v[2] == 0) v[0] = v[1] = v[2] = 0.577; // sin tema: ni cerca de ninguno
                byte[] out = ("{\"data\":[{\"embedding\":[" + v[0] + "," + v[1] + "," + v[2] + "]}]}").getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add("Content-Type", "application/json");
                ex.sendResponseHeaders(200, out.length);
                ex.getResponseBody().write(out);
                ex.close();
            });
            SERVER.start();
        } catch (Exception e) { throw new ExceptionInInitializerError(e); }
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) { r.add("tiza.openai.base-url", () -> BASE); }

    @Autowired KnowledgeService knowledge;
    @Autowired com.tizaia.service.KnowledgeSearch search;
    @Autowired com.tizaia.service.SemanticIndexer indexer;
    @Autowired KnowledgeRepository repo;

    /** La indexación de un alta corre en segundo plano: se espera a que todo tenga su vector. */
    private void awaitIndexed() throws Exception {
        for (int i = 0; i < 100; i++) {
            indexer.reindexNow(); // si ya hay una en curso, pide otra pasada
            var st = indexer.indexStatus();
            if (!st.running() && st.indexed() == st.total()) return;
            Thread.sleep(50);
        }
        throw new AssertionError("la indexación no terminó");
    }

    private void add(String title, String content) {
        knowledge.create(1L, new KnowledgeRequest(title, content, "", "Prueba", true), "test");
    }

    @Test
    void unaConsultaSinPalabrasEnComunSeEncuentraPorSignificado() throws Exception {
        FAIL = false;
        add("Protocolo contra el bullying escolar", "Qué hacer cuando un estudiante hostiga de forma repetida a otro compañero del colegio.");
        add("Reglamento de la vestimenta", "Los estudiantes asisten con el uniforme de diario los días ordinarios.");
        awaitIndexed();
        List<KnowledgeEntry> hits = search.search("¿cómo actuar ante el acoso entre alumnos?", 3);
        // BM25 solo no lo encontraría ("acoso" no está en el texto); el significado sí
        assertThat(hits).extracting(KnowledgeEntry::getTitle).contains("Protocolo contra el bullying escolar").doesNotContain("Reglamento de la vestimenta");
    }

    @Test
    void siElServicioDeEmbeddingsFallaLaBusquedaSigueFuncionandoPorPalabras() throws Exception {
        FAIL = false;
        add("Acción de tutela por derechos fundamentales", "La tutela protege derechos fundamentales de forma inmediata.");
        awaitIndexed();
        FAIL = true;
        try {
            List<KnowledgeEntry> hits = search.search("acción de tutela", 3);
            assertThat(hits).extracting(KnowledgeEntry::getTitle).contains("Acción de tutela por derechos fundamentales");
        } finally { FAIL = false; }
    }

    @Test
    void elEstadoYLaIndexacionDelAdministradorSeVenEnLaApi() throws Exception {
        FAIL = false;
        add("Tema de prueba para el estado", "Un fragmento más sobre acoso escolar para contar.");
        String admin = token(login("admin@tiza.local", "Admin-de-prueba-123", newIp()));
        mvc.perform(post("/api/admin/conocimiento/indexar").header("Authorization", "Bearer " + admin)).andExpect(status().isAccepted());
        for (int i = 0; i < 60; i++) {
            JsonNode st = json.readTree(mvc.perform(get("/api/admin/conocimiento/indexado").header("Authorization", "Bearer " + admin))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            assertThat(st.get("enabled").asBoolean()).isTrue();
            assertThat(st.get("model").asText()).isEqualTo("modelo-falso");
            if (!st.get("running").asBoolean() && st.get("indexed").asLong() == st.get("total").asLong()) return;
            Thread.sleep(100);
        }
        throw new AssertionError("la indexación no terminó");
    }

    @Test
    void soloElAdministradorVeElEstadoDelIndexado() throws Exception {
        String user = registerToken(uniqueEmail());
        mvc.perform(get("/api/admin/conocimiento/indexado").header("Authorization", "Bearer " + user)).andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/conocimiento/indexar").header("Authorization", "Bearer " + user)).andExpect(status().isForbidden());
    }
}