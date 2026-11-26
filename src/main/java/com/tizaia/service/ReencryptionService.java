package com.tizaia.service;

import com.tizaia.config.AppSecrets;
import com.tizaia.security.CryptoService;
import com.tizaia.web.ApiException;
import jakarta.annotation.PreDestroy;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Migra los datos cifrados con una clave anterior a la clave actual (rotación de la clave maestra). Recorre cada tabla
 * por lotes, cada lote en su propia transacción y cada fila con una condición optimista (no pisa una escritura
 * concurrente). Es idempotente: se puede repetir, y las filas que ya están con la clave actual se ignoran.
 */
@Service
public class ReencryptionService {

    private static final Logger log = LoggerFactory.getLogger(ReencryptionService.class);

    public record Table(String name, String idColumn, String ownerSql, List<String> columns, int batch) {}
    public record Status(String currentKeyId, List<String> knownKeyIds, Map<String, Long> pending, boolean running,
                         Instant startedAt, Instant finishedAt, Map<String, Long> migrated, long failed) {}

    private static final List<Table> TABLES = List.of(
            new Table("users", "id", "id", List.of("two_factor_secret_enc"), 100),
            new Table("conversations", "id", "owner_id", List.of("title_enc"), 200),
            new Table("messages", "m.id", "c.owner_id", List.of("m.content_enc"), 100),
            new Table("attachments", "id", "owner_id", List.of("name_enc", "content_enc"), 10));

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final CryptoService crypto;
    private final AppSecrets secrets;
    private final AuditService audit;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> new Thread(r, "reencrypt"));
    private final AtomicReference<Run> run = new AtomicReference<>();

    private static final class Run {
        volatile boolean running = true;
        final Instant startedAt = Instant.now();
        volatile Instant finishedAt;
        final Map<String, Long> migrated = new LinkedHashMap<>();
        volatile long failed;
    }

    public ReencryptionService(JdbcTemplate jdbc, PlatformTransactionManager tm, CryptoService crypto,
                               AppSecrets secrets, AuditService audit) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(tm);
        this.crypto = crypto;
        this.secrets = secrets;
        this.audit = audit;
    }

    @PreDestroy
    void shutdown() { executor.shutdownNow(); }

    public Status status() {
        Run r = run.get();
        Map<String, Long> pending = new LinkedHashMap<>();
        for (Table t : TABLES) pending.put(t.name(), countPending(t));
        return new Status(crypto.currentKeyId(), List.copyOf(secrets.keyring().keySet()), pending,
                r != null && r.running, r == null ? null : r.startedAt, r == null ? null : r.finishedAt,
                r == null ? Map.of() : Map.copyOf(r.migrated), r == null ? 0 : r.failed);
    }

    /** Inicia la migración en segundo plano. Responde 409 si ya hay una en curso. */
    public void start(Long actorId, String ip) {
        Run next = new Run();
        Run current = run.get();
        if (current != null && current.running) throw new ApiException(409, "Ya hay una migración en curso");
        if (!run.compareAndSet(current, next)) throw new ApiException(409, "Ya hay una migración en curso");
        audit.record(actorId, "ADMIN_REENCRYPT_START", "clave=" + crypto.currentKeyId(), ip);
        executor.execute(() -> {
            try {
                for (Table t : TABLES) next.migrated.put(t.name(), migrate(t, next));
                audit.record(actorId, "ADMIN_REENCRYPT_DONE", "migrados=" + next.migrated + " fallidos=" + next.failed, ip);
            } catch (RuntimeException e) {
                log.error("La migración de la clave de cifrado se interrumpió", e);
            } finally {
                next.finishedAt = Instant.now();
                next.running = false;
            }
        });
    }

    /** Una pasada por la tabla con cursor por id. Devuelve cuántas filas se migraron. */
    long migrate(Table t, Run runState) {
        String like = "k" + crypto.currentKeyId() + ":%";
        long migrated = 0, cursor = 0;
        while (true) {
            final long from = cursor;
            List<Map<String, Object>> rows = jdbc.queryForList(selectSql(t), selectArgs(t, like, from));
            if (rows.isEmpty()) return migrated;
            for (Map<String, Object> row : rows) {
                long id = ((Number) row.get("rid")).longValue();
                long owner = ((Number) row.get("owner")).longValue();
                cursor = Math.max(cursor, id);
                try {
                    migrated += tx.execute(s -> migrateRow(t, id, owner, row)) ? 1 : 0;
                } catch (RuntimeException e) { // una fila ilegible no debe detener las demás
                    runState.failed++;
                    log.error("No se pudo migrar {} id={}: {}", t.name(), id, e.getClass().getSimpleName());
                }
            }
        }
    }

    private boolean migrateRow(Table t, long id, long owner, Map<String, Object> row) {
        StringBuilder set = new StringBuilder();
        StringBuilder where = new StringBuilder();
        java.util.ArrayList<Object> args = new java.util.ArrayList<>();
        java.util.ArrayList<Object> whereArgs = new java.util.ArrayList<>();
        for (String col : t.columns()) {
            String alias = alias(col);
            String old = (String) row.get(alias);
            if (old == null || !crypto.needsRotation(old)) continue;
            if (set.length() > 0) { set.append(", "); where.append(" and "); }
            set.append(bare(col)).append(" = ?");
            args.add(crypto.reencrypt(owner, old));
            where.append(bare(col)).append(" = ?");
            whereArgs.add(old);
        }
        if (set.length() == 0) return false;
        args.add(id);
        args.addAll(whereArgs);
        int n = jdbc.update("update " + t.name() + " set " + set + " where id = ? and " + where, args.toArray());
        return n > 0; // 0 = otra escritura cambió la fila entre medias; se reintentará en la siguiente ejecución
    }

    // ---------- SQL (portable H2/PostgreSQL) ----------

    /** Cada columna cifrada aporta un "col is not null and col not like ?"; el cursor es el último "?". */
    private static String notCurrent(Table t) {
        StringBuilder cond = new StringBuilder();
        for (String col : t.columns()) {
            if (cond.length() > 0) cond.append(" or ");
            cond.append(col).append(" is not null and ").append(col).append(" not like ?");
        }
        return cond.toString();
    }

    private static String selectSql(Table t) {
        StringBuilder cols = new StringBuilder();
        for (String col : t.columns()) cols.append(", ").append(col).append(" as ").append(bare(col));
        return "select " + t.idColumn() + " as rid, " + t.ownerSql() + " as owner" + cols + " from " + from(t)
                + " where (" + notCurrent(t) + ") and " + t.idColumn() + " > ? order by " + t.idColumn() + " limit " + t.batch();
    }

    private static Object[] selectArgs(Table t, String like, long cursor) {
        Object[] args = new Object[t.columns().size() + 1];
        java.util.Arrays.fill(args, like);
        args[args.length - 1] = cursor;
        return args;
    }

    private long countPending(Table t) {
        Object[] args = new Object[t.columns().size()];
        java.util.Arrays.fill(args, "k" + crypto.currentKeyId() + ":%");
        Long n = jdbc.queryForObject("select count(*) from " + from(t) + " where " + notCurrent(t), Long.class, args);
        return n == null ? 0 : n;
    }

    private static String from(Table t) {
        return t.name().equals("messages") ? "messages m join conversations c on c.id = m.conversation_id" : t.name();
    }

    private static String alias(String col) { return bare(col); }

    private static String bare(String col) { int dot = col.indexOf('.'); return dot >= 0 ? col.substring(dot + 1) : col; }
}