package edu.cit.eduasset.units;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import jakarta.persistence.EntityManager;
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
 * The Master Ledger endpoints of API-CONTRACT section 7 over HTTP, against the dev seed.
 *
 * <p>The dev profile holds <b>45</b> units, not the 28 in {@code docs/SEED-DATA.json}:
 * {@code DemandHistorySeedLoader} tops stock up with 17 {@code DEMO-*} consumables (all
 * {@code IN_STOCK} in the "Property storeroom") so the forecast screens have stock to work with.
 *
 * <pre>
 *                 IN_STOCK  IN_USE  RETURNED_EMPTY  RETIRED
 *   DURABLE           6       13          -            1      = 20
 *   CONSUMABLE      4+17       2          2            -      = 8 + 17 DEMO
 *                    27       15          2            1      = 45
 * </pre>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"test", "dev"})
// Each test rolls back: audit_log is append-only, so it cannot be cleaned between tests.
@Transactional
class UnitLedgerIntegrationTest {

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
    @Autowired UnitLedgerService ledger;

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

    private ResultActions list(String token, String query) throws Exception {
        return mvc.perform(get("/units" + query).header("Authorization", "Bearer " + token));
    }

    private ResultActions patchUnit(String token, String assetId, String json) throws Exception {
        return mvc.perform(patch("/units/" + assetId)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    /** Flushes first: AuditLogService writes through JPA, and these counts read with raw JDBC. */
    private int count(String sql, Object... args) {
        em.flush();
        Integer n = jdbc.queryForObject("SELECT count(*) FROM " + sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("GET /units")
    class ListUnits {

        @Test
        @DisplayName("returns all 45 dev-seed units as a PageResponse, ordered by asset ID")
        void allUnits() throws Exception {
            list(custodian, "?size=100")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements", is(45)))
                    .andExpect(jsonPath("$.totalPages", is(1)))
                    .andExpect(jsonPath("$.page", is(0)))
                    .andExpect(jsonPath("$.size", is(100)))
                    .andExpect(jsonPath("$.content", hasSize(45)))
                    .andExpect(jsonPath("$.content[0].assetId", is("DEMO-CTN-001")));
        }

        @Test
        @DisplayName("a row carries the seed fields plus the item's requireOneToOne flag")
        void rowShape() throws Exception {
            list(custodian, "?q=WIL-PRN-01")
                    .andExpect(jsonPath("$.totalElements", is(1)))
                    .andExpect(jsonPath("$.content[0].assetId", is("WIL-PRN-01")))
                    .andExpect(jsonPath("$.content[0].serialNumber", is("HPX-552901")))
                    .andExpect(jsonPath("$.content[0].category", is("DURABLE")))
                    .andExpect(jsonPath("$.content[0].qrPayload", is("/items/WIL-PRN-01")))
                    .andExpect(jsonPath("$.content[0].requireOneToOne", is(false)))
                    .andExpect(jsonPath("$.content[0].deliveryRecordId").isString())
                    .andExpect(jsonPath("$.content[0].deliveryDate").isString());
        }

        @Test
        @DisplayName("filters by inventoryStatus and category, case-insensitively")
        void filters() throws Exception {
            list(custodian, "?inventoryStatus=IN_STOCK").andExpect(jsonPath("$.totalElements", is(27)));
            list(custodian, "?inventoryStatus=in_use").andExpect(jsonPath("$.totalElements", is(15)));
            list(custodian, "?inventoryStatus=RETIRED")
                    .andExpect(jsonPath("$.content[*].assetId", contains("KB-0007")));
            list(custodian, "?category=CONSUMABLE")
                    .andExpect(jsonPath("$.totalElements", is(25)))
                    .andExpect(jsonPath("$.content[*].category", everyItem(is("CONSUMABLE"))));
            list(custodian, "?category=DURABLE&inventoryStatus=IN_STOCK")
                    .andExpect(jsonPath("$.totalElements", is(6)));
        }

        @Test
        @DisplayName("q matches asset ID, item name, serial and location; % is literal")
        void search() throws Exception {
            list(custodian, "?q=tnr-wil").andExpect(jsonPath("$.totalElements", is(3)));
            list(custodian, "?q=cr3v3p")
                    .andExpect(jsonPath("$.content[*].assetId", contains("WIL-3DP-001", "WIL-3DP-002")));
            search("Property storeroom").andExpect(jsonPath("$.totalElements", is(27)));
            list(custodian, "?q=toner").andExpect(jsonPath("$.content[*].assetId", hasItem("TNR-WIL-2026-001")));
            search("%").andExpect(jsonPath("$.totalElements", is(0)));
            search("_").andExpect(jsonPath("$.totalElements", is(0)));
            search("   ").andExpect(jsonPath("$.totalElements", is(45)));
        }

        /** Sends q as a real parameter, so MockMvc does not re-encode the % in it. */
        private ResultActions search(String q) throws Exception {
            return mvc.perform(get("/units").param("q", q).param("size", "100")
                    .header("Authorization", "Bearer " + custodian));
        }

        @Test
        @DisplayName("pages by size and reports the total; an empty page past the end is not an error")
        void paging() throws Exception {
            list(custodian, "?size=10&page=4")
                    .andExpect(jsonPath("$.content", hasSize(5)))
                    .andExpect(jsonPath("$.totalPages", is(5)));
            list(custodian, "?size=10&page=5").andExpect(jsonPath("$.content", hasSize(0)));
            list(custodian, "?size=500").andExpect(jsonPath("$.size", is(100)));
            list(custodian, "").andExpect(jsonPath("$.size", is(20)))
                    .andExpect(jsonPath("$.content", hasSize(20)));
        }

        @Test
        @DisplayName("an unknown enum token or a negative page is 400 VALIDATION_FAILED naming the field")
        void badParams() throws Exception {
            list(custodian, "?inventoryStatus=BROKEN")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code", is("VALIDATION_FAILED")))
                    .andExpect(jsonPath("$.fieldErrors[0].field", is("inventoryStatus")));
            list(custodian, "?category=FURNITURE")
                    .andExpect(jsonPath("$.fieldErrors[0].field", is("category")));
            list(custodian, "?page=-1")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.fieldErrors[0].field", is("page")));
        }

        @Test
        @DisplayName("a lab user sees only their own lab's units; anonymous callers are 401")
        void labScoped() throws Exception {
            list(assistant, "?size=100")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements", is(9)))
                    .andExpect(jsonPath("$.content[*].labId", everyItem(is("WIL-LAB-3"))));
            list(assistant, "?q=WIL-PRN-02").andExpect(jsonPath("$.totalElements", is(0)));
            list(assistant, "?q=storeroom").andExpect(jsonPath("$.totalElements", is(0)));
            mvc.perform(get("/units")).andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("a lab user with no lab sees nothing, never every lab (fail closed)")
        void labUserWithoutLab() {
            var orphan = new edu.cit.eduasset.common.AuthenticatedUser(
                    "usr_99", "No Lab", "nolab@cit.edu", edu.cit.eduasset.common.enums.Role.LAB_ASSISTANT, null);
            assertThat(ledger.list(null, null, null, null, 100, orphan).totalElements()).isZero();
        }
    }

    @Nested
    @DisplayName("GET /units/{assetId}")
    class Detail {

        @Test
        @DisplayName("returns the unit fields at the top level plus a history array")
        void detail() throws Exception {
            mvc.perform(get("/units/KB-0007").header("Authorization", "Bearer " + custodian))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.assetId", is("KB-0007")))
                    .andExpect(jsonPath("$.inventoryStatus", is("RETIRED")))
                    .andExpect(jsonPath("$.healthState", is("CONDEMNED_BER")))
                    .andExpect(jsonPath("$.history").isArray())
                    .andExpect(jsonPath("$.unit").doesNotExist());
        }

        @Test
        @DisplayName("a lab user gets their own lab's unit without history; any other unit is 404")
        void labScoped() throws Exception {
            mvc.perform(get("/units/WIL-PRN-01").header("Authorization", "Bearer " + assistant))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.assetId", is("WIL-PRN-01")))
                    .andExpect(jsonPath("$.history").doesNotExist());
            mvc.perform(get("/units/WIL-PRN-02").header("Authorization", "Bearer " + assistant))
                    .andExpect(status().isNotFound());
            mvc.perform(get("/units/KB-0150").header("Authorization", "Bearer " + assistant))
                    .andExpect(status().isNotFound());
        }

        @Test
        @DisplayName("an unknown asset ID is 404")
        void unknown() throws Exception {
            mvc.perform(get("/units/KB-9999").header("Authorization", "Bearer " + custodian))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code", is("NOT_FOUND")));
        }
    }

    @Nested
    @DisplayName("PATCH /units/{assetId}")
    class Patch {

        @Test
        @DisplayName("sets a serial, writes one history row and one audit entry, and returns the detail")
        void setSerial() throws Exception {
            patchUnit(custodian, "KB-0150", "{\"serialNumber\":\"  LOGI-K120-0001 \"}")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.serialNumber", is("LOGI-K120-0001")))
                    .andExpect(jsonPath("$.history[-1].event", is("SERIAL_UPDATED")))
                    .andExpect(jsonPath("$.history[-1].actor").isString())
                    .andExpect(jsonPath("$.history[-1].at").isString());

            assertThat(count("unit_history WHERE asset_id = 'KB-0150' AND event = 'SERIAL_UPDATED'")).isEqualTo(1);
            assertThat(count("audit_log WHERE entity_id = 'KB-0150' AND action = 'UNIT_SERIAL_UPDATED'")).isEqualTo(1);
        }

        @Test
        @DisplayName("null or blank clears the serial; resending the same value writes nothing")
        void clearAndNoOp() throws Exception {
            patchUnit(custodian, "WIL-3DP-002", "{\"serialNumber\":null}")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.serialNumber", nullValue()));
            patchUnit(custodian, "WIL-3DP-002", "{\"serialNumber\":\"   \"}").andExpect(status().isOk());

            assertThat(count("unit_history WHERE asset_id = 'WIL-3DP-002' AND event = 'SERIAL_UPDATED'")).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT serial_number FROM units WHERE asset_id = 'WIL-3DP-002'",
                    String.class)).isNull();
        }

        @Test
        @DisplayName("requireOneToOne changes the item, so every unit of that item reports it")
        void oneToOneIsItemLevel() throws Exception {
            patchUnit(custodian, "KB-0150", "{\"requireOneToOne\":true}")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.requireOneToOne", is(true)))
                    .andExpect(jsonPath("$.history[-1].event", is("ONE_TO_ONE_UPDATED")));

            list(custodian, "?q=KB-0152").andExpect(jsonPath("$.content[0].requireOneToOne", is(true)));
            assertThat(count("audit_log WHERE entity_type = 'ITEM' AND entity_id = 'KB_USB'"
                    + " AND action = 'ITEM_ONE_TO_ONE_UPDATED'")).isEqualTo(1);
        }

        @Test
        @DisplayName("an empty body, a wrong type, a too-long serial or another field is 400 and nothing is written")
        void validation() throws Exception {
            int before = count("unit_history WHERE asset_id = 'KB-0150'");

            patchUnit(custodian, "KB-0150", "{}")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code", is("VALIDATION_FAILED")));
            patchUnit(custodian, "KB-0150", "{\"requireOneToOne\":\"yes\"}")
                    .andExpect(jsonPath("$.fieldErrors[0].field", is("requireOneToOne")));
            patchUnit(custodian, "KB-0150", "{\"serialNumber\":\"" + "X".repeat(81) + "\"}")
                    .andExpect(jsonPath("$.fieldErrors[0].field", is("serialNumber")));
            patchUnit(custodian, "KB-0150", "{\"serialNumber\":\"S1\",\"inventoryStatus\":\"RETIRED\"}")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.fieldErrors[0].field", is("inventoryStatus")));

            assertThat(count("unit_history WHERE asset_id = 'KB-0150'")).isEqualTo(before);
        }

        @Test
        @DisplayName("an unknown unit is 404; a lab user is 403")
        void notFoundAndForbidden() throws Exception {
            patchUnit(custodian, "KB-9999", "{\"serialNumber\":\"S1\"}").andExpect(status().isNotFound());
            patchUnit(assistant, "KB-0150", "{\"serialNumber\":\"S1\"}").andExpect(status().isForbidden());
        }
    }

    @Nested
    @DisplayName("POST /units/{assetId}/reprint-qr")
    class Reprint {

        @Test
        @DisplayName("returns the label content with the /items/{assetId} payload and records the reprint")
        void reprint() throws Exception {
            mvc.perform(post("/units/WIL-PRN-01/reprint-qr").header("Authorization", "Bearer " + custodian))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.assetId", is("WIL-PRN-01")))
                    .andExpect(jsonPath("$.qrPayload", is("/items/WIL-PRN-01")))
                    .andExpect(jsonPath("$.serialNumber", is("HPX-552901")))
                    .andExpect(jsonPath("$.inventoryStatus").doesNotExist());

            assertThat(count("unit_history WHERE asset_id = 'WIL-PRN-01' AND event = 'QR_REPRINTED'")).isEqualTo(1);
            assertThat(count("audit_log WHERE entity_id = 'WIL-PRN-01' AND action = 'UNIT_QR_REPRINTED'")).isEqualTo(1);
        }

        @Test
        @DisplayName("an unknown unit is 404; a lab user is 403")
        void notFoundAndForbidden() throws Exception {
            mvc.perform(post("/units/KB-9999/reprint-qr").header("Authorization", "Bearer " + custodian))
                    .andExpect(status().isNotFound());
            mvc.perform(post("/units/WIL-PRN-01/reprint-qr").header("Authorization", "Bearer " + assistant))
                    .andExpect(status().isForbidden());
        }
    }

    // -------------------------------------------------------------------------
    // PUT /units/{assetId}/status (FR-3.08, FR-3.09)
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("PUT /units/{assetId}/status saves a ledger status or health change through the rules")
    class StatusChange {

        private static final String REASON = "Checked on site by the Property Office.";

        private ResultActions change(String token, String assetId, String json) throws Exception {
            return mvc.perform(put("/units/" + assetId + "/status")
                    .header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json));
        }

        @Test
        @DisplayName("IN_STOCK -> IN_USE is saved, with the reason in the history and an audit entry")
        void allowedChangeIsSaved() throws Exception {
            change(custodian, "KB-0150", "{\"inventoryStatus\":\"IN_USE\",\"reason\":\"%s\"}".formatted(REASON))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.assetId").value("KB-0150"))
                    .andExpect(jsonPath("$.inventoryStatus").value("IN_USE"));
            assertThat(count("unit_history WHERE asset_id = 'KB-0150' AND detail LIKE ?", "%" + REASON + "%")).isEqualTo(1);
            assertThat(count("audit_log WHERE entity_id = 'KB-0150' AND action = 'UNIT_STATUS_CHANGED'")).isEqualTo(1);
        }

        @Test
        @DisplayName("IN_STOCK -> RETIRED is saved (SRS v1.0 FR-3.08)")
        void inStockToRetired() throws Exception {
            change(custodian, "KB-0151", "{\"inventoryStatus\":\"RETIRED\",\"reason\":\"%s\"}".formatted(REASON))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.inventoryStatus").value("RETIRED"));
        }

        @Test
        @DisplayName("an invalid transition is 409 and changes nothing")
        void invalidTransitionRefused() throws Exception {
            change(custodian, "TNR-WIL-2026-001", "{\"inventoryStatus\":\"IN_USE\",\"reason\":\"%s\"}".formatted(REASON))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("INVALID_STATUS_TRANSITION"));
            assertThat(count("units WHERE asset_id = 'TNR-WIL-2026-001' AND inventory_status = 'RETURNED_EMPTY'")).isEqualTo(1);
        }

        @Test
        @DisplayName("a 1-to-1 consumable cannot be put into use here; that is a turnover (FR-2.04)")
        void oneToOneNeedsTurnover() throws Exception {
            change(custodian, "TNR-WIL-2026-003", "{\"inventoryStatus\":\"IN_USE\",\"reason\":\"%s\"}".formatted(REASON))
                    .andExpect(status().isConflict());
            assertThat(count("units WHERE asset_id = 'TNR-WIL-2026-003' AND inventory_status = 'IN_STOCK'")).isEqualTo(1);
        }

        @Test
        @DisplayName("a unit in a machine slot that is returned leaves the slot in the same change")
        void slotIsCleared() throws Exception {
            change(custodian, "DRM-WIL-2026-004", "{\"inventoryStatus\":\"RETURNED_EMPTY\",\"reason\":\"%s\"}".formatted(REASON))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.inventoryStatus").value("RETURNED_EMPTY"))
                    .andExpect(jsonPath("$.slotId").value(nullValue()));
        }

        @Test
        @DisplayName("a health change is saved; CONDEMNED_BER is left to the condemnation decision")
        void healthChange() throws Exception {
            change(custodian, "WS-0301", "{\"healthState\":\"NEEDS_MAINTENANCE\",\"reason\":\"%s\"}".formatted(REASON))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.healthState").value("NEEDS_MAINTENANCE"));
            change(custodian, "WS-0301", "{\"healthState\":\"CONDEMNED_BER\",\"reason\":\"%s\"}".formatted(REASON))
                    .andExpect(status().isConflict());
        }

        @Test
        @DisplayName("a reason of at least 10 characters and at least one field are required; tokens are checked")
        void validation() throws Exception {
            change(custodian, "KB-0150", "{\"inventoryStatus\":\"IN_USE\",\"reason\":\"short\"}")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.fieldErrors[?(@.field == 'reason')]").exists());
            change(custodian, "KB-0150", "{\"reason\":\"%s\"}".formatted(REASON))
                    .andExpect(status().isBadRequest());
            change(custodian, "KB-0150", "{\"inventoryStatus\":\"LOST\",\"reason\":\"%s\"}".formatted(REASON))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.fieldErrors[?(@.field == 'inventoryStatus')]").exists());
        }

        @Test
        @DisplayName("lab users cannot change a unit's status")
        void labUserForbidden() throws Exception {
            change(assistant, "WS-0301", "{\"healthState\":\"NEEDS_MAINTENANCE\",\"reason\":\"%s\"}".formatted(REASON))
                    .andExpect(status().isForbidden());
        }
    }
}
