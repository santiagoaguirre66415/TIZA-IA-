package com.tizaia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.tizaia.ai.GeminiClient;
import com.tizaia.web.ApiException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:tiza-test;DB_CLOSE_DELAY=-1",
        "tiza.jwt.secret=una-clave-jwt-de-prueba-de-al-menos-32-caracteres",
        "tiza.crypto.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "tiza.admin.password=Admin-de-prueba-123"
})
@AutoConfigureMockMvc
class StreamingTest extends ApiTestBase {

    @MockitoBean GeminiClient gemini;

    record Event(String name, JsonNode data) {}

    private String userWithPlan() throws Exception {
        String token = registerToken(uniqueEmail());
        long id = json.readTree(mvc.perform(get("/api/me").header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getContentAsString()).get("id").asLong();
        String admin = token(login("admin@tiza.local", "Admin-de-prueba-123", newIp()));
        mvc.perform(put("/api/admin/usuarios/" + id + "/plan").header("Authorization", "Bearer " + admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"plan\":\"BASICO\",\"days\":30}")).andExpect(status().isOk());
        return token;
    }

    /** Llama al endpoint de streaming y devuelve los eventos SSE recibidos, en orden. */
    private List<Event> stream(String token, String body) throws Exception {
        MvcResult started = mvc.perform(post("/api/consultas/stream").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(request().asyncStarted()).andReturn();
        started.getAsyncResult(10_000);
        String text = mvc.perform(asyncDispatch(started)).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", org.hamcrest.Matchers.startsWith("text/event-stream")))
                .andExpect(header().string("X-Accel-Buffering", "no"))
                .andReturn().getResponse().getContentAsString();
        List<Event> events = new ArrayList<>();
        for (String frame : text.split("\n\n")) {
            if (frame.isBlank()) continue;
            String name = null, data = null;
            for (String line : frame.split("\n")) {
                if (line.startsWith("event: ")) name = line.substring(7);
                if (line.startsWith("data: ")) data = line.substring(6);
            }
            events.add(new Event(name, json.readTree(data)));
        }
        return events;
    }

    private int used(String token) throws Exception {
        return json.readTree(mvc.perform(get("/api/me").header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getContentAsString()).get("used").asInt();
    }

    @Test
    void laRespuestaLlegaPorTrozosEnOrdenYQuedaGuardadaCompleta() throws Exception {
        when(gemini.stream(anyString(), anyList(), any())).thenAnswer(inv -> {
            Consumer<String> sink = inv.getArgument(2);
            sink.accept("Primera ");
            sink.accept("parte, ");
            sink.accept("y el final con tildes: ñ é.");
            return "Primera parte, y el final con tildes: ñ é.";
        });
        String token = userWithPlan();

        List<Event> events = stream(token, "{\"prompt\":\"¿Qué hago?\"}");

        assertThat(events).extracting(Event::name).containsExactly("chunk", "chunk", "chunk", "done");
        assertThat(events.subList(0, 3)).extracting(e -> e.data().get("t").asText())
                .containsExactly("Primera ", "parte, ", "y el final con tildes: ñ é.");
        JsonNode done = events.get(3).data();
        assertThat(done.get("answer").asText()).isEqualTo("Primera parte, y el final con tildes: ñ é.");
        assertThat(done.get("messageId").asLong()).isPositive();

        // Quedó guardada y cuenta una sola vez del cupo
        JsonNode detail = json.readTree(mvc.perform(get("/api/conversaciones/" + done.get("conversationId").asLong())
                .header("Authorization", "Bearer " + token)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(detail.get("messages")).hasSize(2);
        assertThat(detail.get("messages").get(1).get("text").asText()).isEqualTo("Primera parte, y el final con tildes: ñ é.");
        assertThat(used(token)).isEqualTo(1);
    }

    @Test
    void siLaIaFallaAMitadSeAvisaPorElFlujoNoSeGuardaNadaYSeDevuelveElCupo() throws Exception {
        when(gemini.stream(anyString(), anyList(), any())).thenAnswer(inv -> {
            Consumer<String> sink = inv.getArgument(2);
            sink.accept("Empecé a responder y…");
            throw new ApiException(502, "No se pudo completar la respuesta del servicio de IA.");
        });
        String token = userWithPlan();

        List<Event> events = stream(token, "{\"prompt\":\"Una pregunta\"}");

        assertThat(events).extracting(Event::name).containsExactly("chunk", "error");
        assertThat(events.get(1).data().get("status").asInt()).isEqualTo(502);
        assertThat(events.get(1).data().get("error").asText()).contains("servicio de IA");
        assertThat(used(token)).isZero(); // no se cobra una respuesta que no se entregó
        mvc.perform(get("/api/conversaciones").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0)); // y no quedó una conversación a medias
    }

    @Test
    void lasComprobacionesPreviasRespondenComoHttpNormalSinAbrirElFlujo() throws Exception {
        String sinPlan = registerToken(uniqueEmail());
        mvc.perform(post("/api/consultas/stream").header("Authorization", "Bearer " + sinPlan)
                .contentType(MediaType.APPLICATION_JSON).content("{\"prompt\":\"hola\"}"))
                .andExpect(status().isPaymentRequired()).andExpect(jsonPath("$.error").isNotEmpty());

        mvc.perform(post("/api/consultas/stream").contentType(MediaType.APPLICATION_JSON).content("{\"prompt\":\"hola\"}"))
                .andExpect(status().isUnauthorized());

        String token = userWithPlan();
        mvc.perform(post("/api/consultas/stream").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"prompt\":\"\"}")).andExpect(status().isBadRequest());
    }

    @Test
    void unaConversacionAjenaOInexistenteLlegaComoEventoDeErrorYDevuelveElCupo() throws Exception {
        when(gemini.stream(anyString(), anyList(), any())).thenReturn("no debería llamarse");
        String token = userWithPlan();
        List<Event> events = stream(token, "{\"conversationId\":999999,\"prompt\":\"hola\"}");
        assertThat(events).extracting(Event::name).containsExactly("error");
        assertThat(events.get(0).data().get("status").asInt()).isEqualTo(404);
        assertThat(used(token)).isZero();
    }

    @Test
    void elStreamingRespetaElCupoDelPlan() throws Exception {
        when(gemini.stream(anyString(), anyList(), any())).thenAnswer(inv -> { ((Consumer<String>) inv.getArgument(2)).accept("ok"); return "ok"; });
        String token = userWithPlan();
        String admin = token(login("admin@tiza.local", "Admin-de-prueba-123", newIp()));
        mvc.perform(put("/api/admin/planes/BASICO").header("Authorization", "Bearer " + admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"label\":\"Plan Básico\",\"priceCop\":20000,\"quota\":1,\"rag\":false,\"active\":true}")).andExpect(status().isOk());
        try {
            assertThat(stream(token, "{\"prompt\":\"uno\"}")).extracting(Event::name).containsExactly("chunk", "done");
            mvc.perform(post("/api/consultas/stream").header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"prompt\":\"dos\"}")).andExpect(status().isPaymentRequired());
        } finally {
            mvc.perform(put("/api/admin/planes/BASICO").header("Authorization", "Bearer " + admin).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"label\":\"Plan Básico\",\"priceCop\":20000,\"quota\":100,\"rag\":false,\"active\":true}")).andExpect(status().isOk());
        }
    }
}
