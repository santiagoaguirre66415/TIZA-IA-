package com.tizaia;

import static org.assertj.core.api.Assertions.assertThat;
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
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:tiza-test;DB_CLOSE_DELAY=-1",
        "tiza.jwt.secret=una-clave-jwt-de-prueba-de-al-menos-32-caracteres",
        "tiza.crypto.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "tiza.admin.password=Admin-de-prueba-123"
})
@AutoConfigureMockMvc
class PlanQuotaTest extends ApiTestBase {

    @MockitoBean GeminiClient gemini;
    private String admin;

    @BeforeEach
    void setUp() throws Exception {
        when(gemini.generate(anyString(), anyList())).thenReturn("Respuesta");
        admin = token(login("admin@tiza.local", "Admin-de-prueba-123", newIp()));
    }

    private void editPlan(String code, long price, int quota) throws Exception {
        mvc.perform(put("/api/admin/planes/" + code).header("Authorization", "Bearer " + admin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"label\":\"%s\",\"priceCop\":%d,\"quota\":%d,\"rag\":%s,\"active\":true}"
                        .formatted(code.equals("BASICO") ? "Plan Básico" : "Plan Avanzado (RAG)", price, quota, code.equals("AVANZADO"))))
                .andExpect(status().isOk());
    }

    private long userId(String token) throws Exception {
        return json.readTree(mvc.perform(get("/api/me").header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getContentAsString()).get("id").asLong();
    }

    private void assignPlan(long userId, String plan) throws Exception {
        mvc.perform(put("/api/admin/usuarios/" + userId + "/plan").header("Authorization", "Bearer " + admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"plan\":\"" + plan + "\",\"days\":30}"))
                .andExpect(status().isOk());
    }

    private int ask(String token) throws Exception {
        return mvc.perform(post("/api/consultas").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"prompt\":\"¿Qué hago?\"}"))
                .andReturn().getResponse().getStatus();
    }

    private JsonNode me(String token) throws Exception {
        return json.readTree(mvc.perform(get("/api/me").header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getContentAsString());
    }

    @Test
    void cupoAgotadoDevuelve402YUnNuevoPeriodoLoReinicia() throws Exception {
        editPlan("BASICO", 20_000, 2);
        try {
            String token = registerToken(uniqueEmail());
            long id = userId(token);
            assignPlan(id, "BASICO");

            assertThat(ask(token)).isEqualTo(200);
            assertThat(ask(token)).isEqualTo(200);
            assertThat(ask(token)).isEqualTo(402);
            JsonNode user = me(token);
            assertThat(user.get("used").asInt()).isEqualTo(2);
            assertThat(user.get("quota").asInt()).isEqualTo(2);

            assignPlan(id, "BASICO"); // nuevo periodo = cupo en cero
            assertThat(me(token).get("used").asInt()).isZero();
            assertThat(ask(token)).isEqualTo(200);
        } finally {
            editPlan("BASICO", 20_000, 100);
        }
    }

    /** RF-03: cada conversación conserva su contexto; una conversación distinta empieza limpia. */
    @Test
    void laConversacionReenviaElContextoDelCasoYOtraConversacionNo() throws Exception {
        String token = registerToken(uniqueEmail());
        assignPlan(userId(token), "BASICO");
        when(gemini.generate(anyString(), anyList())).thenReturn("Primera respuesta", "Segunda respuesta", "Tercera respuesta");

        String first = mvc.perform(post("/api/consultas").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"prompt\":\"Caso A: pregunta uno\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        long conv = json.readTree(first).get("conversationId").asLong();
        mvc.perform(post("/api/consultas").header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"conversationId\":" + conv + ",\"prompt\":\"Caso A: pregunta dos\"}")).andExpect(status().isOk());
        mvc.perform(post("/api/consultas").header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"prompt\":\"Caso B: otra cosa\"}")).andExpect(status().isOk());

        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<List<GeminiClient.Turn>> turns = org.mockito.ArgumentCaptor.forClass(List.class);
        org.mockito.Mockito.verify(gemini, org.mockito.Mockito.times(3)).generate(anyString(), turns.capture());
        List<List<GeminiClient.Turn>> calls = turns.getAllValues().stream().map(List::copyOf).toList();

        assertThat(calls.get(0)).hasSize(1);
        // Segunda pregunta del caso A: llevan la pregunta uno, la primera respuesta y la pregunta dos
        assertThat(calls.get(1)).extracting(GeminiClient.Turn::role).containsExactly("user", "model", "user");
        assertThat(calls.get(1).get(0).text()).contains("pregunta uno");
        assertThat(calls.get(1).get(1).text()).isEqualTo("Primera respuesta");
        // El caso B es otra conversación: no arrastra nada del caso A
        assertThat(calls.get(2)).hasSize(1);
        assertThat(calls.get(2).get(0).text()).doesNotContain("Caso A");
    }

