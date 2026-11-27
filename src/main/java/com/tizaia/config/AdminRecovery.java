package com.tizaia.config;

import com.tizaia.model.Role;
import com.tizaia.repository.RecoveryCodeRepository;
import com.tizaia.repository.UserRepository;
import com.tizaia.service.AuditService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Recuperación de un administrador que perdió su verificación en dos pasos y sus códigos: quien controla el servidor
 * define {@code TIZA_ADMIN_RESET_2FA=true} y reinicia. Se quita la 2FA de la cuenta del administrador y queda en el
 * registro de seguridad. Hay que volver a poner la variable en {@code false} (o quitarla) y activar la 2FA de nuevo.
 */
@Component
@Order(100) // después de DataInitializer (que crea al administrador)
public class AdminRecovery implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminRecovery.class);

    private final UserRepository users;
    private final RecoveryCodeRepository recovery;
    private final AuditService audit;
    private final String adminEmail;
    private final boolean reset;

    public AdminRecovery(UserRepository users, RecoveryCodeRepository recovery, AuditService audit,
                         @Value("${tiza.admin.email}") String adminEmail,
                         @Value("${tiza.admin-recovery.reset-2fa:false}") boolean reset) {
        this.users = users;
        this.recovery = recovery;
        this.audit = audit;
        this.adminEmail = adminEmail;
        this.reset = reset;
    }

    @Override
    @Transactional
    public void run(String... args) {
        if (!reset) return;
        users.findByEmail(adminEmail.trim().toLowerCase(java.util.Locale.ROOT)).filter(u -> u.getRole() == Role.ADMIN).ifPresentOrElse(u -> {
            u.setTwoFactorEnabled(false);
            u.setTwoFactorSecretEnc(null);
            users.save(u);
            recovery.deleteAllFor(u.getId());
            audit.record(u.getId(), "ADMIN_2FA_RESET_BY_OPERATOR", null, "servidor");
            log.warn("TIZA_ADMIN_RESET_2FA=true: se quitó la verificación en dos pasos del administrador. Quita la variable y vuelve a activarla.");
        }, () -> log.warn("TIZA_ADMIN_RESET_2FA=true, pero no existe un administrador con el correo configurado."));
    }
}