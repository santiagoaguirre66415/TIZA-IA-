package com.tizaia.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.tizaia.payment.WompiClient;
import com.tizaia.security.AuthUser;
import com.tizaia.security.RateLimiter;
import com.tizaia.security.RefreshTokenService;
import com.tizaia.service.*;
import com.tizaia.service.Dto.*;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/** Capa de controladores (MVC): traducen HTTP a llamadas de servicio y aplican límites de ritmo. */
public final class Controllers {
    private Controllers() {}

    static String ip(HttpServletRequest req) { return req.getRemoteAddr(); }

    @RestController
    @RequestMapping("/api")
    public static class AuthController {
        static final String COOKIE = "tiza_rt";
        /** Cabecera personalizada exigida en refresh/logout: un sitio ajeno no puede enviarla sin pasar por CORS. */
        static final String CSRF_HEADER = "X-Tiza-Client";

        private final AuthService auth;
        private final RateLimiter limiter;
        private final RefreshTokenService refresh;
        private final boolean secureCookie;

        public AuthController(AuthService auth, RateLimiter limiter, RefreshTokenService refresh,
                              @Value("${tiza.public-url}") String publicUrl) {
            this.auth = auth;
            this.limiter = limiter;
            this.refresh = refresh;
            this.secureCookie = publicUrl.startsWith("https://");
        }

        @PostMapping("/auth/register")
        public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest req, HttpServletRequest http) {
            limiter.check("register:" + ip(http), 5, Duration.ofMinutes(10));
            return withCookie(HttpStatus.CREATED, auth.register(req, ip(http)));
        }

