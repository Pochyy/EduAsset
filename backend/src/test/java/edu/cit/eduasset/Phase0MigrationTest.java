package edu.cit.eduasset;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.*;

/**
 * Phase 0 smoke test.
 * Starts with an embedded Postgres (no Docker required), runs the V1 Flyway migration,
 * and runs the dev seed loader to confirm the initial data loads cleanly.
 */
@SpringBootTest
@ActiveProfiles({"test", "dev"})
class Phase0MigrationTest {

    static EmbeddedPostgres pg;

    static {
        try {
            pg = EmbeddedPostgres.start();
        } catch (Exception ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",        () -> pg.getJdbcUrl("postgres", "postgres"));
        registry.add("spring.datasource.username",   () -> "postgres");
        registry.add("spring.datasource.password",   () -> "");
        registry.add("eduasset.jwt.secret",          () -> "test-secret-not-for-production-32ch!");
        registry.add("eduasset.supabase.url",        () -> "http://localhost:9999");
        registry.add("eduasset.supabase.secret-key", () -> "test-key");
        registry.add("eduasset.supabase.bucket",     () -> "test-bucket");
        registry.add("eduasset.supabase.signed-url-ttl-seconds", () -> "60");
        registry.add("eduasset.cors.allowed-origins", () -> "http://localhost:5173");
        // Resolve seed path relative to this source file's location: backend/ → project root → docs/
        registry.add("eduasset.seed.path", () -> {
            String base = System.getProperty("user.dir"); // backend/
            return java.nio.file.Paths.get(base).getParent()
                    .resolve("docs/SEED-DATA.json").toAbsolutePath().toString();
        });
        registry.add("eduasset.seed.user-password",   () -> "DevPassword1!");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    }

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void migrationCreatesAllTables() {
        assertTableExists("users");
        assertTableExists("items");
        assertTableExists("units");
        assertTableExists("machine_slots");
        assertTableExists("consumable_lots");
        assertTableExists("delivery_records");
        assertTableExists("requisitions");
        assertTableExists("turnovers");
        assertTableExists("incidents");
        assertTableExists("work_orders");
        assertTableExists("repair_invoices");
        assertTableExists("replacements");
        assertTableExists("reconciliation_sessions");
        assertTableExists("audit_flags");
        assertTableExists("audit_log");
        assertTableExists("intake_sessions");
    }

    @Test
    void seedLoadsUsers() {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM users", Integer.class);
        assertThat(count).as("seed users").isGreaterThanOrEqualTo(4);
    }

    @Test
    void seedLoadsItems() {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM items", Integer.class);
        assertThat(count).as("seed items").isGreaterThanOrEqualTo(10);
    }

    @Test
    void seedLoadsUnitsAndSlots() {
        Integer units = jdbc.queryForObject("SELECT count(*) FROM units", Integer.class);
        Integer slots = jdbc.queryForObject("SELECT count(*) FROM machine_slots", Integer.class);
        assertThat(units).as("seed units").isGreaterThan(0);
        assertThat(slots).as("seed machine slots").isGreaterThan(0);
    }

    @Test
    void auditLogIsAppendOnly() {
        jdbc.update("""
            INSERT INTO audit_log (id, at, actor_id, actor_name, account, action, entity_type, entity_id)
            VALUES ('test-append-only', now(), 'system', 'System', 'system@eduasset.local',
                    'TEST', 'UNIT', 'TEST-TRIGGER')
            """);
        assertThatThrownBy(() ->
            jdbc.update("UPDATE audit_log SET detail = 'tampered' WHERE id = 'test-append-only'"))
            .as("audit_log UPDATE must be blocked by trigger")
            .isInstanceOf(Exception.class);
    }

    private void assertTableExists(String table) {
        Integer count = jdbc.queryForObject(
            "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public' AND table_name = ?",
            Integer.class, table);
        assertThat(count).as("table %s exists", table).isEqualTo(1);
    }
}
