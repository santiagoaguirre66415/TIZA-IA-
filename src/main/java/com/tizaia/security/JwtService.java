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
 * Access tokens JWT (HS256) de vida corta. Solo llevan el id de usuario y la versión de tokens:
 * el rol y el estado de la cuenta se leen de la base de datos en cada petición, de modo que un
 * cambio de rol, una desactivación o un cambio de contraseña surten efecto de inmediato.
 */
@Service
public class JwtService {

    public record Parsed(long userId, int tokenVersion) {}

    private final SecretKey key;
    private final Duration ttl;

    public JwtService(AppSecrets secrets, @Value("${tiza.jwt.access-minutes:15}") long minutes) {
        this.key = Keys.hmacShaKeyFor(secrets.jwtKey());
        this.ttl = Duration.ofMinutes(minutes);
    }

    public String issue(AppUser user) {
        Instant now = Instant.now();
        return Jwts.builder()
                .issuer("tiza-ia")
                .subject(String.valueOf(user.getId()))
                .claim("tv", user.getTokenVersion())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(ttl)))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    public Optional<Parsed> parse(String token) {
        try {
            Claims c = Jwts.parser().verifyWith(key).requireIssuer("tiza-ia").build()
                    .parseSignedClaims(token).getPayload();
            Integer tv = c.get("tv", Integer.class);
            if (tv == null) return Optional.empty();
            return Optional.of(new Parsed(Long.parseLong(c.getSubject()), tv));
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    public long ttlSeconds() { return ttl.toSeconds(); }
}
