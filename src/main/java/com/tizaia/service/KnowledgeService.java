package com.tizaia.service;

import com.tizaia.model.KnowledgeEntry;
import com.tizaia.repository.KnowledgeRepository;
import com.tizaia.service.Dto.*;
import com.tizaia.web.ApiException;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Administración de la base de normativa (RF-05): alta, edición, baja e importación de PDF o texto troceados en fragmentos.
 * El contenido jurídico lo carga el administrador; la aplicación no lo inventa. La búsqueda está en {@link KnowledgeSearch}
 * y el indexado por significado en {@link SemanticIndexer}.
 */
@Service
public class KnowledgeService {

    private final KnowledgeRepository repo;
    private final AuditService audit;
    private final KnowledgeSearch search;
    private final SemanticIndexer indexer;

    public KnowledgeService(KnowledgeRepository repo, AuditService audit, KnowledgeSearch search, SemanticIndexer indexer) {
        this.repo = repo;
        this.audit = audit;
        this.search = search;
        this.indexer = indexer;
    }

    @Transactional(readOnly = true)
    public List<KnowledgeView> list() {
        return repo.findAllByOrderByIdDesc().stream().map(KnowledgeService::view).toList();
    }

    @Transactional(readOnly = true)
    public KnowledgeDetail get(Long id) { return detail(find(id)); }

    @Transactional
    public KnowledgeDetail create(Long actorId, KnowledgeRequest req, String ip) {
        KnowledgeEntry e = repo.save(new KnowledgeEntry(req.title().trim(), req.content().trim(), req.keywords(), clean(req.source())));
        e.setActive(req.active());
        changed();
        audit.record(actorId, "ADMIN_KNOWLEDGE_ADD", "id=" + e.getId() + " title=" + e.getTitle(), ip);
        return detail(e);
    }

    @Transactional
    public KnowledgeDetail update(Long actorId, Long id, KnowledgeRequest req, String ip) {
        KnowledgeEntry e = find(id);
        boolean textChanged = !e.getTitle().equals(req.title().trim()) || !e.getContent().equals(req.content().trim());
        e.setTitle(req.title().trim());
        e.setContent(req.content().trim());
        e.setKeywords(req.keywords());
        e.setSource(clean(req.source()));
        e.setActive(req.active());
        if (textChanged) e.setEmbedding(null, null); // el texto cambió: el vector se vuelve a calcular
        changed();
        audit.record(actorId, "ADMIN_KNOWLEDGE_EDIT", "id=" + id, ip);
        return detail(e);
    }

    @Transactional
    public void delete(Long actorId, Long id, String ip) {
        repo.delete(find(id));
        search.invalidate();
        audit.record(actorId, "ADMIN_KNOWLEDGE_DELETE", "id=" + id, ip);
    }

    /** Importa un PDF o un archivo de texto: lo trocea en fragmentos de ~1.200 caracteres y los guarda activos. */
    @Transactional
    public int importFile(Long actorId, byte[] data, String title, String source, String ip) {
        if (data == null || data.length == 0) throw new ApiException(400, "El archivo está vacío");
        List<String> chunks = KnowledgeText.chunk(KnowledgeText.extractText(data));
        if (chunks.isEmpty()) throw new ApiException(400, "No se encontró texto en el archivo");
        if (chunks.size() > KnowledgeText.MAX_CHUNKS) {
            throw new ApiException(400, "El documento es demasiado largo (máximo " + KnowledgeText.MAX_CHUNKS + " fragmentos). Divídelo.");
        }
        String base = title.trim();
        for (int i = 0; i < chunks.size(); i++) {
            String t = chunks.size() == 1 ? base : base + " (parte " + (i + 1) + " de " + chunks.size() + ")";
            repo.save(new KnowledgeEntry(t.length() > 200 ? t.substring(0, 200) : t, chunks.get(i), "", clean(source)));
        }
        changed();
        audit.record(actorId, "ADMIN_KNOWLEDGE_IMPORT", "title=" + base + " fragmentos=" + chunks.size(), ip);
        return chunks.size();
    }

    /** La normativa cambió: se reconstruye el índice de búsqueda y se calculan los vectores que falten. */
    private void changed() {
        search.invalidate();
        indexer.scheduleReindex();
    }

    private KnowledgeEntry find(Long id) {
        return repo.findById(id).orElseThrow(() -> new ApiException(404, "Fragmento no encontrado"));
    }

    private static String clean(String s) { return s == null || s.isBlank() ? null : s.trim(); }

    private static KnowledgeView view(KnowledgeEntry e) {
        return new KnowledgeView(e.getId(), e.getTitle(), e.getSource(), e.isActive(), e.getContent().length(), e.getCreatedAt());
    }

    private static KnowledgeDetail detail(KnowledgeEntry e) {
        return new KnowledgeDetail(e.getId(), e.getTitle(), e.getSource(), e.getKeywords(), e.getContent(), e.isActive());
    }
}