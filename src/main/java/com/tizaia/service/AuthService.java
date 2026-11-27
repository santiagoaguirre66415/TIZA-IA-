package com.tizaia.service;

import com.tizaia.model.AppUser;
import com.tizaia.model.EmailToken;
import com.tizaia.repository.PlanRepository;
import com.tizaia.repository.UserRepository;
import com.tizaia.security.AccountTokenService;
import com.tizaia.security.JwtService;
import com.tizaia.security.PasswordPolicy;
import com.tizaia.security.RefreshTokenService;
import com.tizaia.service.Dto.*;
import com.tizaia.web.ApiException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    static final int MAX_FAILED = 5;
    static final Duration LOCK = Duration.ofMinutes(15);

    /** Resultado interno: access token + refresh token (este último va a una cookie, no al JSON). */
    public record Session(AuthResponse response, String refreshToken) {}

    /** Resultado del login: una sesión, o (con 2FA activa) un desafío que se canjea con el código. */
    public record LoginResult(Session session, String challenge) {}

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final RefreshTokenService refresh;
    private final AuditService audit;
    private final String dummyHash;
    private final PlanRepository plans;
    private final AccountMailer mailer;
    private final AccountTokenService tokens;
    private final TwoFactorService twoFactor;

    public AuthService(UserRepository users, PasswordEncoder encoder, JwtService jwt,
                       RefreshTokenService refresh, AuditService audit, PlanRepository plans,
                       AccountMailer mailer, AccountTokenService tokens, TwoFactorService twoFactor) {
        this.twoFactor = twoFactor;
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
    public Session register(RegisterRequest req, String ip, String userAgent) {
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
        return open(u, userAgent, ip);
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
     * demuestra que el usuario controla ese correo. (La verificación en dos pasos NO se salta: sigue activa.)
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
    public LoginResult login(LoginRequest req, String ip, String userAgent) {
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
        if (u.isTwoFactorEnabled()) {
            // Contraseña correcta: aún no hay sesión. Se entrega un desafío de 5 minutos para canjearlo con el código.
            audit.record(u.getId(), "LOGIN_PASSWORD_OK_2FA_PENDING", null, ip);
            return new LoginResult(null, jwt.issueChallenge(u.getId()));
        }
        u.setFailedLogins(0);
        u.setLockedUntil(null);
        users.save(u);
        audit.record(u.getId(), "LOGIN_OK", null, ip);
        return new LoginResult(open(u, userAgent, ip, true), null);
    }

    /**
     * Inicio de sesión con OAuth 2.0 / OIDC (Auth0). La identidad ya viene verificada por el proveedor. Se busca la cuenta
     * por "emisor|sub"; si no existe se vincula a la cuenta con ese correo (solo si el proveedor confirma el correo) o se
     * crea una nueva. La verificación en dos pasos, si la cuenta la tiene, se sigue exigiendo.
     */
    public LoginResult loginWithOidc(com.tizaia.security.OidcService.Identity id, String ip, String userAgent) {
        if (id.email() == null || id.email().isBlank() || !id.emailVerified()) {
            throw new ApiException(403, "El proveedor no confirmó tu correo electrónico");
        }
        String email = normalize(id.email());
        AppUser u = users.findByOidcSubject(id.subject()).orElse(null);
        if (u == null) {
            u = users.findByEmail(email).orElse(null);
            if (u != null) {
                u.setOidcSubject(id.subject());
                u.setEmailVerified(true);
                audit.record(u.getId(), "OIDC_LINKED", null, ip);
            } else {
                u = new AppUser();
                u.setName(id.name() == null || id.name().isBlank() ? email.substring(0, email.indexOf('@')) : id.name().trim());
                u.setInstitution("Sin indicar");
                u.setEmail(email);
                u.setPasswordHash(encoder.encode(java.util.UUID.randomUUID() + java.util.UUID.randomUUID().toString())); // nadie la conoce
                u.setTermsAcceptedAt(Instant.now());
                u.setEmailVerified(true);
                u.setOidcSubject(id.subject());
                u.setPlan(plans.findById(com.tizaia.model.Plan.NONE).orElseThrow());
                try {
                    users.save(u);
                } catch (DataIntegrityViolationException e) {
                    throw new ApiException(409, "No se pudo crear la cuenta. Inténtalo de nuevo.");
                }
                audit.record(u.getId(), "REGISTER_OIDC", null, ip);
            }
        }
        if (!u.isEnabled()) throw new ApiException(401, "La cuenta está deshabilitada");
        if (u.isTwoFactorEnabled()) {
            users.save(u);
            audit.record(u.getId(), "LOGIN_OIDC_OK_2FA_PENDING", null, ip);
            return new LoginResult(null, jwt.issueChallenge(u.getId()));
        }
        users.save(u);
        audit.record(u.getId(), "LOGIN_OIDC_OK", null, ip);
        return new LoginResult(open(u, userAgent, ip, true), null);
    }
    /** Segundo paso del login: canjea el desafío con un código TOTP o de recuperación. */
    public Session verifyTwoFactor(TwoFactorVerifyRequest req, String ip, String userAgent) {
        Long userId = jwt.parseChallenge(req.challenge()).orElseThrow(() -> new ApiException(401, "La verificación venció. Inicia sesión de nuevo."));
        AppUser u = users.findById(userId).filter(x -> x.isEnabled() && x.isTwoFactorEnabled())
                .orElseThrow(() -> new ApiException(401, "La verificación no es válida. Inicia sesión de nuevo."));
        if (u.isLocked()) throw new ApiException(429, "Cuenta bloqueada temporalmente por intentos fallidos. Inténtalo en unos minutos.");
        if (!twoFactor.checkCode(u, req.code())) {
            registerFailure(u, ip); // los códigos incorrectos también cuentan para el bloqueo de la cuenta
            throw new ApiException(401, "El código no es correcto");
        }
        AppUser fresh = users.findById(userId).orElseThrow(); // checkCode pudo actualizar el último intervalo usado
        fresh.setFailedLogins(0);
        fresh.setLockedUntil(null);
        users.save(fresh);
        audit.record(userId, "LOGIN_OK_2FA", null, ip);
        return open(fresh, userAgent, ip, true);
    }

    /** Rota el refresh token y emite un nuevo access token (en la misma sesión). */
    public Session refresh(String rawRefresh, String ip, String userAgent) {
        RefreshTokenService.Issued next = refresh.rotate(rawRefresh, userAgent, ip);
        AppUser u = users.findById(next.userId()).filter(AppUser::isEnabled)
                .orElseThrow(() -> new ApiException(401, "Sesión inválida"));
        return new Session(new AuthResponse(jwt.issue(u, next.familyId()), view(u)), next.raw());
    }

    public void logout(String rawRefresh) {
        if (rawRefresh != null && !rawRefresh.isBlank()) refresh.revoke(rawRefresh);
    }

    /** Cambia la contraseña y cierra todas las demás sesiones (sube la versión de tokens). */
    public Session changePassword(Long userId, ChangePasswordRequest req, String ip, String userAgent) {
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
        return open(u, userAgent, ip);
    }

    // ---------- Sesiones por dispositivo ----------

    public List<SessionView> sessions(Long userId, String currentSessionId) {
        return refresh.list(userId).stream()
                .map(s -> new SessionView(s.id(), DeviceNames.describe(s.userAgent()), s.ip(), s.startedAt(), s.lastSeenAt(),
                        s.id().equals(currentSessionId)))
                .toList();
    }

    public void closeSession(Long userId, String sessionId, String ip) {
        if (!refresh.revokeOne(userId, sessionId)) throw new ApiException(404, "Sesión no encontrada");
        audit.record(userId, "SESSION_REVOKED", null, ip);
    }

    public int closeOtherSessions(Long userId, String currentSessionId, String ip) {
        int n = refresh.revokeOthers(userId, currentSessionId);
        audit.record(userId, "SESSIONS_REVOKED_OTHERS", "n=" + n, ip);
        return n;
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

    private Session open(AppUser u, String userAgent, String ip) { return open(u, userAgent, ip, false); }

    /** Con {@code alert}, avisa por correo si el acceso viene de un dispositivo y una IP que la cuenta no tenía abiertos. */
    private Session open(AppUser u, String userAgent, String ip, boolean alert) {
        if (alert) {
            String device = DeviceNames.describe(userAgent);
            List<RefreshTokenService.SessionInfo> existing = refresh.list(u.getId());
            boolean known = existing.stream().anyMatch(s -> device.equals(DeviceNames.describe(s.userAgent())) && java.util.Objects.equals(ip, s.ip()));
            if (!existing.isEmpty() && !known) mailer.sendLoginAlert(u, device, ip);
        }
        RefreshTokenService.Started s = refresh.start(u.getId(), userAgent, ip);
        return new Session(new AuthResponse(jwt.issue(u, s.familyId()), view(u)), s.raw());
    }

    private static String normalize(String email) { return email.trim().toLowerCase(Locale.ROOT); }

    public static UserView view(AppUser u) {
        boolean active = u.planActive();
        return new UserView(u.getId(), u.getName(), u.getInstitution(), u.getEmail(), u.getRole(),
                u.getPlan().getCode(), u.getPlan().getLabel(), active, u.getPlanExpiresAt(),
                active ? u.getPlan().getQuota() : 0, u.getPeriodUsed(), u.isEmailVerified(), u.isTwoFactorEnabled());
    }
}
