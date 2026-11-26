package com.tizaia.security;

import com.tizaia.model.RefreshToken;
import com.tizaia.repository.RefreshTokenRepository;
import com.tizaia.web.ApiException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Refresh tokens opacos y rotativos. Cada uso entrega uno nuevo; reutilizar uno ya gastado (señal de robo)
 * revoca toda la familia. Se tolera una ventana de 10 s para peticiones simultáneas de dos pestañas.
 * Cada familia es una sesión de un dispositivo: se puede listar y cerrar de forma individual.
 */
@Service
public class RefreshTokenService {

    /** Sesión recién abierta: el token para la cookie y el id de la familia (va dentro del access token como "sid"). */
    public record Started(String raw, String familyId) {}
    public record Issued(String raw, long userId, String familyId) {}
    public record SessionInfo(String id, String userAgent, String ip, Instant startedAt, Instant lastSeenAt) {}

    private static final Duration REUSE_GRACE = Duration.ofSeconds(10);

    private final RefreshTokenRepository repo;
    private final Duration ttl;
    private final SecureRandom random = new SecureRandom();

    public RefreshTokenService(RefreshTokenRepository repo, @Value("${tiza.jwt.refresh-days:14}") long days) {
        this.repo = repo;
        this.ttl = Duration.ofDays(days);
    }

    public Duration ttl() { return ttl; }

    @Transactional
    public Started start(long userId, String userAgent, String ip) {
        String family = UUID.randomUUID().toString();
        return new Started(create(userId, family, Instant.now(), userAgent, ip), family);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public Issued rotate(String raw, String userAgent, String ip) {
        RefreshToken t = repo.findByTokenHash(hash(raw)).orElseThrow(() -> new ApiException(401, "Sesión inválida"));
        Instant now = Instant.now();
        if (t.isRevoked() || t.getExpiresAt().isBefore(now)) throw new ApiException(401, "Sesión expirada");
        if (t.getUsedAt() != null) {
            if (t.getUsedAt().plus(REUSE_GRACE).isBefore(now)) repo.revokeFamily(t.getFamilyId());
            throw new ApiException(401, "Sesión inválida");
        }
        t.markUsed();
        // La sesión conserva su fecha de inicio; el navegador y la IP se actualizan a los de este uso.
        String next = create(t.getUserId(), t.getFamilyId(), t.getFamilyCreatedAt(), userAgent, ip);
        return new Issued(next, t.getUserId(), t.getFamilyId());
    }

    /** ¿Sigue vigente la sesión? Se consulta en cada petición para que cerrar una sesión surta efecto de inmediato. */
    @Transactional(readOnly = true)
    public boolean isActive(String familyId) {
        return familyId != null && repo.existsByFamilyIdAndRevokedFalseAndUsedAtIsNullAndExpiresAtAfter(familyId, Instant.now());
    }

    @Transactional(readOnly = true)
    public List<SessionInfo> list(long userId) {
        return repo.findByUserIdAndRevokedFalseAndUsedAtIsNullAndExpiresAtAfterOrderByCreatedAtDesc(userId, Instant.now()).stream()
                .map(t -> new SessionInfo(t.getFamilyId(), t.getUserAgent(), t.getIp(), t.getFamilyCreatedAt(), t.getCreatedAt()))
                .toList();
    }

    /** Cierra una sesión del usuario. false si no existe o no es suya (el llamador responde 404 en ambos casos). */
    @Transactional
    public boolean revokeOne(long userId, String familyId) { return repo.revokeFamilyOf(familyId, userId) > 0; }

    @Transactional
    public int revokeOthers(long userId, String keepFamily) { return repo.revokeOthers(userId, keepFamily); }

    @Transactional
    public void revoke(String raw) {
        repo.findByTokenHash(hash(raw)).ifPresent(t -> repo.revokeFamily(t.getFamilyId()));
    }

    @Transactional
    public void revokeAll(long userId) { repo.revokeAllForUser(userId); }

    @Scheduled(cron = "0 15 3 * * *")
    @Transactional
    void purgeExpired() { repo.deleteExpired(Instant.now()); }

    private String create(long userId, String family, Instant familyCreatedAt, String userAgent, String ip) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        repo.save(new RefreshToken(userId, hash(raw), family, Instant.now().plus(ttl),
                cut(userAgent, 200), cut(ip, 64), familyCreatedAt));
        return raw;
    }

    private static String cut(String s, int max) { return s == null ? null : s.length() <= max ? s : s.substring(0, max); }

    static String hash(String raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
