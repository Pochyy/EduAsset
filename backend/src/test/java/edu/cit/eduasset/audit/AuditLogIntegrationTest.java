package edu.cit.eduasset.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import jakarta.persistence.EntityManager;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/** {@code GET /audit-log} (FR-3.24, NFR-S2, NFR-S3) over HTTP against the dev seed. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"test", "dev"})
// Each test rolls back: audit_log is append-only, so it cannot be cleaned between tests.
@Transactional
class AuditLogIntegrationTest {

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
        registry.add("eduasset.jwt.ttl-hours",       () -> "8");
        registry.add("eduasset.supabase.url",        () -> "http://localhost:9999");
        registry.add("eduasset.supabase.secret-key", () -> "test-key");
        registry.add("eduasset.supabase.bucket",     () -> "test-bucket");
        registry.add("eduasset.supabase.signed-url-ttl-seconds", () -> "60");
        registry.add("eduasset.cors.allowed-origins", () -> "http://localhost:5173");
        registry.add("eduasset.seed.path", () -> {
            String base = System.getProperty("user.dir");
            return java.nio.file.Paths.get(base).getParent()
                    .resolve("docs/SEED-DATA.json").toAbsolutePath().toString();
        });
        registry.add("eduasset.seed.user-password",   () -> "DevPassword1!");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;

    private String custodian;
    private String assistant;

    @BeforeEach
    void setUp() throws Exception {
        custodian = tokenFor("custodian@cit.edu", "CENTRAL");
        assistant = tokenFor("lab.assistant@cit.edu", "LAB");
    }

    private String tokenFor(String email, String portal) throws Exception {
        String body = mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"DevPassword1!\",\"portal\":\"%s\"}"
                                .formatted(email, portal)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return body.split("\"token\":\"")[1].split("\"")[0];
    }

    private ResultActions postJson(String token, String path, String json) throws Exception {
        return mvc.perform(post(path)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    private ResultActions log(String token, String query) throws Exception {
        return mvc.perform(get("/audit-log" + query).header("Authorization", "Bearer " + token));
    }

    @Test
    @DisplayName("the custodian reads the log newest first, filtered by record, with who, when and which account")
    void read() throws Exception {
        postJson(custodian, "/units/KB-0150/reprint-qr", "").andExpect(status().isOk());
        em.flush();
        log(custodian, "?size=5")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].action").value("UNIT_QR_REPRINTED"))
                .andExpect(jsonPath("$.content[0].actorName").value("Property Custodian"))
                .andExpect(jsonPath("$.content[0].account").value("custodian@cit.edu"))
                .andExpect(jsonPath("$.content[0].at").exists())
                .andExpect(jsonPath("$.size").value(5));
        log(custodian, "?entityType=unit&entityId=KB-0150")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].entityId", org.hamcrest.Matchers.everyItem(
                        org.hamcrest.Matchers.is("KB-0150"))));
    }

    @Test
    @DisplayName("the log cannot be edited, even directly in the database (NFR-S3)")
    void uneditable() {
        assertThatThrownBy(() -> jdbc.update("UPDATE audit_log SET detail = 'changed'")).isInstanceOf(Exception.class);
    }

    @Test
    @DisplayName("every table has Row Level Security on, closing Supabase's public API (NFR-C2, V7)")
    void rowLevelSecurity() {
        Integer open = jdbc.queryForObject("""
                SELECT count(*) FROM pg_tables t
                  JOIN pg_class c ON c.relname = t.tablename
                  JOIN pg_namespace n ON n.oid = c.relnamespace AND n.nspname = t.schemaname
                 WHERE t.schemaname = 'public' AND t.tablename <> 'flyway_schema_history' AND NOT c.relrowsecurity
                """, Integer.class);
        assertThat(open).isZero();
    }

    @Test
    @DisplayName("lab users cannot read the audit log")
    void labForbidden() throws Exception {
        log(assistant, "").andExpect(status().isForbidden());
    }
}
