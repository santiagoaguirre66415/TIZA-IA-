package com.tizaia.model;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * Registro de una compra. Solo guarda el identificador de la sesión de la pasarela:
 * jamás datos de tarjeta ni bancarios (RNF-03).
 */
@Entity
@Table(name = "payments")
public class Payment {

    public enum Status { PENDING, PAID }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id")
    private AppUser user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Plan plan;

    @Column(nullable = false)
    private long amountCop;

    @Column(nullable = false, unique = true, length = 200)
    private String sessionId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status = Status.PENDING;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    protected Payment() {}

    public Payment(AppUser user, Plan plan, long amountCop, String sessionId) {
        this.user = user;
        this.plan = plan;
        this.amountCop = amountCop;
        this.sessionId = sessionId;
    }

    public AppUser getUser() { return user; }
    public Plan getPlan() { return plan; }
    public long getAmountCop() { return amountCop; }
    public String getSessionId() { return sessionId; }
    public void setSessionId(String sessionId) { this.sessionId = sessionId; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
}
