package edu.cit.eduasset.demand;

import edu.cit.eduasset.common.AuthenticatedUser;
import edu.cit.eduasset.common.CurrentUser;
import edu.cit.eduasset.common.enums.IssuanceSource;
import edu.cit.eduasset.common.enums.Role;
import edu.cit.eduasset.common.error.ApiException;
import edu.cit.eduasset.demand.forecast.ForecastDto;
import edu.cit.eduasset.demand.forecast.ForecastService;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link IssuanceService} against the real V1 schema: the row it writes, the audit entry beside it,
 * the validation rules, and the fact that the row is what actually moves the forecast's burn rate.
 */
@SpringBootTest
@ActiveProfiles({"test", "dev"})
@Transactional
class IssuanceServiceTest {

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

    @Autowired IssuanceService issuances;
    @Autowired ForecastService forecasts;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager txManager;
    @Autowired jakarta.persistence.EntityManager em;

    /**
     * Pushes pending JPA writes to the database. The audit log is written through a JPA repository
     * while these assertions read with raw JDBC, which cannot see the session's unflushed inserts.
     * The issuance row itself is a JDBC insert and needs no flush.
     */
    private void flush() {
        em.flush();
    }

    /** A lab assistant, so the row's lab_id is exercised. WIL-LAB-3 exists in the seed. */
    private static final CurrentUser LAB_USER = new AuthenticatedUser(
            "usr_02", "Liza Tan", "lab.assistant@cit.edu", Role.LAB_ASSISTANT, "WIL-LAB-3");

    /** A central custodian, who has no lab. */
    private static final CurrentUser CENTRAL_USER = new AuthenticatedUser(
            "usr_01", "Marisol Cruz", "custodian@cit.edu", Role.CENTRAL_CUSTODIAN, null);

    @BeforeEach
    void clearHistory() {
        // Start from no issuance history, so each assertion sees only what the test records.
        // The dev seed's demo rows are committed; this delete is rolled back with the test.
        jdbc.update("DELETE FROM item_issuances");
    }

    // -------------------------------------------------------------------------
    // The row it writes
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("a lot issue writes one row with the lot, the actor and the actor's lab")
    void lotIssueWritesTheRow() {
        issuances.record(NewIssuance.lotIssue("A4", 5, "LOT-A4-2026-001"), LAB_USER);

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM item_issuances");
        assertThat(row.get("item_id")).isEqualTo("A4");
        assertThat(row.get("quantity")).isEqualTo(5);
        assertThat(row.get("lot_id")).isEqualTo("LOT-A4-2026-001");
        assertThat(row.get("asset_id")).as("a lot issue has no unit").isNull();
        assertThat(row.get("source")).isEqualTo("LOT_ISSUE");
        assertThat(row.get("actor_id")).isEqualTo("usr_02");
        assertThat(row.get("lab_id")).as("taken from the actor").isEqualTo("WIL-LAB-3");
        assertThat(row.get("issued_at")).isNotNull();
    }

    @Test
    @DisplayName("a turnover release writes one unit-tracked row of quantity 1")
    void turnoverWritesTheRow() {
        issuances.record(NewIssuance.turnover("TNR", "TNR-WIL-2026-002"), LAB_USER);

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM item_issuances");
        assertThat(row.get("item_id")).isEqualTo("TNR");
        assertThat(row.get("quantity")).isEqualTo(1);
        assertThat(row.get("asset_id")).isEqualTo("TNR-WIL-2026-002");
        assertThat(row.get("lot_id")).isNull();
        assertThat(row.get("source")).isEqualTo("TURNOVER");
    }

    @Test
    @DisplayName("a central user's issuance stores a null lab")
    void centralUserHasNoLab() {
        issuances.record(NewIssuance.replacement("DRM", "DRM-WIL-2026-005"), CENTRAL_USER);

        assertThat(jdbc.queryForMap("SELECT * FROM item_issuances").get("lab_id")).isNull();
    }

    // -------------------------------------------------------------------------
    // The lab the row is attributed to
    // -------------------------------------------------------------------------

    /**
     * The explicit-lab overload exists for flows where the actor's own lab is the wrong answer.
     * A turnover release is the case that forced it: only a central custodian may release one, and
     * a custodian has no lab, so attributing the issuance to the actor loses the lab the stock
     * actually went to.
     */
    @Test
    @DisplayName("an explicit lab is stored even when the actor has none")
    void explicitLabBeatsACentralActorsNullLab() {
        issuances.record(NewIssuance.turnover("TNR", "TNR-WIL-2026-002"), "WIL-LAB-3",
                CENTRAL_USER);

        assertThat(jdbc.queryForMap("SELECT * FROM item_issuances").get("lab_id"))
                .isEqualTo("WIL-LAB-3");
    }

