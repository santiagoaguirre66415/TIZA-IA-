package com.tizaia.model;

import jakarta.persistence.*;
import java.time.Instant;

/** Código de recuperación de la verificación en dos pasos: de un solo uso, guardado solo como hash. */
@Entity
@Table(name = "recovery_codes")
public class RecoveryCode {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long userId;

    @Column(nullable = false, unique = true, length = 64)
    private String codeHash;

    private Instant usedAt;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    protected RecoveryCode() {}

    public RecoveryCode(Long userId, String codeHash) {
        this.userId = userId;
        this.codeHash = codeHash;
    }

    public Long getUserId() { return userId; }
    public Instant getUsedAt() { return usedAt; }
    public void markUsed() { this.usedAt = Instant.now(); }
}