        @PostMapping("/auth/login")
        public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest req, HttpServletRequest http) {
            limiter.check("login:" + ip(http), 10, Duration.ofMinutes(1));
            return withCookie(HttpStatus.OK, auth.login(req, ip(http)));
        }

        @PostMapping("/auth/refresh")
        public ResponseEntity<AuthResponse> refresh(HttpServletRequest http) {
            requireClientHeader(http);
            limiter.check("refresh:" + ip(http), 30, Duration.ofMinutes(1));
            String raw = cookie(http);
            if (raw == null) throw new ApiException(401, "Sin sesión");
            return withCookie(HttpStatus.OK, auth.refresh(raw));
        }

        @PostMapping("/auth/logout")
        public ResponseEntity<Void> logout(HttpServletRequest http) {
            requireClientHeader(http);
            auth.logout(cookie(http));
            return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, build("", Duration.ZERO).toString()).build();
        }

        @PostMapping("/auth/password")
        public ResponseEntity<AuthResponse> changePassword(@AuthenticationPrincipal AuthUser user,
                                                          @Valid @RequestBody ChangePasswordRequest req, HttpServletRequest http) {
            limiter.check("pwd:" + user.id(), 5, Duration.ofMinutes(10));
            return withCookie(HttpStatus.OK, auth.changePassword(user.id(), req, ip(http)));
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

        private static void requireClientHeader(HttpServletRequest http) {
            if (http.getHeader(CSRF_HEADER) == null) throw new ApiException(403, "Solicitud no permitida");
        }
    }

    @RestController
    @RequestMapping("/api")
    public static class ConsultaController {
        private final ConsultaService consultas;
        private final DocumentoService documentos;
        private final RateLimiter limiter;

        public ConsultaController(ConsultaService consultas, DocumentoService documentos, RateLimiter limiter) {
            this.consultas = consultas;
            this.documentos = documentos;
            this.limiter = limiter;
        }

        @PostMapping("/consultas")
        public AskResponse ask(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody AskRequest req) {
            limiter.check("ask:" + user.id(), 20, Duration.ofMinutes(1));
            return consultas.ask(user.id(), req.conversationId(), req.prompt());
        }

        @PostMapping("/documentos")
        public AskResponse documento(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody DocumentRequest req) {
            limiter.check("doc:" + user.id(), 5, Duration.ofMinutes(1));
            return documentos.generar(user.id(), req);
        }

        @GetMapping("/conversaciones")
        public List<ConversationSummary> list(@AuthenticationPrincipal AuthUser user) { return consultas.list(user.id()); }

        @GetMapping("/conversaciones/{id}")
        public ConversationDetail detail(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
            return consultas.detail(user.id(), id);
        }

        @DeleteMapping("/conversaciones/{id}")
        @ResponseStatus(HttpStatus.NO_CONTENT)
        public void delete(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) { consultas.delete(user.id(), id); }
    }

    @RestController
    @RequestMapping("/api")
    public static class PagoController {
        private final PagoService pagos;
        private final WompiClient wompi;
        private final RateLimiter limiter;

        public PagoController(PagoService pagos, WompiClient wompi, RateLimiter limiter) {
            this.pagos = pagos;
            this.wompi = wompi;
            this.limiter = limiter;
        }

        @GetMapping("/planes")
        public List<PlanView> planes() { return pagos.plans(); }

        @GetMapping("/suscripcion")
        public SubscriptionView suscripcion(@AuthenticationPrincipal AuthUser user) { return pagos.subscription(user.id()); }

        @PostMapping("/pagos/checkout")
        public CheckoutResponse checkout(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody CheckoutRequest req) {
            limiter.check("checkout:" + user.id(), 10, Duration.ofMinutes(10));
            return pagos.checkout(user.id(), req.plan());
        }

        @PostMapping("/pagos/confirmar")
        public ConfirmResponse confirmar(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody ConfirmRequest req) {
            limiter.check("confirm:" + user.id(), 30, Duration.ofMinutes(5));
            return pagos.confirm(user.id(), req.transactionId());
        }

        /** Webhook de Wompi: público, pero solo se acepta con checksum válido. */
        @PostMapping("/pagos/wompi/webhook")
        public ResponseEntity<Void> webhook(@RequestBody JsonNode event) {
            if (!wompi.verifyEvent(event)) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
            pagos.handleEvent(event);
            return ResponseEntity.ok().build();
        }
    }

    @RestController
    @RequestMapping("/api/admin")
    public static class AdminController {
        private final AdminService admin;

        public AdminController(AdminService admin) { this.admin = admin; }

        @GetMapping("/usuarios")
        public List<AdminUserView> usuarios() { return admin.listUsers(); }

        @PutMapping("/usuarios/{id}/plan")
        public AdminUserView plan(@AuthenticationPrincipal AuthUser actor, @PathVariable Long id,
                                  @Valid @RequestBody SetPlanRequest req, HttpServletRequest http) {
            return admin.setPlan(actor.id(), id, req, ip(http));
        }

        @PutMapping("/usuarios/{id}/rol")
        public AdminUserView rol(@AuthenticationPrincipal AuthUser actor, @PathVariable Long id,
                                 @Valid @RequestBody SetRoleRequest req, HttpServletRequest http) {
            return admin.setRole(actor.id(), id, req, ip(http));
        }

        @PutMapping("/usuarios/{id}/estado")
        public AdminUserView estado(@AuthenticationPrincipal AuthUser actor, @PathVariable Long id,
                                    @Valid @RequestBody SetEnabledRequest req, HttpServletRequest http) {
            return admin.setEnabled(actor.id(), id, req.enabled(), ip(http));
        }

        @GetMapping("/planes")
        public List<AdminPlanView> planes() { return admin.listPlans(); }

        @PutMapping("/planes/{code}")
        public AdminPlanView editarPlan(@AuthenticationPrincipal AuthUser actor, @PathVariable String code,
                                        @Valid @RequestBody UpdatePlanRequest req, HttpServletRequest http) {
            return admin.updatePlan(actor.id(), code, req, ip(http));
        }

        @GetMapping("/auditoria")
        public List<AuditView> auditoria() { return admin.audit(); }
    }
}
