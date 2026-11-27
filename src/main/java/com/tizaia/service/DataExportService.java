package com.tizaia.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tizaia.model.AppUser;
import com.tizaia.repository.ConversationRepository;
import com.tizaia.repository.MessageRepository;
import com.tizaia.repository.PaymentRepository;
import com.tizaia.repository.UserRepository;
import com.tizaia.security.CryptoService;
import com.tizaia.web.ApiException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * "Descargar mis datos" (derecho de acceso, Ley 1581 de 2012): un JSON con el perfil, las consultas descifradas y los pagos.
 * Solo se entrega al propio titular autenticado. No incluye la contraseña, los secretos de 2FA ni los archivos adjuntos.
 */
@Service
public class DataExportService {

    private final UserRepository users;
    private final ConversationRepository conversations;
    private final MessageRepository messages;
    private final PaymentRepository payments;
    private final CryptoService crypto;
    private final AuditService audit;
    private final ObjectMapper json;

    public DataExportService(UserRepository users, ConversationRepository conversations, MessageRepository messages,
                             PaymentRepository payments, CryptoService crypto, AuditService audit, ObjectMapper json) {
        this.users = users;
        this.conversations = conversations;
        this.messages = messages;
        this.payments = payments;
        this.crypto = crypto;
        this.audit = audit;
        this.json = json;
    }

    @Transactional // no de solo lectura: registra el evento DATA_EXPORT (PostgreSQL rechaza escribir en una transacción de solo lectura)
    public byte[] export(Long userId, String ip) {
        AppUser u = users.findById(userId).orElseThrow(() -> new ApiException(401, "Sesión inválida"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("generadoEn", java.time.Instant.now().toString());
        Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("nombre", u.getName());
        profile.put("institucion", u.getInstitution());
        profile.put("correo", u.getEmail());
        profile.put("correoVerificado", u.isEmailVerified());
        profile.put("plan", u.getPlan().getLabel());
        profile.put("planVenceEn", u.getPlanExpiresAt() == null ? null : u.getPlanExpiresAt().toString());
        profile.put("verificacionEnDosPasos", u.isTwoFactorEnabled());
        profile.put("terminosAceptadosEn", u.getTermsAcceptedAt() == null ? null : u.getTermsAcceptedAt().toString());
        profile.put("creadaEn", u.getCreatedAt().toString());
        out.put("perfil", profile);

        List<Object> convs = new ArrayList<>();
        for (var c : conversations.findByOwnerIdOrderByUpdatedAtDesc(userId)) {
            Map<String, Object> cm = new LinkedHashMap<>();
            cm.put("titulo", crypto.decrypt(userId, c.getTitleEnc()));
            cm.put("creadaEn", c.getCreatedAt().toString());
            List<Object> msgs = new ArrayList<>();
            for (var m : messages.findByConversationIdOrderByCreatedAtAscIdAsc(c.getId())) {
                Map<String, Object> mm = new LinkedHashMap<>();
                mm.put("autor", m.getAuthor().name());
                mm.put("fecha", m.getCreatedAt().toString());
                mm.put("texto", crypto.decrypt(userId, m.getContentEnc()));
                if (m.getSources() != null) mm.put("fuentes", List.of(m.getSources().split("\n")));
                msgs.add(mm);
            }
            cm.put("mensajes", msgs);
            convs.add(cm);
        }
        out.put("consultas", convs);

        List<Object> pays = new ArrayList<>();
        for (var p : payments.findTop20ByUserIdOrderByIdDesc(userId)) {
            Map<String, Object> pm = new LinkedHashMap<>();
            pm.put("referencia", p.getReference());
            pm.put("plan", p.getPlan().getLabel());
            pm.put("montoCop", p.getAmountCop());
            pm.put("estado", p.getStatus().name());
            pm.put("fecha", p.getCreatedAt().toString());
            pays.add(pm);
        }
        out.put("pagos", pays);
        audit.record(userId, "DATA_EXPORT", null, ip);
        try {
            return json.writerWithDefaultPrettyPrinter().writeValueAsString(out).getBytes(StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new ApiException(500, "No se pudo generar el archivo");
        }
    }
}