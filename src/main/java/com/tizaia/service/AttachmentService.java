package com.tizaia.service;

import com.tizaia.model.AppUser;
import com.tizaia.model.Attachment;
import com.tizaia.repository.AttachmentRepository;
import com.tizaia.repository.UserRepository;
import com.tizaia.security.CryptoService;
import com.tizaia.service.Dto.AttachmentView;
import com.tizaia.web.ApiException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Soportes de una consulta (RF-14): PDF, PNG y JPG. El tipo se decide por los bytes del archivo (nunca por lo que diga
 * el navegador), el nombre y el contenido se guardan cifrados con la clave del usuario y solo el dueño puede
 * descargarlos. El texto de los PDF puede enviarse a la IA (con correos y números largos enmascarados); las imágenes
 * solo se guardan.
 */
@Service
public class AttachmentService {

    private static final Logger log = LoggerFactory.getLogger(AttachmentService.class);

    public static final int MAX_PER_MESSAGE = 3;
    private static final int MAX_PDF_PAGES = 300;
    private static final int TEXT_PER_FILE = 12_000;
    private static final int TEXT_TOTAL = 30_000;

    public record Content(String name, String mime, byte[] bytes) {}
    public record Prepared(List<Long> ids, String context) {
        static final Prepared NONE = new Prepared(List.of(), "");
    }

    private final AttachmentRepository repo;
    private final UserRepository users;
    private final CryptoService crypto;
    private final long maxBytes;
    private final long maxUserBytes;
    private final com.tizaia.security.AntivirusService antivirus;
    private final int maxUnattached;

    public AttachmentService(AttachmentRepository repo, UserRepository users, CryptoService crypto, com.tizaia.security.AntivirusService antivirus,
                             @Value("${tiza.attachments.max-bytes:5000000}") long maxBytes,
                             @Value("${tiza.attachments.max-user-bytes:50000000}") long maxUserBytes,
                             @Value("${tiza.attachments.max-unattached:10}") int maxUnattached) {
        this.antivirus = antivirus;
        this.repo = repo;
        this.users = users;
        this.crypto = crypto;
        this.maxBytes = maxBytes;
        this.maxUserBytes = maxUserBytes;
        this.maxUnattached = maxUnattached;
    }

    @Transactional
    public AttachmentView upload(Long userId, byte[] data, String originalName) {
        // Serializa la reserva de espacio por usuario para que cargas simultáneas no excedan la cuota.
        AppUser user = users.findByIdForUpdate(userId).orElseThrow(() -> new ApiException(401, "Sesión inválida"));
        if (!user.planActive()) throw new ApiException(402, "Necesitas un plan activo para adjuntar archivos.");
        if (data == null || data.length == 0) throw new ApiException(400, "El archivo está vacío");
        if (data.length > maxBytes) throw new ApiException(413, "El archivo supera el máximo de " + (maxBytes / 1_000_000) + " MB");

        antivirus.scan(data);
        String mime = detectMime(data);
        if (mime == null) throw new ApiException(400, "Solo se aceptan archivos PDF, PNG o JPG");
        if (mime.equals("application/pdf")) validatePdf(data);

        if (repo.countByOwnerIdAndMessageIdIsNull(userId) >= maxUnattached) {
            throw new ApiException(400, "Tienes demasiados archivos sin enviar. Envía tu consulta o quítalos.");
        }
        if (repo.totalBytes(userId) + data.length > maxUserBytes) {
            throw new ApiException(400, "Alcanzaste el espacio disponible para archivos. Elimina conversaciones con adjuntos.");
        }
        String name = safeName(originalName, mime);
        Attachment a = repo.save(new Attachment(userId, crypto.encrypt(userId, name), mime, data.length,
                crypto.encryptBytes(userId, data)));
        return new AttachmentView(a.getId(), name, mime, data.length);
    }

    /** Valida que los adjuntos sean del usuario y estén sin enviar, y arma el contexto de texto de los PDF para la IA. */
    @Transactional(readOnly = true)
    public Prepared prepare(Long userId, List<Long> ids) {
        if (ids == null || ids.isEmpty()) return Prepared.NONE;
        if (ids.size() > MAX_PER_MESSAGE) throw new ApiException(400, "Puedes adjuntar hasta " + MAX_PER_MESSAGE + " archivos por consulta");
        List<Long> distinct = ids.stream().distinct().toList();
        StringBuilder context = new StringBuilder();
        for (Long id : distinct) {
            Attachment a = repo.findByIdAndOwnerId(id, userId).filter(x -> x.getMessageId() == null)
                    .orElseThrow(() -> new ApiException(404, "Adjunto no encontrado"));
            if (!a.getMime().equals("application/pdf") || context.length() >= TEXT_TOTAL) continue;
            String text = extractText(crypto.decryptBytes(userId, a.getContentEnc()));
            if (text.isBlank()) continue;
            context.append("\n\n[Documento adjunto: ").append(crypto.decrypt(userId, a.getNameEnc())).append("]\n").append(text);
        }
        return new Prepared(distinct, context.toString());
    }

