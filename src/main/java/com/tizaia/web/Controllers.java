package com.tizaia.web;

import com.tizaia.security.AuthUser;
import com.tizaia.service.*;
import com.tizaia.service.Dto.*;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/** Capa de controladores (MVC): solo traducen HTTP a llamadas de servicio. */
public final class Controllers {
    private Controllers() {}

    @RestController
    @RequestMapping("/api")
    public static class AuthController {
        private final AuthService auth;

        public AuthController(AuthService auth) { this.auth = auth; }

        @PostMapping("/auth/register")
        @ResponseStatus(HttpStatus.CREATED)
        public AuthResponse register(@Valid @RequestBody RegisterRequest req) { return auth.register(req); }

        @PostMapping("/auth/login")
        public AuthResponse login(@Valid @RequestBody LoginRequest req) { return auth.login(req); }

        @GetMapping("/me")
        public UserView me(@AuthenticationPrincipal AuthUser user) { return auth.me(user.id()); }
    }

    @RestController
    @RequestMapping("/api")
    public static class ConsultaController {
        private final ConsultaService consultas;
        private final DocumentoService documentos;

        public ConsultaController(ConsultaService consultas, DocumentoService documentos) {
            this.consultas = consultas;
            this.documentos = documentos;
        }

        @PostMapping("/consultas")
        public AskResponse ask(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody AskRequest req) {
            return consultas.ask(user.id(), req.conversationId(), req.prompt());
        }

        @PostMapping("/documentos")
        public AskResponse documento(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody DocumentRequest req) {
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

        public PagoController(PagoService pagos) { this.pagos = pagos; }

        @GetMapping("/planes")
        public List<PlanView> planes() { return pagos.plans(); }

        @PostMapping("/pagos/checkout")
        public CheckoutResponse checkout(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody CheckoutRequest req) {
            return pagos.checkout(user.id(), req.plan());
        }

        @PostMapping("/pagos/confirmar")
        public UserView confirmar(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody ConfirmRequest req) {
            return pagos.confirm(user.id(), req.sessionId());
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
        public AdminUserView plan(@PathVariable Long id, @Valid @RequestBody SetPlanRequest req) { return admin.setPlan(id, req); }

        @PutMapping("/usuarios/{id}/rol")
        public AdminUserView rol(@AuthenticationPrincipal AuthUser actor, @PathVariable Long id,
                                 @Valid @RequestBody SetRoleRequest req) {
            return admin.setRole(actor.id(), id, req);
        }
    }
}