    @Test
    void siLaIaFallaNoSeDescuentaDelCupo() throws Exception {
        String token = registerToken(uniqueEmail());
        assignPlan(userId(token), "BASICO");
        when(gemini.generate(anyString(), anyList())).thenThrow(new ApiException(503, "IA no disponible"));

        assertThat(ask(token)).isEqualTo(503);
        assertThat(me(token).get("used").asInt()).isZero();
    }

    @Test
    void peticionesSimultaneasNoSuperanElCupo() throws Exception {
        editPlan("BASICO", 20_000, 3);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            String token = registerToken(uniqueEmail());
            assignPlan(userId(token), "BASICO");

            List<Callable<Integer>> calls = new ArrayList<>();
            for (int i = 0; i < 8; i++) calls.add(() -> ask(token));
            int ok = 0, denied = 0;
            for (Future<Integer> f : pool.invokeAll(calls)) {
                int code = f.get();
                if (code == 200) ok++; else if (code == 402) denied++;
            }
            assertThat(ok).isEqualTo(3);
            assertThat(denied).isEqualTo(5);
            assertThat(me(token).get("used").asInt()).isEqualTo(3);
        } finally {
            pool.shutdownNow();
            editPlan("BASICO", 20_000, 100);
        }
    }

    @Test
    void pagarReiniciaElCupoYElPrecioEditadoSoloAfectaComprasNuevas() throws Exception {
        String token = registerToken(uniqueEmail());
        long id = userId(token);
        assignPlan(id, "BASICO");
        assertThat(ask(token)).isEqualTo(200);
        assertThat(me(token).get("used").asInt()).isEqualTo(1);

        editPlan("BASICO", 25_000, 100);
        try {
            mvc.perform(get("/api/planes")).andExpect(status().isOk())
                    .andExpect(jsonPath("$[?(@.plan=='BASICO')].priceCop").value(25_000))
                    .andExpect(jsonPath("$[?(@.plan=='BASICO')].quota").value(100));

            String co = mvc.perform(post("/api/pagos/checkout").header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"plan\":\"BASICO\"}"))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            String url = json.readTree(co).get("checkoutUrl").asText();
            String txId = url.substring(url.indexOf("id=") + 3, url.indexOf("&plan"));

            editPlan("BASICO", 30_000, 100); // cambia otra vez antes de pagar: el pago conserva 25.000
            mvc.perform(post("/api/pagos/confirmar").header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"transactionId\":\"" + txId + "\"}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PAID"))
                    .andExpect(jsonPath("$.user.used").value(0));

            mvc.perform(get("/api/suscripcion").header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.payments[0].amountCop").value(25_000))
                    .andExpect(jsonPath("$.payments[0].status").value("PAID"))
                    .andExpect(jsonPath("$.user.plan").value("BASICO"));
        } finally {
            editPlan("BASICO", 20_000, 100);
        }
    }

    @Test
    void suscripcionSoloMuestraPagosPropiosYElAdminDePlanesEstaProtegido() throws Exception {
        String a = registerToken(uniqueEmail());
        String b = registerToken(uniqueEmail());
        mvc.perform(post("/api/pagos/checkout").header("Authorization", "Bearer " + a)
                .contentType(MediaType.APPLICATION_JSON).content("{\"plan\":\"BASICO\"}")).andExpect(status().isOk());

        mvc.perform(get("/api/suscripcion").header("Authorization", "Bearer " + a))
                .andExpect(jsonPath("$.payments.length()").value(1));
        mvc.perform(get("/api/suscripcion").header("Authorization", "Bearer " + b))
                .andExpect(jsonPath("$.payments.length()").value(0));

        mvc.perform(get("/api/admin/planes").header("Authorization", "Bearer " + a)).andExpect(status().isForbidden());
        mvc.perform(put("/api/admin/planes/BASICO").header("Authorization", "Bearer " + a)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"label\":\"x\",\"priceCop\":5000,\"quota\":5,\"rag\":false,\"active\":true}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void validacionesDePlanesYPlanInvalido() throws Exception {
        mvc.perform(put("/api/admin/planes/BASICO").header("Authorization", "Bearer " + admin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"label\":\"x\",\"priceCop\":500,\"quota\":5,\"rag\":false,\"active\":true}"))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/admin/planes/BASICO").header("Authorization", "Bearer " + admin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"label\":\"x\",\"priceCop\":5000,\"quota\":0,\"rag\":false,\"active\":true}"))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/admin/planes/NINGUNO").header("Authorization", "Bearer " + admin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"label\":\"x\",\"priceCop\":5000,\"quota\":5,\"rag\":false,\"active\":true}"))
                .andExpect(status().isNotFound());

        String token = registerToken(uniqueEmail());
        for (String bad : new String[] {"NINGUNO", "INEXISTENTE"}) {
            mvc.perform(post("/api/pagos/checkout").header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"plan\":\"" + bad + "\"}"))
                    .andExpect(status().isBadRequest());
        }
    }
}
