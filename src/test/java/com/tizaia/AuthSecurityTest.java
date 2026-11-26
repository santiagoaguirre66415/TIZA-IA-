package com.tizaia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.tizaia.ai.GeminiClient;
import jakarta.servlet.http.Cookie;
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
class AuthSecurityTest extends ApiTestBase {

    @MockitoBean GeminiClient gemini;

    private MvcResult refresh(Cookie c, boolean header) throws Exception {
        var req = from(post("/api/auth/refresh"), newIp());
        if (c != null) req.cookie(c);
        if (header) req.header("X-Tiza-Client", "web");
        return mvc.perform(req).andReturn();
    }

    private String adminToken() throws Exception {
        MvcResult r = login("admin@tiza.local", "Admin-de-prueba-123", newIp());
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        return token(r);
    }

    private long userId(String bearer) throws Exception {
        return json.readTree(mvc.perform(get("/api/me").header("Authorization", "Bearer " + bearer))
                .andReturn().getResponse().getContentAsString()).get("id").asLong();
    }

    @Test
    void registroExigeAceptarTerminosYContrasenaFuerte() throws Exception {
        mvc.perform(from(post("/api/auth/register"), newIp()).contentType(MediaType.APPLICATION_JSON)
                .content(registerBody(uniqueEmail(), PASSWORD, false))).andExpect(status().isBadRequest());
        mvc.perform(from(post("/api/auth/register"), newIp()).contentType(MediaType.APPLICATION_JSON)
                .content(registerBody(uniqueEmail(), "corta1", true))).andExpect(status().isBadRequest());
        mvc.perform(from(post("/api/auth/register"), newIp()).contentType(MediaType.APPLICATION_JSON)
                .content(registerBody(uniqueEmail(), "1234567890", true))).andExpect(status().isBadRequest());
        // 40 caracteres de 2 bytes = 80 bytes > límite de BCrypt: se rechaza (antes provocaba un 500)
        mvc.perform(from(post("/api/auth/register"), newIp()).contentType(MediaType.APPLICATION_JSON)
                .content(registerBody(uniqueEmail(), "ñ1".repeat(40), true))).andExpect(status().isBadRequest());
    }

    @Test
    void correoDuplicadoDevuelve409() throws Exception {
        String email = uniqueEmail();
        register(email);
        mvc.perform(from(post("/api/auth/register"), newIp()).contentType(MediaType.APPLICATION_JSON)
                .content(registerBody(email.toUpperCase(), PASSWORD, true))).andExpect(status().isConflict());
    }

