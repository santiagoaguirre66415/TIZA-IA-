package com.tizaia.service;

import com.tizaia.model.AppUser;
import com.tizaia.model.Plan;
import com.tizaia.model.Role;
import com.tizaia.repository.Repositories.AuditRepository;
import com.tizaia.repository.Repositories.PlanRepository;
import com.tizaia.repository.Repositories.UserRepository;
import com.tizaia.security.RefreshTokenService;
import com.tizaia.service.Dto.*;
import com.tizaia.web.ApiException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Administración de cuentas, roles y planes. No expone contenido de consultas (cifrado por usuario). */
@Service
public class AdminService {

    private final UserRepository users;
    private final AuditRepository auditRepo;
    private final AuditService audit;
    private final RefreshTokenService refresh;

    private final PlanRepository plans;

    public AdminService(UserRepository users, AuditRepository auditRepo, AuditService audit,
                        RefreshTokenService refresh, PlanRepository plans) {
        this.plans = plans;
        this.users = users;
        this.auditRepo = auditRepo;
        this.audit = audit;
        this.refresh = refresh;
    }

    @Transactional(readOnly = true)
    public List<AdminUserView> listUsers() {
        return users.findAll().stream().map(AdminService::view).toList();
    }

    @Transactional
    public AdminUserView setPlan(Long actorId, Long id, SetPlanRequest req, String ip) {
        AppUser u = find(id);
        Plan plan = plans.findById(req.plan()).orElseThrow(() -> new ApiException(400, "Plan inválido"));
        // Asignar un plan inicia un periodo nuevo (cupo en cero), igual que un pago.
        u.startPeriod(plan, plan.isNone() ? null : Instant.now().plus(Duration.ofDays(req.days())));
        audit.record(actorId, "ADMIN_SET_PLAN", "user=" + id + " plan=" + plan.getCode() + " days=" + req.days(), ip);
        return view(u);
    }

    @Transactional(readOnly = true)
    public List<AdminPlanView> listPlans() {
        return plans.findByCodeNotOrderBySortOrderAsc(Plan.NONE).stream().map(AdminService::planView).toList();
    }

    /** Cambia precio, cupo o visibilidad. Solo afecta compras nuevas: los pagos ya iniciados conservan su monto. */
    @Transactional
    public AdminPlanView updatePlan(Long actorId, String code, UpdatePlanRequest req, String ip) {
        Plan p = plans.findById(code).filter(x -> !x.isNone()).orElseThrow(() -> new ApiException(404, "Plan no encontrado"));
        p.setLabel(req.label().trim());
        p.setPriceCop(req.priceCop());
        p.setQuota(req.quota());
        p.setRag(req.rag());
        p.setActive(req.active());
        audit.record(actorId, "ADMIN_EDIT_PLAN", "plan=" + code + " price=" + req.priceCop() + " quota=" + req.quota()
                + " rag=" + req.rag() + " active=" + req.active(), ip);
        return planView(p);
    }

    private static AdminPlanView planView(Plan p) {
        return new AdminPlanView(p.getCode(), p.getLabel(), p.getPriceCop(), p.isRag(), p.getQuota(), p.isActive());
    }

    @Transactional
    public AdminUserView setRole(Long actorId, Long id, SetRoleRequest req, String ip) {
        if (actorId.equals(id)) throw new ApiException(400, "No puedes cambiar tu propio rol");
        AppUser u = find(id);
        u.setRole(req.role());
        u.bumpTokenVersion(); // las sesiones abiertas dejan de valer: el nuevo rol aplica de inmediato
        refresh.revokeAll(id);
        audit.record(actorId, "ADMIN_SET_ROLE", "user=" + id + " role=" + req.role(), ip);
        return view(u);
    }

    @Transactional
    public AdminUserView setEnabled(Long actorId, Long id, boolean enabled, String ip) {
        if (actorId.equals(id)) throw new ApiException(400, "No puedes desactivar tu propia cuenta");
        AppUser u = find(id);
        if (!enabled && u.getRole() == Role.ADMIN && users.findAll().stream()
                .filter(x -> x.getRole() == Role.ADMIN && x.isEnabled()).count() <= 1) {
            throw new ApiException(400, "Debe quedar al menos un administrador activo");
        }
        u.setEnabled(enabled);
        if (!enabled) {
            u.bumpTokenVersion();
            refresh.revokeAll(id);
        }
        audit.record(actorId, enabled ? "ADMIN_ENABLE_USER" : "ADMIN_DISABLE_USER", "user=" + id, ip);
        return view(u);
    }

    @Transactional(readOnly = true)
    public List<AuditView> audit() {
        return auditRepo.findTop100ByOrderByIdDesc().stream()
                .map(e -> new AuditView(e.getId(), e.getCreatedAt(), e.getActorId(), e.getAction(), e.getDetail(), e.getIp()))
                .toList();
    }

    private AppUser find(Long id) {
        return users.findById(id).orElseThrow(() -> new ApiException(404, "Usuario no encontrado"));
    }

    private static AdminUserView view(AppUser u) {
        return new AdminUserView(u.getId(), u.getName(), u.getInstitution(), u.getEmail(), u.getRole(),
                u.getPlan().getCode(), u.planActive(), u.getPlanExpiresAt(), u.getCreatedAt(), u.isEnabled());
    }
}
