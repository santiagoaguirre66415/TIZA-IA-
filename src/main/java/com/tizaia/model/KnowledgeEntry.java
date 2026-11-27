package com.tizaia.model;

import jakarta.persistence.*;
import java.time.Instant;

/** Fragmento de la base de conocimiento jurídica anonimizada usada por el motor RAG (RF-05). */
@Entity
@Table(name = "knowledge_entries")
public class KnowledgeEntry {

    public static final String SAMPLE_SOURCE = "Ejemplo orientativo";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String content;

    /** Palabras clave separadas por coma (opcionales: la búsqueda también usa título y contenido). */
    @Column(nullable = false, length = 500)
    private String keywords;

    /** De dónde sale el texto (norma, resolución, documento). Se muestra a la IA para que cite la fuente. */
    @Column(length = 200)
    private String source;

    @Column(nullable = false)
    private boolean active = true;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    protected KnowledgeEntry() {}

    public KnowledgeEntry(String title, String content, String keywords) {
        this(title, content, keywords, SAMPLE_SOURCE);
    }

    public KnowledgeEntry(String title, String content, String keywords, String source) {
        this.title = title;
        this.content = content;
        this.keywords = keywords == null ? "" : keywords;
        this.source = source;
    }

    public Long getId() { return id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
    public String getKeywords() { return keywords; }
    public void setKeywords(String keywords) { this.keywords = keywords == null ? "" : keywords; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public Instant getCreatedAt() { return createdAt; }

    /** Vector de significado (base64 de float32 normalizado) y el modelo que lo generó; nulos si no se ha indexado. */
    @Column(columnDefinition = "TEXT")
    private String embedding;
    @Column(length = 100)
    private String embeddingModel;

    public String getEmbedding() { return embedding; }
    public String getEmbeddingModel() { return embeddingModel; }
    public void setEmbedding(String embedding, String model) { this.embedding = embedding; this.embeddingModel = model; }
}
