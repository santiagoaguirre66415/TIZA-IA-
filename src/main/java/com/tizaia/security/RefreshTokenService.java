package com.tizaia.security;

import com.tizaia.model.RefreshToken;
import com.tizaia.repository.Repositories.RefreshTokenRepository;
import com.tizaia.web.ApiException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Refresh tokens opacos y rotativos. Cada uso entrega uno nuevo; reutilizar uno ya gastado (señal de robo)
 * revoca toda la familia. Se tolera una ventana de 10 s para peticiones simultáneas de dos pestañas.
 */
@Service
public class RefreshTokenService {

    public record Issued(String raw, long userId) {}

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
    public String start(long userId) { return create(userId, UUID.randomUUID().toString()); }

    @Transactional(noRollbackFor = ApiException.class)
    public Issued rotate(String raw) {
        RefreshToken t = repo.findByTokenHash(hash(raw)).orElseThrow(() -> new ApiException(401, "Sesión inválida"));
        Instant now = Instant.now();
        if (t.isRevoked() || t.getExpiresAt().isBefore(now)) throw new ApiException(401, "Sesión expirada");
        if (t.getUsedAt() != null) {
            if (t.getUsedAt().plus(REUSE_GRACE).isBefore(now)) repo.revokeFamily(t.getFamilyId());
            throw new ApiException(401, "Sesión inválida");
        }
        t.markUsed();
        return new Issued(create(t.getUserId(), t.getFamilyId()), t.getUserId());
    }

    @Transactional
    public void revoke(String raw) {
        repo.findByTokenHash(hash(raw)).ifPresent(t -> repo.revokeFamily(t.getFamilyId()));
    }

    @Transactional
    public void revokeAll(long userId) { repo.revokeAllForUser(userId); }

    @Scheduled(cron = "0 15 3 * * *")
    @Transactional
    void purgeExpired() { repo.deleteExpired(Instant.now()); }

    private String create(long userId, String family) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        repo.save(new RefreshToken(userId, hash(raw), family, Instant.now().plus(ttl)));
        return raw;
    }

    static String hash(String raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
