package com.tizaia.service;

import com.tizaia.model.AppUser;
import com.tizaia.model.EmailToken;
import com.tizaia.repository.Repositories.PlanRepository;
import com.tizaia.security.AccountTokenService;
import org.springframework.transaction.annotation.Transactional;
import com.tizaia.repository.Repositories.UserRepository;
import com.tizaia.security.JwtService;
import com.tizaia.security.PasswordPolicy;
import com.tizaia.security.RefreshTokenService;
import com.tizaia.service.Dto.*;
import com.tizaia.web.ApiException;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AuthService {

    static final int MAX_FAILED = 5;
    static final Duration LOCK = Duration.ofMinutes(15);

    /** Resultado interno: access token + refresh token (este último va a una cookie, no al JSON). */
    public record Session(AuthResponse response, String refreshToken) {}

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final RefreshTokenService refresh;
    private final AuditService audit;
    private final String dummyHash;

    private final PlanRepository plans;
    private final AccountMailer mailer;
    private final AccountTokenService tokens;

    public AuthService(UserRepository users, PasswordEncoder encoder, JwtService jwt,
                       RefreshTokenService refresh, AuditService audit, PlanRepository plans,
                       AccountMailer mailer, AccountTokenService tokens) {
        this.mailer = mailer;
        this.tokens = tokens;
        this.plans = plans;
        this.users = users;
        this.encoder = encoder;
        this.jwt = jwt;
        this.refresh = refresh;
        this.audit = audit;
        this.dummyHash = encoder.encode("tiza-dummy-password");
    }

    /** RF-06: registro. El rol siempre es USER; los administradores no se crean desde la API pública. */
    public Session register(RegisterRequest req, String ip) {
        String email = normalize(req.email());
        PasswordPolicy.validate(req.password(), email);
        if (users.existsByEmail(email)) throw new ApiException(409, "Ya existe una cuenta con ese correo");
        AppUser u = new AppUser();
        u.setName(req.name().trim());
        u.setInstitution(req.institution().trim());
        u.setEmail(email);
        u.setPasswordHash(encoder.encode(req.password()));
        u.setTermsAcceptedAt(Instant.now());
        u.setPlan(plans.findById(com.tizaia.model.Plan.NONE).orElseThrow());
        try {
            users.save(u);
        } catch (DataIntegrityViolationException e) { // carrera entre dos registros simultáneos
            throw new ApiException(409, "Ya existe una cuenta con ese correo");
        }
        audit.record(u.getId(), "REGISTER", null, ip);
        mailer.sendVerification(u);
        return open(u);
    }

    /** Siempre responde igual, exista o no el correo: no permite averiguar qué cuentas existen. */
    public void forgotPassword(String email, String ip) {
        users.findByEmail(normalize(email)).filter(AppUser::isEnabled).ifPresent(u -> {
            mailer.sendReset(u);
            audit.record(u.getId(), "PASSWORD_RESET_REQUESTED", null, ip);
        });
    }

    /**
     * Restablece la contraseña con el token del correo. Es transaccional: si la contraseña no cumple la política,
     * el token no se gasta. Cierra todas las sesiones y desbloquea la cuenta; haber recibido el correo también
     * demuestra que el usuario controla ese correo.
     */
    @Transactional
    public void resetPassword(String token, String newPassword, String ip) {
        PasswordPolicy.validate(newPassword, null);
        Long userId = tokens.consume(token, EmailToken.Purpose.RESET);
        AppUser u = users.findById(userId).filter(AppUser::isEnabled)
                .orElseThrow(() -> new ApiException(400, "El enlace no es válido o ya venció. Solicita uno nuevo."));
        PasswordPolicy.validate(newPassword, u.getEmail());
        u.setPasswordHash(encoder.encode(newPassword));
        u.bumpTokenVersion();
        u.setFailedLogins(0);
        u.setLockedUntil(null);
        u.setEmailVerified(true);
        users.save(u);
        refresh.revokeAll(u.getId());
        audit.record(u.getId(), "PASSWORD_RESET", null, ip);
    }

    @Transactional
    public void verifyEmail(String token, String ip) {
        Long userId = tokens.consume(token, EmailToken.Purpose.VERIFY);
        AppUser u = users.findById(userId).orElseThrow(() -> new ApiException(400, "El enlace no es válido."));
        u.setEmailVerified(true);
        users.save(u);
        audit.record(u.getId(), "EMAIL_VERIFIED", null, ip);
    }

    public void resendVerification(Long userId) {
        AppUser u = users.findById(userId).orElseThrow(() -> new ApiException(401, "Sesión inválida"));
        if (!u.isEmailVerified()) mailer.sendVerification(u);
    }

    /** RF-07: autenticación con mensaje uniforme, tiempo constante aproximado y bloqueo temporal. */
    public Session login(LoginRequest req, String ip) {
        AppUser u = users.findByEmail(normalize(req.email())).orElse(null);
        // Se compara siempre contra un hash para que el tiempo de respuesta no revele si el correo existe.
        boolean ok = encoder.matches(req.password(), u != null ? u.getPasswordHash() : dummyHash);

        if (u != null && u.isLocked()) {
            audit.record(u.getId(), "LOGIN_BLOCKED", null, ip);
            throw new ApiException(429, "Cuenta bloqueada temporalmente por intentos fallidos. Inténtalo en unos minutos.");
        }
        if (u == null || !ok || !u.isEnabled()) {
            if (u != null && !ok) registerFailure(u, ip);
            throw new ApiException(401, "Correo o contraseña incorrectos");
        }
        u.setFailedLogins(0);
        u.setLockedUntil(null);
        users.save(u);
        audit.record(u.getId(), "LOGIN_OK", null, ip);
        return open(u);
    }

    /** Rota el refresh token y emite un nuevo access token. */
    public Session refresh(String rawRefresh) {
        RefreshTokenService.Issued next = refresh.rotate(rawRefresh);
        AppUser u = users.findById(next.userId()).filter(AppUser::isEnabled)
                .orElseThrow(() -> new ApiException(401, "Sesión inválida"));
        return new Session(new AuthResponse(jwt.issue(u), view(u)), next.raw());
    }

    public void logout(String rawRefresh) {
        if (rawRefresh != null && !rawRefresh.isBlank()) refresh.revoke(rawRefresh);
    }

    /** Cambia la contraseña y cierra todas las demás sesiones (sube la versión de tokens). */
    public Session changePassword(Long userId, ChangePasswordRequest req, String ip) {
        AppUser u = users.findById(userId).orElseThrow(() -> new ApiException(401, "Sesión inválida"));
        if (!encoder.matches(req.currentPassword(), u.getPasswordHash())) {
            throw new ApiException(400, "La contraseña actual no es correcta");
        }
        PasswordPolicy.validate(req.newPassword(), u.getEmail());
        u.setPasswordHash(encoder.encode(req.newPassword()));
        u.bumpTokenVersion();
        users.save(u);
        refresh.revokeAll(u.getId());
        audit.record(u.getId(), "PASSWORD_CHANGED", null, ip);
        return open(u);
    }

    public UserView me(Long userId) {
        return view(users.findById(userId).orElseThrow(() -> new ApiException(401, "Sesión inválida")));
    }

    private void registerFailure(AppUser u, String ip) {
        int fails = u.getFailedLogins() + 1;
        u.setFailedLogins(fails);
        if (fails >= MAX_FAILED) {
            u.setLockedUntil(Instant.now().plus(LOCK));
            u.setFailedLogins(0);
            audit.record(u.getId(), "ACCOUNT_LOCKED", null, ip);
        }
        users.save(u);
    }

    private Session open(AppUser u) {
        return new Session(new AuthResponse(jwt.issue(u), view(u)), refresh.start(u.getId()));
    }

    private static String normalize(String email) { return email.trim().toLowerCase(Locale.ROOT); }

    public static UserView view(AppUser u) {
        boolean active = u.planActive();
        return new UserView(u.getId(), u.getName(), u.getInstitution(), u.getEmail(), u.getRole(),
                u.getPlan().getCode(), u.getPlan().getLabel(), active, u.getPlanExpiresAt(),
                active ? u.getPlan().getQuota() : 0, u.getPeriodUsed(), u.isEmailVerified());
    }
}
