package com.tizaia.service;

import com.tizaia.model.AppUser;
import com.tizaia.repository.Repositories.UserRepository;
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

    public AdminService(UserRepository users) {
        this.users = users;
    }

    @Transactional(readOnly = true)
    public List<AdminUserView> listUsers() {
        return users.findAll().stream().map(AdminService::view).toList();
    }

    @Transactional
    public AdminUserView setPlan(Long id, SetPlanRequest req) {
        AppUser u = find(id);
        u.setPlan(req.plan());
        u.setPlanExpiresAt(req.plan().priceCop() == 0 ? null : Instant.now().plus(Duration.ofDays(req.days())));
        return view(u);
    }

    @Transactional
    public AdminUserView setRole(Long actorId, Long id, SetRoleRequest req) {
        if (actorId.equals(id)) throw new ApiException(400, "No puedes cambiar tu propio rol");
        AppUser u = find(id);
        u.setRole(req.role());
        return view(u);
    }

    private AppUser find(Long id) {
        return users.findById(id).orElseThrow(() -> new ApiException(404, "Usuario no encontrado"));
    }

    private static AdminUserView view(AppUser u) {
        return new AdminUserView(u.getId(), u.getName(), u.getInstitution(), u.getEmail(), u.getRole(),
                u.getPlan(), u.planActive(), u.getPlanExpiresAt(), u.getCreatedAt());
    }
}
