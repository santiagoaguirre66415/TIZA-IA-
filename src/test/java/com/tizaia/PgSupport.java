package com.tizaia;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.test.context.DynamicPropertyRegistry;

/** Un PostgreSQL real (binarios embebidos, sin Docker) compartido por las pruebas *PostgresTest. */
final class PgSupport {
    private PgSupport() {}

    private static final EmbeddedPostgres PG;
    private static final AtomicInteger DBS = new AtomicInteger();

    static {
        try {
            PG = EmbeddedPostgres.builder().start();
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try { PG.close(); } catch (IOException ignored) { /* al salir */ }
        }));
    }

    static EmbeddedPostgres server() { return PG; }

    /** Crea una base vacía y devuelve su URL JDBC. */
    static String newDatabaseUrl() {
        String name = "tiza_" + DBS.incrementAndGet();
        try (Connection c = PG.getPostgresDatabase().getConnection(); Statement s = c.createStatement()) {
            s.execute("CREATE DATABASE " + name);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        return PG.getJdbcUrl("postgres", name);
    }

    /** Apunta la aplicación de prueba a una base PostgreSQL nueva. */
    static void useNewDatabase(DynamicPropertyRegistry registry) {
        String url = newDatabaseUrl();
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> "postgres");
        registry.add("spring.datasource.password", () -> "postgres");
    }
}
