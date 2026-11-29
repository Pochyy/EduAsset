package edu.cit.eduasset.recon;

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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Periodic reconciliation (API-CONTRACT §7, FR-3.26) over HTTP, against the real schema and the
 * dev seed.
 *
 * <p><b>The seed is the fixture.</b> {@code DevSeedLoader.resolveLabId} back-fills
 * {@code units.lab_id} from each unit's location text, so WIL-LAB-3 holds eight DURABLE units:
 * WIL-PRN-01, SHR-0003, WS-0301, WS-0302, KB-0031, KB-0032, MS-0031 and MON-0031. The ninth unit
 * in that room, {@code TNR-WIL-2026-001}, is a CONSUMABLE and is deliberately **not** expected —
 * consumables sit in machine slots and are reconciled by turnover. That is what makes the
 * frontend's number eight rather than nine.
 *
 * <p>{@code KB-0099} is {@code IN_USE} at "WIL workstation 2", which resolves to no lab at all, so
 * it is the unexpected unit. Scanning four of the eight plus KB-0099 reproduces the Reconciliation
 * screen exactly: 4 matched, 4 missing, 1 unexpected.
 *
 * <p><b>Two seeded open flags shape the cases below.</b> {@code f10} is an open
 * {@code RECONCILIATION} flag on {@code entityId = "WIL-LAB-3"} and {@code f7} an open
 * {@code RETIRED_RESCAN} on {@code KB-0007}. Because {@code AuditFlagService.create} is idempotent
 * on (type, entityId) among open flags, the room-level {@code f10} is why discrepancy flags are
 * keyed on the asset ID, and {@code f7} has to be reviewed first for a case that asserts a fresh
 * retired-rescan flag.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"test", "dev"})
// Each test rolls back: audit_log is append-only, so it cannot be cleaned between tests.
@Transactional
class ReconciliationIntegrationTest {

    private static final String ROOM = "WIL-LAB-3";

    /** The eight DURABLE units the seed puts in WIL Lab 3. */
    private static final List<String> EXPECTED = List.of(
            "WIL-PRN-01", "SHR-0003", "WS-0301", "WS-0302",
            "KB-0031", "KB-0032", "MS-0031", "MON-0031");

    /** The four scanned in the reproduction case. */
    private static final List<String> SCANNED = List.of("WS-0301", "WS-0302", "KB-0031", "KB-0032");

    /** The four left unscanned, in no particular order. */
    private static final List<String> NOT_SCANNED = List.of("WIL-PRN-01", "SHR-0003", "MS-0031", "MON-0031");

    /** IN_USE at "WIL workstation 2", which resolves to no lab: the unexpected unit. */
    private static final String UNEXPECTED = "KB-0099";

    /** The CONSUMABLE in WIL Lab 3; never expected by a room scan. */
    private static final String CONSUMABLE_IN_ROOM = "TNR-WIL-2026-001";

    /** RETIRED / CONDEMNED_BER, and in no lab, so scanning it is both unexpected and a re-scan. */
    private static final String RETIRED_UNIT = "KB-0007";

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
    private String assistantToken;

    @BeforeEach
    void setUp() throws Exception {
        custodianToken = tokenFor("custodian@cit.edu", "CENTRAL");
        assistantToken = tokenFor("lab.assistant@cit.edu", "LAB");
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

    private ResultActions create(String token, String roomId, String frequency) throws Exception {
        return mvc.perform(post("/reconciliation-sessions")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"roomId\":\"%s\",\"frequency\":\"%s\"}".formatted(roomId, frequency)));
    }

