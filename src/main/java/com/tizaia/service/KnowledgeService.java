package com.tizaia.service;

import com.tizaia.model.KnowledgeEntry;
import com.tizaia.repository.KnowledgeRepository;
import com.tizaia.service.Dto.*;
import com.tizaia.web.ApiException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Base de conocimiento jurídica (RAG, RF-05). Recuperación con BM25 sobre título, fuente, palabras clave y contenido
 * (sin depender de palabras clave escritas a mano), y administración: alta, edición, baja e importación de PDF o texto
 * troceados en fragmentos. El contenido jurídico lo carga el administrador; la aplicación no lo inventa.
 */
@Service
public class KnowledgeService {

    private static final double K1 = 1.5;
    private static final double B = 0.75;
    private static final int CHUNK_SIZE = 1200;
    private static final int CHUNK_OVERLAP = 150;
    private static final int MAX_CHUNKS = 300;
    private static final Set<String> STOP = Set.of("de", "la", "el", "en", "y", "a", "los", "las", "del", "se", "que", "por",
            "un", "una", "con", "para", "al", "lo", "es", "su", "sus", "como", "mas", "pero", "sin", "sobre", "este", "esta",
            "son", "ser", "han", "hay", "debe", "puede", "cual", "cuales", "entre", "desde", "hasta", "muy", "tambien");

    private record Doc(KnowledgeEntry entry, Map<String, Integer> tf, int len, float[] vec) {}
    private record Index(List<Doc> docs, Map<String, Integer> df, double avgLen) {}

    private final KnowledgeRepository repo;
    private final AuditService audit;
    private final org.springframework.beans.factory.ObjectProvider<com.tizaia.ai.EmbeddingClient> embeddings;
    private final double minSimilarity;
    private volatile Index index; // null = hay que reconstruirlo
    private final java.util.concurrent.atomic.AtomicBoolean indexing = new java.util.concurrent.atomic.AtomicBoolean();
    private final java.util.concurrent.atomic.AtomicBoolean again = new java.util.concurrent.atomic.AtomicBoolean();

    public KnowledgeService(KnowledgeRepository repo, AuditService audit,
                            org.springframework.beans.factory.ObjectProvider<com.tizaia.ai.EmbeddingClient> embeddings,
                            @org.springframework.beans.factory.annotation.Value("${tiza.rag.min-similarity:0.55}") double minSimilarity) {
        this.repo = repo;
        this.audit = audit;
        this.embeddings = embeddings;
        this.minSimilarity = minSimilarity;
    }

    // ---------- Recuperación ----------

    /** Los {@code k} fragmentos más relevantes para el texto, de mejor a peor (solo los que tienen alguna coincidencia). */
    public List<KnowledgeEntry> search(String query, int k) {
        Index idx = index();
        if (idx.docs().isEmpty()) return List.of();
        Set<String> terms = new HashSet<>(tokenize(query));
        int n = idx.docs().size();
        record Scored(KnowledgeEntry entry, double score) {}
        List<Scored> scored = new ArrayList<>();
        for (Doc d : idx.docs()) {
            double score = 0;
            for (String t : terms) {
                int tf = d.tf().getOrDefault(t, 0);
                if (tf == 0) continue;
                int df = idx.df().getOrDefault(t, 0);
                double idf = Math.log(1 + (n - df + 0.5) / (df + 0.5));
                score += idf * (tf * (K1 + 1)) / (tf + K1 * (1 - B + B * d.len() / idx.avgLen()));
            }
            if (score > 0) scored.add(new Scored(d.entry(), score));
        }
        List<Scored> byBm25 = scored.stream().sorted(Comparator.comparingDouble(Scored::score).reversed()).toList();
        List<KnowledgeEntry> semantic = fuseWithSemantic(idx, query, byBm25.stream().map(Scored::entry).toList(), k);
        if (semantic != null) return semantic;
        return byBm25.stream().limit(k).map(Scored::entry).toList();
    }

