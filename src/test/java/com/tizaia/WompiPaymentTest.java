package com.tizaia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.tizaia.payment.WompiClient;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:tiza-wompi;DB_CLOSE_DELAY=-1",
        "tiza.jwt.secret=una-clave-jwt-de-prueba-de-al-menos-32-caracteres",
        "tiza.crypto.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "tiza.admin.password=Admin-de-prueba-123",
        "tiza.public-url=https://tiza.example.com",
        "tiza.wompi.public-key=pub_test_abc",
        "tiza.wompi.integrity-secret=test_integrity_xyz",
        "tiza.wompi.events-secret=test_events_123"
})
@AutoConfigureMockMvc
class WompiPaymentTest extends ApiTestBase {

    static final String EVENTS = "test_events_123";
    @MockitoSpyBean WompiClient wompi;

    private static String sha(String s) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
    }

    private JsonNode checkout(String token, String plan) throws Exception {
        return json.readTree(mvc.perform(post("/api/pagos/checkout").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"plan\":\"" + plan + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private static String param(String url, String name) {
        Matcher m = Pattern.compile("[?&]" + Pattern.quote(name) + "=([^&]*)").matcher(url);
        assertThat(m.find()).as("parámetro " + name).isTrue();
        return URLDecoder.decode(m.group(1), StandardCharsets.UTF_8);
    }

    private String event(String txId, String status, String reference, long cents, String checksumOverride) throws Exception {
        long ts = 1_700_000_000L;
        String checksum = checksumOverride != null ? checksumOverride : sha(txId + status + cents + ts + EVENTS);
        return """
                {"event":"transaction.updated","data":{"transaction":{"id":"%s","status":"%s","reference":"%s",
                 "amount_in_cents":%d,"currency":"COP"}},"timestamp":%d,
                 "signature":{"properties":["transaction.id","transaction.status","transaction.amount_in_cents"],
                 "checksum":"%s"}}""".formatted(txId, status, reference, cents, ts, checksum);
    }

    private void sendEvent(String body, int expectedStatus) throws Exception {
        mvc.perform(post("/api/pagos/wompi/webhook").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().is(expectedStatus));
    }

    private JsonNode me(String token) throws Exception {
        return json.readTree(mvc.perform(get("/api/me").header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getContentAsString());
    }

    @Test
    void checkoutGeneraUrlDeWompiConFirmaDeIntegridad() throws Exception {
        String token = registerToken(uniqueEmail());
        String url = checkout(token, "BASICO").get("checkoutUrl").asText();
        assertThat(url).startsWith("https://checkout.wompi.co/p/?");
        String ref = param(url, "reference");
        assertThat(param(url, "amount-in-cents")).isEqualTo("2000000");
        assertThat(param(url, "currency")).isEqualTo("COP");
        assertThat(param(url, "public-key")).isEqualTo("pub_test_abc");
        assertThat(param(url, "signature:integrity")).isEqualTo(sha(ref + "2000000" + "COP" + "test_integrity_xyz"));
        assertThat(param(url, "redirect-url")).isEqualTo("https://tiza.example.com/app.html");
    }

    @Test
    void webhookConFirmaInvalidaSeRechazaYNoActivaNada() throws Exception {
        String token = registerToken(uniqueEmail());
        String ref = param(checkout(token, "BASICO").get("checkoutUrl").asText(), "reference");
        sendEvent(event("T-bad", "APPROVED", ref, 2_000_000, "0".repeat(64)), 401);
        assertThat(me(token).get("planActive").asBoolean()).isFalse();
    }

    @Test
    void webhookAprobadoActivaElPlanYEsIdempotente() throws Exception {
        String token = registerToken(uniqueEmail());
        String ref = param(checkout(token, "BASICO").get("checkoutUrl").asText(), "reference");

        sendEvent(event("T-1", "APPROVED", ref, 2_000_000, null), 200);
        JsonNode first = me(token);
        assertThat(first.get("planActive").asBoolean()).isTrue();
        assertThat(first.get("plan").asText()).isEqualTo("BASICO");

        // Reenvío del mismo evento (Wompi reintenta): no se acredita otra vez
        sendEvent(event("T-1", "APPROVED", ref, 2_000_000, null), 200);
        assertThat(me(token).get("planExpiresAt").asText()).isEqualTo(first.get("planExpiresAt").asText());
    }

    @Test
    void montoDistintoNoActivaElPlan() throws Exception {
        String token = registerToken(uniqueEmail());
        String ref = param(checkout(token, "AVANZADO").get("checkoutUrl").asText(), "reference");
        // Firma válida pero por un monto menor al del Plan Avanzado: debe ignorarse
        sendEvent(event("T-low", "APPROVED", ref, 2_000_000, null), 200);
        assertThat(me(token).get("planActive").asBoolean()).isFalse();
    }

    @Test
    void pagoRechazadoNoActivaPlan() throws Exception {
        String token = registerToken(uniqueEmail());
        String ref = param(checkout(token, "BASICO").get("checkoutUrl").asText(), "reference");
        sendEvent(event("T-no", "DECLINED", ref, 2_000_000, null), 200);
        assertThat(me(token).get("planActive").asBoolean()).isFalse();
    }

    @Test
    void retornoDelNavegadorSeVerificaContraLaApiDeWompi() throws Exception {
        String token = registerToken(uniqueEmail());
        String ref = param(checkout(token, "BASICO").get("checkoutUrl").asText(), "reference");

        JsonNode tx = json.readTree("{\"id\":\"T-2\",\"status\":\"APPROVED\",\"reference\":\"" + ref
                + "\",\"amount_in_cents\":2000000,\"currency\":\"COP\"}");
        doReturn(tx).when(wompi).fetchTransaction(anyString());

        // Otro usuario no puede reclamar este pago aunque conozca el id de transacción
        String other = registerToken(uniqueEmail());
        mvc.perform(post("/api/pagos/confirmar").header("Authorization", "Bearer " + other)
                .contentType(MediaType.APPLICATION_JSON).content("{\"transactionId\":\"T-2\"}"))
                .andExpect(status().isNotFound());
        assertThat(me(other).get("planActive").asBoolean()).isFalse();

        mvc.perform(post("/api/pagos/confirmar").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"transactionId\":\"T-2\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PAID"))
                .andExpect(jsonPath("$.user.planActive").value(true));
    }

    @Test
    void conWompiConfiguradoElModoSimuladoNoExiste() throws Exception {
        String token = registerToken(uniqueEmail());
        mvc.perform(post("/api/pagos/confirmar").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"transactionId\":\"SIM-TIZA-x\"}"))
                .andExpect(status().isBadRequest());
    }
}
