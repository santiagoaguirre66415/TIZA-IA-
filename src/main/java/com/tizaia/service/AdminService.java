package com.tizaia.service;

import com.tizaia.model.AppUser;
import com.tizaia.model.Role;
import com.tizaia.repository.Repositories.AuditRepository;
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

    public AdminService(UserRepository users, AuditRepository auditRepo, AuditService audit, RefreshTokenService refresh) {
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
        u.setPlan(req.plan());
        u.setPlanExpiresAt(req.plan().priceCop() == 0 ? null : Instant.now().plus(Duration.ofDays(req.days())));
        audit.record(actorId, "ADMIN_SET_PLAN", "user=" + id + " plan=" + req.plan() + " days=" + req.days(), ip);
        return view(u);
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
                u.getPlan(), u.planActive(), u.getPlanExpiresAt(), u.getCreatedAt(), u.isEnabled());
    }
}
