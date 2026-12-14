package edu.cit.eduasset.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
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

/**
 * Repair log, BER, condemnation recommendation and decision, and the condemnation form
 * (FR-3.13 to FR-3.17, FR-3.29), over HTTP against the dev seed. WIL-3DP-001 is a PHP 28,000 printer
 * with no repairs; WIL-3DP-002 has PHP 10,500 of repairs and the seed recommendation CD-2026-0019.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"test", "dev"})
// Each test rolls back: audit_log is append-only, so it cannot be cleaned between tests.
@Transactional
class RepairIntegrationTest {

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



    private int count(String sql) {
        em.flush();
        Integer n = jdbc.queryForObject("SELECT count(*) FROM " + sql, Integer.class);
        return n == null ? 0 : n;
    }

    private ResultActions quote(String assetId, String json) throws Exception {
        return postJson(custodian, "/units/" + assetId + "/repairs", json);
    }

    private ResultActions decide(String id, String json) throws Exception {
        return mvc.perform(put("/condemnations/" + id + "/decision")
                .header("Authorization", "Bearer " + custodian)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    private String unitField(String assetId, String column) {
        em.flush();
        return jdbc.queryForObject("SELECT " + column + "::text FROM units WHERE asset_id = ?", String.class, assetId);
    }

    @Test
    @DisplayName("a PHP 4,500 quote on a PHP 28,000 printer is 16.07% BER: repair approved, UNDER_REPAIR, cost logged")
    void repairApproved() throws Exception {
        quote("WIL-3DP-001", "{\"quoteAmount\":4500,\"repairable\":true,\"description\":\"Replace nozzle\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("REPAIR_APPROVED"))
                .andExpect(jsonPath("$.berPct").value(16.07))
                .andExpect(jsonPath("$.thresholdPct").value(50))
                .andExpect(jsonPath("$.healthState").value("UNDER_REPAIR"))
                .andExpect(jsonPath("$.condemnationId").doesNotExist());
        assertThat(unitField("WIL-3DP-001", "health_state")).isEqualTo("UNDER_REPAIR");
        assertThat(unitField("WIL-3DP-001", "cumulative_repair_cost")).isEqualTo("4500.00");
        assertThat(count("repair_invoices WHERE asset_id = 'WIL-3DP-001' AND decision = 'REPAIR_APPROVED'")).isEqualTo(1);

        // FR-3.15: back to service with the same asset ID and history.
        postJson(custodian, "/repairs/WIL-3DP-001/return-to-service", "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.healthState").value("OPERATIONAL"))
                .andExpect(jsonPath("$.repairs.length()").value(2));
        assertThat(unitField("WIL-3DP-001", "health_state")).isEqualTo("OPERATIONAL");
    }

    private String workOrder(String id, String column) {
        em.flush();
        return jdbc.queryForObject("SELECT " + column + "::text FROM work_orders WHERE work_order_id = ?", String.class, id);
    }

    @Test
    @DisplayName("a quote below the threshold moves the open work order to QUOTE_RECEIVED until the unit is repaired (FR-3.12)")
    void workOrderQuoteReceived() throws Exception {
        // WO-0031 is WIL-PRN-02's open ticket: PHP 32,000 printer, PHP 3,800 of repairs so far.
        assertThat(workOrder("WO-0031", "status")).isEqualTo("TICKET_DISPATCHED");
        quote("WIL-PRN-02", "{\"quoteAmount\":3200,\"repairable\":true}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("REPAIR_APPROVED"));
        assertThat(workOrder("WO-0031", "status")).isEqualTo("QUOTE_RECEIVED");
        assertThat(workOrder("WO-0031", "quote_amount")).isEqualTo("3200.00");
        assertThat(workOrder("WO-0031", "ber_percent")).isEqualTo("21.88");
        assertThat(workOrder("WO-0031", "closed_at")).isNull();
        assertThat(count("audit_log WHERE action = 'WORK_ORDER_STATUS_CHANGED' AND entity_id = 'WO-0031'")).isEqualTo(1);

        postJson(custodian, "/repairs/WIL-PRN-02/return-to-service", "").andExpect(status().isOk());
        assertThat(workOrder("WO-0031", "status")).isEqualTo("CLOSED_REPAIRED");
        assertThat(workOrder("WO-0031", "closed_at")).isNotNull();
    }

    @Test
    @DisplayName("a condemnation recommendation moves the open work order to AWAITING_DECISION; an override moves it on (FR-3.12)")
    void workOrderAwaitingDecision() throws Exception {
        quote("WIL-PRN-02", "{\"quoteAmount\":15000,\"repairable\":true}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("RECOMMENDED"))
                .andExpect(jsonPath("$.condemnationId").value("CD-2026-0020"));
        assertThat(workOrder("WO-0031", "status")).isEqualTo("AWAITING_DECISION");
        assertThat(workOrder("WO-0031", "ber_percent")).isEqualTo("58.75");

        decide("CD-2026-0020", "{\"decision\":\"OVERRIDE\",\"reason\":\"Parts are under supplier warranty.\"}")
                .andExpect(status().isOk());
        assertThat(workOrder("WO-0031", "status")).isEqualTo("QUOTE_RECEIVED");
        assertThat(workOrder("WO-0031", "quote_amount")).isEqualTo("15000.00");
    }

    @Test
    @DisplayName("a quote leaves closed work orders alone")
    void closedWorkOrderUntouched() throws Exception {
        quote("WIL-3DP-001", "{\"quoteAmount\":4500,\"repairable\":true}").andExpect(status().isOk());
        assertThat(workOrder("WO-0024", "status")).isEqualTo("CLOSED_REPAIRED");
        assertThat(workOrder("WO-0024", "quote_amount")).isEqualTo("2240.00");
    }

    @Test
    @DisplayName("GET /repairs lists every unit's ledger, and GET /units carries the replacement value BER divides by")
    void ledgerFeed() throws Exception {
        quote("WIL-3DP-001", "{\"quoteAmount\":4500,\"repairable\":true,\"description\":\"Replace nozzle\"}")
                .andExpect(status().isOk());
        mvc.perform(get("/repairs").header("Authorization", "Bearer " + custodian))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.assetId == 'WIL-3DP-001' && @.description == 'Replace nozzle')].cost")
                        .value(hasItem(4500.0)))
                .andExpect(jsonPath("$[?(@.assetId == 'WIL-3DP-001' && @.description == 'Replace nozzle')].decision")
                        .value(hasItem("REPAIR_APPROVED")));
        mvc.perform(get("/units/WIL-3DP-001").header("Authorization", "Bearer " + custodian))
                .andExpect(status().isOk());
        mvc.perform(get("/units?q=WIL-3DP-001").header("Authorization", "Bearer " + custodian))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[?(@.assetId == 'WIL-3DP-001')].replacementValue").value(hasItem(28000.0)));
    }

    @Test
    @DisplayName("a quote at or above the threshold only recommends condemnation; nothing is condemned (FR-3.16)")
    void recommendationOnly() throws Exception {
        quote("WIL-3DP-001", "{\"quoteAmount\":15000,\"repairable\":true}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("RECOMMENDED"))
                .andExpect(jsonPath("$.berPct").value(53.57))
                .andExpect(jsonPath("$.condemnationId").value("CD-2026-0020"))
                .andExpect(jsonPath("$.healthState").value("OPERATIONAL"));
        assertThat(unitField("WIL-3DP-001", "inventory_status")).isEqualTo("IN_USE");
        assertThat(count("condemnations WHERE id = 'CD-2026-0020' AND status = 'RECOMMENDED'")).isEqualTo(1);

        // While it waits for the custodian, no new quote is taken.
        quote("WIL-3DP-001", "{\"quoteAmount\":100,\"repairable\":true}").andExpect(status().isConflict());
    }

    @Test
    @DisplayName("'not repairable' recommends from the repair history alone; a repairable unit needs a quote")
    void notRepairable() throws Exception {
        quote("WIL-3DP-001", "{\"quoteAmount\":2000,\"repairable\":true}").andExpect(status().isOk());
        postJson(custodian, "/repairs/WIL-3DP-001/return-to-service", "").andExpect(status().isOk());
        quote("WIL-3DP-001", "{\"repairable\":true}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[?(@.field == 'quoteAmount')]").exists());
        quote("WIL-3DP-001", "{\"repairable\":false}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("RECOMMENDED"))
                .andExpect(jsonPath("$.berPct").value(7.14));
    }

    @Test
    @DisplayName("approving CD-2026-0019 condemns and retires WIL-3DP-002 for good")
    void approve() throws Exception {
        decide("CD-2026-0019", "{\"decision\":\"APPROVE\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.decidedBy").value("Property Custodian"))
                .andExpect(jsonPath("$.decidedAt").exists());
        assertThat(unitField("WIL-3DP-002", "health_state")).isEqualTo("CONDEMNED_BER");
        assertThat(unitField("WIL-3DP-002", "inventory_status")).isEqualTo("RETIRED");

        decide("CD-2026-0019", "{\"decision\":\"OVERRIDE\",\"reason\":\"Too late to change it now.\"}")
                .andExpect(status().isConflict());
        quote("WIL-3DP-002", "{\"quoteAmount\":100,\"repairable\":true}").andExpect(status().isConflict());
    }

    @Test
    @DisplayName("an override needs a reason; with one the repair is approved and the unit stays UNDER_REPAIR")
    void override() throws Exception {
        decide("CD-2026-0019", "{\"decision\":\"OVERRIDE\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[?(@.field == 'reason')]").exists());
        decide("CD-2026-0019", "{\"decision\":\"OVERRIDE\",\"reason\":\"Mainboard is under supplier warranty.\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OVERRIDDEN"))
                .andExpect(jsonPath("$.decisionReason").value("Mainboard is under supplier warranty."));
        assertThat(unitField("WIL-3DP-002", "health_state")).isEqualTo("UNDER_REPAIR");
        assertThat(unitField("WIL-3DP-002", "inventory_status")).isEqualTo("IN_USE");
        assertThat(count("audit_log WHERE action = 'CONDEMNATION_OVERRIDDEN'")).isEqualTo(1);
    }

    @Test
    @DisplayName("the condemnation form is a PDF; history and the list are readable")
    void formAndReads() throws Exception {
        byte[] pdf = mvc.perform(get("/condemnations/CD-2026-0019/pdf").header("Authorization", "Bearer " + custodian))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(pdf, 0, 5, StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");

        mvc.perform(get("/units/WIL-3DP-002/repairs").header("Authorization", "Bearer " + custodian))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.replacementValue").value(28000))
                .andExpect(jsonPath("$.cumulativeRepairCost").value(10500))
                .andExpect(jsonPath("$.repairs.length()").value(2))
                .andExpect(jsonPath("$.condemnations[0].id").value("CD-2026-0019"));
        mvc.perform(get("/condemnations?status=RECOMMENDED").header("Authorization", "Bearer " + custodian))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value("CD-2026-0019"));
    }

    @Test
    @DisplayName("consumables have no BER; lab users cannot log repairs or decide")
    void refusals() throws Exception {
        quote("TNR-WIL-2026-003", "{\"quoteAmount\":100,\"repairable\":true}").andExpect(status().isConflict());
        postJson(assistant, "/units/WIL-PRN-01/repairs", "{\"quoteAmount\":100,\"repairable\":true}")
                .andExpect(status().isForbidden());
        mvc.perform(put("/condemnations/CD-2026-0019/decision")
                        .header("Authorization", "Bearer " + assistant)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"APPROVE\"}"))
                .andExpect(status().isForbidden());
    }
}
