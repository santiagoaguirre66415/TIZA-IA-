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

        /** Respuesta idéntica exista o no la cuenta. Límite por IP y por correo contra el envío masivo de correos. */
        @PostMapping("/auth/forgot")
        @ResponseStatus(HttpStatus.ACCEPTED)
        public java.util.Map<String, String> forgot(@Valid @RequestBody ForgotRequest req, HttpServletRequest http) {
            limiter.check("forgot-ip:" + ip(http), 5, Duration.ofMinutes(10));
            limiter.check("forgot-mail:" + req.email().trim().toLowerCase(java.util.Locale.ROOT), 3, Duration.ofHours(1));
            auth.forgotPassword(req.email(), ip(http));
            return java.util.Map.of("message", "Si el correo está registrado, te enviamos un enlace para restablecer tu contraseña.");
        }

        @PostMapping("/auth/reset")
        public java.util.Map<String, String> reset(@Valid @RequestBody ResetRequest req, HttpServletRequest http) {
            limiter.check("reset:" + ip(http), 10, Duration.ofMinutes(10));
            auth.resetPassword(req.token(), req.newPassword(), ip(http));
            return java.util.Map.of("message", "Contraseña actualizada. Ya puedes ingresar.");
        }

        @PostMapping("/auth/verify")
        public java.util.Map<String, String> verify(@Valid @RequestBody TokenRequest req, HttpServletRequest http) {
            limiter.check("verify:" + ip(http), 10, Duration.ofMinutes(10));
            auth.verifyEmail(req.token(), ip(http));
            return java.util.Map.of("message", "Correo verificado.");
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
        private final AttachmentService attachments;

        public ConsultaController(ConsultaService consultas, DocumentoService documentos, RateLimiter limiter,
                                  AttachmentService attachments) {
            this.attachments = attachments;
            this.consultas = consultas;
            this.documentos = documentos;
            this.limiter = limiter;
        }

        @PostMapping("/consultas")
        public AskResponse ask(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody AskRequest req) {
            limiter.check("ask:" + user.id(), 20, Duration.ofMinutes(1));
            return consultas.ask(user.id(), req.conversationId(), req.prompt(), req.attachmentIds());
        }

        @PostMapping(value = "/adjuntos", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
        @ResponseStatus(HttpStatus.CREATED)
        public AttachmentView subir(@AuthenticationPrincipal AuthUser user,
                                    @RequestParam("file") org.springframework.web.multipart.MultipartFile file) throws java.io.IOException {
            limiter.check("upload:" + user.id(), 10, Duration.ofMinutes(1));
            return attachments.upload(user.id(), file.getBytes(), file.getOriginalFilename());
        }

        /** Descarga SIEMPRE como archivo (nunca "inline"), con el tipo real y sin que el navegador adivine otro. */
        @GetMapping("/adjuntos/{id}")
        public ResponseEntity<byte[]> bajar(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
            AttachmentService.Content c = attachments.download(user.id(), id);
            return ResponseEntity.ok()
                    .contentType(org.springframework.http.MediaType.parseMediaType(c.mime()))
                    .header(HttpHeaders.CONTENT_DISPOSITION, org.springframework.http.ContentDisposition.attachment()
                            .filename(c.name(), java.nio.charset.StandardCharsets.UTF_8).build().toString())
                    .header("X-Content-Type-Options", "nosniff")
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(c.bytes());
        }

        @GetMapping("/mensajes/{id}/exportar")
        public ResponseEntity<byte[]> exportar(@AuthenticationPrincipal AuthUser user, @PathVariable Long id,
                                               @RequestParam("formato") String formato) {
            limiter.check("export:" + user.id(), 20, Duration.ofMinutes(1));
            ConsultaService.ExportFile f = consultas.export(user.id(), id, formato);
            return ResponseEntity.ok()
                    .contentType(org.springframework.http.MediaType.parseMediaType(f.mime()))
                    .header(HttpHeaders.CONTENT_DISPOSITION, org.springframework.http.ContentDisposition.attachment()
                            .filename(f.filename(), java.nio.charset.StandardCharsets.UTF_8).build().toString())
                    .header("X-Content-Type-Options", "nosniff")
                    .header(HttpHeaders.CACHE_CONTROL, "no-store")
                    .body(f.bytes());
        }

        @DeleteMapping("/adjuntos/{id}")
        @ResponseStatus(HttpStatus.NO_CONTENT)
        public void quitar(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) { attachments.delete(user.id(), id); }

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
        private final KnowledgeService knowledge;

        public AdminController(AdminService admin, KnowledgeService knowledge) {
            this.admin = admin;
            this.knowledge = knowledge;
        }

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

        @GetMapping("/conocimiento")
        public List<KnowledgeView> conocimiento() { return knowledge.list(); }

        @GetMapping("/conocimiento/{id}")
        public KnowledgeDetail conocimientoDetalle(@PathVariable Long id) { return knowledge.get(id); }

        @PostMapping("/conocimiento")
        @ResponseStatus(HttpStatus.CREATED)
        public KnowledgeDetail conocimientoNuevo(@AuthenticationPrincipal AuthUser actor,
                                                 @Valid @RequestBody KnowledgeRequest req, HttpServletRequest http) {
            return knowledge.create(actor.id(), req, ip(http));
        }

        @PutMapping("/conocimiento/{id}")
        public KnowledgeDetail conocimientoEditar(@AuthenticationPrincipal AuthUser actor, @PathVariable Long id,
                                                  @Valid @RequestBody KnowledgeRequest req, HttpServletRequest http) {
            return knowledge.update(actor.id(), id, req, ip(http));
        }

        @DeleteMapping("/conocimiento/{id}")
        @ResponseStatus(HttpStatus.NO_CONTENT)
        public void conocimientoBorrar(@AuthenticationPrincipal AuthUser actor, @PathVariable Long id, HttpServletRequest http) {
            knowledge.delete(actor.id(), id, ip(http));
        }

        /** Importa un PDF o texto y lo trocea en fragmentos de la base de conocimiento. */
        @PostMapping(value = "/conocimiento/importar", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
        public java.util.Map<String, Integer> conocimientoImportar(
                @AuthenticationPrincipal AuthUser actor,
                @RequestParam("file") org.springframework.web.multipart.MultipartFile file,
                @RequestParam("title") String title,
                @RequestParam(value = "source", required = false) String source,
                HttpServletRequest http) throws java.io.IOException {
            if (title == null || title.isBlank() || title.length() > 150) throw new ApiException(400, "Indica un título (máx. 150 caracteres)");
            int n = knowledge.importFile(actor.id(), file.getBytes(), title, source, ip(http));
            return java.util.Map.of("created", n);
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
