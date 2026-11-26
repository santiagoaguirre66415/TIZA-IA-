package com.tizaia.service;

import com.tizaia.model.AppUser;
import com.tizaia.model.KnowledgeEntry;
import com.tizaia.repository.Repositories.KnowledgeRepository;
import com.tizaia.service.Dto.*;
import com.tizaia.web.ApiException;
import java.text.Normalizer;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Service;

/** Generación de documentos jurídicos con RAG sobre la base de conocimiento anonimizada (RF-05). */
@Service
public class DocumentoService {

    private static final String SYSTEM = ConsultaService.SYSTEM_PROMPT + """
            En esta tarea actúas como redactor de documentos jurídicos escolares. Usa un lenguaje formal,
            estructura clara y marcadores como [NOMBRE], [DOCUMENTO] o [FECHA] en lugar de datos personales.
            """;

    private final ConsultaService consultas;
    private final KnowledgeRepository knowledge;

    public DocumentoService(ConsultaService consultas, KnowledgeRepository knowledge) {
        this.consultas = consultas;
        this.knowledge = knowledge;
    }

    public AskResponse generar(Long userId, DocumentRequest req) {
        AppUser user = consultas.requireActivePlan(userId);
        if (!user.getPlan().isRag()) {
            throw new ApiException(403, "La generación de documentos está incluida en el Plan Avanzado.");
        }
        String tipo = req.tipo().strip();
        List<KnowledgeEntry> fragments = retrieve(tipo + " " + req.hechos());

        StringBuilder ctx = new StringBuilder();
        for (int i = 0; i < fragments.size(); i++) {
            KnowledgeEntry k = fragments.get(i);
            ctx.append("[").append(i + 1).append("] ").append(k.getTitle()).append(": ").append(k.getContent()).append("\n");
        }
        String effective = "Redacta el siguiente documento jurídico: " + tipo + ".\n\n"
                + "Hechos del caso (anonimizados):\n" + req.hechos() + "\n\n"
                + "Fragmentos de la base de conocimiento disponibles:\n" + (ctx.isEmpty() ? "(ninguno)\n" : ctx)
                + "\nEstructura el documento con encabezado, considerandos, parte resolutiva y cierre. "
                + "Cita solo normas presentes en los fragmentos o que conozcas con certeza, y finaliza "
                + "recomendando su revisión por un abogado antes de firmarlo.";
        String stored = "Documento solicitado: " + tipo + "\n\nHechos: " + req.hechos();
        return consultas.askWith(userId, null, stored, effective, SYSTEM, ConsultaService.titleFrom("Documento: " + tipo));
    }

    /** Recuperación por palabras clave: los fragmentos con más coincidencias, máximo 4. */
    List<KnowledgeEntry> retrieve(String text) {
        String haystack = normalize(text);
        return knowledge.findAll().stream()
                .map(k -> new Scored(k, score(k, haystack)))
                .filter(s -> s.score > 0)
                .sorted(Comparator.comparingInt((Scored s) -> s.score).reversed())
                .limit(4)
                .map(s -> s.entry)
                .toList();
    }

    private static int score(KnowledgeEntry k, String haystack) {
        int hits = 0;
        for (String kw : k.getKeywords().split(",")) {
            String w = kw.strip();
            if (!w.isEmpty() && haystack.contains(w)) hits++;
        }
        return hits;
    }

    private static String normalize(String s) {
        return Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{M}", "");
    }

    private record Scored(KnowledgeEntry entry, int score) {}
}