    /**
     * Búsqueda por significado (opcional): se combina el orden de BM25 con el de similitud de significado mediante "reciprocal
     * rank fusion", que no depende de la escala de cada puntaje. Devuelve null si no hay embeddings o fallan, y entonces se usa
     * solo BM25. El texto de la consulta se enmascara igual que al enviarse al chat.
     */
    private List<KnowledgeEntry> fuseWithSemantic(Index idx, String query, List<KnowledgeEntry> bm25, int k) {
        com.tizaia.ai.EmbeddingClient ec = embeddings.getIfAvailable();
        if (ec == null || idx.docs().stream().noneMatch(d -> d.vec() != null)) return null;
        float[] q;
        try { q = ec.embed(com.tizaia.ai.Anonymizer.mask(query)); }
        catch (RuntimeException e) { return null; }
        record Sim(Doc doc, double cos) {}
        List<Sim> sims = new ArrayList<>();
        for (Doc d : idx.docs()) {
            if (d.vec() == null || d.vec().length != q.length) continue;
            double dot = 0;
            for (int i = 0; i < q.length; i++) dot += (double) q[i] * d.vec()[i];
            if (dot >= minSimilarity) sims.add(new Sim(d, dot));
        }
        sims.sort(Comparator.comparingDouble(Sim::cos).reversed());
        Map<Long, Double> score = new HashMap<>();
        Map<Long, KnowledgeEntry> byId = new HashMap<>();
        for (int i = 0; i < bm25.size(); i++) { KnowledgeEntry e = bm25.get(i); byId.put(e.getId(), e); score.merge(e.getId(), 1.0 / (60 + i + 1), Double::sum); }
        for (int i = 0; i < sims.size(); i++) { KnowledgeEntry e = sims.get(i).doc().entry(); byId.put(e.getId(), e); score.merge(e.getId(), 1.0 / (60 + i + 1), Double::sum); }
        return score.entrySet().stream().sorted(Map.Entry.<Long, Double>comparingByValue().reversed()).limit(k).map(en -> byId.get(en.getKey())).toList();
    }

    // ---------- Indexado semántico ----------

    public record IndexStatus(boolean enabled, String model, long indexed, long total, boolean running) {}

    public IndexStatus indexStatus() {
        com.tizaia.ai.EmbeddingClient ec = embeddings.getIfAvailable();
        List<KnowledgeEntry> all = repo.findAll();
        String model = ec == null ? null : ec.model();
        long done = ec == null ? 0 : all.stream().filter(e -> e.getEmbedding() != null && model.equals(e.getEmbeddingModel())).count();
        return new IndexStatus(ec != null, model, done, all.size(), indexing.get());
    }

