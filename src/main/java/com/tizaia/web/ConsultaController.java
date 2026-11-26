package com.tizaia.web;

import com.tizaia.security.AuthUser;
import com.tizaia.security.RateLimiter;
import com.tizaia.service.ConsultaService;
import com.tizaia.service.DocumentoService;
import com.tizaia.service.Dto.*;
import jakarta.validation.Valid;
import java.time.Duration;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/** Consultas jurídicas con IA, historial, generación de documentos y exportación (RF-01 a RF-05). */
@RestController
@RequestMapping("/api")
public class ConsultaController {

    private final ConsultaService consultas;
    private final DocumentoService documentos;
    private final RateLimiter limiter;

    public ConsultaController(ConsultaService consultas, DocumentoService documentos, RateLimiter limiter) {
        this.consultas = consultas;
        this.documentos = documentos;
        this.limiter = limiter;
    }

    @PostMapping("/consultas")
    public AskResponse ask(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody AskRequest req) {
        limiter.check("ask:" + user.id(), 20, Duration.ofMinutes(1));
        return consultas.ask(user.id(), req.conversationId(), req.prompt(), req.attachmentIds());
    }

    @PostMapping("/documentos")
    public AskResponse documento(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody DocumentRequest req) {
        limiter.check("doc:" + user.id(), 5, Duration.ofMinutes(1));
        return documentos.generar(user.id(), req);
    }

    @GetMapping("/conversaciones")
    public List<ConversationSummary> list(@AuthenticationPrincipal AuthUser user) { return consultas.list(user.id()); }

    @GetMapping("/conversaciones/{id}")
    public ConversationDetail detail(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        return consultas.detail(user.id(), id);
    }

    @DeleteMapping("/conversaciones/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) { consultas.delete(user.id(), id); }

    @GetMapping("/mensajes/{id}/exportar")
    public ResponseEntity<byte[]> exportar(@AuthenticationPrincipal AuthUser user, @PathVariable Long id,
                                           @RequestParam("formato") String formato) {
        limiter.check("export:" + user.id(), 20, Duration.ofMinutes(1));
        ConsultaService.ExportFile f = consultas.export(user.id(), id, formato);
        return Requests.download(f.mime(), f.filename(), f.bytes());
    }
}
