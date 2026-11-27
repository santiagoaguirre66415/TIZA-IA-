package com.tizaia.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tizaia.security.AuthUser;
import com.tizaia.security.RateLimiter;
import com.tizaia.service.ConsultaService;
import com.tizaia.service.DocumentoService;
import com.tizaia.service.Dto.*;
import jakarta.validation.Valid;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/** Consultas jurídicas con IA, historial, generación de documentos y exportación (RF-01 a RF-05). */
@RestController
@RequestMapping("/api")
public class ConsultaController {

    private static final Logger log = LoggerFactory.getLogger(ConsultaController.class);

    private final ConsultaService consultas;
    private final DocumentoService documentos;
    private final RateLimiter limiter;
    private final ObjectMapper json;

    public ConsultaController(ConsultaService consultas, DocumentoService documentos, RateLimiter limiter, ObjectMapper json) {
        this.json = json;
        this.consultas = consultas;
        this.documentos = documentos;
        this.limiter = limiter;
    }

    @PostMapping("/consultas")
    public AskResponse ask(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody AskRequest req) {
        limiter.check("ask:" + user.id(), 20, Duration.ofMinutes(1));
        return consultas.ask(user.id(), req.conversationId(), req.prompt(), req.attachmentIds());
    }

    /**
     * Igual que /consultas pero la respuesta llega por trozos (Server-Sent Events): eventos "chunk" con el texto que se va
     * generando, "done" con la respuesta final guardada y "error" si algo falla a mitad. Las comprobaciones previas (plan,
     * cupo, adjuntos) responden como HTTP normal (402, 404...) antes de abrir el flujo.
     */
    @PostMapping("/consultas/stream")
    public ResponseEntity<StreamingResponseBody> stream(@AuthenticationPrincipal AuthUser user, @Valid @RequestBody AskRequest req) {
        limiter.check("ask:" + user.id(), 20, Duration.ofMinutes(1));
        return sseResponse(consultas.begin(user.id(), req.conversationId(), req.prompt(), req.attachmentIds()));
    }

    /** Regenera la última respuesta de un caso (reemplaza a la anterior) por streaming. */
    @PostMapping("/conversaciones/{id}/regenerar/stream")
    public ResponseEntity<StreamingResponseBody> regenerateStream(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        limiter.check("ask:" + user.id(), 20, Duration.ofMinutes(1));
        return sseResponse(consultas.beginRegenerate(user.id(), id));
    }

    @PostMapping("/conversaciones/{id}/regenerar")
    public AskResponse regenerate(@AuthenticationPrincipal AuthUser user, @PathVariable Long id) {
        limiter.check("ask:" + user.id(), 20, Duration.ofMinutes(1));
        return consultas.complete(consultas.beginRegenerate(user.id(), id), null);
    }

    private ResponseEntity<StreamingResponseBody> sseResponse(ConsultaService.Ticket ticket) {
        StreamingResponseBody body = out -> {
            try {
                AskResponse done = consultas.complete(ticket, chunk -> sse(out, "chunk", Map.of("t", chunk)));
                sse(out, "done", done);
            } catch (ApiException e) {
                sseQuiet(out, "error", Map.of("error", e.getMessage(), "status", e.status()));
            } catch (RuntimeException e) {
                if (e.getCause() instanceof IOException) return; // el navegador cerró la conexión: no hay a quién avisar
                log.error("Error en el streaming de una consulta", e);
                sseQuiet(out, "error", Map.of("error", "Error interno del servidor", "status", 500));
            }
        };
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "event-stream", StandardCharsets.UTF_8))
                .header(HttpHeaders.CACHE_CONTROL, "no-cache, no-transform")
                .header("X-Accel-Buffering", "no") // que un proxy (Railway, nginx) no acumule los trozos
                .body(body);
    }

    private void sse(java.io.OutputStream out, String event, Object data) {
        try {
            out.write(("event: " + event + "\ndata: " + json.writeValueAsString(data) + "\n\n").getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e); // corta la generación si el cliente se fue
        }
    }

    /** Para avisar de un error: si el cliente ya se fue no hay a quién avisar y no debe fallar de nuevo. */
    private void sseQuiet(java.io.OutputStream out, String event, Object data) {
        try { sse(out, event, data); } catch (java.io.UncheckedIOException ignored) { /* conexión cerrada */ }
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

    @PutMapping("/conversaciones/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void rename(@AuthenticationPrincipal AuthUser user, @PathVariable Long id, @Valid @RequestBody RenameRequest req) {
        consultas.rename(user.id(), id, req.title());
    }

    @PostMapping("/mensajes/{id}/valoracion")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void rate(@AuthenticationPrincipal AuthUser user, @PathVariable Long id, @Valid @RequestBody RatingRequest req) {
        consultas.rate(user.id(), id, req.value());
    }

    @GetMapping("/mensajes/{id}/exportar")
    public ResponseEntity<byte[]> exportar(@AuthenticationPrincipal AuthUser user, @PathVariable Long id,
                                           @RequestParam("formato") String formato) {
        limiter.check("export:" + user.id(), 20, Duration.ofMinutes(1));
        ConsultaService.ExportFile f = consultas.export(user.id(), id, formato);
        return Requests.download(f.mime(), f.filename(), f.bytes());
    }
}
