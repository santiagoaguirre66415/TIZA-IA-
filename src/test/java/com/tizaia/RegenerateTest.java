package com.tizaia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.tizaia.ai.GeminiClient;
import com.tizaia.ai.GeminiClient.Turn;
import com.tizaia.web.ApiException;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Regenerar la última respuesta: la nueva reemplaza a la vieja, cuesta 1 consulta y no pierde la anterior si falla. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:tiza-regen;DB_CLOSE_DELAY=-1",
        "tiza.jwt.secret=una-clave-jwt-de-prueba-de-al-menos-32-caracteres",
        "tiza.crypto.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "tiza.admin.password=Admin-de-prueba-123"
})
@AutoConfigureMockMvc
class RegenerateTest extends ApiTestBase {

    @MockitoBean GeminiClient gemini;
    private String admin;

    @BeforeEach
    void setUp() throws Exception {
        reset(gemini);
        admin = token(login("admin@tiza.local", "Admin-de-prueba-123", newIp()));
    }

    private String userWithPlan() throws Exception {
        String t = registerToken(uniqueEmail());
        long id = json.readTree(mvc.perform(get("/api/me").header("Authorization", "Bearer " + t)).andReturn().getResponse().getContentAsString()).get("id").asLong();
        mvc.perform(put("/api/admin/usuarios/" + id + "/plan").header("Authorization", "Bearer " + admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"plan\":\"BASICO\",\"days\":30}")).andExpect(status().isOk());
        return t;
    }

    private long ask(String t, String prompt, Long conv) throws Exception {
        String body = "{" + (conv == null ? "" : "\"conversationId\":" + conv + ",") + "\"prompt\":\"" + prompt + "\"}";
        return json.readTree(mvc.perform(post("/api/consultas").header("Authorization", "Bearer " + t).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("conversationId").asLong();
    }

    private int used(String t) throws Exception {
        return json.readTree(mvc.perform(get("/api/me").header("Authorization", "Bearer " + t)).andReturn().getResponse().getContentAsString()).get("used").asInt();
    }

    private JsonNode detail(String t, long conv) throws Exception {
        return json.readTree(mvc.perform(get("/api/conversaciones/" + conv).header("Authorization", "Bearer " + t)).andReturn().getResponse().getContentAsString());
    }

    @Test
    void laRespuestaNuevaReemplazaALaViejaYCuestaUnaConsulta() throws Exception {
        String t = userWithPlan();
        when(gemini.generate(anyString(), anyList())).thenReturn("Primera respuesta", "Segunda respuesta");
        long conv = ask(t, "¿Qué hago?", null);
        assertThat(used(t)).isEqualTo(1);

        mvc.perform(post("/api/conversaciones/" + conv + "/regenerar").header("Authorization", "Bearer " + t))
                .andExpect(status().isOk()).andExpect(jsonPath("$.answer").value("Segunda respuesta"));

        JsonNode msgs = detail(t, conv).get("messages");
        assertThat(msgs).hasSize(2); // no se acumulan: pregunta + la respuesta nueva
        assertThat(msgs.get(0).get("text").asText()).isEqualTo("¿Qué hago?");
        assertThat(msgs.get(1).get("text").asText()).isEqualTo("Segunda respuesta");
        assertThat(used(t)).isEqualTo(2);

        // La pregunta va como último turno y la respuesta vieja no se reenvía como contexto
        ArgumentCaptor<List<Turn>> turns = ArgumentCaptor.forClass(List.class);
        verify(gemini, times(2)).generate(anyString(), turns.capture());
        List<Turn> second = turns.getAllValues().get(1);
        assertThat(second).hasSize(1);
        assertThat(second.get(0).role()).isEqualTo("user");
        assertThat(second.get(0).text()).contains("¿Qué hago?");
    }

    @Test
    void siFallaLaIASeConservaLaRespuestaAnteriorYSeDevuelveLaConsulta() throws Exception {
        String t = userWithPlan();
        when(gemini.generate(anyString(), anyList())).thenReturn("Respuesta buena");
        long conv = ask(t, "Consulta", null);
        doThrow(new ApiException(503, "IA no disponible")).when(gemini).generate(anyString(), anyList());
        mvc.perform(post("/api/conversaciones/" + conv + "/regenerar").header("Authorization", "Bearer " + t)).andExpect(status().isServiceUnavailable());
        assertThat(detail(t, conv).get("messages").get(1).get("text").asText()).isEqualTo("Respuesta buena");
        assertThat(used(t)).isEqualTo(1);
    }

    @Test
    void soloElDuenoPuedeRegenerarYNoSinPlan() throws Exception {
        String a = userWithPlan();
        when(gemini.generate(anyString(), anyList())).thenReturn("R");
        long conv = ask(a, "Consulta", null);
        String otro = registerToken(uniqueEmail()); // sin plan
        mvc.perform(post("/api/conversaciones/" + conv + "/regenerar").header("Authorization", "Bearer " + otro)).andExpect(status().isPaymentRequired());
        String b = userWithPlan();
        mvc.perform(post("/api/conversaciones/" + conv + "/regenerar").header("Authorization", "Bearer " + b)).andExpect(status().isNotFound());
        mvc.perform(post("/api/conversaciones/99999/regenerar").header("Authorization", "Bearer " + a)).andExpect(status().isNotFound());
    }
}