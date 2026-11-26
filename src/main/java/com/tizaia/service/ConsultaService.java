package com.tizaia.service;

import com.tizaia.ai.Anonymizer;
import com.tizaia.ai.GeminiClient;
import com.tizaia.ai.GeminiClient.Turn;
import com.tizaia.model.AppUser;
import com.tizaia.model.Conversation;
import com.tizaia.model.Message;
import com.tizaia.model.Message.Author;
import com.tizaia.repository.Repositories.ConversationRepository;
import com.tizaia.repository.Repositories.MessageRepository;
import com.tizaia.repository.Repositories.UserRepository;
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
            """;

    private static final int MAX_CONTEXT_MESSAGES = 20;

    private final UserRepository users;
    private final ConversationRepository conversations;
    private final MessageRepository messages;
    private final CryptoService crypto;
    private final GeminiClient gemini;
    private final TransactionTemplate tx;

    public ConsultaService(UserRepository users, ConversationRepository conversations, MessageRepository messages,
                           CryptoService crypto, GeminiClient gemini, PlatformTransactionManager tm) {
        this.users = users;
        this.conversations = conversations;
        this.messages = messages;
        this.crypto = crypto;
        this.gemini = gemini;
        this.tx = new TransactionTemplate(tm);
    }

    public AskResponse ask(Long userId, Long conversationId, String prompt) {
        return askWith(userId, conversationId, prompt, prompt, SYSTEM_PROMPT, titleFrom(prompt));
    }

    /**
     * @param storedPrompt    lo que se guarda (cifrado) y ve el usuario en su historial
     * @param effectivePrompt lo que realmente se envía a la IA (puede incluir contexto RAG)
     */
    AskResponse askWith(Long userId, Long conversationId, String storedPrompt, String effectivePrompt,
                        String system, String newTitle) {
        AppUser user = requireActivePlan(userId);

        // Se reserva 1 consulta del cupo antes de llamar a la IA (atómico: peticiones simultáneas no lo superan).
        int quota = user.getPlan().getQuota();
        if (users.reserveQuery(userId, quota) == 0) {
            throw new ApiException(402, "Alcanzaste el límite de " + quota + " consultas de tu plan este periodo. "
                    + "Renueva tu plan para seguir consultando.");
        }
        try {
            return answer(user, userId, conversationId, storedPrompt, effectivePrompt, system, newTitle);
        } catch (RuntimeException e) {
            users.refundQuery(userId); // si la consulta no se pudo atender, no se descuenta del cupo
            throw e;
        }
    }

    private AskResponse answer(AppUser user, Long userId, Long conversationId, String storedPrompt,
                               String effectivePrompt, String system, String newTitle) {
        List<Turn> turns = new ArrayList<>();
        if (conversationId != null) {
            Conversation conv = conversations.findByIdAndOwnerId(conversationId, userId)
                    .orElseThrow(() -> new ApiException(404, "Conversación no encontrada"));
            List<Message> history = messages.findByConversationIdOrderByCreatedAtAscIdAsc(conv.getId());
            int from = Math.max(0, history.size() - MAX_CONTEXT_MESSAGES);
            for (Message m : history.subList(from, history.size())) {
                turns.add(new Turn(m.getAuthor() == Author.USER ? "user" : "model",
                        Anonymizer.mask(crypto.decrypt(userId, m.getContentEnc()))));
            }
        }
        turns.add(new Turn("user", Anonymizer.mask(effectivePrompt)));

        // La llamada a la IA se hace fuera de cualquier transacción para no retener conexiones de BD.
        String answer = gemini.generate(system, turns);

        return tx.execute(status -> {
            Conversation conv = conversationId == null
                    ? conversations.save(new Conversation(user, crypto.encrypt(userId, newTitle)))
                    : conversations.findByIdAndOwnerId(conversationId, userId).orElseThrow();
            messages.save(new Message(conv, Author.USER, crypto.encrypt(userId, storedPrompt)));
            messages.save(new Message(conv, Author.MODEL, crypto.encrypt(userId, answer)));
            conv.touch();
            conversations.save(conv);
            return new AskResponse(conv.getId(), crypto.decrypt(userId, conv.getTitleEnc()), answer);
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
        var msgs = messages.findByConversationIdOrderByCreatedAtAscIdAsc(c.getId()).stream()
                .map(m -> new MessageView(m.getAuthor().name(), crypto.decrypt(userId, m.getContentEnc()), m.getCreatedAt()))
                .toList();
        return new ConversationDetail(c.getId(), crypto.decrypt(userId, c.getTitleEnc()), msgs);
    }

    @Transactional
    public void delete(Long userId, Long id) {
        Conversation c = conversations.findByIdAndOwnerId(id, userId)
                .orElseThrow(() -> new ApiException(404, "Conversación no encontrada"));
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
