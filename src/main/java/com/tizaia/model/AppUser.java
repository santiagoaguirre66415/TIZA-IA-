package com.tizaia.model;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "users")
public class AppUser {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(nullable = false, length = 160)
    private String institution;

    @Column(nullable = false, unique = true, length = 160)
    private String email;

    /** Hash BCrypt. Nunca se guarda la contraseña en texto plano (RNF-01). */
    @Column(nullable = false)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Role role = Role.USER;

    /** Columna "plan" = código del plan (FK a plans). Se carga junto al usuario: es una fila pequeña. */
    @ManyToOne(fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "plan")
    private Plan plan;

    /** Consultas usadas en el periodo actual; se reinicia cuando se activa o renueva un plan. */
    @Column(nullable = false)
    private int periodUsed = 0;

    private Instant planStartedAt;

    private Instant planExpiresAt;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    /** Se incrementa al cambiar contraseña, rol o al deshabilitar: invalida todos los tokens ya emitidos. */
    @Column(nullable = false)
    private int tokenVersion = 0;

    @Column(nullable = false)
    private boolean enabled = true;

    @Column(nullable = false)
    private int failedLogins = 0;

    private Instant lockedUntil;

    private Instant termsAcceptedAt;

    /** Secreto TOTP cifrado (AES-GCM por usuario). Mientras twoFactorEnabled sea false es un alta a medio terminar. */
    @Column(columnDefinition = "TEXT")
    private String twoFactorSecretEnc;

    @Column(nullable = false)
    private boolean twoFactorEnabled = false;

    /** Último intervalo de 30 s aceptado: impide reutilizar el mismo código (ataque de repetición). */
    @Column(nullable = false)
    private long twoFactorLastStep = 0;

    public String getTwoFactorSecretEnc() { return twoFactorSecretEnc; }
    public void setTwoFactorSecretEnc(String s) { this.twoFactorSecretEnc = s; }
    public boolean isTwoFactorEnabled() { return twoFactorEnabled; }
    public void setTwoFactorEnabled(boolean b) { this.twoFactorEnabled = b; }
    public long getTwoFactorLastStep() { return twoFactorLastStep; }
    public void setTwoFactorLastStep(long step) { this.twoFactorLastStep = step; }

    /** true cuando el usuario confirmó que controla el correo (enlace de verificación o de recuperación). */
    @Column(nullable = false)
    private boolean emailVerified = false;
    /** emisor|sub de la cuenta OAuth2/OIDC vinculada (Auth0, Google...). Nulo si nunca entro por ahi. */
    @Column(length = 400)
    private String oidcSubject;
    public String getOidcSubject() { return oidcSubject; }
    public void setOidcSubject(String oidcSubject) { this.oidcSubject = oidcSubject; }

    public boolean isEmailVerified() { return emailVerified; }
    public void setEmailVerified(boolean emailVerified) { this.emailVerified = emailVerified; }

    public boolean isLocked() { return lockedUntil != null && lockedUntil.isAfter(Instant.now()); }
    public int getTokenVersion() { return tokenVersion; }
    public void bumpTokenVersion() { this.tokenVersion++; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public int getFailedLogins() { return failedLogins; }
    public void setFailedLogins(int failedLogins) { this.failedLogins = failedLogins; }
    public Instant getLockedUntil() { return lockedUntil; }
    public void setLockedUntil(Instant lockedUntil) { this.lockedUntil = lockedUntil; }
    public Instant getTermsAcceptedAt() { return termsAcceptedAt; }
    public void setTermsAcceptedAt(Instant termsAcceptedAt) { this.termsAcceptedAt = termsAcceptedAt; }

    public boolean planActive() {
        return plan != null && !plan.isNone() && planExpiresAt != null && planExpiresAt.plus(GRACE).isAfter(Instant.now());
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getInstitution() { return institution; }
    public void setInstitution(String institution) { this.institution = institution; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }
    public Role getRole() { return role; }
    public void setRole(Role role) { this.role = role; }
    public Plan getPlan() { return plan; }
    public void setPlan(Plan plan) { this.plan = plan; }
    public int getPeriodUsed() { return periodUsed; }
    public Instant getPlanStartedAt() { return planStartedAt; }

    /** Activa un periodo nuevo del plan: reinicia el consumo del cupo. */
    public void startPeriod(Plan plan, Instant expiresAt) {
        this.plan = plan;
        this.planExpiresAt = expiresAt;
        this.planStartedAt = Instant.now();
        this.periodUsed = 0;
    }
    public Instant getPlanExpiresAt() { return planExpiresAt; }
    public void setPlanExpiresAt(Instant planExpiresAt) { this.planExpiresAt = planExpiresAt; }
    public Instant getCreatedAt() { return createdAt; }

    /** Días de gracia tras el vencimiento durante los que el plan sigue activo (se configura al arrancar: tiza.billing.grace-days). */
    private static volatile java.time.Duration GRACE = java.time.Duration.ZERO;
    public static void setGrace(java.time.Duration grace) { GRACE = grace; }
    public static java.time.Duration grace() { return GRACE; }

    /** Vencido pero todavía dentro del periodo de gracia. */
    public boolean inGrace() { return planExpiresAt != null && !planExpiresAt.isAfter(Instant.now()) && planActive(); }

    /** Vencimiento para el que ya se envió el aviso previo (evita repetirlo). */
    @Column
    private Instant expiryNoticeFor;
    public Instant getExpiryNoticeFor() { return expiryNoticeFor; }
    public void setExpiryNoticeFor(Instant expiryNoticeFor) { this.expiryNoticeFor = expiryNoticeFor; }
}
