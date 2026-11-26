package com.tizaia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.tizaia.ai.GeminiClient;
import java.time.OffsetDateTime;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:tiza-test;DB_CLOSE_DELAY=-1",
        "tiza.jwt.secret=una-clave-jwt-de-prueba-de-al-menos-32-caracteres",
        "tiza.crypto.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "tiza.admin.password=Admin-de-prueba-123"
})
@AutoConfigureMockMvc
class AccountEmailTest extends ApiTestBase {

    @MockitoBean GeminiClient gemini;
    @Autowired JdbcTemplate jdbc;

    /** Registra SIN verificar y devuelve el access token. */
    private String registerUnverified(String email) throws Exception {
        MvcResult r = mvc.perform(from(post("/api/auth/register"), newIp()).contentType(MediaType.APPLICATION_JSON)
                .content(registerBody(email, PASSWORD, true))).andExpect(status().isCreated()).andReturn();
        return token(r);
    }

    /** Espera el correo enviado a {@code to} y extrae el token del enlace (#t=...). */
    private String tokenFromMail(String to, String path) {
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(mail, timeout(5000).atLeastOnce()).send(eq(to), anyString(), body.capture());
        String last = body.getAllValues().get(body.getAllValues().size() - 1);
        Matcher m = Pattern.compile(Pattern.quote(path) + "#t=([A-Za-z0-9_-]+)").matcher(last);
        assertThat(m.find()).as("enlace " + path + " en el correo").isTrue();
        return m.group(1);
    }

    private int postStatus(String path, String body, String ip) throws Exception {
        return mvc.perform(from(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path), ip)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse().getStatus();
    }

    private int checkout(String token) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/pagos/checkout")
                .header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"plan\":\"BASICO\"}")).andReturn().getResponse().getStatus();
    }

    @Test
    void sinVerificarElCorreoNoSePuedeContratarYElEnlaceLoVerifica() throws Exception {
        String email = uniqueEmail();
        String access = registerUnverified(email);
        assertThat(checkout(access)).isEqualTo(403);

        String token = tokenFromMail(email, "/verificar.html");
        assertThat(postStatus("/api/auth/verify", "{\"token\":\"" + token + "\"}", newIp())).isEqualTo(200);
        assertThat(checkout(access)).isEqualTo(200);
        mvc.perform(get("/api/me").header("Authorization", "Bearer " + access))
                .andExpect(jsonPath("$.emailVerified").value(true));

        // Un solo uso
        assertThat(postStatus("/api/auth/verify", "{\"token\":\"" + token + "\"}", newIp())).isEqualTo(400);
        assertThat(postStatus("/api/auth/verify", "{\"token\":\"inventado\"}", newIp())).isEqualTo(400);
    }

    @Test
    void reenviarVerificacionRequiereSesionYNoEnviaSiYaEstaVerificado() throws Exception {
        mvc.perform(post("/api/auth/resend-verification")).andExpect(status().isUnauthorized());

        String email = uniqueEmail();
        String access = registerUnverified(email);
        mvc.perform(post("/api/auth/resend-verification").header("Authorization", "Bearer " + access))
                .andExpect(status().isAccepted());
        verify(mail, timeout(5000).times(2)).send(eq(email), anyString(), anyString()); // registro + reenvío

        markVerified(email);
        mvc.perform(post("/api/auth/resend-verification").header("Authorization", "Bearer " + access))
                .andExpect(status().isAccepted());
        Thread.sleep(300);
        verify(mail, org.mockito.Mockito.times(2)).send(eq(email), anyString(), anyString()); // no hubo un tercero
    }

    @Test
    void recuperarContrasenaNoRevelaSiLaCuentaExiste() throws Exception {
        String known = uniqueEmail();
        register(known);
        String a = mvc.perform(post("/api/auth/forgot").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + known + "\"}")).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        String b = mvc.perform(from(post("/api/auth/forgot"), newIp()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"nadie-" + known + "\"}")).andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        assertThat(a).isEqualTo(b); // misma respuesta
        verify(mail, timeout(5000)).send(eq(known), eq("Restablece tu contraseña de Tiza IA"), anyString());
        verify(mail, never()).send(eq("nadie-" + known), anyString(), anyString());
    }

    @Test
    void restablecerContrasenaCambiaClaveCierraSesionesYDesbloquea() throws Exception {
        String email = uniqueEmail();
        MvcResult reg = register(email);
        String oldAccess = token(reg);
        var oldRefresh = refreshCookie(reg);
        // Se bloquea la cuenta con 5 fallos
        for (int i = 0; i < 5; i++) login(email, "mala-" + i, newIp());
        assertThat(login(email, PASSWORD, newIp()).getResponse().getStatus()).isEqualTo(429);

        assertThat(postStatus("/api/auth/forgot", "{\"email\":\"" + email + "\"}", newIp())).isEqualTo(202);
        String token = tokenFromMail(email, "/restablecer.html");

        // Una contraseña débil se rechaza SIN gastar el token
        assertThat(postStatus("/api/auth/reset", "{\"token\":\"" + token + "\",\"newPassword\":\"1234567890\"}", newIp())).isEqualTo(400);
        assertThat(postStatus("/api/auth/reset", "{\"token\":\"" + token + "\",\"newPassword\":\"nueva-clave-fuerte-7\"}", newIp())).isEqualTo(200);

        // El token es de un solo uso
        assertThat(postStatus("/api/auth/reset", "{\"token\":\"" + token + "\",\"newPassword\":\"otra-clave-fuerte-8\"}", newIp())).isEqualTo(400);

        mvc.perform(get("/api/me").header("Authorization", "Bearer " + oldAccess)).andExpect(status().isUnauthorized());
        assertThat(mvc.perform(from(post("/api/auth/refresh"), newIp()).cookie(oldRefresh).header("X-Tiza-Client", "web"))
                .andReturn().getResponse().getStatus()).isEqualTo(401);
        assertThat(login(email, PASSWORD, newIp()).getResponse().getStatus()).isEqualTo(401);
        assertThat(login(email, "nueva-clave-fuerte-7", newIp()).getResponse().getStatus()).isEqualTo(200); // ya desbloqueada
    }

    @Test
    void unEnlaceVencidoOCruzadoNoSirve() throws Exception {
        String email = uniqueEmail();
        registerUnverified(email);
        String verifyToken = tokenFromMail(email, "/verificar.html");

        // Un token de verificación no sirve para restablecer contraseña (y al revés)
        assertThat(postStatus("/api/auth/reset", "{\"token\":\"" + verifyToken + "\",\"newPassword\":\"nueva-clave-fuerte-7\"}", newIp())).isEqualTo(400);

        jdbc.update("update email_tokens set expires_at = ?", OffsetDateTime.now().minusHours(2));
        assertThat(postStatus("/api/auth/verify", "{\"token\":\"" + verifyToken + "\"}", newIp())).isEqualTo(400);
    }

    @Test
    void recuperarContrasenaTieneLimitePorCorreo() throws Exception {
        String email = uniqueEmail();
        register(email);
        int last = 0;
        for (int i = 0; i < 4; i++) last = postStatus("/api/auth/forgot", "{\"email\":\"" + email + "\"}", newIp());
        assertThat(last).isEqualTo(429);
    }
}
