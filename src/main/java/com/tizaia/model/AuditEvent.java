package com.tizaia.model;

import jakarta.persistence.*;
import java.time.Instant;

/** Evento de la bitácora de seguridad. No contiene contenido de consultas ni datos sensibles. */
@Entity
@Table(name = "audit_events")
public class AuditEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    private Long actorId;

    @Column(nullable = false, length = 60)
    private String action;

    @Column(length = 500)
    private String detail;

    @Column(length = 64)
    private String ip;

    protected AuditEvent() {}

    public AuditEvent(Long actorId, String action, String detail, String ip) {
        this.actorId = actorId;
        this.action = action;
        this.detail = detail == null || detail.length() <= 500 ? detail : detail.substring(0, 500);
        this.ip = ip;
    }

    public Long getId() { return id; }
    public Instant getCreatedAt() { return createdAt; }
    public Long getActorId() { return actorId; }
    public String getAction() { return action; }
    public String getDetail() { return detail; }
    public String getIp() { return ip; }
}
