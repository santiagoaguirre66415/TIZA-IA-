package com.tizaia;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.tizaia.security.RateLimiter;
import com.tizaia.web.ApiException;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/** El limitador cuenta en la base de datos: lo comparten todas las instancias y resiste peticiones simultáneas. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:tiza-ratelimit;DB_CLOSE_DELAY=-1",
        "tiza.jwt.secret=una-clave-jwt-de-prueba-de-al-menos-32-caracteres",
        "tiza.crypto.master-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "tiza.admin.password=Admin-de-prueba-123"
})
class RateLimiterDbTest {

    @Autowired RateLimiter limiter;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager tm;

    @Test
    void cuentaEnLaBaseYBloqueaAlSuperarElMaximo() {
        String key = "t1:" + System.nanoTime();
        for (int i = 0; i < 3; i++) limiter.check(key, 3, Duration.ofMinutes(10));
        ApiException e = assertThrows(ApiException.class, () -> limiter.check(key, 3, Duration.ofMinutes(10)));
        assertThat(e.status()).isEqualTo(429);
        Integer hits = jdbc.queryForObject("SELECT MAX(hits) FROM rate_limits WHERE bucket = ?", Integer.class, limiter.bucketOf(key));
        // en la tabla no queda la clave en claro (puede ser un correo)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM rate_limits WHERE bucket = ?", Integer.class, key)).isZero();
        assertThat(hits).isEqualTo(4);
    }

    @Test
    void otraInstanciaConElMismoAlmacenVeLosMismosContadores() {
        String key = "t2:" + System.nanoTime();
        RateLimiter otra = new RateLimiter(jdbc, tm, "db", "una-clave-jwt-de-prueba-de-al-menos-32-caracteres"); // otra réplica con el mismo secreto
        limiter.check(key, 2, Duration.ofMinutes(10));
        otra.check(key, 2, Duration.ofMinutes(10));
        assertThrows(ApiException.class, () -> limiter.check(key, 2, Duration.ofMinutes(10)));
        assertThrows(ApiException.class, () -> otra.check(key, 2, Duration.ofMinutes(10)));
    }

    @Test
    void conPeticionesSimultaneasNuncaPasaMasDelMaximo() throws Exception {
        String key = "t3:" + System.nanoTime();
        int max = 5, threads = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        AtomicInteger allowed = new AtomicInteger();
        List<Future<?>> fs = new ArrayList<>();
        for (int i = 0; i < threads; i++) fs.add(pool.submit(() -> {
            try { limiter.check(key, max, Duration.ofMinutes(10)); allowed.incrementAndGet(); } catch (ApiException ignored) { /* bloqueado */ }
        }));
        for (Future<?> f : fs) f.get();
        pool.shutdown();
        assertThat(allowed.get()).isEqualTo(max);
    }

    @Test
    void unaClaveLargaNoRompeElAlmacen() {
        String key = "forgot-mail:" + "x".repeat(400);
        limiter.check(key, 1, Duration.ofMinutes(10));
        assertThrows(ApiException.class, () -> limiter.check(key, 1, Duration.ofMinutes(10)));
    }
}
