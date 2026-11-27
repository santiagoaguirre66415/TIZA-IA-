package com.tizaia.web;

import static com.tizaia.web.Requests.ip;

import com.tizaia.security.AuthUser;
import com.tizaia.security.RateLimiter;
import com.tizaia.security.RefreshTokenService;
import com.tizaia.service.AuthService;
import com.tizaia.service.Dto.*;
import com.tizaia.service.TwoFactorService;
import java.util.List;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/** Cuentas y sesión: registro, login, renovación, cierre, verificación de correo y contraseñas (RF-06, RF-07, RF-09). */
@RestController
@RequestMapping("/api")
public class AuthController {

    static final String COOKIE = "tiza_rt";
    /** Cabecera personalizada exigida en refresh/logout: un sitio ajeno no puede enviarla sin pasar por CORS. */
    static final String CSRF_HEADER = "X-Tiza-Client";

    private final AuthService auth;
    private final TwoFactorService twoFactor;
    private final com.tizaia.service.AccountDeletionService deletion;
    private final com.tizaia.service.DataExportService dataExport;
    private final RateLimiter limiter;
    private final RefreshTokenService refresh;
    private final boolean secureCookie;

    public AuthController(AuthService auth, TwoFactorService twoFactor, com.tizaia.service.AccountDeletionService deletion, com.tizaia.service.DataExportService dataExport, RateLimiter limiter, RefreshTokenService refresh,
                          @Value("${tiza.public-url}") String publicUrl) {
        this.twoFactor = twoFactor;
        this.deletion = deletion;
        this.dataExport = dataExport;
        this.auth = auth;
        this.limiter = limiter;
        this.refresh = refresh;
        this.secureCookie = publicUrl.startsWith("https://");
    }

