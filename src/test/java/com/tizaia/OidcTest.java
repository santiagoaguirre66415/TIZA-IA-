package com.tizaia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import jakarta.servlet.http.Cookie;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Inicio de sesión OAuth 2.0 / OIDC contra un proveedor simulado (descubrimiento, claves JWKS, canje del código y
 * id_token firmado con RSA), con el mismo flujo que Auth0: código de autorización + PKCE, state y nonce.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:tiza-oidc;DB_CLOSE_DELAY=-1",
        "tiza.jwt.secret=una-clave-jwt-de-prueba-de-al-menos-32-caracteres",
        "tiza.crypto.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "tiza.admin.password=Admin-de-prueba-123",
        "tiza.oidc.client-id=cliente-de-prueba",
        "tiza.oidc.client-secret=secreto"
})
@AutoConfigureMockMvc
class OidcTest extends ApiTestBase {

    static final String CLIENT = "cliente-de-prueba";
    static final RSAKey KEY;
    static final HttpServer SERVER;
    static final String ISSUER;
    /** Lo que el proveedor simulado va a poner en el id_token del siguiente canje. */
    static final AtomicReference<Map<String, Object>> NEXT = new AtomicReference<>();
    static final AtomicReference<String> LAST_FORM = new AtomicReference<>();

