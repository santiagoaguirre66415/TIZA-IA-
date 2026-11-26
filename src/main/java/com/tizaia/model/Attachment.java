package com.tizaia.model;

import jakarta.persistence.*;
import java.time.Instant;

/** Archivo adjunto de un usuario. Nombre y contenido siempre cifrados (RF-14); messageId es null hasta que se envía. */
@Entity
@Table(name = "attachments")
public class Attachment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long ownerId;

    private Long messageId;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String nameEnc;

    @Column(nullable = false, length = 30)
    private String mime;

    @Column(nullable = false)
    private long sizeBytes;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String contentEnc;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    protected Attachment() {}

    public Attachment(Long ownerId, String nameEnc, String mime, long sizeBytes, String contentEnc) {
        this.ownerId = ownerId;
        this.nameEnc = nameEnc;
        this.mime = mime;
        this.sizeBytes = sizeBytes;
        this.contentEnc = contentEnc;
    }

    public Long getId() { return id; }
    public Long getOwnerId() { return ownerId; }
    public Long getMessageId() { return messageId; }
    public void setMessageId(Long messageId) { this.messageId = messageId; }
    public String getNameEnc() { return nameEnc; }
    public String getMime() { return mime; }
    public long getSizeBytes() { return sizeBytes; }
    public String getContentEnc() { return contentEnc; }
    public Instant getCreatedAt() { return createdAt; }
}
