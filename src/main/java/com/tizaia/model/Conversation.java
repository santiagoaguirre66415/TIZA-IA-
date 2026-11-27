package com.tizaia.model;

import jakarta.persistence.*;
import java.time.Instant;

/** Un caso/consulta con su propia ventana de contexto (RF-03). El título se guarda cifrado. */
@Entity
@Table(name = "conversations", indexes = @Index(columnList = "owner_id"))
public class Conversation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "owner_id")
    private AppUser owner;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String titleEnc;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    @Column(nullable = false)
    private Instant updatedAt = Instant.now();

    protected Conversation() {}

    public Conversation(AppUser owner, String titleEnc) {
        this.owner = owner;
        this.titleEnc = titleEnc;
    }

    public void touch() { this.updatedAt = Instant.now(); }

    public Long getId() { return id; }
    public AppUser getOwner() { return owner; }
    public String getTitleEnc() { return titleEnc; }
    public void setTitleEnc(String titleEnc) { this.titleEnc = titleEnc; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
