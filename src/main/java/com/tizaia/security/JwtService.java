package com.tizaia.security;

import com.tizaia.config.AppSecrets;
import com.tizaia.model.AppUser;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Access tokens JWT (HS256) de vida corta. Solo llevan el id de usuario, la versión de tokens y el id de sesión: el rol y
 * el estado de la cuenta se leen de la base de datos en cada petición, de modo que un cambio de rol, una desactivación,
 * un cambio de contraseña o el cierre de esa sesión surten efecto de inmediato.
 * También emite el "desafío" de 5 minutos entre la contraseña correcta y el código de dos pasos.
 */
@Service
public class JwtService {

    public record Parsed(long userId, int tokenVersion, String sessionId) {}

    private static final String ISSUER = "tiza-ia";
    private static final Duration CHALLENGE_TTL = Duration.ofMinutes(5);

    private final SecretKey key;
    private final Duration ttl;

    public JwtService(AppSecrets secrets, @Value("${tiza.jwt.access-minutes:15}") long minutes) {
        this.key = Keys.hmacShaKeyFor(secrets.jwtKey());
        this.ttl = Duration.ofMinutes(minutes);
    }

    public String issue(AppUser user, String sessionId) {
        Instant now = Instant.now();
        return Jwts.builder()
                .issuer(ISSUER)
                .subject(String.valueOf(user.getId()))
                .claim("tv", user.getTokenVersion())
                .claim("sid", sessionId)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(ttl)))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    public Optional<Parsed> parse(String token) {
        try {
            Claims c = claims(token);
            Integer tv = c.get("tv", Integer.class);
            String sid = c.get("sid", String.class);
            if (tv == null || sid == null) return Optional.empty(); // un desafío de 2FA nunca sirve como access token
            return Optional.of(new Parsed(Long.parseLong(c.getSubject()), tv, sid));
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /** Desafío: prueba que la contraseña fue correcta, válido 5 minutos y solo para canjearlo con el código de 2FA. */
    public String issueChallenge(long userId) {
        Instant now = Instant.now();
        return Jwts.builder().issuer(ISSUER).subject(String.valueOf(userId)).claim("typ", "2fa")
                .issuedAt(Date.from(now)).expiration(Date.from(now.plus(CHALLENGE_TTL)))
                .signWith(key, Jwts.SIG.HS256).compact();
    }

    public Optional<Long> parseChallenge(String token) {
        try {
            Claims c = claims(token);
            if (!"2fa".equals(c.get("typ", String.class))) return Optional.empty();
            return Optional.of(Long.parseLong(c.getSubject()));
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private Claims claims(String token) {
        return Jwts.parser().verifyWith(key).requireIssuer(ISSUER).build().parseSignedClaims(token).getPayload();
    }

    public long ttlSeconds() { return ttl.toSeconds(); }
}
