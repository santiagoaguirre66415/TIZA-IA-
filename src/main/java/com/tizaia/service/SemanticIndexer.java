package com.tizaia.service;

import com.tizaia.ai.EmbeddingClient;
import com.tizaia.model.KnowledgeEntry;
import com.tizaia.repository.KnowledgeRepository;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Calcula y guarda el vector de significado de cada fragmento de normativa (búsqueda semántica opcional). Solo trabaja si
 * hay un {@link EmbeddingClient} (con {@code tiza.rag.embeddings=true}).
 */
@Service
public class SemanticIndexer {

    public record IndexStatus(boolean enabled, String model, long indexed, long total, boolean running) {}

    private final KnowledgeRepository repo;
    private final ObjectProvider<EmbeddingClient> embeddings;
    private final KnowledgeSearch search;
    private final AtomicBoolean indexing = new AtomicBoolean();
    private final AtomicBoolean again = new AtomicBoolean();

    public SemanticIndexer(KnowledgeRepository repo, ObjectProvider<EmbeddingClient> embeddings, KnowledgeSearch search) {
        this.repo = repo;
        this.embeddings = embeddings;
        this.search = search;
    }

    /** Cuántos fragmentos ya tienen vector del modelo actual. Cuenta en la base, sin cargar los textos. */
    public IndexStatus indexStatus() {
        EmbeddingClient ec = embeddings.getIfAvailable();
        if (ec == null) return new IndexStatus(false, null, 0, repo.count(), false);
        return new IndexStatus(true, ec.model(), repo.countByEmbeddingIsNotNullAndEmbeddingModel(ec.model()), repo.count(), indexing.get());
    }

    /**
     * Calcula el vector de los fragmentos que no lo tienen (o lo tienen de otro modelo). Una sola ejecución a la vez; si se pide
     * otra mientras corre (por ejemplo al importar varios archivos seguidos), la ejecución en curso repite la pasada al terminar.
     */
    public int reindexNow() {
        EmbeddingClient ec = embeddings.getIfAvailable();
        if (ec == null) return 0;
        if (!indexing.compareAndSet(false, true)) { again.set(true); return 0; }
        int done = 0;
        try {
            do {
                again.set(false);
                for (KnowledgeEntry e : repo.findPendingEmbedding(ec.model())) {
                    String text = e.getTitle() + "\n" + (e.getContent().length() > 2000 ? e.getContent().substring(0, 2000) : e.getContent());
                    try {
                        e.setEmbedding(KnowledgeText.encodeVector(ec.embed(text)), ec.model());
                        repo.save(e);
                        done++;
                    } catch (RuntimeException ex) { /* se reintenta en la próxima indexación */ }
                }
                search.invalidate();
            } while (again.get());
        } finally { indexing.set(false); }
        return done;
    }

    /** Lanza el indexado en segundo plano, después de que la transacción actual termine de guardar. */
    public void scheduleReindex() {
        if (embeddings.getIfAvailable() == null) return;
        Runnable job = () -> new Thread(this::reindexNow, "reindex-knowledge").start();
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { job.run(); }
            });
        } else job.run();
    }
}