package edu.cit.eduasset.config.seed;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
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
 * {@link RequisitionBaselineBackfill} against a database that was already seeded before V2 existed
 * — the state the shared Supabase dev database is in, where {@link DevSeedLoader} skips because
 * users exist and so never delivers the baselines or the lab users' {@code lab_id}.
 *
 * <p>Each test recreates that state (lab users with a null lab, no baseline rows), runs the
 * backfill, and checks it filled exactly the gaps, left everything else alone, and is a no-op the
 * second time. The last test takes a lab user from login through to a submitted requisition, which
 * is the thing that was impossible before the backfill.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"test", "dev"})
@Transactional
class RequisitionBaselineBackfillTest {

    /** 3 labs x 6 items in docs/SEED-DATA.json requisitionBaselines. */
    private static final int SEED_BASELINE_ROWS = 18;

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

    @Autowired RequisitionBaselineBackfill backfill;
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;

    /** Puts the database back into its pre-V2 shape: no baselines, lab users with no lab. */
    @BeforeEach
    void simulatePreV2Database() {
        jdbc.update("DELETE FROM lab_item_baselines");
        jdbc.update("UPDATE users SET lab_id = NULL WHERE role IN ('LAB_ASSISTANT', 'LAB_MANAGER')");
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM " + sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    private String labOf(String userId) {
        return jdbc.queryForObject("SELECT lab_id FROM users WHERE id = ?", String.class, userId);
    }

    @Test
    @DisplayName("it inserts the baselines the pre-V2 database is missing")
    void insertsMissingBaselines() throws Exception {
        assertThat(count("lab_item_baselines")).isZero();

        backfill.run();
        em.flush();

        assertThat(count("lab_item_baselines")).isEqualTo(SEED_BASELINE_ROWS);
        // Filed against the current term, not a hard-coded one.
        assertThat(count("lab_item_baselines b JOIN terms t ON t.term_id = b.term_id"
                + " WHERE NOT t.is_current")).isZero();
        // The delta's figures: TNR H_base 8 with 5 already used this term.
        assertThat(count("lab_item_baselines WHERE item_id = 'TNR' AND lab_id = 'WIL-LAB-3'"
                + " AND baseline_volume = 8 AND current_term_volume = 5")).isEqualTo(1);
        // THRM is the no-baseline item.
        assertThat(count("lab_item_baselines WHERE item_id = 'THRM' AND baseline_volume = 0"))
                .isEqualTo(3);
    }

    @Test
    @DisplayName("it assigns a lab to lab users that have none")
    void assignsLabsToLabUsers() throws Exception {
        assertThat(labOf("usr_04")).isNull();

        backfill.run();
        em.flush();

        assertThat(labOf("usr_04")).isEqualTo("WIL-LAB-3");
        assertThat(labOf("usr_03")).isEqualTo("WIL-LAB-1");
    }

    @Test
    @DisplayName("it leaves central users without a lab")
    void doesNotGiveCentralUsersALab() throws Exception {
        backfill.run();
        em.flush();

        assertThat(labOf("usr_01")).isNull();   // CENTRAL_CUSTODIAN
        assertThat(labOf("usr_02")).isNull();   // SECOND_APPROVER
        assertThat(labOf("usr_05")).isNull();   // TECHNICIAN
    }

    @Test
    @DisplayName("running it twice changes nothing the second time")
    void isIdempotent() throws Exception {
        backfill.run();
        em.flush();
        int afterFirst = count("lab_item_baselines");
        String labAfterFirst = labOf("usr_04");

        backfill.run();
        em.flush();

        assertThat(count("lab_item_baselines")).isEqualTo(afterFirst);
        assertThat(labOf("usr_04")).isEqualTo(labAfterFirst);
    }

    @Test
    @DisplayName("it does not overwrite a lab's own consumption figures")
    void doesNotOverwriteExistingBaselines() throws Exception {
        backfill.run();
        em.flush();
        // A lab that has consumed since the row was created.
        jdbc.update("UPDATE lab_item_baselines SET current_term_volume = 99, baseline_volume = 42"
                + " WHERE lab_id = 'WIL-LAB-3' AND item_id = 'TNR'");

        backfill.run();
        em.flush();

        assertThat(count("lab_item_baselines WHERE lab_id = 'WIL-LAB-3' AND item_id = 'TNR'"
                + " AND current_term_volume = 99 AND baseline_volume = 42")).isEqualTo(1);
    }

    @Test
    @DisplayName("it does not move a lab user who has already been assigned elsewhere")
    void doesNotReassignAnExistingLab() throws Exception {
        jdbc.update("UPDATE users SET lab_id = 'WIL-LAB-2' WHERE id = 'usr_04'");

        backfill.run();
        em.flush();

        assertThat(labOf("usr_04")).isEqualTo("WIL-LAB-2");
    }

    @Test
    @DisplayName("after the backfill a lab user can log in and submit a requisition")
    void labUserCanLogInAndSubmit() throws Exception {
        backfill.run();
        em.flush();

        String token = mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"lab.assistant@cit.edu","password":"DevPassword1!","portal":"LAB"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.role").value("LAB_ASSISTANT"))
                .andReturn().getResponse().getContentAsString()
                .split("\"token\":\"")[1].split("\"")[0];

        mvc.perform(post("/requisitions")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"itemId":"CTN","quantity":1,"labId":"WIL-LAB-3","justification":null}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.labId").value("WIL-LAB-3"))
                .andExpect(jsonPath("$.expectedVolume").value(10.0))
                .andExpect(jsonPath("$.variancePercent").value(10.0))
                .andExpect(jsonPath("$.band").value("NORMAL"))
                .andExpect(jsonPath("$.status").value("PROCESSED"));
    }

    @Test
    @DisplayName("without the backfill the same submission is refused, which is the bug it fixes")
    void withoutBackfillTheSubmissionFails() throws Exception {
        String token = mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"lab.assistant@cit.edu","password":"DevPassword1!","portal":"LAB"}
                                """))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()
                .split("\"token\":\"")[1].split("\"")[0];

        // No lab on the user: canAccessLab is false for every lab, so the request is forbidden.
        mvc.perform(post("/requisitions")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"itemId":"CTN","quantity":1,"labId":"WIL-LAB-3","justification":null}
                                """))
                .andExpect(status().isForbidden());
    }
}