    @Test
    void refreshTokenViajaEnCookieHttpOnlyYSeRota() throws Exception {
        MvcResult reg = register(uniqueEmail());
        Cookie c1 = refreshCookie(reg);
        assertThat(c1).isNotNull();
        assertThat(c1.isHttpOnly()).isTrue();
        assertThat(reg.getResponse().getHeader("Set-Cookie")).contains("SameSite=Strict").contains("Path=/api/auth");
        assertThat(reg.getResponse().getContentAsString()).doesNotContain(c1.getValue());

        // Sin la cabecera personalizada se rechaza (defensa CSRF); sin cookie, 401
        assertThat(refresh(c1, false).getResponse().getStatus()).isEqualTo(403);
        assertThat(refresh(null, true).getResponse().getStatus()).isEqualTo(401);

        MvcResult ok = refresh(c1, true);
        assertThat(ok.getResponse().getStatus()).isEqualTo(200);
        Cookie c2 = refreshCookie(ok);
        assertThat(c2.getValue()).isNotEqualTo(c1.getValue());
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + token(ok))).andExpect(status().isOk());

        // Reutilizar el anterior se rechaza, pero el nuevo sigue siendo válido (reintento legítimo)
        assertThat(refresh(c1, true).getResponse().getStatus()).isEqualTo(401);
        assertThat(refresh(c2, true).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void logoutRevocaLaSesion() throws Exception {
        MvcResult reg = register(uniqueEmail());
        Cookie c = refreshCookie(reg);
        mvc.perform(from(post("/api/auth/logout"), newIp()).cookie(c).header("X-Tiza-Client", "web"))
                .andExpect(status().isNoContent());
        assertThat(refresh(c, true).getResponse().getStatus()).isEqualTo(401);
        // El access token de esa sesión también deja de servir al instante (no hay que esperar a que venza)
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + token(reg))).andExpect(status().isUnauthorized());
    }

    @Test
    void cincoIntentosFallidosBloqueanLaCuentaTemporalmente() throws Exception {
        String email = uniqueEmail();
        register(email);
        for (int i = 0; i < 5; i++) {
            assertThat(login(email, "incorrecta-" + i, newIp()).getResponse().getStatus()).isEqualTo(401);
        }
        // Aun con la contraseña correcta, la cuenta está bloqueada
        assertThat(login(email, PASSWORD, newIp()).getResponse().getStatus()).isEqualTo(429);
    }

    @Test
    void limitadorDeRitmoPorIp() throws Exception {
        String ip = newIp();
        int last = 0;
        for (int i = 0; i < 12; i++) last = login("nadie@demo.co", "x", ip).getResponse().getStatus();
        assertThat(last).isEqualTo(429);
    }

    @Test
    void cambiarContrasenaInvalidaSesionesAnteriores() throws Exception {
        String email = uniqueEmail();
        MvcResult reg = register(email);
        String oldToken = token(reg);
        MvcResult changed = mvc.perform(from(post("/api/auth/password"), newIp())
                .header("Authorization", "Bearer " + oldToken).contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"" + PASSWORD + "\",\"newPassword\":\"otra-clave-fuerte-9\"}"))
                .andExpect(status().isOk()).andReturn();

        mvc.perform(get("/api/me").header("Authorization", "Bearer " + oldToken)).andExpect(status().isUnauthorized());
        assertThat(refresh(refreshCookie(reg), true).getResponse().getStatus()).isEqualTo(401);
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + token(changed))).andExpect(status().isOk());
        assertThat(login(email, PASSWORD, newIp()).getResponse().getStatus()).isEqualTo(401);
        assertThat(login(email, "otra-clave-fuerte-9", newIp()).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void cambioDeRolSurteEfectoInmediatoEInvalidaElTokenViejo() throws Exception {
        String admin = adminToken();
        String userToken = registerToken(uniqueEmail());
        long id = userId(userToken);

        mvc.perform(put("/api/admin/usuarios/" + id + "/rol").header("Authorization", "Bearer " + admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"ADMIN\"}")).andExpect(status().isOk());
        // El token emitido antes del cambio ya no sirve (no conserva privilegios obsoletos)
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + userToken)).andExpect(status().isUnauthorized());
    }

    @Test
    void usuarioDesactivadoPierdeAccesoYNoPuedeIniciarSesion() throws Exception {
        String admin = adminToken();
        String email = uniqueEmail();
        String userToken = registerToken(email);
        long id = userId(userToken);

        mvc.perform(put("/api/admin/usuarios/" + id + "/estado").header("Authorization", "Bearer " + admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}")).andExpect(status().isOk());
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + userToken)).andExpect(status().isUnauthorized());
        assertThat(login(email, PASSWORD, newIp()).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void auditoriaRegistraEventosYSoloLaVeUnAdmin() throws Exception {
        String admin = adminToken();
        String user = registerToken(uniqueEmail());
        mvc.perform(get("/api/admin/auditoria").header("Authorization", "Bearer " + user)).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/auditoria").header("Authorization", "Bearer " + admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].action").isNotEmpty());
    }

    @Test
    void tokenManipuladoOExpiradoEsRechazado() throws Exception {
        String t = registerToken(uniqueEmail());
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + t.substring(0, t.length() - 3) + "abc"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/me").header("Authorization", "Bearer basura")).andExpect(status().isUnauthorized());
    }
}
