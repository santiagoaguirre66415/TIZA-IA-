package com.tizaia.service;

import com.tizaia.model.AuditEvent;
import com.tizaia.repository.Repositories.AuditRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Bitácora de seguridad. Un fallo al auditar nunca debe romper la operación del usuario. */
@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger("audit");
    private final AuditRepository repo;

    public AuditService(AuditRepository repo) { this.repo = repo; }

    public void record(Long actorId, String action, String detail, String ip) {
        log.info("actor={} action={} detail={} ip={}", actorId, action, detail, ip);
        try {
            repo.save(new AuditEvent(actorId, action, detail, ip));
        } catch (RuntimeException e) {
            log.error("No se pudo guardar el evento de auditoría {}", action, e);
        }
    }
}