    @Test
    @DisplayName("an explicit lab overrides the actor's own lab")
    void explicitLabOverridesTheActorsLab() {
        // LAB_USER is in WIL-LAB-3; the stock went to WIL-LAB-1.
        issuances.record(NewIssuance.reissue("PLA", "FIL-WIL-2026-015"), "WIL-LAB-1", LAB_USER);

        assertThat(jdbc.queryForMap("SELECT * FROM item_issuances").get("lab_id"))
                .isEqualTo("WIL-LAB-1");
    }

    @Test
    @DisplayName("an explicit null lab is stored as null, not filled in from the actor")
    void explicitNullLabIsNotFilledIn() {
        issuances.record(NewIssuance.replacement("DRM", "DRM-WIL-2026-005"), null, LAB_USER);

        assertThat(jdbc.queryForMap("SELECT * FROM item_issuances").get("lab_id")).isNull();
    }

    @Test
    @DisplayName("the two-argument overload still falls back to the actor's lab")
    void twoArgOverloadFallsBackToTheActor() {
        issuances.record(NewIssuance.lotIssue("A4", 5, "LOT-A4-2026-001"), LAB_USER);

        assertThat(jdbc.queryForMap("SELECT * FROM item_issuances").get("lab_id"))
                .isEqualTo("WIL-LAB-3");
    }

    @Test
    @DisplayName("a lab that does not exist is rejected before the row is written")
    void unknownLabIsRejected() {
        assertThatThrownBy(() -> issuances.record(
                NewIssuance.turnover("TNR", "TNR-WIL-2026-002"), "WIL-LAB-99", CENTRAL_USER))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("WIL-LAB-99");

        assertThat(jdbc.queryForObject("SELECT count(*) FROM item_issuances", Integer.class))
                .isZero();
    }

    @Test
    @DisplayName("the reissue factory records a partial-return re-issue")
    void reissueSource() {
        issuances.record(NewIssuance.reissue("PLA", "FIL-WIL-2026-015"), LAB_USER);

        assertThat(jdbc.queryForObject("SELECT source FROM item_issuances", String.class))
                .isEqualTo(IssuanceSource.REISSUE.name());
    }

    // -------------------------------------------------------------------------
    // The audit entry
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("each issuance writes one ITEM_ISSUED audit entry naming the actor and origin")
    void auditsTheIssuance() {
        issuances.record(NewIssuance.lotIssue("A4", 5, "LOT-A4-2026-001"), LAB_USER);
        flush();

        Map<String, Object> entry = jdbc.queryForMap("""
                SELECT * FROM audit_log WHERE action = 'ITEM_ISSUED' AND entity_id = 'A4'
                """);
        assertThat(entry.get("entity_type")).isEqualTo("ITEM");
        assertThat(entry.get("actor_id")).isEqualTo("usr_02");
        assertThat(entry.get("actor_name")).isEqualTo("Liza Tan");
        assertThat((String) entry.get("detail"))
                .contains("5")
                .contains("A4")
                .contains("LOT_ISSUE")
                .contains("LOT-A4-2026-001");
    }

    // -------------------------------------------------------------------------
    // It is the row the forecast counts
    // -------------------------------------------------------------------------

    /**
     * The point of the service: three recorded issues are what turn TNR into the contract's §5
     * worked example. Nothing else in this test touches stock or the forecast.
     */
    @Test
    @DisplayName("recorded issuances drive the burn rate, reproducing the contract's TNR example")
    void recordedIssuancesDriveTheForecast() {
        ForecastDto before = forecasts.forecastFor("TNR");
        assertThat(before.burnRate()).as("no history yet").isEqualByComparingTo(BigDecimal.ZERO);

        for (int i = 0; i < 3; i++) {
            issuances.record(NewIssuance.turnover("TNR", "TNR-WIL-2026-002"), LAB_USER);
        }

        ForecastDto after = forecasts.forecastFor("TNR");
        assertThat(after.stock()).isEqualTo(2);
        assertThat(after.burnRate()).isEqualByComparingTo(new BigDecimal("0.21"));
        assertThat(after.daysToDepletion()).isEqualByComparingTo(new BigDecimal("9.3"));
        assertThat(after.projectedDemand()).isEqualTo(6);
        assertThat(after.status().name()).isEqualTo("ALERT_PR_DRAFTED");
    }

    @Test
    @DisplayName("quantity counts toward the window, so one row of 3 equals three rows of 1")
    void quantityCountsTowardTheWindow() {
        issuances.record(NewIssuance.lotIssue("A4", 3, "LOT-A4-2026-001"), LAB_USER);

        // A4's trigger is 28 days; 3 issues in 14 days is not below the low-volume threshold of 3.
        ForecastDto f = forecasts.forecastFor("A4");
        assertThat(f.windowDays()).isEqualTo(14);
        assertThat(f.burnRate()).isEqualByComparingTo(new BigDecimal("0.21"));
    }

