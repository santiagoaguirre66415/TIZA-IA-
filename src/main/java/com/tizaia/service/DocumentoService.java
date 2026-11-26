package com.tizaia.service;

import com.tizaia.model.AppUser;
import com.tizaia.model.KnowledgeEntry;
import com.tizaia.service.Dto.*;
import com.tizaia.web.ApiException;
import java.util.List;
import org.springframework.stereotype.Service;

/** Generación de documentos jurídicos con RAG sobre la base de conocimiento anonimizada (RF-05). */
@Service
public class DocumentoService {

    private static final String SYSTEM = ConsultaService.SYSTEM_PROMPT + """
            En esta tarea actúas como redactor de documentos jurídicos escolares. Usa un lenguaje formal,
            estructura clara y marcadores como [NOMBRE], [DOCUMENTO] o [FECHA] en lugar de datos personales.
            """;

    private final ConsultaService consultas;
    private final KnowledgeService knowledge;

    public DocumentoService(ConsultaService consultas, KnowledgeService knowledge) {
        this.consultas = consultas;
        this.knowledge = knowledge;
    }

    public AskResponse generar(Long userId, DocumentRequest req) {
        AppUser user = consultas.requireActivePlan(userId);
        if (!user.getPlan().isRag()) {
            throw new ApiException(403, "La generación de documentos está incluida en el Plan Avanzado.");
        }
        String tipo = req.tipo().strip();
        List<KnowledgeEntry> fragments = knowledge.search(tipo + " " + req.hechos(), 4);

        StringBuilder ctx = new StringBuilder();
        for (int i = 0; i < fragments.size(); i++) {
            KnowledgeEntry k = fragments.get(i);
            ctx.append("[").append(i + 1).append("] ").append(k.getTitle())
                    .append(k.getSource() == null ? "" : " (" + k.getSource() + ")").append(": ").append(k.getContent()).append("\n");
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
}
