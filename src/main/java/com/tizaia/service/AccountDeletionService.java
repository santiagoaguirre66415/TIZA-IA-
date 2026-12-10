package com.tizaia.service;

import com.tizaia.model.AppUser;
import com.tizaia.model.Plan;
import com.tizaia.repository.AttachmentRepository;
import com.tizaia.repository.ConversationRepository;
import com.tizaia.repository.EmailTokenRepository;
import com.tizaia.repository.MessageRepository;
import com.tizaia.repository.PlanRepository;
import com.tizaia.repository.RecoveryCodeRepository;
import com.tizaia.repository.RefreshTokenRepository;
import com.tizaia.repository.UserRepository;
import com.tizaia.service.Dto.DeleteAccountRequest;
import com.tizaia.web.ApiException;
import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Eliminación de la cuenta a petición del usuario (exigida por App Store y Google Play y por la Ley 1581 de 2012).
 * Se borra todo el contenido personal: consultas, mensajes, adjuntos, sesiones, códigos y tokens. La fila del usuario se
 * conserva ANONIMIZADA y deshabilitada porque los pagos y la bitácora de seguridad se guardan por obligación contable y
 * de seguridad; ya no contienen nombre, institución ni correo.
 */
@Service
public class AccountDeletionService {

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final TwoFactorService twoFactor;
    private final AttachmentRepository attachments;
    private final MessageRepository messages;
    private final ConversationRepository conversations;
    private final RefreshTokenRepository refreshTokens;
    private final EmailTokenRepository emailTokens;
    private final RecoveryCodeRepository recoveryCodes;
    private final PlanRepository plans;
    private final AuditService audit;

    public AccountDeletionService(UserRepository users, PasswordEncoder encoder, TwoFactorService twoFactor,
                                  AttachmentRepository attachments, MessageRepository messages, ConversationRepository conversations,
                                  RefreshTokenRepository refreshTokens, EmailTokenRepository emailTokens,
                                  RecoveryCodeRepository recoveryCodes, PlanRepository plans, AuditService audit) {
        this.users = users;
        this.encoder = encoder;
        this.twoFactor = twoFactor;
        this.attachments = attachments;
        this.messages = messages;
        this.conversations = conversations;
        this.refreshTokens = refreshTokens;
        this.emailTokens = emailTokens;
        this.recoveryCodes = recoveryCodes;
        this.plans = plans;
        this.audit = audit;
    }

    @Transactional
    public void delete(Long userId, DeleteAccountRequest req, String ip) {
        AppUser u = users.findByIdForUpdate(userId).filter(AppUser::isEnabled).orElseThrow(() -> new ApiException(401, "Sesión inválida"));
        if (!"ELIMINAR".equalsIgnoreCase(req.confirm().trim())) {
            throw new ApiException(400, "Escribe ELIMINAR para confirmar");
        }
        if (u.getRole() == com.tizaia.model.Role.ADMIN) {
            throw new ApiException(403, "Las cuentas de administrador no se eliminan desde aquí");
        }
        boolean hasPassword = req.password() != null && !req.password().isBlank();
        if (hasPassword) {
            if (!encoder.matches(req.password(), u.getPasswordHash())) throw new ApiException(400, "La contraseña no es correcta");
        } else if (u.getOidcSubject() == null) { // solo las cuentas creadas con el proveedor externo no tienen contraseña
            throw new ApiException(400, "Escribe tu contraseña para confirmar");
        } else if (!u.isTwoFactorEnabled()) {
            // La antigüedad de una sesión no demuestra que el usuario esté presente: un token reciente también puede ser robado.
            throw new ApiException(403, "Activa la verificación en dos pasos para confirmar la eliminación de esta cuenta.");
        }
        if (u.isTwoFactorEnabled() && !twoFactor.checkCode(u, req.code() == null ? "" : req.code())) {
            throw new ApiException(400, "El código de verificación no es correcto");
        }

        attachments.deleteAllFor(userId);
        messages.deleteAllFor(userId);
        conversations.deleteAllFor(userId);
        refreshTokens.deleteAllFor(userId);
        emailTokens.deleteAllFor(userId);
        recoveryCodes.deleteAllFor(userId);

        AppUser fresh = users.findById(userId).orElseThrow(); // checkCode pudo actualizar la fila
        fresh.setName("Cuenta eliminada");
        fresh.setInstitution("-");
        fresh.setEmail("eliminada-" + userId + "@invalid.local");
        fresh.setPasswordHash(encoder.encode(UUID.randomUUID() + UUID.randomUUID().toString()));
        fresh.setEnabled(false);
        fresh.setEmailVerified(false);
        fresh.setTwoFactorEnabled(false);
        fresh.setTwoFactorSecretEnc(null);
        fresh.setOidcSubject(null);
        fresh.setPlan(plans.findById(Plan.NONE).orElseThrow());
        fresh.setPlanExpiresAt(null);
        fresh.bumpTokenVersion();
        users.save(fresh);
        audit.record(userId, "ACCOUNT_DELETED", null, ip);
    }
}
