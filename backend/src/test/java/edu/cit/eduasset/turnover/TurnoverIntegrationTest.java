package edu.cit.eduasset.turnover;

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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 1-to-1 turnover and machine slots (API-CONTRACT §6, FR-2.01–2.11) over HTTP, against the real
 * schema and the dev seed.
 *
 * <p>The seed's three turnovers are the fixtures: {@code TO-001} is {@code READY_TO_APPROVE} on
 * {@code PRN01-BLK} in WIL Lab 3 with {@code TNR-WIL-2026-001} already returned, {@code TO-002} is
 * {@code AWAITING_SCAN} on {@code 3DP1-SPL1} in WIL Lab 1 with {@code FIL-WIL-2026-014} still
 * {@code IN_USE}, and {@code TO-003} is {@code RELEASED}.
 *
 * <p><b>Two seed facts shape the cases below.</b> First, {@code lab.assistant} is in WIL-LAB-3 and
 * {@code lab.manager} in WIL-LAB-1, so each is the other's cross-lab actor and nobody is in
 * WIL-LAB-2. Second, no slot in either of their labs is both occupied and free of an open
 * turnover, so the happy-path {@code POST /turnovers} runs the full cycle: approving {@code TO-001}
 * puts {@code TNR-WIL-2026-002} into {@code PRN01-BLK}, and only then can a fresh turnover be
 * raised against that slot.
 *
 * <p><b>The mismatch cases use the seeded {@code TO-002} deliberately.</b> A mismatch commits its
 * scan row and audit entry in a separate transaction so they survive the 409 (FR-2.06), which
 * means it cannot see a turnover this test created and left uncommitted — the {@code turnover_id}
 * foreign key would fail. In production the turnover is always committed before the scan arrives.
 * Those committed rows also outlive this class's rollback, so the assertions below are scoped to
 * the {@code scanned_asset_id} of the case at hand rather than to a table-wide count.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"test", "dev"})
// Each test rolls back: audit_log is append-only, so it cannot be cleaned between tests.
@Transactional
class TurnoverIntegrationTest {

    /** The lab {@code lab.assistant@cit.edu} belongs to; holds WIL-PRN-01 and TO-001. */
    private static final String ASSISTANT_LAB = "WIL-LAB-3";
    /** The lab {@code lab.manager@cit.edu} belongs to; holds WIL-3DP-001 and TO-002. */
    private static final String MANAGER_LAB = "WIL-LAB-1";

    /** READY_TO_APPROVE, PRN01-BLK, WIL Lab 3. */
    private static final String READY = "TO-001";
    /** AWAITING_SCAN, 3DP1-SPL1, WIL Lab 1. */
    private static final String AWAITING = "TO-002";

    /** The toner slot on WIL-PRN-01; empty, because TO-001's old unit has already been returned. */
    private static final String TONER_SLOT = "PRN01-BLK";
    /** The drum slot on WIL-PRN-01; never filled, which is §6's own first-install example. */
    private static final String EMPTY_DRUM_SLOT = "PRN01-DRM";
    /** The filament slot holding FIL-WIL-2026-014. */
    private static final String SPOOL_SLOT = "3DP1-SPL1";
    /** The second filament slot on the same machine; empty, so a partial spool can be re-issued. */
    private static final String FREE_SPOOL_SLOT = "3DP1-SPL2";

    private static final String OLD_TONER = "TNR-WIL-2026-001";
    private static final String NEW_TONER = "TNR-WIL-2026-002";
    private static final String SPARE_TONER = "TNR-WIL-2026-003";
    private static final String SPARE_DRUM = "DRM-WIL-2026-005";
    private static final String SPOOL_IN_USE = "FIL-WIL-2026-014";
    private static final String SPARE_SPOOL = "FIL-WIL-2026-015";

    private static final String FIRST_INSTALL_REASON =
            "No drum was installed when the machine was delivered.";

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

    private String assistantToken;
    private String managerToken;
    private String custodianToken;

    @BeforeEach
    void setUp() throws Exception {
        assistantToken = tokenFor("lab.assistant@cit.edu", "LAB");
        managerToken = tokenFor("lab.manager@cit.edu", "LAB");
        custodianToken = tokenFor("custodian@cit.edu", "CENTRAL");
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private String tokenFor(String email, String portal) throws Exception {
        String body = mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"DevPassword1!\",\"portal\":\"%s\"}"
                                .formatted(email, portal)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return body.split("\"token\":\"")[1].split("\"")[0];
    }

    private ResultActions listTurnovers(String token, String status) throws Exception {
        var req = get("/turnovers").header("Authorization", "Bearer " + token);
        if (status != null) {
            req = req.param("status", status);
        }
        return mvc.perform(req);
    }

    private ResultActions raise(String token, String slotId, String newAssetId) throws Exception {
        return mvc.perform(post("/turnovers")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"slotId\":\"%s\",\"newAssetId\":\"%s\"}".formatted(slotId, newAssetId)));
    }

    private ResultActions raiseException(String token, String slotId, String newAssetId,
                                         String exceptionType, String reason) throws Exception {
        return raiseException(token, slotId, newAssetId, exceptionType, reason, null);
    }

