package com.tizaia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:tiza-test;DB_CLOSE_DELAY=-1",
        "tiza.jwt.secret=una-clave-jwt-de-prueba-de-al-menos-32-caracteres",
        "tiza.crypto.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "tiza.admin.password=Admin-de-prueba-123"
})
@AutoConfigureMockMvc
class SessionsTest extends ApiTestBase {

    static final String CHROME_WIN = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36";
    static final String SAFARI_IOS = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1";
    static final String FIREFOX_LINUX = "Mozilla/5.0 (X11; Linux x86_64; rv:125.0) Gecko/20100101 Firefox/125.0";

    private MvcResult signIn(String email, String ua) throws Exception {
        return mvc.perform(from(post("/api/auth/login"), newIp()).header("User-Agent", ua).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}")).andExpect(status().isOk()).andReturn();
    }

    private String registerWith(String email, String ua) throws Exception {
        MvcResult r = mvc.perform(from(post("/api/auth/register"), newIp()).header("User-Agent", ua).contentType(MediaType.APPLICATION_JSON)
                .content(registerBody(email, PASSWORD, true))).andExpect(status().isCreated()).andReturn();
        markVerified(email);
        return token(r);
    }

    private JsonNode sessions(String token) throws Exception {
        return json.readTree(mvc.perform(get("/api/auth/sessions").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private int meStatus(String token) throws Exception {
        return mvc.perform(get("/api/me").header("Authorization", "Bearer " + token)).andReturn().getResponse().getStatus();
    }

    private int refreshStatus(Cookie c) throws Exception {
        return mvc.perform(from(post("/api/auth/refresh"), newIp()).cookie(c).header("X-Tiza-Client", "web")).andReturn().getResponse().getStatus();
    }

    @Test
    void cadaDispositivoApareceComoUnaSesionConSuNombreYSeMarcaLaActual() throws Exception {
        String email = uniqueEmail();
        String chrome = registerWith(email, CHROME_WIN);
        signIn(email, SAFARI_IOS);
        signIn(email, FIREFOX_LINUX);

        JsonNode list = sessions(chrome);
        assertThat(list).hasSize(3);
        assertThat(list).extracting(n -> n.get("device").asText()).containsExactlyInAnyOrder("Chrome en Windows", "Safari en iOS", "Firefox en Linux");
        // Solo la sesión desde la que se consulta está marcada como actual
        long current = 0;
        for (JsonNode s : list) if (s.get("current").asBoolean()) { current++; assertThat(s.get("device").asText()).isEqualTo("Chrome en Windows"); }
        assertThat(current).isEqualTo(1);
        assertThat(list.get(0).get("ip").asText()).startsWith("10.1.");
    }

    @Test
    void cerrarUnaSesionLaInvalidaAlInstanteSinAfectarLasDemas() throws Exception {
        String email = uniqueEmail();
        String chrome = registerWith(email, CHROME_WIN);
        MvcResult phone = signIn(email, SAFARI_IOS);

        String phoneId = null;
        for (JsonNode s : sessions(chrome)) if (s.get("device").asText().startsWith("Safari")) phoneId = s.get("id").asText();
        assertThat(phoneId).isNotNull();
        assertThat(meStatus(token(phone))).isEqualTo(200);

        mvc.perform(delete("/api/auth/sessions/" + phoneId).header("Authorization", "Bearer " + chrome)).andExpect(status().isNoContent());

        // El access token del teléfono (que seguía vigente 15 min) y su refresh token dejan de servir YA
        assertThat(meStatus(token(phone))).isEqualTo(401);
        assertThat(refreshStatus(refreshCookie(phone))).isEqualTo(401);
        // La sesión del computador sigue intacta
        assertThat(meStatus(chrome)).isEqualTo(200);
        assertThat(sessions(chrome)).hasSize(1);
    }

    @Test
    void noSePuedeCerrarLaSesionDeOtraPersona() throws Exception {
        String a = registerWith(uniqueEmail(), CHROME_WIN);
        String b = registerWith(uniqueEmail(), CHROME_WIN);
        String aId = sessions(a).get(0).get("id").asText();

        mvc.perform(delete("/api/auth/sessions/" + aId).header("Authorization", "Bearer " + b)).andExpect(status().isNotFound());
        assertThat(meStatus(a)).isEqualTo(200); // la sesión de A no se tocó
        mvc.perform(delete("/api/auth/sessions/inventada").header("Authorization", "Bearer " + a)).andExpect(status().isNotFound());
        mvc.perform(get("/api/auth/sessions")).andExpect(status().isUnauthorized());
    }

    @Test
    void cerrarTodasLasDemasConservaSoloLaActual() throws Exception {
        String email = uniqueEmail();
        String chrome = registerWith(email, CHROME_WIN);
        MvcResult phone = signIn(email, SAFARI_IOS);
        MvcResult linux = signIn(email, FIREFOX_LINUX);

        mvc.perform(delete("/api/auth/sessions").header("Authorization", "Bearer " + chrome))
                .andExpect(status().isOk()).andExpect(jsonPath("$.closed").value(2));

        assertThat(meStatus(token(phone))).isEqualTo(401);
        assertThat(meStatus(token(linux))).isEqualTo(401);
        assertThat(meStatus(chrome)).isEqualTo(200);
        assertThat(sessions(chrome)).hasSize(1);
    }

    @Test
    void renovarLaSesionConservaElMismoIdYActualizaElDispositivo() throws Exception {
        String email = uniqueEmail();
        MvcResult reg = mvc.perform(from(post("/api/auth/register"), newIp()).header("User-Agent", CHROME_WIN)
                .contentType(MediaType.APPLICATION_JSON).content(registerBody(email, PASSWORD, true))).andExpect(status().isCreated()).andReturn();
        markVerified(email);
        String idBefore = sessions(token(reg)).get(0).get("id").asText();

        MvcResult renewed = mvc.perform(from(post("/api/auth/refresh"), newIp()).cookie(refreshCookie(reg))
                .header("X-Tiza-Client", "web").header("User-Agent", CHROME_WIN)).andExpect(status().isOk()).andReturn();
        JsonNode after = sessions(token(renewed));
        assertThat(after).hasSize(1); // la renovación no crea otra sesión
        assertThat(after.get(0).get("id").asText()).isEqualTo(idBefore);
        // El access token anterior de la misma sesión sigue valiendo (misma sesión)
        assertThat(meStatus(token(reg))).isEqualTo(200);
    }

    @Test
    void alCerrarSesionElTokenDeAccesoDejaDeServirAlInstante() throws Exception {
        MvcResult reg = register(uniqueEmail());
        String access = token(reg);
        assertThat(meStatus(access)).isEqualTo(200);
        mvc.perform(from(post("/api/auth/logout"), newIp()).cookie(refreshCookie(reg)).header("X-Tiza-Client", "web"))
                .andExpect(status().isNoContent());
        assertThat(meStatus(access)).isEqualTo(401);
    }

    @Test
    void cambiarLaContrasenaCierraTodasLasSesionesYDejaSoloLaNueva() throws Exception {
        String email = uniqueEmail();
        String chrome = registerWith(email, CHROME_WIN);
        MvcResult phone = signIn(email, SAFARI_IOS);

        MvcResult changed = mvc.perform(from(post("/api/auth/password"), newIp()).header("Authorization", "Bearer " + chrome)
                .header("User-Agent", CHROME_WIN).contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"" + PASSWORD + "\",\"newPassword\":\"otra-clave-fuerte-9\"}")).andExpect(status().isOk()).andReturn();

        assertThat(meStatus(token(phone))).isEqualTo(401);
        assertThat(meStatus(chrome)).isEqualTo(401);
        assertThat(sessions(token(changed))).hasSize(1);
    }
}
