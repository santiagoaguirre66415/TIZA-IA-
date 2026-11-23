package com.tizaia.model;

import jakarta.persistence.*;

/** Fragmento de la base de conocimiento jurídica anonimizada usada por el motor RAG (RF-05). */
@Entity
@Table(name = "knowledge_entries")
public class KnowledgeEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String content;

    /** Palabras clave separadas por coma, en minúsculas y sin tildes. */
    @Column(nullable = false, length = 500)
    private String keywords;

    protected KnowledgeEntry() {}

    public KnowledgeEntry(String title, String content, String keywords) {
        this.title = title;
        this.content = content;
        this.keywords = keywords;
    }

    public String getTitle() { return title; }
    public String getContent() { return content; }
    public String getKeywords() { return keywords; }
}