    // -------------------------------------------------------------------------
    // Validation
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("quantity is accepted at 1 and 500 and rejected at 0, -1 and 501")
    void quantityLimits() {
        assertThatCode(() -> issuances.record(
                NewIssuance.lotIssue("A4", 1, "LOT-A4-2026-001"), LAB_USER))
                .doesNotThrowAnyException();
        assertThatCode(() -> issuances.record(
                NewIssuance.lotIssue("A4", 500, "LOT-A4-2026-001"), LAB_USER))
                .doesNotThrowAnyException();

        assertRejects(NewIssuance.lotIssue("A4", 0, "LOT-A4-2026-001"), "quantity");
        assertRejects(NewIssuance.lotIssue("A4", -1, "LOT-A4-2026-001"), "quantity");
        assertRejects(NewIssuance.lotIssue("A4", 501, "LOT-A4-2026-001"), "quantity");
    }

    @Test
    @DisplayName("a rejected issuance writes neither the row nor an audit entry")
    void rejectionLeavesNothingBehind() {
        assertRejects(NewIssuance.lotIssue("A4", 0, "LOT-A4-2026-001"), "quantity");
        flush();

        assertThat(count("item_issuances")).isZero();
        assertThat(countIssuedAudits()).isZero();
    }

    @Test
    @DisplayName("SEED is reserved for the dev loader and cannot be recorded by a flow")
    void seedSourceIsRejected() {
        assertRejects(new NewIssuance("A4", 1, IssuanceSource.SEED, null, null), "source");
    }

    @Test
    @DisplayName("an issuance comes from a unit or a lot, never both")
    void originsAreMutuallyExclusive() {
        assertRejects(new NewIssuance("TNR", 1, IssuanceSource.TURNOVER,
                "TNR-WIL-2026-002", "LOT-A4-2026-001"), "lotId");
    }

    @Test
    @DisplayName("a lot issue cannot carry an asset ID, and a unit flow cannot carry a lot ID")
    void originMustMatchTheSource() {
        assertRejects(new NewIssuance("A4", 1, IssuanceSource.LOT_ISSUE,
                "TNR-WIL-2026-002", null), "assetId");
        assertRejects(new NewIssuance("TNR", 1, IssuanceSource.TURNOVER,
                null, "LOT-A4-2026-001"), "lotId");
    }

    @Test
    @DisplayName("a missing item or source is rejected before anything is written")
    void itemAndSourceAreRequired() {
        assertRejects(new NewIssuance(null, 1, IssuanceSource.TURNOVER, null, null), "itemId");
        assertRejects(new NewIssuance("  ", 1, IssuanceSource.TURNOVER, null, null), "itemId");
        assertRejects(new NewIssuance("TNR", 1, null, null, null), "source");
    }

    @Test
    @DisplayName("an unknown item is a 404, not a foreign-key error")
    void unknownItemIsNotFound() {
        assertThatThrownBy(() -> issuances.record(NewIssuance.turnover("NOPE", "X-1"), LAB_USER))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.status().value()).isEqualTo(404);
                    assertThat(api.code()).isEqualTo("NOT_FOUND");
                });
        assertThat(count("item_issuances")).isZero();
    }

    // -------------------------------------------------------------------------
    // Transaction behaviour
    // -------------------------------------------------------------------------

    /**
     * The service joins the caller's transaction rather than committing on its own, so a flow that
     * fails after recording an issuance leaves no history. Run in a REQUIRES_NEW transaction, which
     * this test can roll back independently of its own.
     */
    @Test
    @DisplayName("a rollback in the calling flow removes the issuance and its audit entry")
    void rollsBackWithTheCaller() {
        int issuancesBefore = count("item_issuances");
        int auditsBefore = countIssuedAudits();

        TransactionTemplate tx = new TransactionTemplate(txManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        assertThatThrownBy(() -> tx.executeWithoutResult(statusCallback -> {
            issuances.record(NewIssuance.lotIssue("A4", 5, "LOT-A4-2026-001"), LAB_USER);
            throw new IllegalStateException("the calling flow failed after the issue");
        })).isInstanceOf(IllegalStateException.class);
        flush();

        assertThat(count("item_issuances")).as("issuance rolled back").isEqualTo(issuancesBefore);
        assertThat(countIssuedAudits()).as("audit entry rolled back").isEqualTo(auditsBefore);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    /** Asserts the issuance is rejected as a 400 naming {@code field}. */
    private void assertRejects(NewIssuance issuance, String field) {
        assertThatThrownBy(() -> issuances.record(issuance, LAB_USER))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.status().value()).isEqualTo(400);
                    assertThat(api.code()).isEqualTo("VALIDATION_FAILED");
                    assertThat(api.fieldErrors())
                            .as("names the offending field")
                            .anySatisfy(fe -> assertThat(fe.field()).isEqualTo(field));
                });
    }

    private int count(String table) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
        return n == null ? 0 : n;
    }

    private int countIssuedAudits() {
        Integer n = jdbc.queryForObject(
                "SELECT count(*) FROM audit_log WHERE action = 'ITEM_ISSUED'", Integer.class);
        return n == null ? 0 : n;
    }
}
