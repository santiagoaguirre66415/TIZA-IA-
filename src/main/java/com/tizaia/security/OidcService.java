package com.tizaia.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.tizaia.web.ApiException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

/**
 * Inicio de sesión con OAuth 2.0 / OpenID Connect: flujo de código de autorización con PKCE (S256), "state" contra
 * CSRF y "nonce" contra repetición. Sirve para Auth0 y para cualquier proveedor que publique
 * {@code /.well-known/openid-configuration}. El id_token se valida con las claves públicas del proveedor (firma,
 * emisor, vigencia, audiencia y nonce). Solo se confía en el correo si el proveedor lo marca como verificado.
 */
@Service
public class OidcService {

    private static final Logger log = LoggerFactory.getLogger(OidcService.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Datos que viajan en la cookie de corta vida entre /start y /callback. */
    public record Pending(String state, String nonce, String verifier) {}

    /** Identidad ya verificada del proveedor. */
    public record Identity(String subject, String email, boolean emailVerified, String name) {}

    private final String issuer;
    private final String clientId;
    private final String clientSecret;
    private final String label;
    private final String redirectUri;
    private final RestClient http = RestClient.create();
    private volatile JsonNode discovery;
    private volatile NimbusJwtDecoder decoder;

    public OidcService(@Value("${tiza.oidc.issuer:}") String issuer,
                       @Value("${tiza.oidc.client-id:}") String clientId,
                       @Value("${tiza.oidc.client-secret:}") String clientSecret,
                       @Value("${tiza.oidc.label:Auth0}") String label,
                       @Value("${tiza.public-url}") String publicUrl) {
        this.issuer = issuer == null ? "" : issuer.trim();
        this.clientId = clientId == null ? "" : clientId.trim();
        this.clientSecret = clientSecret == null ? "" : clientSecret.trim();
        this.label = label;
        this.redirectUri = publicUrl.replaceAll("/+$", "") + "/api/auth/oidc/callback";
    }

    public boolean enabled() { return !issuer.isEmpty() && !clientId.isEmpty(); }

    public String label() { return label; }

    public Pending newPending() {
        return new Pending(random(), random(), random() + random()); // verificador PKCE: 43+ caracteres
    }

    /** URL del proveedor a la que se redirige al usuario. */
    public String authorizationUrl(Pending p) {
        String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(sha256(p.verifier()));
        return meta().get("authorization_endpoint").asText()
                + "?response_type=code"
                + "&client_id=" + enc(clientId)
                + "&redirect_uri=" + enc(redirectUri)
                + "&scope=" + enc("openid email profile")
                + "&state=" + enc(p.state())
                + "&nonce=" + enc(p.nonce())
                + "&code_challenge=" + enc(challenge)
                + "&code_challenge_method=S256";
    }

    /** Canjea el código por tokens y devuelve la identidad verificada. */
    public Identity complete(String code, Pending p) {
        try {
            MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
            form.add("grant_type", "authorization_code");
            form.add("code", code);
            form.add("redirect_uri", redirectUri);
            form.add("client_id", clientId);
            if (!clientSecret.isEmpty()) form.add("client_secret", clientSecret);
            form.add("code_verifier", p.verifier());
            JsonNode tokens = http.post().uri(meta().get("token_endpoint").asText())
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form).retrieve().body(JsonNode.class);
            if (tokens == null || !tokens.hasNonNull("id_token")) throw new IllegalStateException("sin id_token");

            Jwt jwt = decoder().decode(tokens.get("id_token").asText());
            if (!p.nonce().equals(jwt.getClaimAsString("nonce"))) throw new IllegalStateException("nonce distinto");
            Object email = jwt.getClaim("email");
            Object verified = jwt.getClaim("email_verified");
            return new Identity(jwt.getIssuer() + "|" + jwt.getSubject(),
                    email == null ? null : email.toString(),
                    Boolean.TRUE.equals(verified) || "true".equals(String.valueOf(verified)),
                    jwt.getClaimAsString("name"));
        } catch (ApiException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("Fallo el inicio de sesión OIDC: {}", e.toString());
            throw new ApiException(401, "No se pudo verificar tu identidad con el proveedor");
        }
    }

    // ---------- Descubrimiento y validación ----------

    private JsonNode meta() {
        JsonNode d = discovery;
        if (d == null) {
            String url = issuer.replaceAll("/+$", "") + "/.well-known/openid-configuration";
            d = http.get().uri(url).retrieve().body(JsonNode.class);
            if (d == null || !d.hasNonNull("authorization_endpoint") || !d.hasNonNull("token_endpoint") || !d.hasNonNull("jwks_uri")) {
                throw new ApiException(503, "El proveedor de identidad no está disponible");
            }
            discovery = d;
        }
        return d;
    }

    private NimbusJwtDecoder decoder() {
        NimbusJwtDecoder d = decoder;
        if (d == null) {
            d = NimbusJwtDecoder.withJwkSetUri(meta().get("jwks_uri").asText()).build();
            OAuth2TokenValidator<Jwt> audience = jwt -> {
                List<String> aud = jwt.getAudience();
                return aud != null && aud.contains(clientId)
                        ? org.springframework.security.oauth2.core.OAuth2TokenValidatorResult.success()
                        : org.springframework.security.oauth2.core.OAuth2TokenValidatorResult.failure(
                                new org.springframework.security.oauth2.core.OAuth2Error("invalid_token", "audiencia incorrecta", null));
            };
            // El emisor que publica el proveedor puede llevar o no "/" final; se compara el que el propio proveedor declara.
            d.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                    JwtValidators.createDefaultWithIssuer(meta().path("issuer").asText(issuer)), audience));
            decoder = d;
        }
        return d;
    }

    private static String random() {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static byte[] sha256(String s) {
        try { return MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.US_ASCII)); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }
}
