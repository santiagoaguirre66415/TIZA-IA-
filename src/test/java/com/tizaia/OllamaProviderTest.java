package com.tizaia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.tizaia.ai.AiClient;
import com.tizaia.ai.GeminiClient;
import com.tizaia.ai.GeminiClient.Turn;
import com.tizaia.ai.OpenAiCompatibleClient;
import com.tizaia.repository.PlanRepository;
import com.tizaia.web.ApiException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Proveedor de IA alternativo (Ollama / OpenAI, protocolo "chat completions") contra un servidor simulado:
 * respuesta completa, streaming, traducción de roles, errores, y que la app lo use cuando se configura.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:tiza-ollama;DB_CLOSE_DELAY=-1",
        "tiza.jwt.secret=una-clave-jwt-de-prueba-de-al-menos-32-caracteres",
        "tiza.crypto.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "tiza.admin.password=Admin-de-prueba-123",
        "tiza.ai.provider=ollama",
        "tiza.openai.model=llama-prueba"
})
@AutoConfigureMockMvc
class OllamaProviderTest extends ApiTestBase {

    static final HttpServer SERVER;
    static final String BASE;
    static final AtomicReference<String> LAST_BODY = new AtomicReference<>();
    static final AtomicReference<String> LAST_AUTH = new AtomicReference<>();
    static volatile int STATUS = 200;

    static {
        try {
            SERVER = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            BASE = "http://127.0.0.1:" + SERVER.getAddress().getPort();
            SERVER.createContext("/v1/chat/completions", ex -> {
                String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                LAST_BODY.set(body);
                LAST_AUTH.set(ex.getRequestHeaders().getFirst("Authorization"));
                if (STATUS != 200) { reply(ex, STATUS, "{\"error\":\"x\"}", "application/json"); return; }
                if (body.contains("\"stream\":true")) {
                    reply(ex, 200, "data: {\"choices\":[{\"delta\":{\"role\":\"assistant\"}}]}\n\n"
                            + "data: {\"choices\":[{\"delta\":{\"content\":\"Hola \"}}]}\n\n"
                            + "data: {\"choices\":[{\"delta\":{\"content\":\"mundo\"}}]}\n\n"
                            + "data: [DONE]\n\n", "text/event-stream");
                } else {
                    reply(ex, 200, "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"Respuesta de Ollama\"}}]}", "application/json");
                }
            });
            SERVER.start();
        } catch (Exception e) { throw new ExceptionInInitializerError(e); }
    }

    private static void reply(HttpExchange ex, int code, String body, String type) throws java.io.IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", type);
        ex.sendResponseHeaders(code, b.length);
        ex.getResponseBody().write(b);
        ex.close();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) { r.add("tiza.openai.base-url", () -> BASE); }

    @Autowired ApplicationContext ctx;
    @Autowired PlanRepository planRepo;

    private static OpenAiCompatibleClient client(String provider, String key) {
        return new OpenAiCompatibleClient(provider, key, "modelo-x", BASE);
    }

    @Test
    void conProveedorOllamaLaAppUsaElClienteCompatibleYNoGemini() {
        assertThat(ctx.getBeansOfType(AiClient.class).values()).hasSize(1).allMatch(c -> c instanceof OpenAiCompatibleClient);
        assertThat(ctx.getBeansOfType(GeminiClient.class)).isEmpty();
    }

    @Test
    void generaUnaRespuestaCompletaTraduciendoLosRoles() {
        STATUS = 200;
        String r = client("ollama", "").generate("Reglas", List.of(new Turn("user", "p1"), new Turn("model", "r1"), new Turn("user", "p2")));
        assertThat(r).isEqualTo("Respuesta de Ollama");
        assertThat(LAST_BODY.get()).contains("\"model\":\"modelo-x\"").contains("\"role\":\"system\"")
                .contains("\"role\":\"assistant\"").contains("\"stream\":false");
        assertThat(LAST_AUTH.get()).isNull(); // Ollama no necesita clave
    }

    @Test
    void conOpenAiEnviaLaClaveYLaExige() {
        STATUS = 200;
        client("openai", "sk-prueba").generate("R", List.of(new Turn("user", "hola")));
        assertThat(LAST_AUTH.get()).isEqualTo("Bearer sk-prueba");
        ApiException e = assertThrows(ApiException.class, () -> client("openai", "").generate("R", List.of(new Turn("user", "hola"))));
        assertThat(e.getMessage()).contains("TIZA_OPENAI_API_KEY");
    }

    @Test
    void elStreamingEntregaLosTrozosEnOrden() {
        STATUS = 200;
        List<String> chunks = new ArrayList<>();
        String all = client("ollama", "").stream("R", List.of(new Turn("user", "hola")), chunks::add);
        assertThat(chunks).containsExactly("Hola ", "mundo");
        assertThat(all).isEqualTo("Hola mundo");
        assertThat(LAST_BODY.get()).contains("\"stream\":true");
    }

    @Test
    void unErrorDelProveedorSeConvierteEnUnMensajeClaroSinDetalles() {
        STATUS = 500;
        ApiException e = assertThrows(ApiException.class, () -> client("ollama", "").generate("R", List.of(new Turn("user", "hola"))));
        assertThat(e.getMessage()).contains("500").doesNotContain("\"error\"");
        STATUS = 200;
    }

    @Test
    void unaConsultaCompletaPasaPorElProveedorConfigurado() throws Exception {
        STATUS = 200;
        String email = uniqueEmail();
        String token = registerToken(email);
        users.findByEmail(email).ifPresent(u -> {
            u.setPlan(planRepo.findById("BASICO").orElseThrow());
            u.setPlanExpiresAt(Instant.now().plusSeconds(3600));
            users.save(u);
        });
        markVerified(email);
        mvc.perform(post("/api/consultas").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"prompt\":\"¿Qué hago?\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.answer").value("Respuesta de Ollama"));
        assertThat(LAST_BODY.get()).contains("llama-prueba");
    }
}