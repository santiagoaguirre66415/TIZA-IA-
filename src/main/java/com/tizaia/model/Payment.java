package com.tizaia.model;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * Registro de una compra. Solo guarda la referencia propia y el id de la transacción en Wompi:
 * jamás datos de tarjeta ni bancarios (RNF-03).
 */
@Entity
@Table(name = "payments")
public class Payment {

    public enum Status { PENDING, PAID, DECLINED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id")
    private AppUser user;

    @ManyToOne(fetch = FetchType.EAGER, optional = false)
    @JoinColumn(name = "plan")
    private Plan plan;

    /** Monto cobrado: instantánea del precio al iniciar el checkout (el precio del plan puede cambiar después). */
    @Column(nullable = false)
    private long amountCop;

    /** Referencia única que enviamos a Wompi (TIZA-xxxx). */
    @Column(nullable = false, unique = true, length = 200)
    private String reference;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status = Status.PENDING;

    @Column(length = 100)
    private String providerTransactionId;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    private Instant paidAt;

    protected Payment() {}

    public Payment(AppUser user, Plan plan, long amountCop, String reference) {
        this.user = user;
        this.plan = plan;
        this.amountCop = amountCop;
        this.reference = reference;
    }

    public AppUser getUser() { return user; }
    public Plan getPlan() { return plan; }
    public long getAmountCop() { return amountCop; }
    public String getReference() { return reference; }
    public Instant getCreatedAt() { return createdAt; }
    public Status getStatus() { return status; }
    public void setStatus(Status status) { this.status = status; }
    public String getProviderTransactionId() { return providerTransactionId; }
    public void setProviderTransactionId(String id) { this.providerTransactionId = id; }
    public Instant getPaidAt() { return paidAt; }
    public void setPaidAt(Instant paidAt) { this.paidAt = paidAt; }
}
