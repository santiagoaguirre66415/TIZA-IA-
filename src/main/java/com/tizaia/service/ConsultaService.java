package com.tizaia.service;

import com.tizaia.ai.Anonymizer;
import com.tizaia.ai.AiClient;
import com.tizaia.ai.GeminiClient.Turn;
import com.tizaia.model.AppUser;
import com.tizaia.model.Conversation;
import com.tizaia.model.Message;
import com.tizaia.model.Message.Author;
import com.tizaia.repository.ConversationRepository;
import com.tizaia.repository.MessageRepository;
import com.tizaia.repository.UserRepository;
import com.tizaia.security.CryptoService;
import com.tizaia.service.Dto.*;
import com.tizaia.web.ApiException;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Núcleo de consultas jurídicas: contexto por caso (RF-03), historial (RF-04) y cifrado (RF-14/15). */
@Service
public class ConsultaService {

    static final String SYSTEM_PROMPT = """
            Eres Tiza IA, un asesor jurídico educativo para rectores y directivos docentes de Colombia.
            Responde siempre en español, con claridad y de forma práctica, citando las normas colombianas
            pertinentes cuando apliquen. No inventes normas, artículos ni sentencias: si no estás seguro, dilo.
            Si falta información para orientar bien el caso, formula preguntas breves.
            Recuerda que tu respuesta es orientación general y no reemplaza la asesoría de un abogado.
            Trata con especial cuidado y confidencialidad cualquier información sobre menores de edad.
            Cuando el caso lo permita, estructura la respuesta con estos títulos en Markdown: "## Resumen" (2 o 3 líneas),
            "## Normas aplicables", "## Pasos recomendados" (lista numerada) y "## Riesgos o errores comunes". Omite los que no apliquen.
            """;

    private static final int MAX_CONTEXT_MESSAGES = 20;

    private final UserRepository users;
    private final ConversationRepository conversations;
    private final MessageRepository messages;
    private final CryptoService crypto;
    private final AiClient gemini;
    private final TransactionTemplate tx;
    private final AttachmentService attachments;
    private final KnowledgeService knowledge;
    private final DocumentExporter exporter;

    public ConsultaService(UserRepository users, ConversationRepository conversations, MessageRepository messages,
                           CryptoService crypto, AiClient gemini, PlatformTransactionManager tm,
                           AttachmentService attachments, KnowledgeService knowledge, DocumentExporter exporter) {
        this.exporter = exporter;
        this.knowledge = knowledge;
        this.attachments = attachments;
        this.users = users;
        this.conversations = conversations;
        this.messages = messages;
        this.crypto = crypto;
        this.gemini = gemini;
        this.tx = new TransactionTemplate(tm);
    }

    /**
     * Una consulta ya comprobada y con su consulta del cupo reservada, lista para generarse. Separar "comprobar y reservar"
     * de "generar" permite responder 402/404/400 como HTTP normal antes de abrir un flujo (streaming).
     */
    public record Ticket(AppUser user, Long userId, Long conversationId, String stored, String effective, String system,
                         String title, List<Long> attachmentIds, List<String> sources, boolean regenerate) {
        public Ticket(AppUser user, Long userId, Long conversationId, String stored, String effective, String system,
                      String title, List<Long> attachmentIds, List<String> sources) {
            this(user, userId, conversationId, stored, effective, system, title, attachmentIds, sources, false);
        }
        public Ticket(AppUser user, Long userId, Long conversationId, String stored, String effective, String system,
                      String title, List<Long> attachmentIds) {
            this(user, userId, conversationId, stored, effective, system, title, attachmentIds, List.of(), false);
        }
    }

    public AskResponse ask(Long userId, Long conversationId, String prompt, List<Long> attachmentIds) {
        return complete(begin(userId, conversationId, prompt, attachmentIds), null);
    }

