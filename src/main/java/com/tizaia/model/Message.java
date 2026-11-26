package com.tizaia.model;

import jakarta.persistence.*;
import java.time.Instant;

/** Mensaje de una conversación. El contenido siempre se persiste cifrado (RF-14). */
@Entity
@Table(name = "messages", indexes = @Index(columnList = "conversation_id"))
public class Message {

    public enum Author { USER, MODEL }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "conversation_id")
    private Conversation conversation;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Author author;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String contentEnc;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    protected Message() {}

    public Message(Conversation conversation, Author author, String contentEnc) {
        this.conversation = conversation;
        this.author = author;
        this.contentEnc = contentEnc;
    }

    public Long getId() { return id; }
    public Conversation getConversation() { return conversation; }
    public Author getAuthor() { return author; }
    public String getContentEnc() { return contentEnc; }
    public Instant getCreatedAt() { return createdAt; }
}
