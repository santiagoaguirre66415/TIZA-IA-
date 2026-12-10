package com.tizaia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.tizaia.security.RateLimiter;
import com.tizaia.web.ApiException;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/** Los intentos repartidos justo en el cambio de ventana no permiten superar el límite (ventana deslizante). */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:tiza-ratelimit-borde;DB_CLOSE_DELAY=-1",
        "tiza.jwt.secret=una-clave-jwt-de-prueba-de-al-menos-32-caracteres",
        "tiza.crypto.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "tiza.admin.password=Admin-de-prueba-123"
})
class RateLimiterWindowEdgeTest {

    @Autowired RateLimiter limiter;
    @Autowired JdbcTemplate jdbc;

    @Test
    void losIntentosDeLaVentanaAnteriorCuentanAlEmpezarLaSiguiente() {
        String key = "borde:" + System.nanoTime();
        long len = Duration.ofMinutes(10).toMillis();
        long now = System.currentTimeMillis();
        long start = now - (now % len);
        // Simula que en la ventana anterior ya se usaron 9 de 10 intentos, justo antes del cambio de ventana
        jdbc.update("INSERT INTO rate_limits (bucket, window_start, hits) VALUES (?, ?, 9)", limiter.bucketOf(key), start - len);
        double previousWeight = (double) (len - (now - start)) / len;
        // Con ventanas fijas se permitirían 10 intentos más. Con la deslizante, solo los que quepan tras ponderar los 9 anteriores.
        int allowed = 0;
        for (int i = 0; i < 10; i++) {
            try { limiter.check(key, 10, Duration.ofMinutes(10)); allowed++; } catch (ApiException e) { assertThat(e.status()).isEqualTo(429); }
        }
        int expectedMax = (int) Math.floor(10 - 9 * previousWeight) + 1;
        assertThat(allowed).isLessThanOrEqualTo(Math.max(1, expectedMax));
        assertThat(allowed).isLessThan(10);
    }

    @Test
    void sinIntentosPreviosElLimiteEsExacto() {
        String key = "limpio:" + System.nanoTime();
        for (int i = 0; i < 3; i++) limiter.check(key, 3, Duration.ofMinutes(10));
        assertThrows(ApiException.class, () -> limiter.check(key, 3, Duration.ofMinutes(10)));
    }
}
