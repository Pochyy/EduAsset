package edu.cit.eduasset.config.seed;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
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
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@link SeedPasswordBackfill} against a dev database first seeded with no
 * {@code SEED_USER_PASSWORD} — the state the shared Supabase database was found in, where every
 * {@code password_hash} is null and no account can log in at all.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"test", "dev"})
@Transactional
class SeedPasswordBackfillTest {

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

    @Autowired SeedPasswordBackfill backfill;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;

    private void clearAllPasswords() {
        jdbc.update("UPDATE users SET password_hash = NULL");
        sync();
    }

    /**
     * Drops the persistence context after a raw-JDBC write.
     *
     * <p>The backfill updates through {@code JdbcTemplate}, which Hibernate's first-level cache
     * knows nothing about: a {@code UserEntity} already loaded by an earlier login in this same
     * test transaction would be handed back with its stale null hash. In production the backfill
     * runs at boot, in its own transaction, before any request has loaded a user — this is a
     * test-harness concern only.
     */
    private void sync() {
        em.flush();
        em.clear();
    }

    private int withPassword() {
        Integer n = jdbc.queryForObject(
                "SELECT count(*) FROM users WHERE password_hash IS NOT NULL", Integer.class);
        return n == null ? 0 : n;
    }

    private String hashOf(String userId) {
        return jdbc.queryForObject("SELECT password_hash FROM users WHERE id = ?",
                String.class, userId);
    }

    private int login(String email, String portal) throws Exception {
        return mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"DevPassword1!","portal":"%s"}
                                """.formatted(email, portal)))
                .andReturn().getResponse().getStatus();
    }

    @Test
    @DisplayName("it gives every loginable seed account a password when none has one")
    void fillsMissingPasswords() throws Exception {
        clearAllPasswords();
        assertThat(withPassword()).isZero();

        backfill.run();
        sync();

        // Four of the five seed accounts have a portal; TECHNICIAN has none and stays null.
        assertThat(withPassword()).isEqualTo(4);
        assertThat(hashOf("usr_05")).isNull();
    }

    @Test
    @DisplayName("the password it sets actually works at the login endpoint")
    void backfilledPasswordLogsIn() throws Exception {
        clearAllPasswords();
        assertThat(login("lab.assistant@cit.edu", "LAB")).as("login before backfill").isEqualTo(401);

        backfill.run();
        sync();

        assertThat(login("lab.assistant@cit.edu", "LAB")).isEqualTo(200);
        assertThat(login("custodian@cit.edu", "CENTRAL")).isEqualTo(200);
    }

    @Test
    @DisplayName("it never overwrites a password that is already set")
    void doesNotOverwriteExistingPasswords() throws Exception {
        String before = hashOf("usr_04");
        assertThat(before).isNotNull();

        backfill.run();
        sync();

        assertThat(hashOf("usr_04")).isEqualTo(before);
    }

    @Test
    @DisplayName("running it twice does not rehash what it already set")
    void isIdempotent() throws Exception {
        clearAllPasswords();
        backfill.run();
        sync();
        String afterFirst = hashOf("usr_04");

        backfill.run();
        sync();

        assertThat(hashOf("usr_04")).isEqualTo(afterFirst);
    }

    @Test
    @DisplayName("each account gets its own salted hash")
    void hashesAreSaltedPerAccount() throws Exception {
        clearAllPasswords();

        backfill.run();
        sync();

        assertThat(hashOf("usr_03")).isNotEqualTo(hashOf("usr_04"));
    }

    @Test
    @DisplayName("after the backfill a lab user can log in and submit a requisition")
    void labUserCanLogInAndSubmit() throws Exception {
        clearAllPasswords();

        backfill.run();
        sync();

        String token = mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"lab.assistant@cit.edu","password":"DevPassword1!","portal":"LAB"}
                                """))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()
                .split("\"token\":\"")[1].split("\"")[0];

        mvc.perform(post("/requisitions")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"itemId":"CTN","quantity":1,"labId":"WIL-LAB-3","justification":null}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.band").value("NORMAL"))
                .andExpect(jsonPath("$.status").value("PROCESSED"));
    }
}