    /** Comprueba el plan, prepara adjuntos y RAG y reserva 1 consulta del cupo. */
    public Ticket begin(Long userId, Long conversationId, String prompt, List<Long> attachmentIds) {
        AppUser user = requireActivePlan(userId);
        // El texto de los PDF adjuntos viaja a la IA junto con la pregunta; lo guardado (y visible) es solo la pregunta.
        AttachmentService.Prepared prep = attachments.prepare(userId, attachmentIds);
        // El Plan Avanzado consulta además la base de conocimiento jurídica (RAG).
        KnowledgeService.Context rag = user.getPlan().isRag() ? knowledge.contextWithSources(prompt, 3) : KnowledgeService.Context.EMPTY;
        return beginWith(userId, conversationId, prompt, prompt + prep.context() + rag.text(), SYSTEM_PROMPT, titleFrom(prompt), prep.ids(),
                rag.sources());
    }

    AskResponse askWith(Long userId, Long conversationId, String storedPrompt, String effectivePrompt,
                        String system, String newTitle) {
        return complete(beginWith(userId, conversationId, storedPrompt, effectivePrompt, system, newTitle, List.of()), null);
    }

    /**
     * @param storedPrompt    lo que se guarda (cifrado) y ve el usuario en su historial
     * @param effectivePrompt lo que realmente se envía a la IA (puede incluir contexto RAG o texto de adjuntos)
     */
    Ticket beginWith(Long userId, Long conversationId, String storedPrompt, String effectivePrompt,
                     String system, String newTitle, List<Long> attachmentIds) {
        return beginWith(userId, conversationId, storedPrompt, effectivePrompt, system, newTitle, attachmentIds, List.of());
    }

    Ticket beginWith(Long userId, Long conversationId, String storedPrompt, String effectivePrompt,
                     String system, String newTitle, List<Long> attachmentIds, List<String> sources) {
        AppUser user = requireActivePlan(userId);
        // Se reserva 1 consulta del cupo antes de llamar a la IA (atómico: peticiones simultáneas no lo superan).
        int quota = user.getPlan().getQuota();
        if (users.reserveQuery(userId, quota) == 0) {
            throw new ApiException(402, "Alcanzaste el límite de " + quota + " consultas de tu plan este periodo. "
                    + "Renueva tu plan para seguir consultando.");
        }
        return new Ticket(user, userId, conversationId, storedPrompt, effectivePrompt, system, newTitle, attachmentIds, sources);
    }

    /**
     * Genera la respuesta y la guarda. Con {@code sink} la respuesta llega por trozos (streaming); sin él, de una vez.
     * Si algo falla se devuelve la consulta al cupo: una respuesta que no se entregó no se cobra.
     */
    public AskResponse complete(Ticket t, java.util.function.Consumer<String> sink) {
        try {
            return answer(t.user(), t.userId(), t.conversationId(), t.stored(), t.effective(), t.system(), t.title(),
                    t.attachmentIds(), sink, t.sources(), t.regenerate());
        } catch (RuntimeException e) {
            users.refundQuery(t.userId());
            throw e;
        }
    }
    private AskResponse answer(AppUser user, Long userId, Long conversationId, String storedPrompt,
                               String effectivePrompt, String system, String newTitle, List<Long> attachmentIds,
                               java.util.function.Consumer<String> sink, List<String> sources, boolean regenerate) {
        List<Turn> turns = new ArrayList<>();
        if (conversationId != null) {
            Conversation conv = conversations.findByIdAndOwnerId(conversationId, userId)
                    .orElseThrow(() -> new ApiException(404, "Conversación no encontrada"));
            List<Message> history = messages.findByConversationIdOrderByCreatedAtAscIdAsc(conv.getId());
            // Al regenerar, la pregunta vuelve a ir como último turno y la respuesta anterior no cuenta
            if (regenerate) history = history.subList(0, Math.max(0, history.size() - 2));
            int from = Math.max(0, history.size() - MAX_CONTEXT_MESSAGES);
            for (Message m : history.subList(from, history.size())) {
                turns.add(new Turn(m.getAuthor() == Author.USER ? "user" : "model",
                        Anonymizer.mask(crypto.decrypt(userId, m.getContentEnc()))));
            }
        }
        turns.add(new Turn("user", Anonymizer.mask(effectivePrompt)));

        // La llamada a la IA se hace fuera de cualquier transacción para no retener conexiones de BD.
        String answer = sink == null ? gemini.generate(system, turns) : gemini.stream(system, turns, sink);

        if (regenerate) return tx.execute(status -> {
            Conversation conv = conversations.findByIdAndOwnerId(conversationId, userId).orElseThrow();
            List<Message> all = messages.findByConversationIdOrderByCreatedAtAscIdAsc(conv.getId());
            Message old = all.get(all.size() - 1);
            if (old.getAuthor() != Author.MODEL) throw new ApiException(409, "La conversación cambió. Vuelve a abrirla.");
            messages.delete(old); // la respuesta nueva reemplaza a la anterior (y a su valoración)
            Message replyMsg = new Message(conv, Author.MODEL, crypto.encrypt(userId, answer));
            if (!sources.isEmpty()) replyMsg.setSources(String.join("\n", sources));
            Message reply = messages.save(replyMsg);
            conv.touch();
            conversations.save(conv);
            return new AskResponse(conv.getId(), crypto.decrypt(userId, conv.getTitleEnc()), answer, reply.getId(), sources);
        });

        return tx.execute(status -> {
            Conversation conv = conversationId == null
                    ? conversations.save(new Conversation(user, crypto.encrypt(userId, newTitle)))
                    : conversations.findByIdAndOwnerId(conversationId, userId).orElseThrow();
            Message sent = messages.save(new Message(conv, Author.USER, crypto.encrypt(userId, storedPrompt)));
            attachments.link(userId, attachmentIds, sent.getId());
            Message replyMsg = new Message(conv, Author.MODEL, crypto.encrypt(userId, answer));
            if (!sources.isEmpty()) replyMsg.setSources(String.join("\n", sources));
            Message reply = messages.save(replyMsg);
            conv.touch();
            conversations.save(conv);
            return new AskResponse(conv.getId(), crypto.decrypt(userId, conv.getTitleEnc()), answer, reply.getId(), sources);
        });
    }

