package com.tizaia.web;

import com.tizaia.repository.KnowledgeRepository;
import java.time.Instant;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Estado de la base de normativa (para que el usuario sepa con qué se apoya la IA y qué tan reciente es). */
@RestController
@RequestMapping("/api/normativa")
public class NormativaController {

    public record Estado(long fragmentos, Instant actualizadoEn) {}

    private final KnowledgeRepository knowledge;

    public NormativaController(KnowledgeRepository knowledge) { this.knowledge = knowledge; }

    @GetMapping("/estado")
    public Estado estado() { return new Estado(knowledge.countByActiveTrue(), knowledge.lastActiveCreatedAt()); }
}