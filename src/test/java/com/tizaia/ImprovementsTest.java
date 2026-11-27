package com.tizaia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.tizaia.ai.GeminiClient;
import com.tizaia.config.AdminRecovery;
import com.tizaia.repository.RecoveryCodeRepository;
import com.tizaia.service.AuditService;
import com.tizaia.service.ExpiryReminderService;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;

/** Mejoras de producto: fuentes y valoración de respuestas, gracia y avisos de vencimiento, uso, exportar datos y alertas. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:tiza-mejoras;DB_CLOSE_DELAY=-1",
        "tiza.jwt.secret=una-clave-jwt-de-prueba-de-al-menos-32-caracteres",
        "tiza.crypto.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "tiza.admin.password=Admin-de-prueba-123",
        "tiza.billing.grace-days=3"
})
@AutoConfigureMockMvc
class ImprovementsTest extends ApiTestBase {

    @MockitoBean GeminiClient gemini;
    @Autowired ExpiryReminderService reminders;
    @Autowired RecoveryCodeRepository recoveryCodes;
    @Autowired AuditService audit;
    @Autowired com.tizaia.service.AccountMailer mailer;
    @Autowired com.tizaia.service.WebPushService push;
    private String admin;

    @BeforeEach
    void setUp() throws Exception {
        when(gemini.generate(anyString(), anyList())).thenReturn("Respuesta de prueba");
        admin = token(login("admin@tiza.local", "Admin-de-prueba-123", newIp()));
    }

    private record U(String email, String token, long id) {}

    private U userWithPlan(String plan) throws Exception {
        String email = uniqueEmail();
        String t = registerToken(email);
        long id = json.readTree(mvc.perform(get("/api/me").header("Authorization", "Bearer " + t)).andReturn().getResponse().getContentAsString()).get("id").asLong();
        mvc.perform(put("/api/admin/usuarios/" + id + "/plan").header("Authorization", "Bearer " + admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"plan\":\"" + plan + "\",\"days\":30}")).andExpect(status().isOk());
        markVerified(email);
        return new U(email, t, id);
    }

    private ResultActions ask(String token, String prompt, Long conv) throws Exception {
        return mvc.perform(post("/api/consultas").header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
                .content("{" + (conv == null ? "" : "\"conversationId\":" + conv + ",") + "\"prompt\":\"" + prompt + "\"}"));
    }

    private JsonNode askOk(String token, String prompt) throws Exception {
        return json.readTree(ask(token, prompt, null).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    @Test
    void laRespuestaMuestraLasFuentesDelRagYLasConservaEnElHistorial() throws Exception {
        mvc.perform(post("/api/admin/conocimiento").header("Authorization", "Bearer " + admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"Ley 1620 de 2013\",\"source\":\"Congreso\",\"content\":\"El comité escolar de convivencia activa la ruta de atención integral.\",\"keywords\":\"convivencia\",\"active\":true}"))
                .andExpect(status().isCreated());
        U adv = userWithPlan("AVANZADO");
        JsonNode r = askOk(adv.token(), "¿Cómo activa el comité escolar de convivencia la ruta de atención integral?");
        assertThat(r.get("sources")).extracting(JsonNode::asText).contains("Ley 1620 de 2013 (Congreso)");
        JsonNode detail = json.readTree(mvc.perform(get("/api/conversaciones/" + r.get("conversationId").asLong())
                .header("Authorization", "Bearer " + adv.token())).andReturn().getResponse().getContentAsString());
        JsonNode reply = detail.get("messages").get(1);
        assertThat(reply.get("sources")).extracting(JsonNode::asText).contains("Ley 1620 de 2013 (Congreso)");
        // El Plan Básico no consulta el RAG: no hay fuentes
        U basic = userWithPlan("BASICO");
        assertThat(askOk(basic.token(), "¿Cómo activa el comité escolar de convivencia la ruta de atención integral?").get("sources")).isEmpty();
    }

    @Test
    void sePuedeValorarUnaRespuestaSoloSiEsPropiaYDeLaIA() throws Exception {
        U a = userWithPlan("BASICO");
        U b = userWithPlan("BASICO");
        JsonNode r = askOk(a.token(), "Consulta de prueba");
        long conv = r.get("conversationId").asLong();
        long reply = r.get("messageId").asLong();
        String url = "/api/mensajes/" + reply + "/valoracion";
        mvc.perform(post(url).header("Authorization", "Bearer " + a.token()).contentType(MediaType.APPLICATION_JSON).content("{\"value\":1}"))
                .andExpect(status().isNoContent());
        JsonNode detail = json.readTree(mvc.perform(get("/api/conversaciones/" + conv).header("Authorization", "Bearer " + a.token()))
                .andReturn().getResponse().getContentAsString());
        assertThat(detail.get("messages").get(1).get("feedback").asInt()).isEqualTo(1);
        mvc.perform(post(url).header("Authorization", "Bearer " + b.token()).contentType(MediaType.APPLICATION_JSON).content("{\"value\":1}"))
                .andExpect(status().isNotFound()); // no revela que existe
        mvc.perform(post(url).header("Authorization", "Bearer " + a.token()).contentType(MediaType.APPLICATION_JSON).content("{\"value\":5}"))
                .andExpect(status().isBadRequest());
        long userMsg = detail.get("messages").get(0).get("id").asLong();
        mvc.perform(post("/api/mensajes/" + userMsg + "/valoracion").header("Authorization", "Bearer " + a.token())
                .contentType(MediaType.APPLICATION_JSON).content("{\"value\":1}")).andExpect(status().isBadRequest());
        mvc.perform(post(url).header("Authorization", "Bearer " + a.token()).contentType(MediaType.APPLICATION_JSON).content("{\"value\":0}"))
                .andExpect(status().isNoContent());
    }

    @Test
    void tras_vencer_hay_tres_dias_de_gracia_y_despues_se_corta() throws Exception {
        U u = userWithPlan("BASICO");
        var entity = users.findById(u.id()).orElseThrow();
        entity.setPlanExpiresAt(Instant.now().minus(1, ChronoUnit.DAYS));
        users.save(entity);
        ask(u.token(), "En periodo de gracia", null).andExpect(status().isOk());
        entity = users.findById(u.id()).orElseThrow();
        entity.setPlanExpiresAt(Instant.now().minus(4, ChronoUnit.DAYS));
        users.save(entity);
        ask(u.token(), "Ya sin gracia", null).andExpect(status().isPaymentRequired());
    }

    @Test
    void elAvisoDeVencimientoSeEnviaUnaSolaVezPorVencimiento() throws Exception {
        U soon = userWithPlan("BASICO");
        U later = userWithPlan("BASICO");
        var e1 = users.findById(soon.id()).orElseThrow();
        e1.setPlanExpiresAt(Instant.now().plus(2, ChronoUnit.DAYS));
        users.save(e1);
        var e2 = users.findById(later.id()).orElseThrow();
        e2.setPlanExpiresAt(Instant.now().plus(20, ChronoUnit.DAYS));
        users.save(e2);

        assertThat(reminders.sendDue()).isGreaterThanOrEqualTo(1);
        verify(mail, timeout(3000)).send(eq(soon.email()), contains("vence"), anyString());
        verify(mail, never()).send(eq(later.email()), contains("vence"), anyString());
        assertThat(reminders.sendDue()).isZero(); // no se repite
        verify(mail, times(1)).send(eq(soon.email()), contains("vence"), anyString());
    }

    @Test
    void elPanelDeUsoResumeSinMostrarContenidoYSoloLoVeElAdministrador() throws Exception {
        U u = userWithPlan("BASICO");
        askOk(u.token(), "Consulta para el resumen");
        JsonNode usage = json.readTree(mvc.perform(get("/api/admin/uso").header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(usage.get("daily")).hasSize(30);
        assertThat(usage.get("queriesLast30Days").asLong()).isGreaterThanOrEqualTo(1);
        assertThat(usage.get("activeUsersLast30Days").asLong()).isGreaterThanOrEqualTo(1);
        assertThat(usage.toString()).doesNotContain("Consulta para el resumen");
        mvc.perform(get("/api/admin/uso").header("Authorization", "Bearer " + u.token())).andExpect(status().isForbidden());
    }

    @Test
    void elTitularDescargaSusDatosDescifradosSinSecretos() throws Exception {
        U u = userWithPlan("BASICO");
        askOk(u.token(), "Texto privado de la consulta");
        var res = mvc.perform(get("/api/me/exportar").header("Authorization", "Bearer " + u.token()))
                .andExpect(status().isOk()).andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("tiza-mis-datos.json")))
                .andReturn().getResponse();
        String body = res.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        JsonNode j = json.readTree(body);
        assertThat(j.get("perfil").get("correo").asText()).isEqualTo(u.email());
        assertThat(j.get("consultas").get(0).get("mensajes").get(0).get("texto").asText()).isEqualTo("Texto privado de la consulta");
        assertThat(body).doesNotContain("passwordHash").doesNotContain("$2a$").doesNotContain("twoFactorSecret");
        mvc.perform(get("/api/me/exportar")).andExpect(status().isUnauthorized());
    }

    @Test
    void unAccesoDesdeUnDispositivoNuevoAvisaPorCorreoYUnoConocidoNo() throws Exception {
        String email = uniqueEmail();
        register(email); // sesión abierta desde otra IP
        String ip = newIp();
        login(email, PASSWORD, ip);
        verify(mail, timeout(3000)).send(eq(email), contains("Nuevo inicio de sesión"), anyString());
        login(email, PASSWORD, ip); // misma IP y dispositivo que la sesión anterior: ya es conocido
        Thread.sleep(300);
        verify(mail, times(1)).send(eq(email), contains("Nuevo inicio de sesión"), anyString());
    }

    @Test
    void laRecuperacionDelAdministradorSoloActuaSiSeActivaYQuedaRegistrada() throws Exception {
        var adminUser = users.findByEmail("admin@tiza.local").orElseThrow();
        adminUser.setTwoFactorEnabled(true);
        adminUser.setTwoFactorSecretEnc("x");
        users.save(adminUser);
        new AdminRecovery(users, recoveryCodes, audit, "admin@tiza.local", false).run();
        assertThat(users.findByEmail("admin@tiza.local").orElseThrow().isTwoFactorEnabled()).isTrue();
        new AdminRecovery(users, recoveryCodes, audit, "admin@tiza.local", true).run();
        var after = users.findByEmail("admin@tiza.local").orElseThrow();
        assertThat(after.isTwoFactorEnabled()).isFalse();
        assertThat(after.getTwoFactorSecretEnc()).isNull();
    }

    @Test
    void elEstadoDeLaNormativaLoVeCualquierUsuarioAutenticado() throws Exception {
        U u = userWithPlan("BASICO");
        mvc.perform(get("/api/normativa/estado").header("Authorization", "Bearer " + u.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.fragmentos").isNumber());
        mvc.perform(get("/api/normativa/estado")).andExpect(status().isUnauthorized());
    }

    @Test
    void sePuedeRenombrarUnCasoSoloSiEsPropio() throws Exception {
        U a = userWithPlan("BASICO");
        U b = userWithPlan("BASICO");
        long conv = askOk(a.token(), "Consulta original").get("conversationId").asLong();
        mvc.perform(put("/api/conversaciones/" + conv).header("Authorization", "Bearer " + a.token()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"Caso de convivencia grado 9\"}")).andExpect(status().isNoContent());
        mvc.perform(get("/api/conversaciones").header("Authorization", "Bearer " + a.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].title").value("Caso de convivencia grado 9"));
        mvc.perform(put("/api/conversaciones/" + conv).header("Authorization", "Bearer " + b.token()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"Robado\"}")).andExpect(status().isNotFound());
        mvc.perform(put("/api/conversaciones/" + conv).header("Authorization", "Bearer " + a.token()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\":\"   \"}")).andExpect(status().isBadRequest());
    }

    @Test
    void dosReplicasALaVezEnvianElAvisoDeVencimientoUnaSolaVez() throws Exception {
        U u = userWithPlan("BASICO");
        var e = users.findById(u.id()).orElseThrow();
        e.setPlanExpiresAt(Instant.now().plus(2, ChronoUnit.DAYS));
        users.save(e);
        // Dos instancias del servicio (como dos réplicas) contra la misma base, arrancando juntas varias veces
        ExpiryReminderService otra = new ExpiryReminderService(users, mailer, push, 3);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(4);
        java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
        java.util.List<java.util.concurrent.Future<Integer>> fs = new java.util.ArrayList<>();
        for (ExpiryReminderService r : java.util.List.of(reminders, otra, reminders, otra)) {
            fs.add(pool.submit(() -> { go.await(); return r.sendDue(); }));
        }
        go.countDown();
        for (var f : fs) f.get();
        pool.shutdown();
        Thread.sleep(500);
        verify(mail, times(1)).send(eq(u.email()), contains("vence"), anyString());
    }}
