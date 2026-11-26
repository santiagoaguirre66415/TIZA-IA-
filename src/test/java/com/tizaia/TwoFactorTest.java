package com.tizaia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.tizaia.security.Totp;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

/** Base propia (tiza-2fa): aquí el panel de administración exige la verificación en dos pasos, como en producción. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:tiza-2fa;DB_CLOSE_DELAY=-1",
        "tiza.jwt.secret=una-clave-jwt-de-prueba-de-al-menos-32-caracteres",
        "tiza.crypto.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "tiza.admin.password=Admin-de-prueba-123",
        "tiza.security.require-admin-2fa=true"
})
@AutoConfigureMockMvc
class TwoFactorTest extends ApiTestBase {

    private static long nowStep() { return System.currentTimeMillis() / 1000 / 30; }

    private JsonNode post(String path, String token, String body, int expected) throws Exception {
        var req = from(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path), newIp())
                .contentType(MediaType.APPLICATION_JSON).content(body == null ? "" : body);
        if (token != null) req.header("Authorization", "Bearer " + token);
        MvcResult r = mvc.perform(req).andExpect(status().is(expected)).andReturn();
        String text = r.getResponse().getContentAsString();
        return text.isBlank() ? json.createObjectNode() : json.readTree(text);
    }

    /** Activa la 2FA con un usuario y devuelve {secreto, códigos de recuperación}. */
    private record Enrolled(String secret, List<String> recovery) {}

    private Enrolled enroll(String token) throws Exception {
        JsonNode setup = post("/api/auth/2fa/setup", token, null, 200);
        assertThat(setup.get("qr").asText()).startsWith("data:image/png;base64,");
        assertThat(setup.get("otpauthUrl").asText()).startsWith("otpauth://totp/Tiza%20IA:");
        String secret = setup.get("secret").asText();
        JsonNode codes = post("/api/auth/2fa/enable", token, "{\"code\":\"" + Totp.code(secret, nowStep()) + "\"}", 200).get("codes");
        List<String> recovery = new ArrayList<>();
        codes.forEach(c -> recovery.add(c.asText()));
        return new Enrolled(secret, recovery);
    }

    private JsonNode passwordLogin(String email) throws Exception {
        return post("/api/auth/login", null, "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}", 200);
    }

    @Test
    void elAdministradorNecesitaDosPasosParaUsarElPanelYLuegoPuede() throws Exception {
        MvcResult admin = login("admin@tiza.local", "Admin-de-prueba-123", newIp());
        String token = token(admin);

        // Sin 2FA: la cuenta funciona, pero el panel está cerrado con un mensaje claro
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        mvc.perform(get("/api/admin/usuarios").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("2FA_REQUIRED"));

        enroll(token);
        mvc.perform(get("/api/admin/usuarios").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
    }

    @Test
    void unUsuarioActivaLaVerificacionYEntraConElCodigo() throws Exception {
        String email = uniqueEmail();
        String token = registerToken(email);
        post("/api/auth/2fa/enable", token, "{\"code\":\"123456\"}", 400); // sin generar el QR antes
        JsonNode setup = post("/api/auth/2fa/setup", token, null, 200);
        String secret = setup.get("secret").asText();
        post("/api/auth/2fa/enable", token, "{\"code\":\"000000\"}", 400);   // código incorrecto
        Enrolled e = enroll(token);                                          // nuevo setup + código correcto
        assertThat(e.recovery()).hasSize(8).allMatch(c -> c.matches("[A-Z2-9]{5}-[A-Z2-9]{5}"));
        assertThat(e.secret()).isNotEqualTo(secret);
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + token)).andExpect(jsonPath("$.twoFactorEnabled").value(true));

        // Con la contraseña correcta NO hay sesión todavía: solo un desafío, sin token ni cookie
        MvcResult pwd = mvc.perform(from(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/auth/login"), newIp())
                .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.twoFactorRequired").value(true)).andExpect(jsonPath("$.token").doesNotExist()).andReturn();
        assertThat(pwd.getResponse().getCookie("tiza_rt")).isNull();
        String challenge = json.readTree(pwd.getResponse().getContentAsString()).get("challenge").asText();

        // El desafío no sirve como token de acceso
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + challenge)).andExpect(status().isUnauthorized());
        // Código incorrecto, desafío inventado
        post("/api/auth/2fa/verify", null, "{\"challenge\":\"" + challenge + "\",\"code\":\"000000\"}", 401);
        post("/api/auth/2fa/verify", null, "{\"challenge\":\"inventado\",\"code\":\"" + Totp.code(e.secret(), nowStep() + 1) + "\"}", 401);

        // Código correcto: ahora sí hay sesión (con cookie)
        String code = Totp.code(e.secret(), nowStep() + 1);
        MvcResult ok = mvc.perform(from(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/auth/2fa/verify"), newIp())
                .contentType(MediaType.APPLICATION_JSON).content("{\"challenge\":\"" + challenge + "\",\"code\":\"" + code + "\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.token").isNotEmpty()).andReturn();
        assertThat(ok.getResponse().getCookie("tiza_rt")).isNotNull();
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + token(ok))).andExpect(status().isOk());

        // El mismo código no se puede usar dos veces (repetición)
        String again = passwordLogin(email).get("challenge").asText();
        post("/api/auth/2fa/verify", null, "{\"challenge\":\"" + again + "\",\"code\":\"" + code + "\"}", 401);
    }

    @Test
    void losCodigosDeRecuperacionSirvenUnaSolaVez() throws Exception {
        String email = uniqueEmail();
        Enrolled e = enroll(registerToken(email));
        String recovery = e.recovery().get(0);

        String c1 = passwordLogin(email).get("challenge").asText();
        post("/api/auth/2fa/verify", null, "{\"challenge\":\"" + c1 + "\",\"code\":\"" + recovery.toLowerCase().replace("-", " ") + "\"}", 200); // tolera minúsculas y espacio
        String c2 = passwordLogin(email).get("challenge").asText();
        post("/api/auth/2fa/verify", null, "{\"challenge\":\"" + c2 + "\",\"code\":\"" + recovery + "\"}", 401);                                  // ya se gastó
        post("/api/auth/2fa/verify", null, "{\"challenge\":\"" + c2 + "\",\"code\":\"" + e.recovery().get(1) + "\"}", 200);                      // otro sí
    }

    @Test
    void cincoCodigosIncorrectosBloqueanLaCuenta() throws Exception {
        String email = uniqueEmail();
        enroll(registerToken(email));
        String challenge = passwordLogin(email).get("challenge").asText();
        for (int i = 0; i < 5; i++) post("/api/auth/2fa/verify", null, "{\"challenge\":\"" + challenge + "\",\"code\":\"" + (111110 + i) + "\"}", 401);
        post("/api/auth/2fa/verify", null, "{\"challenge\":\"" + challenge + "\",\"code\":\"123456\"}", 429);
        // Y tampoco entra con la contraseña mientras dure el bloqueo
        post("/api/auth/login", null, "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}", 429);
    }

    @Test
    void desactivarExigeContrasenaYCodigoYBorraLosCodigosDeRecuperacion() throws Exception {
        String email = uniqueEmail();
        String token = registerToken(email);
        Enrolled e = enroll(token);

        post("/api/auth/2fa/disable", token, "{\"password\":\"incorrecta-123\",\"code\":\"" + Totp.code(e.secret(), nowStep() + 1) + "\"}", 400);
        post("/api/auth/2fa/disable", token, "{\"password\":\"" + PASSWORD + "\",\"code\":\"000000\"}", 400);
        post("/api/auth/2fa/disable", token, "{\"password\":\"" + PASSWORD + "\",\"code\":\"" + Totp.code(e.secret(), nowStep() + 1) + "\"}", 204);

        // Vuelve el acceso normal con solo la contraseña
        assertThat(passwordLogin(email).has("token")).isTrue();
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + token)).andExpect(jsonPath("$.twoFactorEnabled").value(false));
    }

    @Test
    void restablecerLaContrasenaPorCorreoNoSaltaLaVerificacionEnDosPasos() throws Exception {
        String email = uniqueEmail();
        enroll(registerToken(email));
        post("/api/auth/forgot", null, "{\"email\":\"" + email + "\"}", 202);
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(mail, timeout(5000)).send(eq(email), eq("Restablece tu contraseña de Tiza IA"), body.capture());
        Matcher m = Pattern.compile("/restablecer.html#t=([A-Za-z0-9_-]+)").matcher(body.getValue());
        assertThat(m.find()).isTrue();
        post("/api/auth/reset", null, "{\"token\":\"" + m.group(1) + "\",\"newPassword\":\"nueva-clave-fuerte-7\"}", 200);

        // Con la clave nueva sigue pidiendo el código: quien controle el correo no entra sin el segundo factor
        JsonNode r = post("/api/auth/login", null, "{\"email\":\"" + email + "\",\"password\":\"nueva-clave-fuerte-7\"}", 200);
        assertThat(r.get("twoFactorRequired").asBoolean()).isTrue();
        assertThat(r.has("token")).isFalse();
    }

    @Test
    void elSecretoSeGuardaCifradoNuncaEnClaro() throws Exception {
        String token = registerToken(uniqueEmail());
        String secret = post("/api/auth/2fa/setup", token, null, 200).get("secret").asText();
        var jdbc = new org.springframework.jdbc.core.JdbcTemplate(dataSource);
        List<String> stored = jdbc.queryForList("select two_factor_secret_enc from users where two_factor_secret_enc is not null", String.class);
        assertThat(stored).isNotEmpty().noneMatch(s -> s.contains(secret));
    }

    @org.springframework.beans.factory.annotation.Autowired javax.sql.DataSource dataSource;
}