    /** Asocia los adjuntos al mensaje enviado. Se llama dentro de la transacción que guarda el mensaje. */
    public void link(Long userId, List<Long> ids, Long messageId) {
        for (Long id : ids) {
            repo.findByIdAndOwnerId(id, userId).ifPresent(a -> {
                a.setMessageId(messageId);
                repo.save(a);
            });
        }
    }

    @Transactional(readOnly = true)
    public Content download(Long userId, Long id) {
        Attachment a = repo.findByIdAndOwnerId(id, userId).orElseThrow(() -> new ApiException(404, "Adjunto no encontrado"));
        return new Content(crypto.decrypt(userId, a.getNameEnc()), a.getMime(), crypto.decryptBytes(userId, a.getContentEnc()));
    }

    @Transactional
    public void delete(Long userId, Long id) {
        repo.delete(repo.findByIdAndOwnerId(id, userId).orElseThrow(() -> new ApiException(404, "Adjunto no encontrado")));
    }

    @Transactional
    public void deleteForConversation(Long conversationId) { repo.deleteByConversation(conversationId); }

    /** Adjuntos de cada mensaje, con el nombre ya descifrado. */
    @Transactional(readOnly = true)
    public Map<Long, List<AttachmentView>> viewsByMessage(Long userId, Collection<Long> messageIds) {
        Map<Long, List<AttachmentView>> out = new HashMap<>();
        if (messageIds.isEmpty()) return out;
        for (Attachment a : repo.findByMessageIdIn(messageIds)) {
            if (!a.getOwnerId().equals(userId)) continue; // defensa extra: nunca mostrar adjuntos ajenos
            out.computeIfAbsent(a.getMessageId(), k -> new ArrayList<>())
                    .add(new AttachmentView(a.getId(), crypto.decrypt(userId, a.getNameEnc()), a.getMime(), a.getSizeBytes()));
        }
        return out;
    }

    /** Los archivos subidos y nunca enviados se descartan a las 24 horas. */
    @Scheduled(cron = "0 45 3 * * *")
    @Transactional
    void purgeOrphans() { repo.deleteOrphans(Instant.now().minus(Duration.ofHours(24))); }

    // ---------- Validación y extracción ----------

    static String detectMime(byte[] d) {
        if (d.length >= 5 && d[0] == '%' && d[1] == 'P' && d[2] == 'D' && d[3] == 'F' && d[4] == '-') return "application/pdf";
        if (d.length >= 8 && (d[0] & 0xFF) == 0x89 && d[1] == 'P' && d[2] == 'N' && d[3] == 'G'
                && d[4] == 0x0D && d[5] == 0x0A && d[6] == 0x1A && d[7] == 0x0A) return "image/png";
        if (d.length >= 3 && (d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xD8 && (d[2] & 0xFF) == 0xFF) return "image/jpeg";
        return null;
    }

    private static void validatePdf(byte[] data) {
        try (PDDocument doc = Loader.loadPDF(data)) {
            if (doc.isEncrypted()) throw new ApiException(400, "El PDF está protegido con contraseña");
            if (doc.getNumberOfPages() > MAX_PDF_PAGES) throw new ApiException(400, "El PDF tiene demasiadas páginas (máximo " + MAX_PDF_PAGES + ")");
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException(400, "El PDF está dañado o no se pudo leer");
        }
    }

    private static String extractText(byte[] pdf) {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setEndPage(30); // las primeras 30 páginas bastan para dar contexto
            String t = stripper.getText(doc).replaceAll("[ \\t]+", " ").replaceAll("\\n{3,}", "\n\n").strip();
            return t.length() > TEXT_PER_FILE ? t.substring(0, TEXT_PER_FILE) + "\n[…texto recortado…]" : t;
        } catch (Exception e) {
            log.warn("No se pudo extraer texto de un PDF adjunto: {}", e.getClass().getSimpleName());
            return "";
        }
    }

    static String safeName(String raw, String mime) {
        String n = raw == null ? "" : raw.replace('\\', '/');
        n = n.substring(n.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}\"<>:|?*]", "_").strip();
        String ext = switch (mime) { case "application/pdf" -> ".pdf"; case "image/png" -> ".png"; default -> ".jpg"; };
        if (n.isEmpty() || n.equals(".") || n.equals("..")) n = "archivo";
        if (!n.toLowerCase().matches(".*\\.(pdf|png|jpe?g)$")) n += ext;
        if (n.length() > 100) n = n.substring(0, 100 - ext.length()) + ext;
        return n;
    }
}