    @Transactional(readOnly = true)
    public List<ConversationSummary> list(Long userId) {
        return conversations.findByOwnerIdOrderByUpdatedAtDesc(userId).stream()
                .map(c -> new ConversationSummary(c.getId(), crypto.decrypt(userId, c.getTitleEnc()), c.getUpdatedAt()))
                .toList();
    }

    @Transactional(readOnly = true)
    public ConversationDetail detail(Long userId, Long id) {
        Conversation c = conversations.findByIdAndOwnerId(id, userId)
                .orElseThrow(() -> new ApiException(404, "Conversación no encontrada"));
        List<Message> list = messages.findByConversationIdOrderByCreatedAtAscIdAsc(c.getId());
        var files = attachments.viewsByMessage(userId, list.stream().map(Message::getId).toList());
        var msgs = list.stream()
                .map(m -> new MessageView(m.getId(), m.getAuthor().name(), crypto.decrypt(userId, m.getContentEnc()),
                        m.getCreatedAt(), files.getOrDefault(m.getId(), List.of()),
                        m.getSources() == null ? List.of() : List.of(m.getSources().split("\n")),
                        m.getFeedback() == null ? null : m.getFeedback().intValue()))
                .toList();
        return new ConversationDetail(c.getId(), crypto.decrypt(userId, c.getTitleEnc()), msgs);
    }

    /**
     * Regenera la última respuesta de un caso: vuelve a preguntar lo mismo (con el contexto anterior) y, si sale bien, la
     * nueva reemplaza a la vieja. Cuesta 1 consulta del cupo, igual que una respuesta nueva. No reenvía el texto de los
     * archivos adjuntos de esa pregunta.
     */
    public Ticket beginRegenerate(Long userId, Long conversationId) {
        AppUser user = requireActivePlan(userId);
        Conversation conv = conversations.findByIdAndOwnerId(conversationId, userId)
                .orElseThrow(() -> new ApiException(404, "Conversación no encontrada"));
        List<Message> all = messages.findByConversationIdOrderByCreatedAtAscIdAsc(conv.getId());
        int n = all.size();
        if (n < 2 || all.get(n - 1).getAuthor() != Author.MODEL || all.get(n - 2).getAuthor() != Author.USER) {
            throw new ApiException(400, "No hay una respuesta que regenerar en este caso");
        }
        String prompt = crypto.decrypt(userId, all.get(n - 2).getContentEnc());
        KnowledgeService.Context rag = user.getPlan().isRag() ? knowledge.contextWithSources(prompt, 3) : KnowledgeService.Context.EMPTY;
        int quota = user.getPlan().getQuota();
        if (users.reserveQuery(userId, quota) == 0) {
            throw new ApiException(402, "Alcanzaste el límite de " + quota + " consultas de tu plan este periodo. Renueva tu plan para seguir consultando.");
        }
        return new Ticket(user, userId, conversationId, prompt, prompt + rag.text(), SYSTEM_PROMPT, null, List.of(), rag.sources(), true);
    }

