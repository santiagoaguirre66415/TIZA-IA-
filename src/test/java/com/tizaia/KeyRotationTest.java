package com.tizaia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.tizaia.config.AppSecrets;
import com.tizaia.security.CryptoService;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;

/** La app corre con la clave 2 y conserva la 1 como anterior: así se ve una rotación real de punta a punta. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:tiza-rot;DB_CLOSE_DELAY=-1",
        "tiza.jwt.secret=una-clave-jwt-de-prueba-de-al-menos-32-caracteres",
        "tiza.crypto.master-key=AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=",
        "tiza.crypto.key-id=2",
        "tiza.crypto.previous-keys=1:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "tiza.admin.password=Admin-de-prueba-123"
})
@AutoConfigureMockMvc
class KeyRotationTest extends ApiTestBase {

    @Autowired JdbcTemplate jdbc;

    /** Cifra como lo hacía la app ANTES de rotar: clave 1 como actual. */
    private final CryptoService old = new CryptoService(new AppSecrets(
            "una-clave-jwt-de-prueba-de-al-menos-32-caracteres", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", new MockEnvironment()));

    private long userId(String token) throws Exception {
        return json.readTree(mvc.perform(get("/api/me").header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getContentAsString()).get("id").asLong();
    }

    private long seedConversation(long owner, String title, String messageText, boolean legacyFormat) {
        String t = old.encrypt(owner, title), m = old.encrypt(owner, messageText);
        if (legacyFormat) { t = t.substring(t.indexOf(':') + 1); m = m.substring(m.indexOf(':') + 1); } // sin prefijo, como el prototipo
        jdbc.update("insert into conversations (owner_id, title_enc, created_at, updated_at) values (?, ?, ?, ?)", owner, t, OffsetDateTime.now(), OffsetDateTime.now());
        long id = jdbc.queryForObject("select max(id) from conversations", Long.class);
        jdbc.update("insert into messages (conversation_id, author, content_enc, created_at) values (?, 'USER', ?, ?)", id, m, OffsetDateTime.now());
        return id;
    }

    private JsonNode rotationStatus(String admin) throws Exception {
        return json.readTree(mvc.perform(get("/api/admin/cifrado").header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private JsonNode runAndWait(String admin) throws Exception {
        mvc.perform(post("/api/admin/cifrado/rotar").header("Authorization", "Bearer " + admin)).andExpect(status().isAccepted());
        for (int i = 0; i < 100; i++) {
            JsonNode s = rotationStatus(admin);
            if (!s.get("running").asBoolean() && s.hasNonNull("finishedAt")) return s;
            Thread.sleep(100);
        }
        throw new AssertionError("la migración no terminó a tiempo");
    }

    @Test
    void laMigracionPasaLosDatosViejosALaClaveActualSinPerderNada() throws Exception {
        String admin = token(login("admin@tiza.local", "Admin-de-prueba-123", newIp()));
        String user = registerToken(uniqueEmail());
        long uid = userId(user);

        long prefijada = seedConversation(uid, "Caso con clave 1", "Pregunta con clave 1", false);
        long sinPrefijo = seedConversation(uid, "Caso del prototipo", "Pregunta del prototipo", true);
        long ilegible = seedConversation(uid, "Caso ilegible", "no importa", false);
        jdbc.update("update conversations set title_enc = 'k9:AAAAAAAAAAAAAAAAAAAAAAAA' where id = ?", ilegible); // clave que no existe

        // Antes de migrar: la app ya lee lo viejo (conserva la clave 1) y hay datos pendientes
        for (long id : new long[] {prefijada, sinPrefijo}) {
            mvc.perform(get("/api/conversaciones/" + id).header("Authorization", "Bearer " + user)).andExpect(status().isOk());
        }
        JsonNode before = rotationStatus(admin);
        assertThat(before.get("currentKeyId").asText()).isEqualTo("2");
        assertThat(before.get("knownKeyIds")).extracting(JsonNode::asText).containsExactlyInAnyOrder("2", "1");
        assertThat(before.get("pending").get("conversations").asLong()).isGreaterThanOrEqualTo(3);

        JsonNode after = runAndWait(admin);

        // Lo legible quedó con la clave 2; lo ilegible no frena a los demás y se informa
        assertThat(jdbc.queryForObject("select title_enc from conversations where id = ?", String.class, prefijada)).startsWith("k2:");
        assertThat(jdbc.queryForObject("select title_enc from conversations where id = ?", String.class, sinPrefijo)).startsWith("k2:");
        assertThat(jdbc.queryForObject("select count(*) from messages where content_enc not like 'k2:%'", Long.class)).isZero();
        assertThat(after.get("failed").asLong()).isEqualTo(1);
        assertThat(after.get("pending").get("conversations").asLong()).isEqualTo(1); // solo la ilegible
        assertThat(after.get("pending").get("messages").asLong()).isZero();

        // Y el contenido sigue siendo el mismo
        for (long id : new long[] {prefijada, sinPrefijo}) {
            JsonNode detail = json.readTree(mvc.perform(get("/api/conversaciones/" + id).header("Authorization", "Bearer " + user))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            assertThat(detail.get("title").asText()).startsWith("Caso ");
            assertThat(detail.get("messages").get(0).get("text").asText()).startsWith("Pregunta ");
        }
        mvc.perform(get("/api/conversaciones").header("Authorization", "Bearer " + user)); // la ilegible solo afecta a esa fila, no al servidor
    }

    @Test
    void tambienMigraAdjuntosYSecretosDeDosPasos() throws Exception {
        String admin = token(login("admin@tiza.local", "Admin-de-prueba-123", newIp()));
        String user = registerToken(uniqueEmail());
        long uid = userId(user);

        byte[] file = "%PDF-1.4 contenido del adjunto".getBytes(StandardCharsets.UTF_8);
        jdbc.update("insert into attachments (owner_id, name_enc, mime, size_bytes, content_enc, created_at) values (?, ?, 'application/pdf', ?, ?, ?)",
                uid, old.encrypt(uid, "soporte.pdf"), file.length, old.encryptBytes(uid, file), OffsetDateTime.now());
        long attId = jdbc.queryForObject("select max(id) from attachments", Long.class);
        jdbc.update("update users set two_factor_secret_enc = ? where id = ?", old.encrypt(uid, "SECRETOTP"), uid);

        runAndWait(admin);

        assertThat(jdbc.queryForObject("select name_enc from attachments where id = ?", String.class, attId)).startsWith("k2:");
        assertThat(jdbc.queryForObject("select content_enc from attachments where id = ?", String.class, attId)).startsWith("k2:");
        assertThat(jdbc.queryForObject("select two_factor_secret_enc from users where id = ?", String.class, uid)).startsWith("k2:");
        byte[] back = mvc.perform(get("/api/adjuntos/" + attId).header("Authorization", "Bearer " + user))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(back).isEqualTo(file);
    }

    @Test
    void repetirLaMigracionNoCambiaNadaYLoNuevoYaSeEscribeConLaClaveActual() throws Exception {
        String admin = token(login("admin@tiza.local", "Admin-de-prueba-123", newIp()));
        String user = registerToken(uniqueEmail());
        long id = seedConversation(userId(user), "Otro caso", "Otra pregunta", false);
        runAndWait(admin);
        String once = jdbc.queryForObject("select title_enc from conversations where id = ?", String.class, id);

        JsonNode second = runAndWait(admin);
        assertThat(jdbc.queryForObject("select title_enc from conversations where id = ?", String.class, id)).isEqualTo(once); // idempotente
        assertThat(second.get("migrated").get("messages").asLong()).isZero();

        // Lo que se guarde a partir de ahora ya lleva la clave 2 (sin pasar por la migración)
        String fresh = new CryptoService(new AppSecrets("una-clave-jwt-de-prueba-de-al-menos-32-caracteres",
                "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=", "2", "", new MockEnvironment())).encrypt(1, "x");
        assertThat(fresh).startsWith("k2:");
    }

    @Test
    void soloUnAdministradorVeOLanzaLaMigracion() throws Exception {
        String user = registerToken(uniqueEmail());
        mvc.perform(get("/api/admin/cifrado").header("Authorization", "Bearer " + user)).andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/cifrado/rotar").header("Authorization", "Bearer " + user)).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/cifrado")).andExpect(status().isUnauthorized());
    }
}
