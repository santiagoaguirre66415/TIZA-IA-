package com.tizaia.security;

import com.tizaia.web.ApiException;
import java.time.Duration;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Limitador de ritmo por ventana fija. Protege el login/registro contra fuerza bruta y la API de IA contra abuso de costo.
 *
 * <p>Los contadores viven en la base de datos (tabla {@code rate_limits}), así que todas las instancias de la aplicación
 * cuentan juntas y se puede escalar a varias réplicas sin multiplicar el límite. Cada incremento va en su propia transacción
 * para que no se deshaga si la petición que lo causó falla. Si la base no responde, se cae a un contador en memoria de esa
 * instancia (mejor un límite imperfecto que dejar a todos sin poder entrar). Con {@code tiza.rate-limit.store=memory} se usa
 * solo la memoria (pruebas o una sola instancia).
 */
@Component
public class RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);

    private record Window(long startMillis, int count) {}

    private final Map<String, Window> windows = new ConcurrentHashMap<>();
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final boolean useDb;
    private final boolean postgres;

    public RateLimiter(JdbcTemplate jdbc, PlatformTransactionManager tm, @Value("${tiza.rate-limit.store:db}") String store) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(tm);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.useDb = "db".equalsIgnoreCase(store);
        boolean pg = false;
        try {
            String product = jdbc.execute((java.sql.Connection c) -> c.getMetaData().getDatabaseProductName());
            pg = product != null && product.toLowerCase(java.util.Locale.ROOT).contains("postgres");
        } catch (RuntimeException ignored) { /* sin base al arrancar: se usa la variante portable */ }
        this.postgres = pg;
    }

    /** @throws ApiException 429 si se superan {@code max} intentos en {@code period}. */
    public void check(String key, int max, Duration period) {
        long now = System.currentTimeMillis();
        long len = Math.max(1, period.toMillis());
        long start = now - (now % len); // ventanas alineadas: todas las instancias coinciden en dónde empieza cada una
        int hits;
        if (useDb) {
            try {
                hits = tx.execute(s -> increment(key, start));
            } catch (DataAccessException e) {
                log.warn("Limitador de intentos: la base no respondió ({}); se usa el contador en memoria", e.getClass().getSimpleName());
                hits = memory(key, now, len);
            }
        } else {
            hits = memory(key, now, len);
        }
        if (hits > max) {
            long retry = Math.max(1, (start + len - now) / 1000);
            throw new ApiException(429, "Demasiados intentos. Espera " + retry + " segundos e inténtalo de nuevo.");
        }
    }

    /**
     * Suma uno al contador de la ventana y devuelve el valor. En PostgreSQL es una sola sentencia atómica
     * ({@code INSERT ... ON CONFLICT DO UPDATE ... RETURNING}): correcta con muchas instancias a la vez y sin carreras. En H2
     * (solo desarrollo) se hace en dos pasos dentro de la transacción, porque un error de clave duplicada no la aborta.
     */
    private int increment(String key, long start) {
        String bucket = key.length() > 255 ? key.substring(0, 255) : key;
        if (postgres) {
            Integer hits = jdbc.queryForObject(
                    "INSERT INTO rate_limits (bucket, window_start, hits) VALUES (?, ?, 1) "
                            + "ON CONFLICT (bucket, window_start) DO UPDATE SET hits = rate_limits.hits + 1 RETURNING hits",
                    Integer.class, bucket, start);
            return hits == null ? 1 : hits;
        }
        String update = "UPDATE rate_limits SET hits = hits + 1 WHERE bucket = ? AND window_start = ?";
        if (jdbc.update(update, bucket, start) == 0) {
            try {
                jdbc.update("INSERT INTO rate_limits (bucket, window_start, hits) VALUES (?, ?, 1)", bucket, start);
                return 1;
            } catch (DuplicateKeyException e) { // otra instancia la creó justo antes
                jdbc.update(update, bucket, start);
            }
        }
        Integer hits = jdbc.queryForObject("SELECT hits FROM rate_limits WHERE bucket = ? AND window_start = ?", Integer.class, bucket, start);
        return hits == null ? 1 : hits;
    }
    private int memory(String key, long now, long len) {
        return windows.compute(key, (k, old) ->
                old == null || now - old.startMillis() >= len ? new Window(now, 1) : new Window(old.startMillis(), old.count() + 1)).count();
    }

    @Scheduled(fixedDelay = 300_000)
    void purge() {
        long now = System.currentTimeMillis();
        for (Iterator<Map.Entry<String, Window>> it = windows.entrySet().iterator(); it.hasNext(); ) {
            if (now - it.next().getValue().startMillis() > 3_600_000) it.remove();
        }
        if (useDb) {
            try { jdbc.update("DELETE FROM rate_limits WHERE window_start < ?", now - 3_600_000); }
            catch (DataAccessException e) { log.warn("No se pudieron limpiar los contadores del limitador: {}", e.getClass().getSimpleName()); }
        }
    }
}