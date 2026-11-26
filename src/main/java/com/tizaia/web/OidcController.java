package com.tizaia.web;

import static com.tizaia.web.Requests.ip;

import com.tizaia.security.OidcService;
import com.tizaia.security.RateLimiter;
import com.tizaia.security.RefreshTokenService;
import com.tizaia.service.AuthService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * "Continuar con Auth0" (OAuth 2.0 / OIDC, código de autorización con PKCE). El navegador sale a {@code /oidc/start},
 * vuelve a {@code /oidc/callback} y termina en {@code /acceso.html}, donde la página canjea la cookie de refresh por el
 * access token (igual que al recargar). Con 2FA el desafío viaja en el fragmento de la URL, que no llega a ningún servidor.
 */
@RestController
@RequestMapping("/api/auth/oidc")
public class OidcController {

    private static final String PENDING_COOKIE = "tiza_oidc";

    private final OidcService oidc;
    private final AuthService auth;
    private final RateLimiter limiter;
    private final RefreshTokenService refresh;
    private final boolean secureCookie;

    public OidcController(OidcService oidc, AuthService auth, RateLimiter limiter, RefreshTokenService refresh,
                          @Value("${tiza.public-url}") String publicUrl) {
        this.oidc = oidc;
        this.auth = auth;
        this.limiter = limiter;
        this.refresh = refresh;
        this.secureCookie = publicUrl.startsWith("https://");
    }

    /** Le dice a la página de acceso si debe mostrar el botón. */
    @GetMapping("/status")
    public Map<String, Object> status() {
        return Map.of("enabled", oidc.enabled(), "label", oidc.label());
    }

    @GetMapping("/start")
    public ResponseEntity<Void> start(HttpServletRequest http) {
        if (!oidc.enabled()) throw new ApiException(404, "El inicio de sesión externo no está configurado");
        limiter.check("oidc-start:" + ip(http), 20, Duration.ofMinutes(1));
        OidcService.Pending p = oidc.newPending();
        // Lax: la vuelta del proveedor es una navegación desde otro sitio y la cookie Strict no se enviaría.
        ResponseCookie c = ResponseCookie.from(PENDING_COOKIE, p.state() + "." + p.nonce() + "." + p.verifier())
                .httpOnly(true).secure(secureCookie).sameSite("Lax").path("/api/auth/oidc").maxAge(Duration.ofMinutes(10)).build();
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(oidc.authorizationUrl(p)))
                .header(HttpHeaders.SET_COOKIE, c.toString()).build();
    }

    @GetMapping("/callback")
    public ResponseEntity<Void> callback(@RequestParam(required = false) String code, @RequestParam(required = false) String state,
                                         @RequestParam(required = false) String error, HttpServletRequest http) {
        limiter.check("oidc-cb:" + ip(http), 20, Duration.ofMinutes(1));
        ResponseCookie clear = ResponseCookie.from(PENDING_COOKIE, "").httpOnly(true).secure(secureCookie).sameSite("Lax")
                .path("/api/auth/oidc").maxAge(Duration.ZERO).build();
        String[] parts = pending(http);
        if (error != null || code == null || state == null || parts == null || !constantEquals(parts[0], state)) {
            return back("/acceso.html?oidc_error=cancelado", clear, null);
        }
        try {
            AuthService.LoginResult r = auth.loginWithOidc(oidc.complete(code, new OidcService.Pending(parts[0], parts[1], parts[2])),
                    ip(http), http.getHeader("User-Agent"));
            if (r.challenge() != null) return back("/acceso.html#tfa=" + r.challenge(), clear, null);
            ResponseCookie rt = ResponseCookie.from(AuthController.COOKIE, r.session().refreshToken()).httpOnly(true)
                    .secure(secureCookie).sameSite("Strict").path("/api/auth").maxAge(refresh.ttl()).build();
            return back("/acceso.html?oidc=ok", clear, rt);
        } catch (ApiException e) {
            return back("/acceso.html?oidc_error=" + URLEncoder.encode(e.getMessage(), StandardCharsets.UTF_8), clear, null);
        }
    }

    private static ResponseEntity<Void> back(String to, ResponseCookie clear, ResponseCookie extra) {
        ResponseEntity.BodyBuilder b = ResponseEntity.status(HttpStatus.FOUND).location(URI.create(to))
                .header(HttpHeaders.SET_COOKIE, clear.toString());
        if (extra != null) b.header(HttpHeaders.SET_COOKIE, extra.toString());
        return b.build();
    }

    private static String[] pending(HttpServletRequest http) {
        if (http.getCookies() == null) return null;
        for (Cookie c : http.getCookies()) {
            if (PENDING_COOKIE.equals(c.getName())) {
                String[] p = c.getValue().split("\\.");
                return p.length == 3 ? p : null;
            }
        }
        return null;
    }

    private static boolean constantEquals(String a, String b) {
        return java.security.MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
