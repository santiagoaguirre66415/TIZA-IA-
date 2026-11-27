package com.tizaia.model;

import jakarta.persistence.*;
import java.time.Instant;

/** Un navegador o dispositivo del usuario que aceptó recibir notificaciones Web Push. */
@Entity
@Table(name = "push_subscriptions")
public class PushSubscription {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false)
    private Long userId;
    @Column(nullable = false, length = 64, unique = true)
    private String endpointHash;
    @Column(nullable = false, columnDefinition = "TEXT")
    private String endpoint;
    @Column(nullable = false, length = 200)
    private String p256dh;
    @Column(nullable = false, length = 100)
    private String auth;
    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    protected PushSubscription() {}

    public PushSubscription(Long userId, String endpointHash, String endpoint, String p256dh, String auth) {
        this.userId = userId;
        this.endpointHash = endpointHash;
        this.endpoint = endpoint;
        this.p256dh = p256dh;
        this.auth = auth;
    }

    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public void setUserId(Long userId) { this.userId = userId; }
    public String getEndpointHash() { return endpointHash; }
    public String getEndpoint() { return endpoint; }
    public String getP256dh() { return p256dh; }
    public void setP256dh(String p256dh) { this.p256dh = p256dh; }
    public String getAuth() { return auth; }
    public void setAuth(String auth) { this.auth = auth; }
}