    /**
     * Calcula el vector de los fragmentos que no lo tienen (o lo tienen de otro modelo). Una sola ejecución a la vez; si se pide
     * otra mientras corre (por ejemplo al importar varios archivos seguidos), la ejecución en curso repite la pasada al terminar.
     */
    public int reindexNow() {
        com.tizaia.ai.EmbeddingClient ec = embeddings.getIfAvailable();
        if (ec == null) return 0;
        if (!indexing.compareAndSet(false, true)) { again.set(true); return 0; }
        int done = 0;
        try {
            do {
                again.set(false);
                for (KnowledgeEntry e : repo.findAll()) {
                    if (e.getEmbedding() != null && ec.model().equals(e.getEmbeddingModel())) continue;
                    String text = e.getTitle() + "\n" + (e.getContent().length() > 2000 ? e.getContent().substring(0, 2000) : e.getContent());
                    try {
                        e.setEmbedding(encode(ec.embed(text)), ec.model());
                        repo.save(e);
                        done++;
                    } catch (RuntimeException ex) { /* se reintenta en la próxima indexación */ }
                }
                index = null;
            } while (again.get());
        } finally { indexing.set(false); }
        return done;
    }
    /** Lanza el indexado en segundo plano, después de que la transacción actual termine de guardar. */
    private void scheduleReindex() {
        if (embeddings.getIfAvailable() == null) return;
        Runnable job = () -> new Thread(this::reindexNow, "reindex-knowledge").start();
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override public void afterCommit() { job.run(); }
                    });
        } else job.run();
    }

    private static String encode(float[] v) {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(v.length * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (float f : v) b.putFloat(f);
        return java.util.Base64.getEncoder().encodeToString(b.array());
    }

    private static float[] decode(String s) {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(java.util.Base64.getDecoder().decode(s)).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        float[] v = new float[b.remaining() / 4];
        for (int i = 0; i < v.length; i++) v[i] = b.getFloat();
        return v;
    }

    /** Bloque de texto con los fragmentos relevantes para anteponer a la pregunta ("" si no hay ninguno). */
    public String contextFor(String text, int k) { return contextWithSources(text, k).text(); }

    /** Contexto para la IA y la lista de fuentes que se muestra al usuario ("Título (fuente)"). */
    public record Context(String text, List<String> sources) {
        public static final Context EMPTY = new Context("", List.of());
    }

    public Context contextWithSources(String text, int k) {
        List<KnowledgeEntry> hits = search(text, k);
        if (hits.isEmpty()) return Context.EMPTY;
        StringBuilder sb = new StringBuilder("\n\nFragmentos de la base de conocimiento jurídica (úsalos como apoyo, cítalos por su "
                + "número y fuente, y di claramente si no bastan para responder):\n");
        for (int i = 0; i < hits.size(); i++) {
            KnowledgeEntry e = hits.get(i);
            String body = e.getContent().length() > 1500 ? e.getContent().substring(0, 1500) + "…" : e.getContent();
            sb.append("[").append(i + 1).append("] ").append(e.getTitle());
            if (e.getSource() != null && !e.getSource().isBlank()) sb.append(" (").append(e.getSource()).append(")");
            sb.append(": ").append(body).append("\n");
        }
        List<String> sources = hits.stream().map(e -> e.getTitle()
                + (e.getSource() == null || e.getSource().isBlank() ? "" : " (" + e.getSource() + ")")).toList();
        return new Context(sb.toString(), sources);
    }

    private Index index() {
        Index i = index;
        if (i != null) return i;
        synchronized (this) {
            if (index == null) {
                com.tizaia.ai.EmbeddingClient ec = embeddings.getIfAvailable();
                index = build(repo.findByActiveTrue(), ec == null ? null : ec.model());
            }
            return index;
        }
    }

    private static Index build(List<KnowledgeEntry> entries, String embeddingModel) {
        List<Doc> docs = new ArrayList<>();
        Map<String, Integer> df = new HashMap<>();
        long total = 0;
        for (KnowledgeEntry e : entries) {
            // El título cuenta doble: una coincidencia en el título pesa más que una en el cuerpo.
            List<String> tokens = new ArrayList<>(tokenize(e.getTitle() + " " + e.getTitle() + " "
                    + (e.getSource() == null ? "" : e.getSource()) + " " + e.getKeywords().replace(',', ' ') + " " + e.getContent()));
            Map<String, Integer> tf = new HashMap<>();
            for (String t : tokens) tf.merge(t, 1, Integer::sum);
            tf.keySet().forEach(t -> df.merge(t, 1, Integer::sum));
            float[] vec = null;
            if (embeddingModel != null && e.getEmbedding() != null && embeddingModel.equals(e.getEmbeddingModel())) {
                try { vec = decode(e.getEmbedding()); } catch (RuntimeException ex) { vec = null; }
            }
            docs.add(new Doc(e, tf, Math.max(1, tokens.size()), vec));
            total += tokens.size();
        }
        return new Index(docs, df, docs.isEmpty() ? 1 : Math.max(1.0, (double) total / docs.size()));
    }

    /** Minúsculas, sin tildes, sin palabras vacías y con plurales simples unificados ("normas" = "norma"). */
    public static List<String> tokenize(String text) {
        String s = Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        List<String> out = new ArrayList<>();
        for (String w : s.split("[^a-z0-9ñ]+")) {
            if (w.length() < 3 || STOP.contains(w)) continue;
            if (w.length() > 4 && w.endsWith("es")) w = w.substring(0, w.length() - 2);
            else if (w.length() > 3 && w.endsWith("s")) w = w.substring(0, w.length() - 1);
            out.add(w);
        }
        return out;
    }

    // ---------- Administración ----------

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
        index = null;
        scheduleReindex();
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
        index = null;
        scheduleReindex();
        audit.record(actorId, "ADMIN_KNOWLEDGE_EDIT", "id=" + id, ip);
        return detail(e);
    }

    @Transactional
    public void delete(Long actorId, Long id, String ip) {
        repo.delete(find(id));
        index = null;
        audit.record(actorId, "ADMIN_KNOWLEDGE_DELETE", "id=" + id, ip);
    }

    /** Importa un PDF o un archivo de texto: lo trocea en fragmentos de ~1.200 caracteres y los guarda activos. */
    @Transactional
    public int importFile(Long actorId, byte[] data, String title, String source, String ip) {
        if (data == null || data.length == 0) throw new ApiException(400, "El archivo está vacío");
        String text = extractText(data);
        List<String> chunks = chunk(text);
        if (chunks.isEmpty()) throw new ApiException(400, "No se encontró texto en el archivo");
        if (chunks.size() > MAX_CHUNKS) throw new ApiException(400, "El documento es demasiado largo (máximo " + MAX_CHUNKS + " fragmentos). Divídelo.");
        String base = title.trim();
        for (int i = 0; i < chunks.size(); i++) {
            String t = chunks.size() == 1 ? base : base + " (parte " + (i + 1) + " de " + chunks.size() + ")";
            repo.save(new KnowledgeEntry(t.length() > 200 ? t.substring(0, 200) : t, chunks.get(i), "", clean(source)));
        }
        index = null;
        scheduleReindex();
        audit.record(actorId, "ADMIN_KNOWLEDGE_IMPORT", "title=" + base + " fragmentos=" + chunks.size(), ip);
        return chunks.size();
    }

    private static String extractText(byte[] data) {
        if (AttachmentService.detectMime(data) != null && !"application/pdf".equals(AttachmentService.detectMime(data))) {
            throw new ApiException(400, "Sube un PDF o un archivo de texto (.txt, .md)");
        }
        if ("application/pdf".equals(AttachmentService.detectMime(data))) {
            try (PDDocument doc = Loader.loadPDF(data)) {
                if (doc.isEncrypted()) throw new ApiException(400, "El PDF está protegido con contraseña");
                PDFTextStripper stripper = new PDFTextStripper();
                stripper.setEndPage(400);
                return stripper.getText(doc);
            } catch (ApiException e) {
                throw e;
            } catch (Exception e) {
                throw new ApiException(400, "El PDF está dañado o no se pudo leer");
            }
        }
        try { // texto: debe ser UTF-8 válido y sin bytes nulos (un binario no es texto)
            String s = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(data)).toString();
            if (s.indexOf('\0') >= 0) throw new ApiException(400, "Sube un PDF o un archivo de texto (.txt, .md)");
            return s;
        } catch (CharacterCodingException e) {
            throw new ApiException(400, "El archivo de texto debe estar en UTF-8");
        }
    }

    /** Parte el texto en fragmentos de ~1.200 caracteres respetando párrafos, con un pequeño solape de contexto. */
    public static List<String> chunk(String text) {
        String clean = text.replace("\r", "").replaceAll("[ \\t]+", " ").replaceAll("\\n{3,}", "\n\n").strip();
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String para : clean.split("\\n\\s*\\n")) {
            String p = para.strip();
            if (p.isEmpty()) continue;
            while (p.length() > CHUNK_SIZE) { // un párrafo gigante se corta en el último espacio antes del límite
                int cut = p.lastIndexOf(' ', CHUNK_SIZE);
                if (cut < CHUNK_SIZE / 2) cut = CHUNK_SIZE;
                flushIfNeeded(out, cur, p.substring(0, cut));
                p = p.substring(cut).strip();
            }
            flushIfNeeded(out, cur, p);
        }
        if (cur.length() > 0) out.add(cur.toString().strip());
        return out;
    }

    private static void flushIfNeeded(List<String> out, StringBuilder cur, String piece) {
        if (cur.length() > 0 && cur.length() + piece.length() + 2 > CHUNK_SIZE) {
            String done = cur.toString().strip();
            out.add(done);
            String tail = done.length() > CHUNK_OVERLAP ? done.substring(done.length() - CHUNK_OVERLAP) : done;
            int sp = tail.indexOf(' ');
            cur.setLength(0);
            cur.append(sp > 0 ? tail.substring(sp + 1) : tail).append("\n\n");
        }
        if (cur.length() > 0 && !cur.toString().endsWith("\n\n")) cur.append("\n\n");
        cur.append(piece);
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
