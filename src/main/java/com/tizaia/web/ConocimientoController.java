package com.tizaia.web;

import static com.tizaia.web.Requests.ip;

import com.tizaia.security.AuthUser;
import com.tizaia.service.Dto.*;
import com.tizaia.service.KnowledgeService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/** Base de conocimiento jurídica (RAG) que administra el ADMIN (RF-05). */
@RestController
@RequestMapping("/api/admin/conocimiento")
public class ConocimientoController {

    private final KnowledgeService knowledge;
    private final com.tizaia.service.SemanticIndexer indexer;

    public ConocimientoController(KnowledgeService knowledge, com.tizaia.service.SemanticIndexer indexer) {
        this.knowledge = knowledge;
        this.indexer = indexer;
    }

    @GetMapping
    public List<KnowledgeView> listar() { return knowledge.list(); }

    /** Estado de la búsqueda por significado (cuántos fragmentos ya tienen vector). */
    @GetMapping("/indexado")
    public com.tizaia.service.SemanticIndexer.IndexStatus indexado() { return indexer.indexStatus(); }

    /** Calcula en segundo plano el vector de los fragmentos pendientes. */
    @PostMapping("/indexar")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void indexar() { new Thread(indexer::reindexNow, "reindex-knowledge").start(); }

    @GetMapping("/{id}")
    public KnowledgeDetail detalle(@PathVariable Long id) { return knowledge.get(id); }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public KnowledgeDetail nuevo(@AuthenticationPrincipal AuthUser actor, @Valid @RequestBody KnowledgeRequest req,
                                 HttpServletRequest http) {
        return knowledge.create(actor.id(), req, ip(http));
    }

    @PutMapping("/{id}")
    public KnowledgeDetail editar(@AuthenticationPrincipal AuthUser actor, @PathVariable Long id,
                                  @Valid @RequestBody KnowledgeRequest req, HttpServletRequest http) {
        return knowledge.update(actor.id(), id, req, ip(http));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void borrar(@AuthenticationPrincipal AuthUser actor, @PathVariable Long id, HttpServletRequest http) {
        knowledge.delete(actor.id(), id, ip(http));
    }

    /** Importa un PDF o texto y lo trocea en fragmentos de la base de conocimiento. */
    @PostMapping(value = "/importar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Integer> importar(@AuthenticationPrincipal AuthUser actor,
                                         @RequestParam("file") MultipartFile file,
                                         @RequestParam("title") String title,
                                         @RequestParam(value = "source", required = false) String source,
                                         HttpServletRequest http) throws IOException {
        if (title == null || title.isBlank() || title.length() > 150) throw new ApiException(400, "Indica un título (máx. 150 caracteres)");
        return Map.of("created", knowledge.importFile(actor.id(), file.getBytes(), title, source, ip(http)));
    }
}
