package com.tizaia;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Utilidades comunes. Cada petición usa una IP distinta para no chocar con el limitador de ritmo. */
abstract class ApiTestBase {

    static final String PASSWORD = "clave-segura-1";
    private static final AtomicInteger IP = new AtomicInteger(1);

    @Autowired protected MockMvc mvc;
    @Autowired protected ObjectMapper json;
    @Autowired protected com.tizaia.repository.Repositories.UserRepository users;
    /** El correo real nunca sale en las pruebas: se captura lo que se enviaría. */
    @org.springframework.test.context.bean.override.mockito.MockitoBean protected com.tizaia.mail.MailService mail;

    /** Marca el correo como verificado (equivale a abrir el enlace), para pruebas que no tratan de la verificación. */
    protected void markVerified(String email) {
        var u = users.findByEmail(email.toLowerCase()).orElseThrow();
        u.setEmailVerified(true);
        users.save(u);
    }

    protected static String newIp() { int n = IP.getAndIncrement(); return "10.1." + (n / 250) + "." + (n % 250 + 1); }

    protected MockHttpServletRequestBuilder from(MockHttpServletRequestBuilder b, String ip) {
        return b.with(r -> { r.setRemoteAddr(ip); return r; });
    }

    protected static String uniqueEmail() { return "u" + UUID.randomUUID().toString().substring(0, 8) + "@demo.co"; }

    protected String registerBody(String email, String password, boolean terms) {
        return """
                {"name":"Rector Prueba","institution":"IE Demo","email":"%s","password":"%s","acceptTerms":%s}
                """.formatted(email, password, terms);
    }

    /** Registra y devuelve la respuesta completa (token en JSON, refresh en cookie). */
    protected MvcResult register(String email) throws Exception {
        MvcResult r = mvc.perform(from(post("/api/auth/register"), newIp()).contentType(MediaType.APPLICATION_JSON)
                .content(registerBody(email, PASSWORD, true))).andExpect(status().isCreated()).andReturn();
        markVerified(email);
        return r;
    }

    protected String registerToken(String email) throws Exception {
        return token(register(email));
    }

    protected String token(MvcResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsString()).get("token").asText();
    }

    protected Cookie refreshCookie(MvcResult r) { return r.getResponse().getCookie("tiza_rt"); }

    protected MvcResult login(String email, String password, String ip) throws Exception {
        return mvc.perform(from(post("/api/auth/login"), ip).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}")).andReturn();
    }

    protected JsonNode body(MvcResult r) throws Exception { return json.readTree(r.getResponse().getContentAsString()); }
}
