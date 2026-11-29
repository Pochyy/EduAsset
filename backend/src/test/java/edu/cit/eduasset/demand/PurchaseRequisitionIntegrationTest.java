package edu.cit.eduasset.demand;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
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
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Purchase Requisition drafting (API-CONTRACT §5) over HTTP, against the real V1 schema and the dev
 * seed.
 *
 * <p>The seed carries no issuance history, so every item starts {@code NO_RECENT_USE} and the
 * {@code purchase_requisitions} table starts empty. Each test creates the history it needs, as
 * {@code ForecastIntegrationTest} does.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"test", "dev"})
// Each test rolls back: audit_log is append-only, so it cannot be cleaned between tests.
@Transactional
class PurchaseRequisitionIntegrationTest {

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

    private String custodianToken;

    @BeforeEach
    void setUp() throws Exception {
        custodianToken = tokenFor("custodian@cit.edu", "CENTRAL");
        jdbc.update("DELETE FROM item_issuances");
        jdbc.update("DELETE FROM purchase_requisitions");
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

    /** Records {@code n} issuances of an item, {@code daysAgo} days back. */
    private void issue(String itemId, int n, int daysAgo) {
        for (int i = 0; i < n; i++) {
            jdbc.update("""
                    INSERT INTO item_issuances (item_id, quantity, source, actor_id, issued_at)
                    VALUES (?, 1, 'SEED', 'usr_01', ?)
                    """,
                    itemId, OffsetDateTime.now().minusDays(daysAgo));
        }
    }

    /** Pushes pending JPA writes out so the raw-JDBC assertions below can see them. */
    private void flush() {
        em.flush();
    }

    private void recalculate() throws Exception {
        mvc.perform(post("/reorder-alerts/recalculate")
                        .header("Authorization", "Bearer " + custodianToken))
                .andExpect(status().isOk());
        flush();
    }

    private int countRows(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    // -------------------------------------------------------------------------
    // 1. The PR is created at the trigger
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("reaching ALERT_PR_DRAFTED creates exactly one purchase requisition, audited")
    void prCreatedAtTheTrigger() throws Exception {
        // The contract's §5 worked example: TNR, stock 2, 3 issues in 14 days -> D 9.3 <= trigger 28.
        issue("TNR", 3, 2);

        recalculate();

        assertThat(countRows("SELECT count(*) FROM purchase_requisitions WHERE item_id = 'TNR'"))
                .as("one PR drafted at the trigger")
                .isEqualTo(1);

        var pr = jdbc.queryForMap("SELECT * FROM purchase_requisitions WHERE item_id = 'TNR'");
        assertThat(pr.get("status")).isEqualTo("DRAFTED");
        assertThat(pr.get("pr_number").toString()).matches("PR-\\d{4}-\\d{4}");
        assertThat(pr.get("basis")).isEqualTo("14_DAY");
        assertThat(((Number) pr.get("current_stock")).intValue()).isEqualTo(2);
        assertThat(((Number) pr.get("projected_demand")).intValue()).isEqualTo(6);
        // Requested quantity covers the trigger window less what is on the shelf: 6 - 2.
        assertThat(((Number) pr.get("requested_quantity")).intValue()).isEqualTo(4);
        assertThat(((Number) pr.get("trigger_days")).intValue()).isEqualTo(28);

        assertThat(countRows("""
                SELECT count(*) FROM audit_log
                 WHERE action = 'PR_DRAFTED' AND entity_type = 'PURCHASE_REQUISITION'
                   AND entity_id = ? AND actor_id = 'usr_01'
                """, pr.get("pr_number")))
                .as("every PR created is audited")
                .isEqualTo(1);
    }

    @Test
    @DisplayName("GET /items/{itemId}/purchase-requisition returns the contract's §5 fields")
    void purchaseRequisitionEndpoint() throws Exception {
        issue("TNR", 3, 2);
        recalculate();

        mvc.perform(get("/items/TNR/purchase-requisition")
                        .header("Authorization", "Bearer " + custodianToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.prNumber").value(org.hamcrest.Matchers.startsWith("PR-")))
                .andExpect(jsonPath("$.itemId").value("TNR"))
                .andExpect(jsonPath("$.itemName").value("HP LaserJet Toner W9004MC"))
                .andExpect(jsonPath("$.unit").value("cartridge"))
                .andExpect(jsonPath("$.requestingUnit").value("WildCat Innovation Labs"))
                .andExpect(jsonPath("$.currentStock").value(2))
                .andExpect(jsonPath("$.brWindow").value(0.21))
                .andExpect(jsonPath("$.brSeason").value(0.00))
                .andExpect(jsonPath("$.burnRate").value(0.21))
                .andExpect(jsonPath("$.basis").value("14_DAY"))
                .andExpect(jsonPath("$.daysToDepletion").value(9.3))
                .andExpect(jsonPath("$.triggerDays").value(28))
                .andExpect(jsonPath("$.projectedDemand").value(6))
                .andExpect(jsonPath("$.requestedQuantity").value(4))
                .andExpect(jsonPath("$.status").value("DRAFTED"));

        // An item that is not alerting has no pre-generated PR.
        mvc.perform(get("/items/KB_USB/purchase-requisition")
                        .header("Authorization", "Bearer " + custodianToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    // -------------------------------------------------------------------------
    // 2. No duplicate on recalculation
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("recalculating repeatedly never drafts a second PR for the same alert")
    void noDuplicateOnRecalculate() throws Exception {
        issue("TNR", 3, 2);

        recalculate();
        String first = jdbc.queryForObject(
                "SELECT pr_number FROM purchase_requisitions WHERE item_id = 'TNR'", String.class);

        // Recalculate, and read the forecast and the PR form, all of which recompute.
        recalculate();
        recalculate();
        mvc.perform(get("/items/TNR/forecast")
                        .header("Authorization", "Bearer " + custodianToken))
                .andExpect(status().isOk());
        mvc.perform(get("/items/TNR/purchase-requisition")
                        .header("Authorization", "Bearer " + custodianToken))
                .andExpect(status().isOk());
        mvc.perform(get("/reorder-alerts")
                        .header("Authorization", "Bearer " + custodianToken))
                .andExpect(status().isOk());
        flush();

        assertThat(countRows("SELECT count(*) FROM purchase_requisitions WHERE item_id = 'TNR'"))
                .as("still exactly one PR row")
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT pr_number FROM purchase_requisitions WHERE item_id = 'TNR'", String.class))
                .as("and it is the same requisition")
                .isEqualTo(first);
        assertThat(countRows(
                "SELECT count(*) FROM audit_log WHERE action = 'PR_DRAFTED' AND entity_id = ?",
                first))
                .as("a no-op reconcile writes no audit noise")
                .isEqualTo(1);
    }

    // -------------------------------------------------------------------------
    // 3. NO_RECENT_USE drafts nothing
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("NO_RECENT_USE items generate no purchase requisition at all")
    void noRecentUseDraftsNothing() throws Exception {
        // No issuances anywhere, so every seeded item is NO_RECENT_USE with a zero burn rate.
        recalculate();

        mvc.perform(get("/items/TNR/forecast")
                        .header("Authorization", "Bearer " + custodianToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NO_RECENT_USE"))
                .andExpect(jsonPath("$.purchaseRequisitionId").doesNotExist());
        flush();

        assertThat(countRows("SELECT count(*) FROM purchase_requisitions"))
                .as("no PR for an item with no recent use, whatever its stock level")
                .isZero();
        assertThat(countRows("SELECT count(*) FROM audit_log WHERE action = 'PR_DRAFTED'"))
                .isZero();

        mvc.perform(get("/items/TNR/purchase-requisition")
                        .header("Authorization", "Bearer " + custodianToken))
                .andExpect(status().isNotFound());
    }

    // -------------------------------------------------------------------------
    // 4. The PDF generates
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("the PR form renders as a PDF, and the GET leaves the requisition untouched")
    void pdfGenerates() throws Exception {
        issue("TNR", 3, 2);
        recalculate();
        String prNumber = jdbc.queryForObject(
                "SELECT pr_number FROM purchase_requisitions WHERE item_id = 'TNR'", String.class);

        byte[] pdf = mvc.perform(get("/items/TNR/purchase-requisition/pdf")
                        .header("Authorization", "Bearer " + custodianToken))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andReturn().getResponse().getContentAsByteArray();

        assertThat(new String(pdf, 0, 5, StandardCharsets.ISO_8859_1))
                .as("a real PDF header")
                .isEqualTo("%PDF-");
        assertThat(new String(pdf, StandardCharsets.ISO_8859_1))
                .as("and a complete trailer")
                .contains("%%EOF");
        assertThat(pdf.length).as("not an empty page").isGreaterThan(1500);

        flush();
        assertThat(jdbc.queryForObject(
                "SELECT status FROM purchase_requisitions WHERE pr_number = ?",
                String.class, prNumber))
                .as("previewing the form is not printing it")
                .isEqualTo("DRAFTED");
        assertThat(countRows("SELECT count(*) FROM audit_log WHERE action = 'PR_PRINTED'"))
                .as("a GET writes no audit entry")
                .isZero();
    }

    @Test
    @DisplayName("POST .../print records PR_PRINTED, moves the status, and returns the PDF")
    void printRecordsAndReturnsThePdf() throws Exception {
        issue("TNR", 3, 2);
        recalculate();
        String prNumber = jdbc.queryForObject(
                "SELECT pr_number FROM purchase_requisitions WHERE item_id = 'TNR'", String.class);

        byte[] pdf = mvc.perform(post("/items/TNR/purchase-requisition/print")
                        .header("Authorization", "Bearer " + custodianToken))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andReturn().getResponse().getContentAsByteArray();

        assertThat(new String(pdf, StandardCharsets.ISO_8859_1))
                .startsWith("%PDF-")
                .contains("%%EOF");

        flush();
        assertThat(jdbc.queryForObject(
                "SELECT status FROM purchase_requisitions WHERE pr_number = ?",
                String.class, prNumber))
                .isEqualTo("PRINTED");
        assertThat(countRows(
                "SELECT count(*) FROM audit_log WHERE action = 'PR_PRINTED' AND entity_id = ?",
                prNumber))
                .isEqualTo(1);

        // A reprint keeps the status and is audited again: each copy taken is its own event.
        mvc.perform(post("/items/TNR/purchase-requisition/print")
                        .header("Authorization", "Bearer " + custodianToken))
                .andExpect(status().isOk());
        flush();

        assertThat(jdbc.queryForObject(
                "SELECT status FROM purchase_requisitions WHERE pr_number = ?",
                String.class, prNumber))
                .isEqualTo("PRINTED");
        assertThat(countRows(
                "SELECT count(*) FROM audit_log WHERE action = 'PR_PRINTED' AND entity_id = ?",
                prNumber))
                .isEqualTo(2);
        assertThat(countRows("SELECT count(*) FROM purchase_requisitions WHERE item_id = 'TNR'"))
                .as("printing never drafts another requisition")
                .isEqualTo(1);
    }

    @Test
    @DisplayName("printing an item with no drafted requisition is a 404, not a draft")
    void printWithoutARequisitionIsNotFound() throws Exception {
        issue("TNR", 3, 2);   // alerting, but nothing has recomputed yet

        mvc.perform(post("/items/TNR/purchase-requisition/print")
                        .header("Authorization", "Bearer " + custodianToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        flush();

        assertThat(countRows("SELECT count(*) FROM purchase_requisitions")).isZero();
    }

    // -------------------------------------------------------------------------
    // The reads do not draft
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("GET never drafts: an item alerting since the last recompute reports 404")
    void getsAreReadOnly() throws Exception {
        // TNR is over its trigger, but no recalculation or nightly refresh has run.
        issue("TNR", 3, 2);

        mvc.perform(get("/items/TNR/purchase-requisition")
                        .header("Authorization", "Bearer " + custodianToken))
                .andExpect(status().isNotFound());
        mvc.perform(get("/items/TNR/purchase-requisition/pdf")
                        .header("Authorization", "Bearer " + custodianToken))
                .andExpect(status().isNotFound());
        flush();

        assertThat(countRows("SELECT count(*) FROM purchase_requisitions"))
                .as("reading a form drafts nothing")
                .isZero();
        assertThat(countRows("SELECT count(*) FROM audit_log WHERE action = 'PR_DRAFTED'")).isZero();

        // Recalculate is what drafts it, and then the same GET succeeds.
        recalculate();
        mvc.perform(get("/items/TNR/purchase-requisition")
                        .header("Authorization", "Bearer " + custodianToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFTED"));
    }

    // -------------------------------------------------------------------------
    // 5. Returning to OK closes the requisition
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("an item that stops alerting has its PR superseded, and a new alert drafts a new one")
    void returningToOkSupersedes() throws Exception {
        issue("TNR", 3, 2);
        recalculate();
        String first = jdbc.queryForObject(
                "SELECT pr_number FROM purchase_requisitions WHERE item_id = 'TNR'", String.class);

        // The item stops being consumed: burn rate falls to zero, so it is no longer alerting.
        jdbc.update("DELETE FROM item_issuances");
        recalculate();

        assertThat(jdbc.queryForObject(
                "SELECT status FROM purchase_requisitions WHERE pr_number = ?",
                String.class, first))
                .as("the open requisition is closed, not deleted")
                .isEqualTo("SUPERSEDED");
        assertThat(countRows(
                "SELECT count(*) FROM audit_log WHERE action = 'PR_SUPERSEDED' AND entity_id = ?",
                first))
                .isEqualTo(1);

        // Alerting again draws a fresh requisition rather than reviving the closed one.
        issue("TNR", 3, 2);
        recalculate();

        assertThat(countRows("SELECT count(*) FROM purchase_requisitions WHERE item_id = 'TNR'"))
                .isEqualTo(2);
        String second = jdbc.queryForObject("""
                SELECT pr_number FROM purchase_requisitions
                 WHERE item_id = 'TNR' AND status <> 'SUPERSEDED'
                """, String.class);
        assertThat(second).as("a new number, never a reused one").isNotEqualTo(first);
    }

    @Test
    @DisplayName("the unique index refuses a second open PR for one item")
    void databaseRefusesTwoOpenRequisitions() throws Exception {
        issue("TNR", 3, 2);
        recalculate();

        // Bypass the service and insert a second open PR directly: the partial unique index
        // ux_pr_open_item is the backstop behind the no-duplicate rule.
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO purchase_requisitions (pr_number, item_id, requesting_unit,
                        current_stock, br_window, br_season, burn_rate, basis, days_to_depletion,
                        trigger_days, projected_demand, requested_quantity, status)
                VALUES ('PR-9999-0001', 'TNR', 'WildCat Innovation Labs', 2, 0.21, 0, 0.21,
                        '14_DAY', 9.3, 28, 6, 4, 'DRAFTED')
                """))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }
}
