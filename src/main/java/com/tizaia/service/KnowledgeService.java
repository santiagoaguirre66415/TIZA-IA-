package com.tizaia.service;

import com.tizaia.model.KnowledgeEntry;
import com.tizaia.repository.Repositories.KnowledgeRepository;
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

    private record Doc(KnowledgeEntry entry, Map<String, Integer> tf, int len) {}
    private record Index(List<Doc> docs, Map<String, Integer> df, double avgLen) {}

    private final KnowledgeRepository repo;
    private final AuditService audit;
    private volatile Index index; // null = hay que reconstruirlo

    public KnowledgeService(KnowledgeRepository repo, AuditService audit) {
        this.repo = repo;
        this.audit = audit;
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
        return scored.stream().sorted(Comparator.comparingDouble(Scored::score).reversed()).limit(k).map(Scored::entry).toList();
    }

    /** Bloque de texto con los fragmentos relevantes para anteponer a la pregunta ("" si no hay ninguno). */
    public String contextFor(String text, int k) {
        List<KnowledgeEntry> hits = search(text, k);
        if (hits.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("\n\nFragmentos de la base de conocimiento jurídica (úsalos como apoyo, cítalos por su "
                + "número y fuente, y di claramente si no bastan para responder):\n");
        for (int i = 0; i < hits.size(); i++) {
            KnowledgeEntry e = hits.get(i);
            String body = e.getContent().length() > 1500 ? e.getContent().substring(0, 1500) + "…" : e.getContent();
            sb.append("[").append(i + 1).append("] ").append(e.getTitle());
            if (e.getSource() != null && !e.getSource().isBlank()) sb.append(" (").append(e.getSource()).append(")");
            sb.append(": ").append(body).append("\n");
        }
        return sb.toString();
    }

    private Index index() {
        Index i = index;
        if (i != null) return i;
        synchronized (this) {
            if (index == null) index = build(repo.findByActiveTrue());
            return index;
        }
    }

    private static Index build(List<KnowledgeEntry> entries) {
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
            docs.add(new Doc(e, tf, Math.max(1, tokens.size())));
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
        audit.record(actorId, "ADMIN_KNOWLEDGE_ADD", "id=" + e.getId() + " title=" + e.getTitle(), ip);
        return detail(e);
    }

    @Transactional
    public KnowledgeDetail update(Long actorId, Long id, KnowledgeRequest req, String ip) {
        KnowledgeEntry e = find(id);
        e.setTitle(req.title().trim());
        e.setContent(req.content().trim());
        e.setKeywords(req.keywords());
        e.setSource(clean(req.source()));
        e.setActive(req.active());
        index = null;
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
