package com.tizaia.repository;

import com.tizaia.model.KnowledgeEntry;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface KnowledgeRepository extends JpaRepository<KnowledgeEntry, Long> {
    List<KnowledgeEntry> findByActiveTrue();
    List<KnowledgeEntry> findAllByOrderByIdDesc();
}