    private ResultActions raiseException(String token, String slotId, String newAssetId,
                                         String exceptionType, String reason,
                                         String defectiveAssetId) throws Exception {
        String reasonJson = reason == null ? "null" : "\"" + reason + "\"";
        String defectiveJson = defectiveAssetId == null ? "null" : "\"" + defectiveAssetId + "\"";
        return mvc.perform(post("/turnovers/exceptions")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"slotId":"%s","newAssetId":"%s","exceptionType":"%s","reason":%s,"defectiveAssetId":%s}
                        """.formatted(slotId, newAssetId, exceptionType, reasonJson, defectiveJson)));
    }

    /**
     * A second spare drum for the defective-on-arrival cases: the seed has only one drum in stock.
     * A copy of DRM-WIL-2026-005 under a new ID, rolled back with the test.
     */
    private String extraSpareDrum() {
        String id = "DRM-WIL-2026-099";
        jdbc.execute("CREATE TEMP TABLE spare_drum ON COMMIT DROP AS"
                + " SELECT * FROM units WHERE asset_id = '" + SPARE_DRUM + "'");
        jdbc.update("UPDATE spare_drum SET asset_id = ?, qr_payload = ?", id, "/items/" + id);
        jdbc.execute("INSERT INTO units SELECT * FROM spare_drum");
        return id;
    }

    private ResultActions scan(String token, String turnoverId, String assetId,
                               String returnCondition) throws Exception {
        return mvc.perform(post("/turnovers/" + turnoverId + "/scan")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"assetId\":\"%s\",\"returnCondition\":\"%s\"}"
                        .formatted(assetId, returnCondition)));
    }

    private ResultActions approve(String token, String turnoverId) throws Exception {
        return mvc.perform(put("/turnovers/" + turnoverId + "/approve")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"));
    }

    private ResultActions reissue(String token, String assetId, String slotId) throws Exception {
        return mvc.perform(post("/units/" + assetId + "/reissue")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"slotId\":\"%s\"}".formatted(slotId)));
    }

    private ResultActions inventory(String token, String labId) throws Exception {
        return mvc.perform(get("/labs/" + labId + "/inventory")
                .header("Authorization", "Bearer " + token));
    }

    /** Pushes pending JPA writes out so the raw-JDBC assertions below can see them. */
    private void flush() {
        em.flush();
    }

    private String turnoverIdOf(ResultActions result) throws Exception {
        String body = result.andReturn().getResponse().getContentAsString();
        return body.split("\"turnoverId\":\"")[1].split("\"")[0];
    }

    private String unitStatus(String assetId) {
        return jdbc.queryForObject(
                "SELECT inventory_status FROM units WHERE asset_id = ?", String.class, assetId);
    }

    private String unitSlot(String assetId) {
        return jdbc.queryForObject(
                "SELECT slot_id FROM units WHERE asset_id = ?", String.class, assetId);
    }

    private String turnoverStatus(String turnoverId) {
        return jdbc.queryForObject(
                "SELECT status FROM turnovers WHERE turnover_id = ?", String.class, turnoverId);
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM " + sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    private int issuances(String assetId, String source) {
        return count("item_issuances WHERE asset_id = ? AND source = ?", assetId, source);
    }

    private int auditEntries(String action, String entityId) {
        return count("audit_log WHERE action = ? AND entity_id = ?", action, entityId);
    }

    /** Clears PRN01-BLK's open turnover by releasing TO-001, leaving NEW_TONER in the slot. */
    private void releaseSeedToner() throws Exception {
        approve(custodianToken, READY).andExpect(status().isOk());
        flush();
    }

    // -------------------------------------------------------------------------
    // GET /turnovers
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("GET /turnovers returns the seed turnovers as a PageResponse")
    class SeedTurnovers {

        @Test
        @DisplayName("the envelope is the §1 PageResponse shape, newest first")
        void pageResponseEnvelope() throws Exception {
            listTurnovers(custodianToken, null)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content.length()").value(3))
                    .andExpect(jsonPath("$.page").value(0))
                    .andExpect(jsonPath("$.size").value(20))
                    .andExpect(jsonPath("$.totalElements").value(3))
                    .andExpect(jsonPath("$.totalPages").value(1))
                    .andExpect(jsonPath("$.content[0].turnoverId").value(READY))
                    .andExpect(jsonPath("$.content[1].turnoverId").value(AWAITING))
                    .andExpect(jsonPath("$.content[2].turnoverId").value("TO-003"));
        }

        @Test
        @DisplayName("TO-001 carries every §6 field, ready to approve")
        void readyToApproveRow() throws Exception {
            listTurnovers(custodianToken, "READY_TO_APPROVE")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(1))
                    .andExpect(jsonPath("$.content[0].turnoverId").value(READY))
                    .andExpect(jsonPath("$.content[0].machineId").value("WIL-PRN-01"))
                    .andExpect(jsonPath("$.content[0].slotId").value(TONER_SLOT))
                    .andExpect(jsonPath("$.content[0].itemId").value("TNR"))
                    .andExpect(jsonPath("$.content[0].oldAssetId").value(OLD_TONER))
                    .andExpect(jsonPath("$.content[0].oldStatus").value("RETURNED_EMPTY"))
                    .andExpect(jsonPath("$.content[0].newAssetId").value(NEW_TONER))
                    .andExpect(jsonPath("$.content[0].status").value("READY_TO_APPROVE"))
                    .andExpect(jsonPath("$.content[0].exceptionType").doesNotExist())
                    .andExpect(jsonPath("$.content[0].exceptionReason").doesNotExist())
                    .andExpect(jsonPath("$.content[0].requestedAt").exists());
        }

        @Test
        @DisplayName("TO-002 is awaiting its scan, with no old status yet")
        void awaitingScanRow() throws Exception {
            listTurnovers(custodianToken, "AWAITING_SCAN")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(1))
                    .andExpect(jsonPath("$.content[0].turnoverId").value(AWAITING))
                    .andExpect(jsonPath("$.content[0].machineId").value("WIL-3DP-001"))
                    .andExpect(jsonPath("$.content[0].slotId").value(SPOOL_SLOT))
                    .andExpect(jsonPath("$.content[0].itemId").value("PLA"))
                    .andExpect(jsonPath("$.content[0].oldAssetId").value(SPOOL_IN_USE))
                    .andExpect(jsonPath("$.content[0].oldStatus").doesNotExist())
                    .andExpect(jsonPath("$.content[0].newAssetId").value(SPARE_SPOOL))
                    .andExpect(jsonPath("$.content[0].status").value("AWAITING_SCAN"))
                    .andExpect(jsonPath("$.content[0].scannedAt").doesNotExist());
        }

        @Test
        @DisplayName("an unknown status token is a field error, not an empty page")
        void unknownStatusRejected() throws Exception {
            listTurnovers(custodianToken, "NOPE")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("status"));
        }
    }

    // -------------------------------------------------------------------------
    // PUT /turnovers/{id}/approve
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("PUT /turnovers/{id}/approve releases the new unit into the slot")
    class Approve {

        @Test
        @DisplayName("TO-001 releases: the new toner is IN_USE in PRN01-BLK")
        void releasesIntoSlot() throws Exception {
            approve(custodianToken, READY)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("RELEASED"))
                    .andExpect(jsonPath("$.newAssetId").value(NEW_TONER))
                    .andExpect(jsonPath("$.approvedAt").exists());
            flush();

            assertThat(unitStatus(NEW_TONER)).isEqualTo("IN_USE");
            assertThat(unitSlot(NEW_TONER)).isEqualTo(TONER_SLOT);
            assertThat(turnoverStatus(READY)).isEqualTo("RELEASED");
        }

        /** QA 1, TC-06: the released toner kept lab_id null and "Property storeroom". */
        @Test
        @DisplayName("the released unit takes the machine's lab and location")
        void releasedUnitJoinsTheMachinesLab() throws Exception {
            approve(custodianToken, READY).andExpect(status().isOk());
            flush();

            String machineLocation = jdbc.queryForObject(
                    "SELECT location FROM units WHERE asset_id = 'WIL-PRN-01'", String.class);
            assertThat(jdbc.queryForObject("SELECT lab_id FROM units WHERE asset_id = ?",
                    String.class, NEW_TONER)).isEqualTo(ASSISTANT_LAB);
            assertThat(jdbc.queryForObject("SELECT location FROM units WHERE asset_id = ?",
                    String.class, NEW_TONER)).isEqualTo(machineLocation);
        }

        /** QA 1, TC-09: GET /units/{id} returned 404 to the lab that now holds the unit. */
        @Test
        @DisplayName("the lab that received the unit can open it")
        void labCanOpenTheReleasedUnit() throws Exception {
            approve(custodianToken, READY).andExpect(status().isOk());
            flush();

            mvc.perform(get("/units/" + NEW_TONER).header("Authorization", "Bearer " + assistantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.assetId").value(NEW_TONER))
                    .andExpect(jsonPath("$.labId").value(ASSISTANT_LAB));
        }

        @Test
        @DisplayName("the spare spool released into Lab 1 is visible to the Lab 1 manager")
        void spareSpoolVisibleToItsLab() throws Exception {
            scan(managerToken, AWAITING, SPOOL_IN_USE, "PARTIAL").andExpect(status().isOk());
            approve(custodianToken, AWAITING).andExpect(status().isOk());
            flush();

            mvc.perform(get("/units/" + SPARE_SPOOL).header("Authorization", "Bearer " + managerToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.labId").value(MANAGER_LAB));
        }

        @Test
        @DisplayName("the release records an issuance so the forecast counts it")
        void recordsIssuance() throws Exception {
            assertThat(issuances(NEW_TONER, "TURNOVER")).isZero();

            approve(custodianToken, READY).andExpect(status().isOk());
            flush();

            assertThat(issuances(NEW_TONER, "TURNOVER")).isEqualTo(1);
            assertThat(count("item_issuances WHERE asset_id = ? AND item_id = ? AND quantity = 1",
                    NEW_TONER, "TNR")).isEqualTo(1);
        }

        /**
         * The discriminating case for the issuance's lab. Only a custodian can release a
         * turnover, and a custodian has no lab of their own, so taking the lab from the actor
         * would store null here and the lab would vanish from the issuance history. It has to come
         * from the machine the slot is on.
         */
        @Test
        @DisplayName("a custodian-approved release records the turnover's lab, not the actor's")
        void recordsTheTurnoversLab() throws Exception {
            approve(custodianToken, READY).andExpect(status().isOk());
            flush();

            assertThat(jdbc.queryForObject(
                    "SELECT lab_id FROM item_issuances WHERE asset_id = ? AND source = 'TURNOVER'",
                    String.class, NEW_TONER))
                    .isEqualTo(ASSISTANT_LAB);
        }

        @Test
        @DisplayName("an exception release records the lab of the machine it was installed on")
        void exceptionReleaseRecordsTheLab() throws Exception {
            String id = turnoverIdOf(raiseException(assistantToken, EMPTY_DRUM_SLOT, SPARE_DRUM,
                    "FIRST_INSTALL", FIRST_INSTALL_REASON).andExpect(status().isOk()));
            flush();

            approve(custodianToken, id).andExpect(status().isOk());
            flush();

            assertThat(jdbc.queryForObject(
                    "SELECT lab_id FROM item_issuances WHERE asset_id = ? AND source = 'TURNOVER'",
                    String.class, SPARE_DRUM))
                    .isEqualTo(ASSISTANT_LAB);
        }

        @Test
        @DisplayName("the release is audited against the turnover")
        void auditsTheRelease() throws Exception {
            approve(custodianToken, READY).andExpect(status().isOk());
            flush();

            assertThat(auditEntries("TURNOVER_RELEASED", READY)).isEqualTo(1);
        }

        @Test
        @DisplayName("an already-released turnover cannot be approved again")
        void releasedCannotBeApprovedTwice() throws Exception {
            approve(custodianToken, "TO-003")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("INVALID_STATUS_TRANSITION"));
        }

        @Test
        @DisplayName("a turnover still awaiting its scan cannot be approved")
        void awaitingScanCannotBeApproved() throws Exception {
            approve(custodianToken, AWAITING)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("INVALID_STATUS_TRANSITION"));
            flush();

            assertThat(turnoverStatus(AWAITING)).isEqualTo("AWAITING_SCAN");
            assertThat(issuances(SPARE_SPOOL, "TURNOVER")).isZero();
        }

        @Test
        @DisplayName("a lab user cannot approve a turnover")
        void labUserCannotApprove() throws Exception {
            approve(assistantToken, READY).andExpect(status().isForbidden());
            flush();

            assertThat(turnoverStatus(READY)).isEqualTo("READY_TO_APPROVE");
        }
    }

    // -------------------------------------------------------------------------
    // POST /turnovers
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("POST /turnovers requires an IN_USE unit in the slot")
    class Raise {

        @Test
        @DisplayName("a slot with an IN_USE unit gets an AWAITING_SCAN turnover")
        void createsAwaitingScan() throws Exception {
            releaseSeedToner();

            ResultActions created = raise(assistantToken, TONER_SLOT, SPARE_TONER)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("AWAITING_SCAN"))
                    .andExpect(jsonPath("$.machineId").value("WIL-PRN-01"))
                    .andExpect(jsonPath("$.slotId").value(TONER_SLOT))
                    .andExpect(jsonPath("$.itemId").value("TNR"))
                    .andExpect(jsonPath("$.oldAssetId").value(NEW_TONER))
                    .andExpect(jsonPath("$.newAssetId").value(SPARE_TONER))
                    .andExpect(jsonPath("$.oldStatus").doesNotExist())
                    .andExpect(jsonPath("$.exceptionType").doesNotExist());
            flush();

            String id = turnoverIdOf(created);
            assertThat(id).startsWith("TO-");
            assertThat(turnoverStatus(id)).isEqualTo("AWAITING_SCAN");
            // Nothing moves until the old unit is scanned.
            assertThat(unitStatus(NEW_TONER)).isEqualTo("IN_USE");
            assertThat(unitStatus(SPARE_TONER)).isEqualTo("IN_STOCK");
            assertThat(auditEntries("TURNOVER_REQUESTED", id)).isEqualTo(1);
        }

        @Test
        @DisplayName("an empty slot is 409 EMPTY_SLOT, pointing at the exception endpoint")
        void emptySlotIsRejected() throws Exception {
            raise(assistantToken, EMPTY_DRUM_SLOT, SPARE_DRUM)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("EMPTY_SLOT"))
                    .andExpect(jsonPath("$.message").value(
                            org.hamcrest.Matchers.containsString("/turnovers/exceptions")));
            flush();

            assertThat(count("turnovers WHERE slot_id = ?", EMPTY_DRUM_SLOT)).isZero();
            assertThat(unitStatus(SPARE_DRUM)).isEqualTo("IN_STOCK");
        }

        @Test
        @DisplayName("a slot that already has an open turnover is refused")
        void openTurnoverPerSlot() throws Exception {
            raise(assistantToken, TONER_SLOT, SPARE_TONER)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("CONFLICT"));
        }

        @Test
        @DisplayName("the new unit must be IN_STOCK")
        void newUnitMustBeInStock() throws Exception {
            releaseSeedToner();

            // NEW_TONER is now IN_USE in the slot; it cannot also be the incoming unit.
            raise(assistantToken, TONER_SLOT, NEW_TONER)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("INVALID_STATUS_TRANSITION"));
        }

        @Test
        @DisplayName("the new unit must be the same item as the unit it replaces")
        void newUnitMustMatchItem() throws Exception {
            releaseSeedToner();

            raise(assistantToken, TONER_SLOT, SPARE_DRUM)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("newAssetId"));
        }

        /**
         * The message is asserted, not just the status: a 404 from an unmapped route also carries
         * {@code code: NOT_FOUND}, so without it this case would pass against no endpoint at all.
         */
        @Test
        @DisplayName("an unknown slot is 404, naming the slot")
        void unknownSlot() throws Exception {
            raise(assistantToken, "NO-SUCH-SLOT", SPARE_TONER)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                    .andExpect(jsonPath("$.message").value("Slot NO-SUCH-SLOT was not found."));
        }

        @Test
        @DisplayName("a custodian does not raise lab turnovers")
        void custodianCannotRaise() throws Exception {
            raise(custodianToken, EMPTY_DRUM_SLOT, SPARE_DRUM).andExpect(status().isForbidden());
        }
    }

    // -------------------------------------------------------------------------
    // POST /turnovers/exceptions
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("POST /turnovers/exceptions routes an empty slot to approval")
    class Exceptions {

        @Test
        @DisplayName("FIRST_INSTALL creates AWAITING_APPROVAL with the reason kept")
        void firstInstall() throws Exception {
            ResultActions created = raiseException(assistantToken, EMPTY_DRUM_SLOT, SPARE_DRUM,
                    "FIRST_INSTALL", FIRST_INSTALL_REASON)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("AWAITING_APPROVAL"))
                    .andExpect(jsonPath("$.slotId").value(EMPTY_DRUM_SLOT))
                    .andExpect(jsonPath("$.newAssetId").value(SPARE_DRUM))
                    .andExpect(jsonPath("$.oldAssetId").doesNotExist())
                    .andExpect(jsonPath("$.exceptionType").value("FIRST_INSTALL"))
                    .andExpect(jsonPath("$.exceptionReason").value(FIRST_INSTALL_REASON));
            flush();

            String id = turnoverIdOf(created);
            assertThat(turnoverStatus(id)).isEqualTo("AWAITING_APPROVAL");
            assertThat(unitStatus(SPARE_DRUM)).isEqualTo("IN_STOCK");
        }

        @Test
        @DisplayName("DEFECTIVE_ON_ARRIVAL names the defective unit and goes to the custodian")
        void defectiveOnArrival() throws Exception {
            String replacement = extraSpareDrum();
            raiseException(assistantToken, EMPTY_DRUM_SLOT, replacement, "DEFECTIVE_ON_ARRIVAL",
                    "The drum arrived cracked and was never installed.", SPARE_DRUM)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.exceptionType").value("DEFECTIVE_ON_ARRIVAL"))
                    .andExpect(jsonPath("$.oldAssetId").value(SPARE_DRUM))
                    .andExpect(jsonPath("$.status").value("AWAITING_APPROVAL"));
            // Nothing changes until the custodian approves.
            assertThat(unitStatus(SPARE_DRUM)).isEqualTo("IN_STOCK");
        }

        @Test
        @DisplayName("DEFECTIVE_ON_ARRIVAL without the defective unit is refused (SRS v1.0 FR-2.10)")
        void defectiveOnArrivalNeedsTheUnit() throws Exception {
            raiseException(assistantToken, EMPTY_DRUM_SLOT, SPARE_DRUM, "DEFECTIVE_ON_ARRIVAL",
                    "The drum arrived cracked and was never installed.")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.fieldErrors[?(@.field == 'defectiveAssetId')]").exists());
        }

        @Test
        @DisplayName("a FIRST_INSTALL may not name a defective unit")
        void firstInstallNamesNoDefectiveUnit() throws Exception {
            raiseException(assistantToken, EMPTY_DRUM_SLOT, SPARE_DRUM, "FIRST_INSTALL",
                    FIRST_INSTALL_REASON, "DRM-WIL-2026-003")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.fieldErrors[?(@.field == 'defectiveAssetId')]").exists());
        }

        @Test
        @DisplayName("a used-up unit cannot be called defective on arrival")
        void spentUnitIsNotDefectiveOnArrival() throws Exception {
            raiseException(assistantToken, EMPTY_DRUM_SLOT, SPARE_DRUM, "DEFECTIVE_ON_ARRIVAL",
                    "The drum arrived cracked and was never installed.", "DRM-WIL-2026-003")
                    .andExpect(status().isConflict());
        }

        @Test
        @DisplayName("approving it retires the never-installed defective unit and installs the replacement")
        void approvalRetiresDefectiveFromStock() throws Exception {
            String replacement = extraSpareDrum();
            String id = turnoverIdOf(raiseException(assistantToken, EMPTY_DRUM_SLOT, replacement,
                    "DEFECTIVE_ON_ARRIVAL", "The drum arrived cracked and was never installed.",
                    SPARE_DRUM).andExpect(status().isOk()));
            flush();

            approve(custodianToken, id)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("RELEASED"))
                    .andExpect(jsonPath("$.oldStatus").value("RETIRED"));
            flush();

            assertThat(unitStatus(SPARE_DRUM)).isEqualTo("RETIRED");
            assertThat(jdbc.queryForObject("SELECT issued_ever FROM units WHERE asset_id = ?",
                    Boolean.class, SPARE_DRUM)).isFalse();
            assertThat(jdbc.queryForList("SELECT detail FROM unit_history WHERE asset_id = ?",
                    String.class, SPARE_DRUM)).anySatisfy(d -> assertThat(d).contains("defective on arrival"));
            assertThat(unitStatus(replacement)).isEqualTo("IN_USE");
            assertThat(unitSlot(replacement)).isEqualTo(EMPTY_DRUM_SLOT);
        }

        @Test
        @DisplayName("approving it takes an installed defective unit out of the slot and retires it")
        void approvalRetiresDefectiveFromSlot() throws Exception {
            releaseSeedToner(); // NEW_TONER is now IN_USE in the toner slot
            String id = turnoverIdOf(raiseException(assistantToken, TONER_SLOT, SPARE_TONER,
                    "DEFECTIVE_ON_ARRIVAL", "Streaks on every page from the first print.",
                    NEW_TONER).andExpect(status().isOk()));
            flush();

            approve(custodianToken, id).andExpect(status().isOk());
            flush();

            assertThat(unitStatus(NEW_TONER)).isEqualTo("RETIRED");
            assertThat(unitSlot(NEW_TONER)).isNull();
            assertThat(unitStatus(SPARE_TONER)).isEqualTo("IN_USE");
            assertThat(unitSlot(SPARE_TONER)).isEqualTo(TONER_SLOT);
        }

        @Test
        @DisplayName("an exception raises a TURNOVER_EXCEPTION audit flag")
        void raisesAuditFlag() throws Exception {
            ResultActions created = raiseException(assistantToken, EMPTY_DRUM_SLOT, SPARE_DRUM,
                    "FIRST_INSTALL", FIRST_INSTALL_REASON).andExpect(status().isOk());
            flush();

            String id = turnoverIdOf(created);
            assertThat(count("audit_flags WHERE type = 'TURNOVER_EXCEPTION' AND entity_id = ?", id))
                    .isEqualTo(1);
            assertThat(count("audit_flags WHERE type = 'TURNOVER_EXCEPTION' AND entity_id = ?"
                    + " AND reviewed = false", id)).isEqualTo(1);
        }

        @Test
        @DisplayName("the reason is required")
        void reasonRequired() throws Exception {
            raiseException(assistantToken, EMPTY_DRUM_SLOT, SPARE_DRUM, "FIRST_INSTALL", null)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("reason"));
            flush();

            assertThat(count("turnovers WHERE slot_id = ?", EMPTY_DRUM_SLOT)).isZero();
        }

        @Test
        @DisplayName("an occupied slot is not an exception: use POST /turnovers")
        void occupiedSlotIsNotAnException() throws Exception {
            raiseException(managerToken, SPOOL_SLOT, SPARE_SPOOL, "FIRST_INSTALL",
                    "Claiming a first install on a slot that already has a spool.")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("CONFLICT"));
        }

        @Test
        @DisplayName("an exception is released by the custodian, putting the unit in the slot")
        void exceptionIsApproved() throws Exception {
            String id = turnoverIdOf(raiseException(assistantToken, EMPTY_DRUM_SLOT, SPARE_DRUM,
                    "FIRST_INSTALL", FIRST_INSTALL_REASON).andExpect(status().isOk()));
            flush();

            approve(custodianToken, id)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("RELEASED"))
                    .andExpect(jsonPath("$.exceptionReason").value(FIRST_INSTALL_REASON));
            flush();

            assertThat(unitStatus(SPARE_DRUM)).isEqualTo("IN_USE");
            assertThat(unitSlot(SPARE_DRUM)).isEqualTo(EMPTY_DRUM_SLOT);
            assertThat(issuances(SPARE_DRUM, "TURNOVER")).isEqualTo(1);
            assertThat(auditEntries("TURNOVER_RELEASED", id)).isEqualTo(1);
        }
    }

    // -------------------------------------------------------------------------
    // POST /turnovers/{id}/scan — matched
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("POST /turnovers/{id}/scan on a match returns the old unit")
    class MatchedScan {

        @Test
        @DisplayName("EMPTY returns the spool and makes the turnover ready to approve")
        void emptyReturn() throws Exception {
            scan(managerToken, AWAITING, SPOOL_IN_USE, "EMPTY")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.match").value(true))
                    .andExpect(jsonPath("$.oldStatus").value("RETURNED_EMPTY"));
            flush();

            assertThat(unitStatus(SPOOL_IN_USE)).isEqualTo("RETURNED_EMPTY");
            assertThat(unitSlot(SPOOL_IN_USE)).isNull();
            assertThat(turnoverStatus(AWAITING)).isEqualTo("READY_TO_APPROVE");
        }

        @Test
        @DisplayName("the matched scan is recorded and audited")
        void recordsTheScan() throws Exception {
            scan(managerToken, AWAITING, SPOOL_IN_USE, "EMPTY").andExpect(status().isOk());
            flush();

            assertThat(count("turnover_scans WHERE turnover_id = ? AND scanned_asset_id = ?"
                            + " AND matched = true AND return_condition = 'EMPTY'",
                    AWAITING, SPOOL_IN_USE)).isEqualTo(1);
            assertThat(auditEntries("TURNOVER_SCANNED", AWAITING)).isEqualTo(1);
        }

        @Test
        @DisplayName("the old status is written onto the turnover row")
        void oldStatusIsStored() throws Exception {
            scan(managerToken, AWAITING, SPOOL_IN_USE, "EMPTY").andExpect(status().isOk());
            flush();

            listTurnovers(managerToken, "READY_TO_APPROVE")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[0].turnoverId").value(AWAITING))
                    .andExpect(jsonPath("$.content[0].oldStatus").value("RETURNED_EMPTY"))
                    .andExpect(jsonPath("$.content[0].scannedAt").exists());
        }

        @Test
        @DisplayName("a turnover already scanned cannot be scanned again")
        void cannotRescan() throws Exception {
            scan(managerToken, AWAITING, SPOOL_IN_USE, "EMPTY").andExpect(status().isOk());
            flush();

            scan(managerToken, AWAITING, SPOOL_IN_USE, "EMPTY")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("INVALID_STATUS_TRANSITION"));
        }

        @Test
        @DisplayName("scanning an exception turnover is refused: there is no old unit")
        void exceptionHasNothingToScan() throws Exception {
            String id = turnoverIdOf(raiseException(assistantToken, EMPTY_DRUM_SLOT, SPARE_DRUM,
                    "FIRST_INSTALL", FIRST_INSTALL_REASON).andExpect(status().isOk()));
            flush();

            scan(assistantToken, id, SPARE_DRUM, "EMPTY")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("INVALID_STATUS_TRANSITION"));
        }
    }

    // -------------------------------------------------------------------------
    // POST /turnovers/{id}/scan — mismatch (FR-2.06)
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("a mismatched scan keeps issuance locked and is logged")
    class MismatchedScan {

        @Test
        @DisplayName("a different unit is 409 SPENT_UNIT_MISMATCH with match false")
        void mismatchIsRejected() throws Exception {
            scan(managerToken, AWAITING, SPARE_TONER, "EMPTY")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("SPENT_UNIT_MISMATCH"))
                    .andExpect(jsonPath("$.match").value(false));
        }

        @Test
        @DisplayName("issuance stays locked: nothing moves and the turnover still awaits its scan")
        void nothingMoves() throws Exception {
            scan(managerToken, AWAITING, SPARE_TONER, "EMPTY").andExpect(status().isConflict());
            flush();

            assertThat(turnoverStatus(AWAITING)).isEqualTo("AWAITING_SCAN");
            assertThat(unitStatus(SPOOL_IN_USE)).isEqualTo("IN_USE");
            assertThat(unitSlot(SPOOL_IN_USE)).isEqualTo(SPOOL_SLOT);
            assertThat(unitStatus(SPARE_TONER)).isEqualTo("IN_STOCK");
            assertThat(issuances(SPARE_SPOOL, "TURNOVER")).isZero();
        }

        @Test
        @DisplayName("the mismatch survives the 409: scan row and audit entry are committed")
        void mismatchIsRecordedDespiteTheRollback() throws Exception {
            // A unit ID used by no other case, so this assertion is immune to the committed
            // rows other mismatch cases leave behind.
            scan(managerToken, AWAITING, "FIL-WIL-2026-099", "EMPTY")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("SPENT_UNIT_MISMATCH"));

            assertThat(count("turnover_scans WHERE turnover_id = ? AND scanned_asset_id = ?"
                    + " AND matched = false", AWAITING, "FIL-WIL-2026-099")).isEqualTo(1);
            assertThat(count("audit_log WHERE action = 'MISMATCH' AND entity_id = ?"
                    + " AND detail LIKE ?", AWAITING, "%FIL-WIL-2026-099%")).isEqualTo(1);
        }

        @Test
        @DisplayName("a mismatch raises no audit flag: FR-2.10 queues exceptions only")
        void noAuditFlagForMismatch() throws Exception {
            scan(managerToken, AWAITING, SPARE_TONER, "EMPTY").andExpect(status().isConflict());

            assertThat(count("audit_flags WHERE type = 'MISMATCH'")).isZero();
        }

        @Test
        @DisplayName("an asset ID that is not a unit at all is still a mismatch, not a 404")
        void unknownAssetIsAMismatch() throws Exception {
            scan(managerToken, AWAITING, "NOT-A-UNIT", "EMPTY")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("SPENT_UNIT_MISMATCH"))
                    .andExpect(jsonPath("$.match").value(false));
        }
    }

    // -------------------------------------------------------------------------
    // Partial return and re-issue (FR-2.11)
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("partial-return spools come back PARTIAL and can be re-issued")
    class PartialReturnAndReissue {

        @Test
        @DisplayName("PARTIAL returns a spool as RETURNED_PARTIAL with no slot")
        void partialReturn() throws Exception {
            scan(managerToken, AWAITING, SPOOL_IN_USE, "PARTIAL")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.match").value(true))
                    .andExpect(jsonPath("$.oldStatus").value("RETURNED_PARTIAL"));
            flush();

            assertThat(unitStatus(SPOOL_IN_USE)).isEqualTo("RETURNED_PARTIAL");
            assertThat(unitSlot(SPOOL_IN_USE)).isNull();
            assertThat(turnoverStatus(AWAITING)).isEqualTo("READY_TO_APPROVE");
        }

        @Test
        @DisplayName("PARTIAL is refused for an item that is not a partial-return spool")
        void partialOnlyForSpools() throws Exception {
            releaseSeedToner();
            String id = turnoverIdOf(raise(assistantToken, TONER_SLOT, SPARE_TONER)
                    .andExpect(status().isOk()));
            flush();

            scan(assistantToken, id, NEW_TONER, "PARTIAL")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("returnCondition"));
            flush();

            assertThat(unitStatus(NEW_TONER)).isEqualTo("IN_USE");
            assertThat(turnoverStatus(id)).isEqualTo("AWAITING_SCAN");
        }

        @Test
        @DisplayName("a partial return is not counted as a new unit")
        void partialIsNotAnIssuance() throws Exception {
            scan(managerToken, AWAITING, SPOOL_IN_USE, "PARTIAL").andExpect(status().isOk());
            flush();

            assertThat(issuances(SPOOL_IN_USE, "TURNOVER")).isZero();
            assertThat(issuances(SPOOL_IN_USE, "REISSUE")).isZero();
        }

        @Test
        @DisplayName("the partial spool is re-issued into an empty compatible slot")
        void reissueIntoEmptySlot() throws Exception {
            scan(managerToken, AWAITING, SPOOL_IN_USE, "PARTIAL").andExpect(status().isOk());
            approve(custodianToken, AWAITING).andExpect(status().isOk());
            flush();

            reissue(managerToken, SPOOL_IN_USE, FREE_SPOOL_SLOT)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.assetId").value(SPOOL_IN_USE))
                    .andExpect(jsonPath("$.inventoryStatus").value("IN_USE"))
                    .andExpect(jsonPath("$.slotId").value(FREE_SPOOL_SLOT));
            flush();

            assertThat(unitStatus(SPOOL_IN_USE)).isEqualTo("IN_USE");
            assertThat(unitSlot(SPOOL_IN_USE)).isEqualTo(FREE_SPOOL_SLOT);
            // The new spool took the slot the partial one left.
            assertThat(unitSlot(SPARE_SPOOL)).isEqualTo(SPOOL_SLOT);
        }

        @Test
        @DisplayName("a re-issue records a REISSUE issuance and creates no new unit")
        void reissueRecordsIssuance() throws Exception {
            int unitsBefore = count("units");
            scan(managerToken, AWAITING, SPOOL_IN_USE, "PARTIAL").andExpect(status().isOk());
            approve(custodianToken, AWAITING).andExpect(status().isOk());
            flush();

            reissue(managerToken, SPOOL_IN_USE, FREE_SPOOL_SLOT).andExpect(status().isOk());
            flush();

            assertThat(issuances(SPOOL_IN_USE, "REISSUE")).isEqualTo(1);
            assertThat(count("units")).isEqualTo(unitsBefore);
            assertThat(auditEntries("UNIT_REISSUED", SPOOL_IN_USE)).isEqualTo(1);
            assertThat(jdbc.queryForObject(
                    "SELECT lab_id FROM item_issuances WHERE asset_id = ? AND source = 'REISSUE'",
                    String.class, SPOOL_IN_USE))
                    .as("the lab comes from the machine the spool went back into")
                    .isEqualTo(MANAGER_LAB);
        }

        @Test
        @DisplayName("a re-issue into an occupied slot is refused")
        void reissueNeedsAnEmptySlot() throws Exception {
            scan(managerToken, AWAITING, SPOOL_IN_USE, "PARTIAL").andExpect(status().isOk());
            approve(custodianToken, AWAITING).andExpect(status().isOk());
            flush();

            // SPARE_SPOOL now holds SPOOL_SLOT.
            reissue(managerToken, SPOOL_IN_USE, SPOOL_SLOT)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("CONFLICT"));
            flush();

            assertThat(unitStatus(SPOOL_IN_USE)).isEqualTo("RETURNED_PARTIAL");
        }

        @Test
        @DisplayName("only a RETURNED_PARTIAL unit can be re-issued")
        void onlyPartialUnitsAreReissued() throws Exception {
            reissue(assistantToken, SPARE_TONER, EMPTY_DRUM_SLOT)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("INVALID_STATUS_TRANSITION"));
        }

        @Test
        @DisplayName("a re-issue into a slot built for another item is refused")
        void reissueNeedsACompatibleSlot() throws Exception {
            jdbc.update("UPDATE machine_slots SET compatible_item_id = 'TNR' WHERE slot_id = ?",
                    FREE_SPOOL_SLOT);
            scan(managerToken, AWAITING, SPOOL_IN_USE, "PARTIAL").andExpect(status().isOk());
            flush();

            reissue(managerToken, SPOOL_IN_USE, FREE_SPOOL_SLOT)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("slotId"));
        }
    }

    // -------------------------------------------------------------------------
    // GET /machine-slots
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("GET /machine-slots lists the slots the caller may see (FR-2.09)")
    class MachineSlots {

        private ResultActions slots(String token, String labId) throws Exception {
            var req = get("/machine-slots").header("Authorization", "Bearer " + token);
            return mvc.perform(labId == null ? req : req.param("labId", labId));
        }

        @Test
        @DisplayName("a lab user gets only their own lab's slots")
        void labUserSeesOwnLabOnly() throws Exception {
            slots(assistantToken, null)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(2))
                    .andExpect(jsonPath("$[0].id").value(TONER_SLOT))
                    .andExpect(jsonPath("$[0].machineId").value("WIL-PRN-01"))
                    .andExpect(jsonPath("$[0].slotName").value("Black"))
                    .andExpect(jsonPath("$[0].labId").value(ASSISTANT_LAB))
                    .andExpect(jsonPath("$[1].id").value(EMPTY_DRUM_SLOT))
                    .andExpect(jsonPath("$[1].labId").value(ASSISTANT_LAB));
            slots(managerToken, MANAGER_LAB)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(3))
                    .andExpect(jsonPath("$[0].id").value(SPOOL_SLOT))
                    .andExpect(jsonPath("$[0].labId").value(MANAGER_LAB));
        }

        @Test
        @DisplayName("a lab user asking for another lab is refused")
        void otherLabRefused() throws Exception {
            slots(assistantToken, MANAGER_LAB)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }

        @Test
        @DisplayName("the custodian and the second approver get every lab, or the one they name")
        void centralSeesEveryLab() throws Exception {
            slots(custodianToken, null)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(7));
            slots(custodianToken, MANAGER_LAB)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(3));
            slots(tokenFor("inventory.staff@cit.edu", "CENTRAL"), null)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(7));
        }

        @Test
        @DisplayName("an unknown lab is 404")
        void unknownLab() throws Exception {
            slots(custodianToken, "WIL-LAB-99")
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.message").value("Lab WIL-LAB-99 was not found."));
        }
    }

    // -------------------------------------------------------------------------
    // GET /labs/{labId}/inventory
    // -------------------------------------------------------------------------

    /**
     * The rows come back in one documented order — slot rows by {@code slotId}, then any unslotted
     * partial-return units by {@code assetId} — so these cases assert by index. A JSON-path filter
     * cannot reliably distinguish an explicitly null {@code unitId} from an absent one, and §6
     * requires the null to be there.
     */
    @Nested
    @DisplayName("GET /labs/{labId}/inventory lists slots and partial spools")
    class LabInventory {

        @Test
        @DisplayName("WIL Lab 1 lists its three slots, with the occupied one carrying its unit")
        void listsSlots() throws Exception {
            inventory(managerToken, MANAGER_LAB)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(3))
                    .andExpect(jsonPath("$[0].slotId").value(SPOOL_SLOT))
                    .andExpect(jsonPath("$[0].slotName").value("Spool-1"))
                    .andExpect(jsonPath("$[0].machineId").value("WIL-3DP-001"))
                    .andExpect(jsonPath("$[0].unitId").value(SPOOL_IN_USE))
                    .andExpect(jsonPath("$[0].itemId").value("PLA"))
                    .andExpect(jsonPath("$[0].inventoryStatus").value("IN_USE"));
        }

        @Test
        @DisplayName("an empty slot is listed with a null unit")
        void emptySlotHasNullUnit() throws Exception {
            inventory(managerToken, MANAGER_LAB)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[1].slotId").value(FREE_SPOOL_SLOT))
                    .andExpect(jsonPath("$[1].slotName").value("Spool-2"))
                    .andExpect(jsonPath("$[1].unitId").value(org.hamcrest.Matchers.nullValue()))
                    .andExpect(jsonPath("$[1].inventoryStatus")
                            .value(org.hamcrest.Matchers.nullValue()))
                    .andExpect(jsonPath("$[2].slotId").value("3DP2-SPL1"))
                    .andExpect(jsonPath("$[2].unitId").value(org.hamcrest.Matchers.nullValue()));
        }

        @Test
        @DisplayName("a partial spool appears as RETURNED_PARTIAL with no slot until re-issued")
        void partialSpoolHasNoSlot() throws Exception {
            scan(managerToken, AWAITING, SPOOL_IN_USE, "PARTIAL").andExpect(status().isOk());
            flush();

            inventory(managerToken, MANAGER_LAB)
                    .andExpect(status().isOk())
                    // The spool has left its slot, so SPOOL_SLOT is now empty and the spool is
                    // appended as a fourth, unslotted row.
                    .andExpect(jsonPath("$.length()").value(4))
                    .andExpect(jsonPath("$[0].slotId").value(SPOOL_SLOT))
                    .andExpect(jsonPath("$[0].unitId").value(org.hamcrest.Matchers.nullValue()))
                    .andExpect(jsonPath("$[3].unitId").value(SPOOL_IN_USE))
                    .andExpect(jsonPath("$[3].inventoryStatus").value("RETURNED_PARTIAL"))
                    .andExpect(jsonPath("$[3].slotId").value(org.hamcrest.Matchers.nullValue()))
                    .andExpect(jsonPath("$[3].itemId").value("PLA"));
        }

        @Test
        @DisplayName("a re-issued partial spool goes back to being a slot row")
        void reissuedSpoolIsASlotRowAgain() throws Exception {
            scan(managerToken, AWAITING, SPOOL_IN_USE, "PARTIAL").andExpect(status().isOk());
            approve(custodianToken, AWAITING).andExpect(status().isOk());
            reissue(managerToken, SPOOL_IN_USE, FREE_SPOOL_SLOT).andExpect(status().isOk());
            flush();

            inventory(managerToken, MANAGER_LAB)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(3))
                    .andExpect(jsonPath("$[0].unitId").value(SPARE_SPOOL))
                    .andExpect(jsonPath("$[1].slotId").value(FREE_SPOOL_SLOT))
                    .andExpect(jsonPath("$[1].unitId").value(SPOOL_IN_USE))
                    .andExpect(jsonPath("$[1].inventoryStatus").value("IN_USE"));
        }

        @Test
        @DisplayName("a custodian can read any lab's inventory")
        void custodianReadsAnyLab() throws Exception {
            inventory(custodianToken, MANAGER_LAB).andExpect(status().isOk());
            inventory(custodianToken, ASSISTANT_LAB).andExpect(status().isOk());
        }

        /** The message is asserted for the same reason as {@code unknownSlot}. */
        @Test
        @DisplayName("an unknown lab is 404, naming the lab")
        void unknownLab() throws Exception {
            inventory(custodianToken, "WIL-LAB-99")
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("NOT_FOUND"))
                    .andExpect(jsonPath("$.message").value("Lab WIL-LAB-99 was not found."));
        }
    }

    // -------------------------------------------------------------------------
    // Lab users stay within their own lab
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("a lab user cannot act on another lab")
    class LabScoping {

        @Test
        @DisplayName("the assistant cannot scan WIL Lab 1's turnover")
        void cannotScanAnotherLab() throws Exception {
            scan(assistantToken, AWAITING, SPOOL_IN_USE, "EMPTY")
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
            flush();

            assertThat(unitStatus(SPOOL_IN_USE)).isEqualTo("IN_USE");
            assertThat(turnoverStatus(AWAITING)).isEqualTo("AWAITING_SCAN");
        }

        @Test
        @DisplayName("a cross-lab scan is not recorded as a mismatch either")
        void crossLabScanIsNotAMismatch() throws Exception {
            scan(assistantToken, AWAITING, "FIL-WIL-2026-098", "EMPTY")
                    .andExpect(status().isForbidden());

            assertThat(count("turnover_scans WHERE scanned_asset_id = ?", "FIL-WIL-2026-098"))
                    .isZero();
        }

        @Test
        @DisplayName("the assistant cannot raise a turnover on a WIL Lab 1 slot")
        void cannotRaiseInAnotherLab() throws Exception {
            raise(assistantToken, SPOOL_SLOT, SPARE_SPOOL)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }

        @Test
        @DisplayName("the assistant cannot raise an exception on a WIL Lab 1 slot")
        void cannotRaiseExceptionInAnotherLab() throws Exception {
            raiseException(assistantToken, FREE_SPOOL_SLOT, SPARE_SPOOL, "FIRST_INSTALL",
                    "Trying to claim a first install in someone else's lab.")
                    .andExpect(status().isForbidden());
            flush();

            assertThat(count("turnovers WHERE slot_id = ?", FREE_SPOOL_SLOT)).isZero();
        }

        @Test
        @DisplayName("the manager cannot re-issue into a WIL Lab 3 slot")
        void cannotReissueIntoAnotherLab() throws Exception {
            scan(managerToken, AWAITING, SPOOL_IN_USE, "PARTIAL").andExpect(status().isOk());
            flush();

            reissue(managerToken, SPOOL_IN_USE, EMPTY_DRUM_SLOT)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
            flush();

            assertThat(unitStatus(SPOOL_IN_USE)).isEqualTo("RETURNED_PARTIAL");
        }

        @Test
        @DisplayName("the assistant cannot read WIL Lab 1's inventory")
        void cannotReadAnotherLabInventory() throws Exception {
            inventory(assistantToken, MANAGER_LAB)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }

        /**
         * TO-003 is on WIL-PRN-02 in WIL Lab 2, a lab neither seeded lab user belongs to, so each
         * user sees exactly one of the three seed turnovers and only the custodian sees all three.
         */
        @Test
        @DisplayName("GET /turnovers shows a lab user only their own lab")
        void listIsScopedToOwnLab() throws Exception {
            listTurnovers(assistantToken, null)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(1))
                    .andExpect(jsonPath("$.content[0].turnoverId").value(READY));

            listTurnovers(managerToken, null)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(1))
                    .andExpect(jsonPath("$.content[0].turnoverId").value(AWAITING));
        }

        @Test
        @DisplayName("a status filter does not widen a lab user's view")
        void statusFilterStaysScoped() throws Exception {
            listTurnovers(assistantToken, "AWAITING_SCAN")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(0))
                    .andExpect(jsonPath("$.content.length()").value(0));
        }
    }
}