    static {
        try {
            KEY = new RSAKeyGenerator(2048).keyID("k1").generate();
            SERVER = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            ISSUER = "http://127.0.0.1:" + SERVER.getAddress().getPort() + "/";
            SERVER.createContext("/.well-known/openid-configuration", ex -> send(ex, "{\"issuer\":\"" + ISSUER + "\","
                    + "\"authorization_endpoint\":\"" + ISSUER + "authorize\",\"token_endpoint\":\"" + ISSUER + "token\","
                    + "\"jwks_uri\":\"" + ISSUER + "jwks\"}"));
            SERVER.createContext("/jwks", ex -> send(ex, new JWKSet(KEY.toPublicJWK()).toString()));
            SERVER.createContext("/token", ex -> {
                try {
                    LAST_FORM.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                    Map<String, Object> c = NEXT.get();
                    JWTClaimsSet.Builder b = new JWTClaimsSet.Builder().issuer(ISSUER).audience(CLIENT)
                            .expirationTime(new Date(System.currentTimeMillis() + 60_000)).issueTime(new Date());
                    c.forEach(b::claim);
                    SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("k1").build(), b.build());
                    jwt.sign(new RSASSASigner(KEY));
                    send(ex, "{\"access_token\":\"x\",\"token_type\":\"Bearer\",\"id_token\":\"" + jwt.serialize() + "\"}");
                } catch (Exception e) { throw new IllegalStateException(e); }
            });
            SERVER.start();
        } catch (Exception e) { throw new ExceptionInInitializerError(e); }
    }

    private static void send(com.sun.net.httpserver.HttpExchange ex, String body) throws java.io.IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, b.length);
        ex.getResponseBody().write(b);
        ex.close();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) { r.add("tiza.oidc.issuer", () -> ISSUER); }

    private record Started(String state, String nonce, Cookie pending, URI location) {}

    private Started start() throws Exception {
        MvcResult r = mvc.perform(from(get("/api/auth/oidc/start"), newIp())).andExpect(status().isFound()).andReturn();
        URI loc = URI.create(r.getResponse().getHeader("Location"));
        Map<String, String> q = new LinkedHashMap<>();
        for (String kv : loc.getRawQuery().split("&")) {
            String[] p = kv.split("=", 2);
            q.put(p[0], URLDecoder.decode(p[1], StandardCharsets.UTF_8));
        }
        assertThat(loc.toString()).startsWith(ISSUER + "authorize?");
        assertThat(q).containsEntry("client_id", CLIENT).containsEntry("response_type", "code")
                .containsEntry("code_challenge_method", "S256").containsKey("code_challenge");
        assertThat(q.get("redirect_uri")).endsWith("/api/auth/oidc/callback");
        return new Started(q.get("state"), q.get("nonce"), r.getResponse().getCookie("tiza_oidc"), loc);
    }

    private MvcResult callback(Started s, String state, Cookie cookie) throws Exception {
        var req = from(get("/api/auth/oidc/callback").param("code", "abc").param("state", state), newIp());
        if (cookie != null) req.cookie(cookie);
        return mvc.perform(req).andExpect(status().isFound()).andReturn();
    }

    private static Map<String, Object> claims(String sub, String email, boolean verified, String nonce) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("sub", sub);
        m.put("email", email);
        m.put("email_verified", verified);
        m.put("name", "Rector Prueba");
        m.put("nonce", nonce);
        return m;
    }

    @Test
    void elEstadoIndicaQueElInicioExternoEstaActivo() throws Exception {
        mvc.perform(get("/api/auth/oidc/status")).andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true)).andExpect(jsonPath("$.label").value("Auth0"));
    }

    @Test
    void laCookieDeInicioEsHttpOnlyLaxYCaducaPronto() throws Exception {
        Started s = start();
        assertThat(s.pending().isHttpOnly()).isTrue();
        assertThat(s.pending().getPath()).isEqualTo("/api/auth/oidc");
        assertThat(s.pending().getMaxAge()).isLessThanOrEqualTo(600);
    }

    @Test
    void unUsuarioNuevoEntraSeCreaLaCuentaVerificadaYQuedaConSesion() throws Exception {
        Started s = start();
        String email = uniqueEmail();
        NEXT.set(claims("auth0|nuevo-" + email, email, true, s.nonce()));
        MvcResult r = callback(s, s.state(), s.pending());

        assertThat(r.getResponse().getHeader("Location")).isEqualTo("/acceso.html?oidc=ok");
        Cookie rt = r.getResponse().getCookie("tiza_rt");
        assertThat(rt).isNotNull();
        assertThat(rt.isHttpOnly()).isTrue();
        // PKCE: el proveedor recibió el verificador y el secreto del cliente
        assertThat(LAST_FORM.get()).contains("code_verifier=").contains("client_secret=secreto").contains("grant_type=authorization_code");

        // La cookie de refresh se canjea por el access token, como hace la página al volver
        MvcResult refreshed = mvc.perform(from(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/auth/refresh"), newIp())
                .header("X-Tiza-Client", "web").cookie(rt)).andExpect(status().isOk())
                .andExpect(jsonPath("$.user.email").value(email)).andExpect(jsonPath("$.user.emailVerified").value(true)).andReturn();
        assertThat(token(refreshed)).isNotBlank();
    }

    @Test
    void unaCuentaConEseCorreoSeVinculaYLaSiguienteVezSeReconocePorSuIdentificador() throws Exception {
        String email = uniqueEmail();
        register(email);
        Started s = start();
        NEXT.set(claims("auth0|vinculo-" + email, email, true, s.nonce()));
        assertThat(callback(s, s.state(), s.pending()).getResponse().getHeader("Location")).isEqualTo("/acceso.html?oidc=ok");

        // Aunque cambie el correo en el proveedor, la cuenta se reconoce por emisor|sub (no se crea otra)
        Started s2 = start();
        NEXT.set(claims("auth0|vinculo-" + email, "otro-" + email, true, s2.nonce()));
        MvcResult r = callback(s2, s2.state(), s2.pending());
        MvcResult refreshed = mvc.perform(from(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/auth/refresh"), newIp())
                .header("X-Tiza-Client", "web").cookie(r.getResponse().getCookie("tiza_rt"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.user.email").value(email)).andReturn();
        assertThat(token(refreshed)).isNotBlank();
    }

    @Test
    void siElProveedorNoConfirmaElCorreoNoSeVinculaNiSeCrea() throws Exception {
        String email = uniqueEmail();
        register(email);
        Started s = start();
        NEXT.set(claims("auth0|sin-verificar", email, false, s.nonce()));
        MvcResult r = callback(s, s.state(), s.pending());
        assertThat(r.getResponse().getHeader("Location")).startsWith("/acceso.html?oidc_error=");
        assertThat(r.getResponse().getCookie("tiza_rt")).isNull();
    }

    @Test
    void unStateDistintoOUnNonceAjenoSeRechazan() throws Exception {
        Started s = start();
        NEXT.set(claims("auth0|x", uniqueEmail(), true, s.nonce()));
        // state que no coincide con el de la cookie (ataque de CSRF de inicio de sesión)
        MvcResult bad = callback(s, "otro-state", s.pending());
        assertThat(bad.getResponse().getHeader("Location")).isEqualTo("/acceso.html?oidc_error=cancelado");
        // sin cookie
        assertThat(callback(s, s.state(), null).getResponse().getHeader("Location")).isEqualTo("/acceso.html?oidc_error=cancelado");
        // id_token con otro nonce (repetición)
        NEXT.set(claims("auth0|y", uniqueEmail(), true, "nonce-ajeno"));
        MvcResult replay = callback(s, s.state(), s.pending());
        assertThat(replay.getResponse().getHeader("Location")).startsWith("/acceso.html?oidc_error=");
        assertThat(replay.getResponse().getCookie("tiza_rt")).isNull();
    }

    @Test
    void unIdTokenFirmadoConOtraClaveSeRechaza() throws Exception {
        Started s = start();
        RSAKey otra = new RSAKeyGenerator(2048).keyID("k1").generate();
        // Se firma con una clave que no está en el JWKS: el servidor simulado usa KEY, así que se altera a mano
        JWTClaimsSet set = new JWTClaimsSet.Builder().issuer(ISSUER).audience(CLIENT).subject("auth0|falso")
                .claim("email", uniqueEmail()).claim("email_verified", true).claim("nonce", s.nonce())
                .expirationTime(new Date(System.currentTimeMillis() + 60_000)).build();
        SignedJWT forged = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("k1").build(), set);
        forged.sign(new RSASSASigner(otra));
        var decoder = org.springframework.security.oauth2.jwt.NimbusJwtDecoder.withJwkSetUri(ISSUER + "jwks").build();
        org.junit.jupiter.api.Assertions.assertThrows(org.springframework.security.oauth2.jwt.JwtException.class,
                () -> decoder.decode(forged.serialize()));
    }

    @Test
    void elProveedorQueCancelaVuelveALaPaginaDeAccesoConUnAviso() throws Exception {
        MvcResult r = mvc.perform(from(get("/api/auth/oidc/callback").param("error", "access_denied"), newIp()))
                .andExpect(status().isFound()).andReturn();
        assertThat(r.getResponse().getHeader("Location")).isEqualTo("/acceso.html?oidc_error=cancelado");
    }
}
