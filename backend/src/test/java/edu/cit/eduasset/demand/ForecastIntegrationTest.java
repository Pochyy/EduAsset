package edu.cit.eduasset.demand;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import jakarta.persistence.EntityManager;
import java.time.OffsetDateTime;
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
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Module 1 forecasting over HTTP against the real V1 schema and the dev seed.
 *
 * <p>Note on the seed: {@code docs/SEED-DATA.json} contains no issuance history and only one term,
 * so straight from the seed every item is {@code NO_RECENT_USE}. The contract's §5 worked example
 * is reproduced by inserting the issuance rows it implies (3 in the last 14 days, 4 in the
 * seasonal window), which is what {@link #contractExampleEndToEnd()} does.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"test", "dev"})
// Each test rolls back: tests mutate policy and per-item settings, and audit_log cannot be cleaned
// between them because the append-only trigger blocks DELETE.
@Transactional
class ForecastIntegrationTest {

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

    /**
     * Pushes pending JPA writes to the database. Needed because these tests run in one rolled-back
     * transaction and assert with raw JDBC, which does not see the Hibernate session's unflushed
     * inserts.
     */
    private void flush() {
        em.flush();
    }

    private String custodianToken;
    private String labToken;

    @BeforeEach
    void login() throws Exception {
        custodianToken = tokenFor("custodian@cit.edu", "CENTRAL");
        labToken = tokenFor("lab.assistant@cit.edu", "LAB");
        // Each test starts from a clean issuance history.
        jdbc.update("DELETE FROM item_issuances");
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

    /** Records {@code n} issuances for an item, {@code daysAgo} days back. */
    private void issue(String itemId, int n, int daysAgo) {
        for (int i = 0; i < n; i++) {
            jdbc.update("""
                    INSERT INTO item_issuances (item_id, quantity, source, actor_id, issued_at)
                    VALUES (?, 1, 'SEED', 'usr_01', ?)
                    """,
                    itemId, OffsetDateTime.now().minusDays(daysAgo));
        }
    }

    // -------------------------------------------------------------------------
    // Seed reality
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("seed has no issuance history, so every item is NO_RECENT_USE with derived stock")
    void seedYieldsNoRecentUse() throws Exception {
        // TNR: 2 IN_STOCK units, no lots -> stock 2 (the contract's worked-example stock).
        mvc.perform(get("/items/TNR/forecast").header("Authorization", "Bearer " + custodianToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itemId").value("TNR"))
                .andExpect(jsonPath("$.stock").value(2))
                .andExpect(jsonPath("$.burnRate").value(0.00))
                .andExpect(jsonPath("$.basis").value("NO_RECENT_USE"))
                .andExpect(jsonPath("$.status").value("NO_RECENT_USE"))
                .andExpect(jsonPath("$.daysToDepletion").value(nullValue()))
                .andExpect(jsonPath("$.leadTimeDays").value(21))
                .andExpect(jsonPath("$.safetyBufferDays").value(7))
                .andExpect(jsonPath("$.triggerDays").value(28));

        // A4 is lot-tracked: qty_on_hand 40.
        mvc.perform(get("/items/A4/forecast").header("Authorization", "Bearer " + custodianToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stock").value(40))
                .andExpect(jsonPath("$.status").value("NO_RECENT_USE"));

        // THRM lot: qty_on_hand 10.
        mvc.perform(get("/items/THRM/forecast").header("Authorization", "Bearer " + custodianToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stock").value(10));

        // KB_USB: 6 IN_STOCK units out of 10 records.
        mvc.perform(get("/items/KB_USB/forecast").header("Authorization", "Bearer " + custodianToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stock").value(6));
    }

    // -------------------------------------------------------------------------
    // The contract's worked example, end to end
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("TNR with the contract's issuance history returns the §5 worked example")
    void contractExampleEndToEnd() throws Exception {
        // 3 issues inside the 14-day window.
        issue("TNR", 3, 2);

        mvc.perform(get("/items/TNR/forecast").header("Authorization", "Bearer " + custodianToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itemId").value("TNR"))
                .andExpect(jsonPath("$.name").value("HP LaserJet Toner W9004MC"))
                .andExpect(jsonPath("$.stock").value(2))
                .andExpect(jsonPath("$.brWindow").value(0.21))
                .andExpect(jsonPath("$.burnRate").value(0.21))
                .andExpect(jsonPath("$.windowDays").value(14))
                .andExpect(jsonPath("$.basis").value("14_DAY"))
                .andExpect(jsonPath("$.daysToDepletion").value(9.3))
                .andExpect(jsonPath("$.leadTimeDays").value(21))
                .andExpect(jsonPath("$.safetyBufferDays").value(7))
                .andExpect(jsonPath("$.triggerDays").value(28))
                .andExpect(jsonPath("$.status").value("ALERT_PR_DRAFTED"))
                .andExpect(jsonPath("$.projectedDemand").value(6));
    }

    @Test
    @DisplayName("an item with 2 issues in 14 days falls back to the 42-day low-volume window")
    void lowVolumeWindowOverHttp() throws Exception {
        // 2 issues recently (< threshold 3) plus 4 older ones still inside 42 days -> 6 / 42.
        issue("TNR", 2, 3);
        issue("TNR", 4, 30);

        mvc.perform(get("/items/TNR/forecast").header("Authorization", "Bearer " + custodianToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.windowDays").value(42))
                .andExpect(jsonPath("$.basis").value("42_DAY_LOW_VOLUME"))
                .andExpect(jsonPath("$.brWindow").value(0.14));
    }

    // -------------------------------------------------------------------------
    // Reorder alerts
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("reorder-alerts tabs split alerting from non-alerting items")
    void reorderAlertTabs() throws Exception {
        issue("TNR", 3, 2);   // -> ALERT_PR_DRAFTED

        mvc.perform(get("/reorder-alerts").param("tab", "ALERT")
                        .header("Authorization", "Bearer " + custodianToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.itemId == 'TNR')]").exists())
                .andExpect(jsonPath("$[?(@.status != 'ALERT_PR_DRAFTED')]").doesNotExist());

        mvc.perform(get("/reorder-alerts").param("tab", "OK")
                        .header("Authorization", "Bearer " + custodianToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.itemId == 'TNR')]").doesNotExist());

        // ALL returns the whole catalogue (15 seed items).
        mvc.perform(get("/reorder-alerts")
                        .header("Authorization", "Bearer " + custodianToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(15));
    }

    @Test
    @DisplayName("recalculate refreshes item_forecasts and writes one audit entry")
    void recalculateAudits() throws Exception {
        issue("TNR", 3, 2);

        mvc.perform(post("/reorder-alerts/recalculate")
                        .header("Authorization", "Bearer " + custodianToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(15));

        flush();

        Integer stored = jdbc.queryForObject(
                "SELECT count(*) FROM item_forecasts WHERE item_id = 'TNR'", Integer.class);
        assertThat(stored).as("forecast row persisted").isEqualTo(1);

        String basis = jdbc.queryForObject(
                "SELECT basis FROM item_forecasts WHERE item_id = 'TNR'", String.class);
        assertThat(basis).isEqualTo("14_DAY");

        Integer audits = jdbc.queryForObject("""
                SELECT count(*) FROM audit_log
                 WHERE action = 'FORECAST_RECALCULATED' AND actor_id = 'usr_01'
                """, Integer.class);
        assertThat(audits).as("recalculate is audited").isGreaterThanOrEqualTo(1);
    }

    // -------------------------------------------------------------------------
    // forecast-settings validation (lead time 1-365, buffer 0-30)
    // -------------------------------------------------------------------------

    /** SRS/SDD v1.0: 14-21 days is the default, not a limit; a measured median may replace it. */
    @Test
    @DisplayName("lead time outside the 14-21 default is accepted; 1 and 365 are the bounds")
    void leadTimeLimits() throws Exception {
        assertSettings(10, 7, status().isOk());
        assertSettings(30, 7, status().isOk());
        assertSettings(1, 7, status().isOk());
        assertSettings(365, 7, status().isOk());
        assertSettings(0, 7, status().isBadRequest());
        assertSettings(366, 7, status().isBadRequest());
    }

    @Test
    @DisplayName("safety buffer is accepted at 0 and 30 and rejected at -1 and 31")
    void safetyBufferLimits() throws Exception {
        assertSettings(21, 0, status().isOk());
        assertSettings(21, 30, status().isOk());
        assertSettings(21, -1, status().isBadRequest());
        assertSettings(21, 31, status().isBadRequest());
    }

    @Test
    @DisplayName("a rejected forecast-settings value names the offending field")
    void settingsValidationNamesField() throws Exception {
        mvc.perform(put("/items/TNR/forecast-settings")
                        .header("Authorization", "Bearer " + custodianToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"leadTimeDays\":0,\"safetyBufferDays\":7}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[?(@.field == 'leadTimeDays')]").exists());
    }

    @Test
    @DisplayName("a successful forecast-settings change is persisted and audited")
    void settingsChangeIsAudited() throws Exception {
        mvc.perform(put("/items/TNR/forecast-settings")
                        .header("Authorization", "Bearer " + custodianToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"leadTimeDays\":14,\"safetyBufferDays\":10}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.leadTimeDays").value(14))
                .andExpect(jsonPath("$.safetyBufferDays").value(10))
                // triggerDays follows the new settings: 14 + 10
                .andExpect(jsonPath("$.triggerDays").value(24));

        flush();

        Integer n = jdbc.queryForObject("""
                SELECT count(*) FROM audit_log
                 WHERE action = 'FORECAST_SETTINGS_UPDATED' AND entity_id = 'TNR'
                """, Integer.class);
        assertThat(n).isEqualTo(1);

        String detail = jdbc.queryForObject("""
                SELECT detail FROM audit_log
                 WHERE action = 'FORECAST_SETTINGS_UPDATED' AND entity_id = 'TNR'
                """, String.class);
        assertThat(detail).contains("21 -> 14").contains("7 -> 10");
    }

    private void assertSettings(int lead, int buffer, ResultMatcher expected) throws Exception {
        mvc.perform(put("/items/TNR/forecast-settings")
                        .header("Authorization", "Bearer " + custodianToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"leadTimeDays\":%d,\"safetyBufferDays\":%d}"
                                .formatted(lead, buffer)))
                .andExpect(expected);
    }

    // -------------------------------------------------------------------------
    // Role checks
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("lab users cannot change forecast settings, policy, or recalculate")
    void centralOnlyEndpointsRefuseLabUsers() throws Exception {
        mvc.perform(put("/items/TNR/forecast-settings")
                        .header("Authorization", "Bearer " + labToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"leadTimeDays\":21,\"safetyBufferDays\":7}"))
                .andExpect(status().isForbidden());

        mvc.perform(get("/reorder-alerts").header("Authorization", "Bearer " + labToken))
                .andExpect(status().isForbidden());

        mvc.perform(post("/reorder-alerts/recalculate")
                        .header("Authorization", "Bearer " + labToken))
                .andExpect(status().isForbidden());

        mvc.perform(get("/settings/policy").header("Authorization", "Bearer " + labToken))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("an unauthenticated forecast read is rejected")
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/items/TNR/forecast")).andExpect(status().isUnauthorized());
    }

    // -------------------------------------------------------------------------
    // /settings/policy
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("policy returns the seed values")
    void policyReturnsSeedValues() throws Exception {
        mvc.perform(get("/settings/policy").header("Authorization", "Bearer " + custodianToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.varianceNormalPct").value(25))
                .andExpect(jsonPath("$.varianceLockPct").value(50))
                .andExpect(jsonPath("$.forecastWindowDays").value(14))
                .andExpect(jsonPath("$.lowVolumeWindowDays").value(42))
                .andExpect(jsonPath("$.lowVolumeIssueThreshold").value(3))
                .andExpect(jsonPath("$.berThresholdPct").value(50))
                .andExpect(jsonPath("$.dormantDays").value(60))
                .andExpect(jsonPath("$.lotUnitCostCutoff").value(500));
    }

    @Test
    @DisplayName("policy update is persisted and audited")
    void policyUpdateIsAudited() throws Exception {
        mvc.perform(put("/settings/policy")
                        .header("Authorization", "Bearer " + custodianToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(policyJson(30, 60, 14, 42, 3, 50, 60, 500)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.varianceNormalPct").value(30))
                .andExpect(jsonPath("$.varianceLockPct").value(60));

        flush();

        Integer n = jdbc.queryForObject(
                "SELECT count(*) FROM audit_log WHERE action = 'POLICY_UPDATED'", Integer.class);
        assertThat(n).isEqualTo(1);
    }

    @Test
    @DisplayName("policy rejects varianceNormalPct >= varianceLockPct")
    void policyRejectsInvertedVarianceBands() throws Exception {
        mvc.perform(put("/settings/policy")
                        .header("Authorization", "Bearer " + custodianToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(policyJson(60, 50, 14, 42, 3, 50, 60, 500)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[?(@.field == 'varianceNormalPct')]").exists());

        // Equal values are rejected too: the rule is strict inequality.
        mvc.perform(put("/settings/policy")
                        .header("Authorization", "Bearer " + custodianToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(policyJson(50, 50, 14, 42, 3, 50, 60, 500)))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("policy rejects out-of-range window and threshold values")
    void policyRejectsOutOfRange() throws Exception {
        // forecastWindowDays 0 (min 1)
        mvc.perform(put("/settings/policy")
                        .header("Authorization", "Bearer " + custodianToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(policyJson(25, 50, 0, 42, 3, 50, 60, 500)))
                .andExpect(status().isBadRequest());

        // dormantDays 400 (max 365)
        mvc.perform(put("/settings/policy")
                        .header("Authorization", "Bearer " + custodianToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(policyJson(25, 50, 14, 42, 3, 50, 400, 500)))
                .andExpect(status().isBadRequest());

        // lotUnitCostCutoff 0 (must be > 0)
        mvc.perform(put("/settings/policy")
                        .header("Authorization", "Bearer " + custodianToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(policyJson(25, 50, 14, 42, 3, 50, 60, 0)))
                .andExpect(status().isBadRequest());
    }

    /** A policy change takes effect on the next forecast: a wider threshold moves the window. */
    @Test
    @DisplayName("raising the low-volume threshold moves an item onto the 42-day window")
    void policyChangeAffectsForecast() throws Exception {
        issue("TNR", 3, 2);

        mvc.perform(get("/items/TNR/forecast").header("Authorization", "Bearer " + custodianToken))
                .andExpect(jsonPath("$.windowDays").value(14));

        // threshold 3 -> 5 means 3 issues now counts as low volume
        mvc.perform(put("/settings/policy")
                        .header("Authorization", "Bearer " + custodianToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(policyJson(25, 50, 14, 42, 5, 50, 60, 500)))
                .andExpect(status().isOk());

        mvc.perform(get("/items/TNR/forecast").header("Authorization", "Bearer " + custodianToken))
                .andExpect(jsonPath("$.windowDays").value(42))
                .andExpect(jsonPath("$.basis").value("42_DAY_LOW_VOLUME"));
    }

    private static String policyJson(int normal, int lock, int window, int lowWindow,
                                     int threshold, int ber, int dormant, int cutoff) {
        return """
            {"varianceNormalPct":%d,"varianceLockPct":%d,"forecastWindowDays":%d,
             "lowVolumeWindowDays":%d,"lowVolumeIssueThreshold":%d,"berThresholdPct":%d,
             "dormantDays":%d,"lotUnitCostCutoff":%d}
            """.formatted(normal, lock, window, lowWindow, threshold, ber, dormant, cutoff);
    }
}
