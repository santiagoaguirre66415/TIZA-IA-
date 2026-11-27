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
}
