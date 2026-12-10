package com.tizaia.security;

import com.tizaia.web.ApiException;
import com.tizaia.config.AppSecrets;
import java.time.Duration;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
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
 * para que no se deshaga si la petición que lo causó falla. Si la base no responde, las peticiones limitadas se rechazan.
 * Con {@code tiza.rate-limit.store=memory} se usa solo la memoria (pruebas o una sola instancia).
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
    private final byte[] bucketKey;

    @Autowired
    public RateLimiter(JdbcTemplate jdbc, PlatformTransactionManager tm,
                       @Value("${tiza.rate-limit.store:db}") String store,
                       AppSecrets secrets) {
        this(jdbc, tm, store, secrets.jwtKey());
    }

    /** Constructor de apoyo para instancias de prueba creadas manualmente. */
    public RateLimiter(JdbcTemplate jdbc, PlatformTransactionManager tm, String store) {
        this(jdbc, tm, store, "test-only-rate-limit-key-not-for-production".getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    /** Construcción para pruebas de concurrencia que simulan otra réplica con el mismo secreto. */
    public RateLimiter(JdbcTemplate jdbc, PlatformTransactionManager tm, String store, String jwtSecret) {
        this(jdbc, tm, store, jwtSecret.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private RateLimiter(JdbcTemplate jdbc, PlatformTransactionManager tm, String store, byte[] bucketKey) {
        this.jdbc = jdbc;
        this.bucketKey = bucketKey.clone();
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
        double hits;
        if (useDb) {
            try {
                // Ventana deslizante aproximada: lo de esta ventana más lo de la anterior, ponderado por cuánto se solapa con
                // el último periodo. Sin esto, quien reparte sus intentos justo en el cambio de ventana podría hacer casi el doble.
                double previousWeight = (double) (len - (now - start)) / len;
                hits = tx.execute(s -> increment(key, start) + previous(key, start - len) * previousWeight
                        // Lee temporalmente los buckets SHA-256 anteriores al HMAC para que el despliegue no reinicie límites.
                        + legacyCount(key, start) + legacyCount(key, start - len) * previousWeight);
            } catch (DataAccessException e) {
                log.error("Limitador compartido no disponible ({}); se rechaza la petición para no debilitar el control de intentos", e.getClass().getSimpleName());
                throw new ApiException(503, "El servicio no está disponible temporalmente. Inténtalo de nuevo.");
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
        String bucket = bucketOf(key);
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
    /** Intentos de la ventana anterior (0 si no hubo). */
    private int previous(String key, long previousStart) {
        String bucket = bucketOf(key);
        List<Integer> r = jdbc.queryForList("SELECT hits FROM rate_limits WHERE bucket = ? AND window_start = ?", Integer.class, bucket, previousStart);
        return r.isEmpty() ? 0 : r.get(0);
    }
    /** Lee los contadores antiguos solo durante su TTL de una hora; nunca escribe hashes sin clave. */
    private int legacyCount(String key, long start) {
        String legacy = java.util.HexFormat.of().formatHex(sha256(key));
        List<Integer> r = jdbc.queryForList("SELECT hits FROM rate_limits WHERE bucket = ? AND window_start = ?", Integer.class, legacy, start);
        return r.isEmpty() ? 0 : r.get(0);
    }
    private static byte[] sha256(String key) {
        try { return java.security.MessageDigest.getInstance("SHA-256").digest(key.getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    /** HMAC evita que correos e IP almacenados en la tabla se recuperen mediante un diccionario de candidatos. */
    public String bucketOf(String key) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(bucketKey, "HmacSHA256"));
            mac.update("tiza-rate-limit:v1:".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(mac.doFinal(key.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.GeneralSecurityException e) { throw new IllegalStateException(e); }
    }

    private int memory(String key, long now, long len) {
        String bucket = bucketOf(key);
        return windows.compute(bucket, (k, old) ->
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
