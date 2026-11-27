package com.tizaia;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/**
 * Simula una base PostgreSQL creada por el prototipo (Hibernate "update": mismo esquema que V1 más los CHECK de los
 * enums) con datos reales, y comprueba que Flyway la adopta como V1 y aplica V2 y V3 sin perder nada.
 */
class PostgresUpgradeTest {

    @Test
    void unaBaseDelPrototipoSeActualizaSinPerderDatos() throws Exception {
        String url = PgSupport.newDatabaseUrl();
        var ds = new org.postgresql.ds.PGSimpleDataSource();
        ds.setUrl(url);
        ds.setUser("postgres");
        ds.setPassword("postgres");

        String v1 = new String(new ClassPathResource("db/migration/V1__esquema_inicial.sql").getInputStream().readAllBytes(),
                StandardCharsets.UTF_8);
        try (Connection c = ds.getConnection(); Statement s = c.createStatement()) {
            s.execute(v1); // el esquema que ya tenía el prototipo
            s.execute("ALTER TABLE users ADD CONSTRAINT users_plan_check CHECK (plan IN ('NINGUNO','BASICO','AVANZADO'))");
            s.execute("ALTER TABLE payments ADD CONSTRAINT payments_plan_check CHECK (plan IN ('NINGUNO','BASICO','AVANZADO'))");
            s.execute("INSERT INTO users (name, institution, email, password_hash, role, plan, plan_expires_at, created_at) "
                    + "VALUES ('Rector', 'IE Demo', 'viejo@demo.co', 'hash', 'USER', 'BASICO', now() + interval '10 days', now())");
            s.execute("INSERT INTO payments (user_id, plan, amount_cop, session_id, status, created_at) "
                    + "SELECT id, 'BASICO', 20000, 'sim_vieja', 'PAID', now() FROM users WHERE email = 'viejo@demo.co'");
        }

        var result = Flyway.configure().dataSource(ds).locations("classpath:db/migration")
                .baselineOnMigrate(true).baselineVersion("1").load().migrate();
        assertThat(result.migrationsExecuted).isEqualTo(14); // V2..V15 (V1 se adopta como línea base)

        try (Connection c = ds.getConnection(); Statement s = c.createStatement()) {
            ResultSet r = s.executeQuery("SELECT u.plan, u.period_used, u.token_version, u.enabled, p.label, p.monthly_quota "
                    + "FROM users u JOIN plans p ON p.code = u.plan WHERE u.email = 'viejo@demo.co'");
            assertThat(r.next()).isTrue();
            assertThat(r.getString("plan")).isEqualTo("BASICO");
            assertThat(r.getInt("period_used")).isZero();
            assertThat(r.getBoolean("enabled")).isTrue();
            assertThat(r.getInt("monthly_quota")).isEqualTo(100);

            // Las cuentas que ya existían se consideran verificadas (V4) y las tablas nuevas existen (V4, V5, V6)
            ResultSet v = s.executeQuery("SELECT email_verified FROM users WHERE email = 'viejo@demo.co'");
            assertThat(v.next()).isTrue();
            assertThat(v.getBoolean(1)).isTrue();
            for (String table : new String[] {"email_tokens", "attachments", "knowledge_entries", "recovery_codes"}) {
                ResultSet t = s.executeQuery("SELECT count(*) FROM " + table);
                assertThat(t.next()).isTrue();
            }
            // V7: las cuentas existentes quedan sin 2FA y los tokens viejos conservan su fecha de inicio de sesión
            ResultSet tf = s.executeQuery("SELECT two_factor_enabled, two_factor_last_step FROM users WHERE email = 'viejo@demo.co'");
            assertThat(tf.next()).isTrue();
            assertThat(tf.getBoolean(1)).isFalse();
            assertThat(tf.getLong(2)).isZero();
            ResultSet cols = s.executeQuery("SELECT user_agent, ip, family_created_at FROM refresh_tokens LIMIT 1");
            assertThat(cols.getMetaData().getColumnCount()).isEqualTo(3);
            ResultSet k = s.executeQuery("SELECT source, active FROM knowledge_entries LIMIT 1");
            assertThat(k.getMetaData().getColumnCount()).isEqualTo(2);

            ResultSet pay = s.executeQuery("SELECT reference, status FROM payments");
            assertThat(pay.next()).isTrue();
            assertThat(pay.getString("reference")).isEqualTo("sim_vieja"); // session_id renombrada a reference
            assertThat(pay.getString("status")).isEqualTo("PAID");

            // El CHECK viejo ya no impide crear planes nuevos
            s.execute("INSERT INTO plans (code, label, price_cop, rag, monthly_quota, active, sort_order) "
                    + "VALUES ('ANUAL', 'Plan Anual', 900000, TRUE, 5000, TRUE, 3)");
            s.execute("UPDATE users SET plan = 'ANUAL' WHERE email = 'viejo@demo.co'");
        }
    }
}
