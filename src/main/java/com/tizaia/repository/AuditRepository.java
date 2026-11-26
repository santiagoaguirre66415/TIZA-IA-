package com.tizaia.repository;

import com.tizaia.model.AuditEvent;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AuditRepository extends JpaRepository<AuditEvent, Long> {
    List<AuditEvent> findTop100ByOrderByIdDesc();
}
