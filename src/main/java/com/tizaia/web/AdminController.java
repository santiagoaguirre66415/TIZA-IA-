package com.tizaia.web;

import static com.tizaia.web.Requests.ip;

import com.tizaia.security.AuthUser;
import com.tizaia.service.AdminService;
import com.tizaia.service.Dto.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/** Administración (solo ADMIN): usuarios, roles, planes y bitácora de seguridad (RF-08). */
@RestController
@RequestMapping("/api/admin")
public class AdminController {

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
