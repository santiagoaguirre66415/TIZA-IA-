package com.tizaia.model;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * Refresh token rotativo. Se guarda solo el hash SHA-256; cada uso genera uno nuevo en la misma "familia", y la familia
 * es una sesión de un dispositivo (recuerda navegador e IP para que el usuario pueda reconocerla y cerrarla).
 */
@Entity
@Table(name = "refresh_tokens")
public class RefreshToken {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long userId;

    @Column(nullable = false, unique = true, length = 64)
    private String tokenHash;

    @Column(nullable = false, length = 36)
    private String familyId;

    @Column(nullable = false)
    private Instant expiresAt;

    private Instant usedAt;

    @Column(nullable = false)
    private boolean revoked = false;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    @Column(length = 200)
    private String userAgent;

    @Column(length = 64)
    private String ip;

    /** Cuándo se abrió la sesión (se conserva al rotar). */
    private Instant familyCreatedAt;

    protected RefreshToken() {}

    public RefreshToken(Long userId, String tokenHash, String familyId, Instant expiresAt,
                        String userAgent, String ip, Instant familyCreatedAt) {
        this.userId = userId;
        this.tokenHash = tokenHash;
        this.familyId = familyId;
        this.expiresAt = expiresAt;
        this.userAgent = userAgent;
        this.ip = ip;
        this.familyCreatedAt = familyCreatedAt;
    }

    public Long getUserId() { return userId; }
    public String getFamilyId() { return familyId; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getUsedAt() { return usedAt; }
    public void markUsed() { this.usedAt = Instant.now(); }
    public boolean isRevoked() { return revoked; }
    public Instant getCreatedAt() { return createdAt; }
    public String getUserAgent() { return userAgent; }
    public String getIp() { return ip; }
    public Instant getFamilyCreatedAt() { return familyCreatedAt != null ? familyCreatedAt : createdAt; }
}