    /** Cambia el título de un caso (se guarda cifrado). Solo el dueño. */
    @Transactional
    public void rename(Long userId, Long conversationId, String title) {
        Conversation c = conversations.findByIdAndOwnerId(conversationId, userId)
                .orElseThrow(() -> new ApiException(404, "Conversación no encontrada"));
        c.setTitleEnc(crypto.encrypt(userId, title.trim()));
        conversations.save(c);
    }

    /** Valora una respuesta (1 me sirvió, -1 no me sirvió, 0 quitar). Solo el dueño de la conversación. */
    @Transactional
    public void rate(Long userId, Long messageId, int value) {
        Message m = messages.findById(messageId).orElseThrow(() -> new ApiException(404, "Mensaje no encontrado"));
        if (!m.getConversation().getOwner().getId().equals(userId)) throw new ApiException(404, "Mensaje no encontrado");
        if (m.getAuthor() != Author.MODEL) throw new ApiException(400, "Solo se pueden valorar las respuestas de Tiza IA");
        m.setFeedback(value == 0 ? null : (short) value);
        messages.save(m);
    }

    public record ExportFile(String filename, String mime, byte[] bytes) {}

    /** Exporta una respuesta de la IA (solo del dueño de la conversación) a PDF o Word. */
    @Transactional(readOnly = true)
    public ExportFile export(Long userId, Long messageId, String format) {
        Message m = messages.findById(messageId).orElseThrow(() -> new ApiException(404, "Mensaje no encontrado"));
        Conversation c = m.getConversation();
        if (!c.getOwner().getId().equals(userId)) throw new ApiException(404, "Mensaje no encontrado"); // no revelar que existe
        if (m.getAuthor() != Author.MODEL) throw new ApiException(400, "Solo se pueden exportar las respuestas de Tiza IA");
        String title = crypto.decrypt(userId, c.getTitleEnc());
        String text = crypto.decrypt(userId, m.getContentEnc());
        String base = title.replaceAll("[^\\p{L}\\p{N} _-]", "").strip().replaceAll("\\s+", "-");
        if (base.isEmpty()) base = "documento";
        if (base.length() > 60) base = base.substring(0, 60);
        return switch (format == null ? "" : format.toLowerCase()) {
            case "pdf" -> new ExportFile(base + ".pdf", "application/pdf", exporter.pdf(title, text));
            case "docx" -> new ExportFile(base + ".docx",
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document", exporter.docx(title, text));
            default -> throw new ApiException(400, "Formato no válido (usa pdf o docx)");
        };
    }

    @Transactional
    public void delete(Long userId, Long id) {
        Conversation c = conversations.findByIdAndOwnerId(id, userId)
                .orElseThrow(() -> new ApiException(404, "Conversación no encontrada"));
        attachments.deleteForConversation(c.getId()); // primero los adjuntos (clave foránea a los mensajes)
        messages.deleteByConversationId(c.getId());
        conversations.delete(c);
    }

    AppUser requireActivePlan(Long userId) {
        AppUser user = users.findById(userId).orElseThrow(() -> new ApiException(401, "Sesión inválida"));
        if (!user.planActive()) {
            throw new ApiException(402, "Necesitas un plan activo para consultar. Elige un plan para continuar.");
        }
        return user;
    }

    static String titleFrom(String text) {
        String t = text.strip().replaceAll("\\s+", " ");
        return t.length() <= 60 ? t : t.substring(0, 57) + "...";
    }
}
