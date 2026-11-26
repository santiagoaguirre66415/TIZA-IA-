package com.tizaia.security;

import com.tizaia.model.EmailToken;
import com.tizaia.model.EmailToken.Purpose;
import com.tizaia.repository.Repositories.EmailTokenRepository;
import com.tizaia.web.ApiException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tokens de un solo uso para verificar el correo (24 h) y restablecer la contraseña (1 h). Se emiten con 256 bits
 * aleatorios, se guardan solo como hash y emitir uno nuevo invalida el anterior del mismo tipo.
 */
@Service
public class AccountTokenService {

    private static final String INVALID = "El enlace no es válido o ya venció. Solicita uno nuevo.";

    private final EmailTokenRepository repo;
    private final SecureRandom random = new SecureRandom();

    public AccountTokenService(EmailTokenRepository repo) { this.repo = repo; }

    static Duration ttl(Purpose p) { return p == Purpose.VERIFY ? Duration.ofHours(24) : Duration.ofHours(1); }

    @Transactional
    public String issue(Long userId, Purpose purpose) {
        repo.deleteUnused(userId, purpose);
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        repo.save(new EmailToken(userId, purpose, RefreshTokenService.hash(raw), Instant.now().plus(ttl(purpose))));
        return raw;
    }

    /**
     * Valida y consume el token. Debe llamarse dentro de la transacción de quien lo usa: si esa operación falla,
     * el token no se gasta.
     * @return id del usuario dueño del token
     */
    @Transactional
    public Long consume(String raw, Purpose purpose) {
        EmailToken t = repo.findByTokenHash(RefreshTokenService.hash(raw)).orElseThrow(() -> new ApiException(400, INVALID));
        if (t.getPurpose() != purpose || t.getUsedAt() != null || t.getExpiresAt().isBefore(Instant.now())) {
            throw new ApiException(400, INVALID);
        }
        t.markUsed();
        return t.getUserId();
    }

    @Scheduled(cron = "0 30 3 * * *")
    @Transactional
    void purgeExpired() { repo.deleteExpired(Instant.now().minus(Duration.ofDays(7))); }
}
