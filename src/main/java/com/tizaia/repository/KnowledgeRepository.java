package com.tizaia.repository;

import com.tizaia.model.KnowledgeEntry;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/** Fragmentos de normativa (RAG). */
public interface KnowledgeRepository extends JpaRepository<KnowledgeEntry, Long> {
    List<KnowledgeEntry> findByActiveTrue();
    List<KnowledgeEntry> findAllByOrderByIdDesc();

    long countByActiveTrue();

    @org.springframework.data.jpa.repository.Query("select max(k.createdAt) from KnowledgeEntry k where k.active = true")
    java.time.Instant lastActiveCreatedAt();

    long countByEmbeddingIsNotNullAndEmbeddingModel(String embeddingModel);

    /** Fragmentos sin vector o con un vector de otro modelo (hay que calcularlos de nuevo). */
    @org.springframework.data.jpa.repository.Query("select k from KnowledgeEntry k where k.embedding is null or k.embeddingModel is null or k.embeddingModel <> :model")
    java.util.List<com.tizaia.model.KnowledgeEntry> findPendingEmbedding(String model);
}