    @PostMapping("/auth/register")
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest req, HttpServletRequest http) {
        limiter.check("register:" + ip(http), 5, Duration.ofMinutes(10));
        return withCookie(HttpStatus.CREATED, auth.register(req, ip(http), ua(http)));
    }

    @PostMapping("/auth/login")
    public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest req, HttpServletRequest http) {
        limiter.check("login:" + ip(http), 10, Duration.ofMinutes(1));
        AuthService.LoginResult r = auth.login(req, ip(http), ua(http));
        if (r.challenge() != null) { // contraseña correcta con 2FA activa: todavía no hay sesión ni cookie
            return ResponseEntity.ok(new AuthResponse(null, null, true, r.challenge()));
        }
        return withCookie(HttpStatus.OK, r.session());
    }

    /** Segundo paso del login con verificación en dos pasos. */
    @PostMapping("/auth/2fa/verify")
    public ResponseEntity<AuthResponse> verifyTwoFactor(@Valid @RequestBody TwoFactorVerifyRequest req, HttpServletRequest http) {
        limiter.check("2fa:" + ip(http), 10, Duration.ofMinutes(1));
        return withCookie(HttpStatus.OK, auth.verifyTwoFactor(req, ip(http), ua(http)));
    }

    @PostMapping("/auth/2fa/setup")
    public TwoFactorSetupView twoFactorSetup(@AuthenticationPrincipal AuthUser user) {
        limiter.check("2fa-setup:" + user.id(), 10, Duration.ofMinutes(10));
        return twoFactor.setup(user.id());
    }

    @PostMapping("/auth/2fa/enable")
    public RecoveryCodesView twoFactorEnable(@AuthenticationPrincipal AuthUser user,
                                             @Valid @RequestBody TwoFactorEnableRequest req, HttpServletRequest http) {
        limiter.check("2fa-enable:" + user.id(), 10, Duration.ofMinutes(10));
        return twoFactor.enable(user.id(), req.code(), ip(http));
    }

    @PostMapping("/auth/2fa/disable")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void twoFactorDisable(@AuthenticationPrincipal AuthUser user,
                                 @Valid @RequestBody TwoFactorDisableRequest req, HttpServletRequest http) {
        limiter.check("2fa-disable:" + user.id(), 5, Duration.ofMinutes(10));
        twoFactor.disable(user.id(), req.password(), req.code(), ip(http));
    }

    // ---------- Sesiones activas ----------

    @GetMapping("/auth/sessions")
    public List<SessionView> sessions(@AuthenticationPrincipal AuthUser user) { return auth.sessions(user.id(), user.sid()); }

    @DeleteMapping("/auth/sessions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void closeSession(@AuthenticationPrincipal AuthUser user, @PathVariable String id, HttpServletRequest http) {
        auth.closeSession(user.id(), id, ip(http));
    }

    /** Cierra todas las sesiones salvo la actual. */
    @DeleteMapping("/auth/sessions")
    public Map<String, Integer> closeOthers(@AuthenticationPrincipal AuthUser user, HttpServletRequest http) {
        return Map.of("closed", auth.closeOtherSessions(user.id(), user.sid(), ip(http)));
    }

    @PostMapping("/auth/refresh")
    public ResponseEntity<AuthResponse> refresh(HttpServletRequest http) {
        requireClientHeader(http);
        limiter.check("refresh:" + ip(http), 30, Duration.ofMinutes(1));
        String raw = cookie(http);
        if (raw == null) throw new ApiException(401, "Sin sesión");
        return withCookie(HttpStatus.OK, auth.refresh(raw, ip(http), ua(http)));
    }

    @PostMapping("/auth/logout")
    public ResponseEntity<Void> logout(HttpServletRequest http) {
        requireClientHeader(http);
        auth.logout(cookie(http));
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, build("", Duration.ZERO).toString()).build();
    }

    /** Respuesta idéntica exista o no la cuenta. Límite por IP y por correo contra el envío masivo de correos. */
    @PostMapping("/auth/forgot")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, String> forgot(@Valid @RequestBody ForgotRequest req, HttpServletRequest http) {
        limiter.check("forgot-ip:" + ip(http), 5, Duration.ofMinutes(10));
        limiter.check("forgot-mail:" + req.email().trim().toLowerCase(Locale.ROOT), 3, Duration.ofHours(1));
        auth.forgotPassword(req.email(), ip(http));
        return Map.of("message", "Si el correo está registrado, te enviamos un enlace para restablecer tu contraseña.");
    }

    @PostMapping("/auth/reset")
    public Map<String, String> reset(@Valid @RequestBody ResetRequest req, HttpServletRequest http) {
        limiter.check("reset:" + ip(http), 10, Duration.ofMinutes(10));
        auth.resetPassword(req.token(), req.newPassword(), ip(http));
        return Map.of("message", "Contraseña actualizada. Ya puedes ingresar.");
    }

    @PostMapping("/auth/verify")
    public Map<String, String> verify(@Valid @RequestBody TokenRequest req, HttpServletRequest http) {
        limiter.check("verify:" + ip(http), 10, Duration.ofMinutes(10));
        auth.verifyEmail(req.token(), ip(http));
        return Map.of("message", "Correo verificado.");
    }

    @PostMapping("/auth/resend-verification")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void resendVerification(@AuthenticationPrincipal AuthUser user) {
        limiter.check("resend:" + user.id(), 3, Duration.ofHours(1));
        auth.resendVerification(user.id());
    }

    @PostMapping("/auth/password")
    public ResponseEntity<AuthResponse> changePassword(@AuthenticationPrincipal AuthUser user,
                                                      @Valid @RequestBody ChangePasswordRequest req, HttpServletRequest http) {
        limiter.check("pwd:" + user.id(), 5, Duration.ofMinutes(10));
        return withCookie(HttpStatus.OK, auth.changePassword(user.id(), req, ip(http), ua(http)));
    }

    /** Elimina la cuenta y todo su contenido (ver AccountDeletionService). Cierra también la cookie de sesión. */
    @DeleteMapping("/me")
    public ResponseEntity<Void> deleteAccount(@AuthenticationPrincipal AuthUser user,
                                              @Valid @RequestBody DeleteAccountRequest req, HttpServletRequest http) {
        limiter.check("delete-account:" + user.id(), 5, Duration.ofMinutes(10));
        deletion.delete(user.id(), req, ip(http));
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, build("", Duration.ZERO).toString()).build();
    }

    /** Descarga de todos los datos del titular (derecho de acceso). */
    @GetMapping("/me/exportar")
    public ResponseEntity<byte[]> exportData(@AuthenticationPrincipal AuthUser user, HttpServletRequest http) {
        limiter.check("export:" + user.id(), 3, Duration.ofMinutes(10));
        return Requests.download("application/json", "tiza-mis-datos.json", dataExport.export(user.id(), ip(http)));
    }

    @GetMapping("/me")
    public UserView me(@AuthenticationPrincipal AuthUser user) { return auth.me(user.id()); }

    private ResponseEntity<AuthResponse> withCookie(HttpStatus status, AuthService.Session s) {
        return ResponseEntity.status(status)
                .header(HttpHeaders.SET_COOKIE, build(s.refreshToken(), refresh.ttl()).toString())
                .body(s.response());
    }

    private ResponseCookie build(String value, Duration maxAge) {
        return ResponseCookie.from(COOKIE, value).httpOnly(true).secure(secureCookie).sameSite("Strict")
                .path("/api/auth").maxAge(maxAge).build();
    }

    private static String cookie(HttpServletRequest http) {
        if (http.getCookies() == null) return null;
        for (Cookie c : http.getCookies()) if (COOKIE.equals(c.getName())) return c.getValue();
        return null;
    }

    private static String ua(HttpServletRequest http) { return http.getHeader("User-Agent"); }

    private static void requireClientHeader(HttpServletRequest http) {
        if (http.getHeader(CSRF_HEADER) == null) throw new ApiException(403, "Solicitud no permitida");
    }
}