    private ResultActions scan(String token, String sessionId, String assetId) throws Exception {
        return mvc.perform(post("/reconciliation-sessions/" + sessionId + "/scans")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"assetId\":\"%s\"}".formatted(assetId)));
    }

    private ResultActions finish(String token, String sessionId) throws Exception {
        return mvc.perform(post("/reconciliation-sessions/" + sessionId + "/finish")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"));
    }

    /** Creates a WEEKLY session on WIL-LAB-3 and returns its ID. */
    private String openSession() throws Exception {
        String body = create(custodianToken, ROOM, "WEEKLY")
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return body.split("\"sessionId\":\"")[1].split("\"")[0];
    }

    /**
     * Sessions, scans, flags and audit entries are all written through JPA inside the test's own
     * transaction, which is never committed, so the raw-SQL assertions below only see them once the
     * persistence context has been flushed.
     */
    private void flush() {
        em.flush();
    }

    private int openFlagCount(String type, String entityId) {
        flush();
        return jdbc.queryForObject("""
                SELECT count(*) FROM audit_flags
                 WHERE type = ? AND entity_id = ? AND reviewed = false
                """, Integer.class, type, entityId);
    }

    private int auditEntries(String action, String entityId) {
        flush();
        return jdbc.queryForObject(
                "SELECT count(*) FROM audit_log WHERE action = ? AND entity_id = ?",
                Integer.class, action, entityId);
    }

    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("session lifecycle")
    class Lifecycle {

        @Test
        @DisplayName("a new session is SCHEDULED and returns nextScanAt a week out for WEEKLY")
        void weeklySchedulesNextScan() throws Exception {
            create(custodianToken, ROOM, "WEEKLY")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.sessionId").isNotEmpty())
                    .andExpect(jsonPath("$.roomId").value(ROOM))
                    .andExpect(jsonPath("$.frequency").value("WEEKLY"))
                    .andExpect(jsonPath("$.status").value("SCHEDULED"))
                    .andExpect(jsonPath("$.nextScanAt").isNotEmpty())
                    .andExpect(jsonPath("$.expectedCount").value(EXPECTED.size()));

            flush();
            String sessionId = jdbc.queryForObject(
                    "SELECT session_id FROM reconciliation_sessions ORDER BY created_at DESC LIMIT 1",
                    String.class);
            // next_scan_at is seven days out, which is six-to-eight days from now whatever the
            // test's own clock does across a DST-free +08:00 week.
            Integer days = jdbc.queryForObject("""
                    SELECT EXTRACT(DAY FROM (next_scan_at - created_at))::int
                      FROM reconciliation_sessions WHERE session_id = ?
                    """, Integer.class, sessionId);
            assertThat(days).isEqualTo(7);
        }

        @Test
        @DisplayName("MONTHLY schedules a month out and ONCE schedules nothing")
        void frequencyDrivesNextScanAt() throws Exception {
            create(custodianToken, ROOM, "MONTHLY")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.nextScanAt").isNotEmpty());

            create(custodianToken, ROOM, "ONCE")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.frequency").value("ONCE"))
                    .andExpect(jsonPath("$.nextScanAt").doesNotExist());
        }

        @Test
        @DisplayName("an unknown room is a 404 and a bad frequency is a 400")
        void validatesTheRequest() throws Exception {
            create(custodianToken, "WIL-LAB-9", "WEEKLY").andExpect(status().isNotFound());
            create(custodianToken, ROOM, "FORTNIGHTLY").andExpect(status().isBadRequest());
        }

        @Test
        @DisplayName("the first scan moves the session to IN_PROGRESS")
        void firstScanStartsTheSession() throws Exception {
            String id = openSession();
            assertThat(sessionStatus(id)).isEqualTo("SCHEDULED");

            scan(custodianToken, id, "WS-0301").andExpect(status().isOk());
            assertThat(sessionStatus(id)).isEqualTo("IN_PROGRESS");
        }

        @Test
        @DisplayName("GET returns the sessions as a PageResponse, newest first")
        void listsAsPageResponse() throws Exception {
            String id = openSession();

            mvc.perform(get("/reconciliation-sessions")
                            .header("Authorization", "Bearer " + custodianToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content").isArray())
                    .andExpect(jsonPath("$.content[0].sessionId").value(id))
                    .andExpect(jsonPath("$.page").value(0))
                    .andExpect(jsonPath("$.size").value(20))
                    .andExpect(jsonPath("$.totalElements").value(1))
                    .andExpect(jsonPath("$.totalPages").value(1));
        }

        @Test
        @DisplayName("every step writes an audit entry")
        void auditsEveryStep() throws Exception {
            String id = openSession();
            scan(custodianToken, id, "WS-0301").andExpect(status().isOk());
            finish(custodianToken, id).andExpect(status().isOk());

            assertThat(auditEntries("RECONCILIATION_SCHEDULED", id)).isEqualTo(1);
            assertThat(auditEntries("RECONCILIATION_SCANNED", id)).isEqualTo(1);
            assertThat(auditEntries("RECONCILIATION_FINISHED", id)).isEqualTo(1);
        }

        private String sessionStatus(String sessionId) {
            flush();
            return jdbc.queryForObject(
                    "SELECT status FROM reconciliation_sessions WHERE session_id = ?",
                    String.class, sessionId);
        }
    }

    @Nested
    @DisplayName("scans")
    class Scans {

        @Test
        @DisplayName("a scan is idempotent per session: the same asset twice is a 409")
        void duplicateScanIsRejected() throws Exception {
            String id = openSession();

            scan(custodianToken, id, "WS-0301")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.assetId").value("WS-0301"))
                    .andExpect(jsonPath("$.expected").value(true));

            scan(custodianToken, id, "WS-0301")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("DUPLICATE_SCAN"))
                    .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("WS-0301")));

            flush();
            Integer rows = jdbc.queryForObject(
                    "SELECT count(*) FROM reconciliation_scans WHERE session_id = ?",
                    Integer.class, id);
            assertThat(rows).isEqualTo(1);
        }

        @Test
        @DisplayName("the same asset in a different session is accepted: idempotency is per session")
        void duplicateIsScopedToTheSession() throws Exception {
            String first = openSession();
            scan(custodianToken, first, "WS-0301").andExpect(status().isOk());

            String second = openSession();
            scan(custodianToken, second, "WS-0301").andExpect(status().isOk());
        }

        @Test
        @DisplayName("an unknown asset ID is accepted and recorded, not rejected")
        void unknownAssetIdIsRecorded() throws Exception {
            String id = openSession();

            scan(custodianToken, id, "KB-9999")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.assetId").value("KB-9999"))
                    .andExpect(jsonPath("$.knownUnit").value(false))
                    .andExpect(jsonPath("$.expected").value(false));

            flush();
            Integer rows = jdbc.queryForObject("""
                    SELECT count(*) FROM reconciliation_scans WHERE session_id = ? AND asset_id = ?
                    """, Integer.class, id, "KB-9999");
            assertThat(rows).isEqualTo(1);
        }

        @Test
        @DisplayName("scanning a finished session is a 409")
        void scanAfterFinishIsRejected() throws Exception {
            String id = openSession();
            scan(custodianToken, id, "WS-0301").andExpect(status().isOk());
            finish(custodianToken, id).andExpect(status().isOk());

            scan(custodianToken, id, "WS-0302")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("SESSION_FINISHED"));
        }

        @Test
        @DisplayName("finishing twice is a 409")
        void finishIsOnlyOnce() throws Exception {
            String id = openSession();
            finish(custodianToken, id).andExpect(status().isOk());
            finish(custodianToken, id)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("SESSION_FINISHED"));
        }

        @Test
        @DisplayName("an unknown session is a 404")
        void unknownSessionIsNotFound() throws Exception {
            scan(custodianToken, "RS-NOPE", "WS-0301").andExpect(status().isNotFound());
            finish(custodianToken, "RS-NOPE").andExpect(status().isNotFound());
        }

        @Test
        @DisplayName("scanning a RETIRED unit raises a RETIRED_RESCAN flag (FR-3.25)")
        void retiredRescanIsFlagged() throws Exception {
            // The seed already holds an open RETIRED_RESCAN on this unit (f7), and create() is
            // idempotent among open flags. Close it so this case can see its own flag.
            jdbc.update("""
                    UPDATE audit_flags
                       SET reviewed = true, reviewed_by = 'usr_01', reviewed_at = now(),
                           review_note = 'Closed by the test fixture.'
                     WHERE id = 'f7'
                    """);
            assertThat(openFlagCount("RETIRED_RESCAN", RETIRED_UNIT)).isZero();

            String id = openSession();
            scan(custodianToken, id, RETIRED_UNIT).andExpect(status().isOk());

            assertThat(openFlagCount("RETIRED_RESCAN", RETIRED_UNIT)).isEqualTo(1);
        }

        @Test
        @DisplayName("a second scan of a retired unit does not add a second flag")
        void retiredRescanDoesNotDuplicate() throws Exception {
            // f7 is left open on purpose here: the seeded flag is the "already open" case.
            assertThat(openFlagCount("RETIRED_RESCAN", RETIRED_UNIT)).isEqualTo(1);

            String id = openSession();
            scan(custodianToken, id, RETIRED_UNIT).andExpect(status().isOk());

            assertThat(openFlagCount("RETIRED_RESCAN", RETIRED_UNIT)).isEqualTo(1);
        }
    }

    @Nested
    @DisplayName("finish")
    class Finish {

        @Test
        @DisplayName("the seed's WIL-LAB-3 walk gives 4 matched, 4 missing, 1 unexpected")
        void reproducesTheFrontendResult() throws Exception {
            String id = openSession();
            for (String assetId : SCANNED) {
                scan(custodianToken, id, assetId).andExpect(status().isOk());
            }
            scan(custodianToken, id, UNEXPECTED).andExpect(status().isOk());

            finish(custodianToken, id)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.sessionId").value(id))
                    .andExpect(jsonPath("$.roomId").value(ROOM))
                    .andExpect(jsonPath("$.expectedCount").value(8))
                    .andExpect(jsonPath("$.matched", org.hamcrest.Matchers.hasSize(4)))
                    .andExpect(jsonPath("$.missing", org.hamcrest.Matchers.hasSize(4)))
                    .andExpect(jsonPath("$.unexpected", org.hamcrest.Matchers.hasSize(1)))
                    .andExpect(jsonPath("$.matched",
                            org.hamcrest.Matchers.containsInAnyOrder(SCANNED.toArray())))
                    .andExpect(jsonPath("$.missing",
                            org.hamcrest.Matchers.containsInAnyOrder(NOT_SCANNED.toArray())))
                    .andExpect(jsonPath("$.unexpected[0]").value(UNEXPECTED));
        }

        @Test
        @DisplayName("the counts are stored on the session row and it becomes FINISHED")
        void storesTheSummary() throws Exception {
            String id = openSession();
            for (String assetId : SCANNED) {
                scan(custodianToken, id, assetId).andExpect(status().isOk());
            }
            scan(custodianToken, id, UNEXPECTED).andExpect(status().isOk());
            finish(custodianToken, id).andExpect(status().isOk());

            flush();
            var row = jdbc.queryForMap("""
                    SELECT status, matched_count, missing_count, unexpected_count,
                           finished_by, finished_at
                      FROM reconciliation_sessions WHERE session_id = ?
                    """, id);
            assertThat(row.get("status")).isEqualTo("FINISHED");
            assertThat(row.get("matched_count")).isEqualTo(4);
            assertThat(row.get("missing_count")).isEqualTo(4);
            assertThat(row.get("unexpected_count")).isEqualTo(1);
            assertThat(row.get("finished_by")).isEqualTo("usr_01");
            assertThat(row.get("finished_at")).isNotNull();
        }

        @Test
        @DisplayName("one RECONCILIATION flag per discrepancy, keyed on the asset ID")
        void oneFlagPerDiscrepancy() throws Exception {
            String id = openSession();
            for (String assetId : SCANNED) {
                scan(custodianToken, id, assetId).andExpect(status().isOk());
            }
            scan(custodianToken, id, UNEXPECTED).andExpect(status().isOk());

            finish(custodianToken, id)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.flagsCreated").value(5));

            for (String missing : NOT_SCANNED) {
                assertThat(openFlagCount("RECONCILIATION", missing))
                        .as("flag for missing %s", missing).isEqualTo(1);
            }
            assertThat(openFlagCount("RECONCILIATION", UNEXPECTED)).isEqualTo(1);

            // A matched unit is not a discrepancy.
            for (String matched : SCANNED) {
                assertThat(openFlagCount("RECONCILIATION", matched))
                        .as("no flag for matched %s", matched).isZero();
            }
        }

        @Test
        @DisplayName("a clean room raises no flags at all")
        void cleanRoomRaisesNothing() throws Exception {
            String id = openSession();
            for (String assetId : EXPECTED) {
                scan(custodianToken, id, assetId).andExpect(status().isOk());
            }

            finish(custodianToken, id)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.matched", org.hamcrest.Matchers.hasSize(8)))
                    .andExpect(jsonPath("$.missing", org.hamcrest.Matchers.hasSize(0)))
                    .andExpect(jsonPath("$.unexpected", org.hamcrest.Matchers.hasSize(0)))
                    .andExpect(jsonPath("$.flagsCreated").value(0));
        }

        @Test
        @DisplayName("re-walking a room does not add a second flag for a still-missing unit")
        void repeatWalkDoesNotDuplicateFlags() throws Exception {
            String first = openSession();
            finish(custodianToken, first).andExpect(status().isOk());
            assertThat(openFlagCount("RECONCILIATION", "MS-0031")).isEqualTo(1);

            String second = openSession();
            finish(custodianToken, second)
                    .andExpect(status().isOk())
                    // Nothing new: every discrepancy already has an open flag.
                    .andExpect(jsonPath("$.flagsCreated").value(0));
            assertThat(openFlagCount("RECONCILIATION", "MS-0031")).isEqualTo(1);
        }

        @Test
        @DisplayName("the CONSUMABLE in the room is neither expected nor missing")
        void consumablesAreNotWalked() throws Exception {
            String id = openSession();
            finish(custodianToken, id)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.expectedCount").value(8))
                    .andExpect(jsonPath("$.missing",
                            org.hamcrest.Matchers.not(org.hamcrest.Matchers.hasItem(CONSUMABLE_IN_ROOM))));
        }
    }

    @Nested
    @DisplayName("roles")
    class Roles {

        @Test
        @DisplayName("a lab user is refused every reconciliation route")
        void labUserIsForbidden() throws Exception {
            // Created by the custodian, so the lab user has a real session ID to aim at.
            String id = openSession();

            mvc.perform(get("/reconciliation-sessions")
                            .header("Authorization", "Bearer " + assistantToken))
                    .andExpect(status().isForbidden());
            create(assistantToken, ROOM, "WEEKLY").andExpect(status().isForbidden());
            scan(assistantToken, id, "WS-0301").andExpect(status().isForbidden());
            finish(assistantToken, id).andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("an anonymous caller is refused")
        void anonymousIsUnauthorized() throws Exception {
            mvc.perform(get("/reconciliation-sessions")).andExpect(status().isUnauthorized());
        }
    }
}
