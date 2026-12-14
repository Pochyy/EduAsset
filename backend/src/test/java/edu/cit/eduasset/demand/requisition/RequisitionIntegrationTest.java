package edu.cit.eduasset.demand.requisition;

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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Consumption-variance requisitions (API-CONTRACT §5, FR-1.10 / 1.13–1.16) over HTTP, against the
 * real schema and the dev seed.
 *
 * <p>The six {@link SeedVariances} cases reproduce the recomputed seed variances listed in
 * docs/REVISION-2-DELTA.md ("Recomputed seed variances against the pro-rated expected volume"),
 * submitted fresh rather than read back from the seed rows, so the server's own arithmetic is what
 * is being checked. Each case works from the seeded {@code lab_item_baselines} row for the lab the
 * assistant belongs to: {@code H_base} and the consumption-to-date that the delta's figures imply.
 *
 * <p>Band edges, rounding and the configurable policy bands live in {@link VarianceCalculatorTest}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"test", "dev"})
// Each test rolls back: audit_log is append-only, so it cannot be cleaned between tests.
@Transactional
class RequisitionIntegrationTest {

    /** The lab {@code lab.assistant@cit.edu} belongs to. */
    private static final String OWN_LAB = "WIL-LAB-3";
    /** A lab the assistant does not belong to; the seed's RQ-1022 lives here. */
    private static final String OTHER_LAB = "WIL-LAB-1";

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

    private ResultActions submit(String token, String itemId, int quantity, String labId,
                                 String justification) throws Exception {
        String justificationJson = justification == null
                ? "null" : "\"" + justification + "\"";
        return mvc.perform(post("/requisitions")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"itemId":"%s","quantity":%d,"labId":"%s","justification":%s}
                        """.formatted(itemId, quantity, labId, justificationJson)));
    }

    private ResultActions submit(String itemId, int quantity) throws Exception {
        return submit(assistantToken, itemId, quantity, OWN_LAB, null);
    }

    private ResultActions approve(String token, String requisitionId) throws Exception {
        return mvc.perform(post("/requisitions/" + requisitionId + "/approve")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"));
    }

    private ResultActions reject(String token, String requisitionId, String reason) throws Exception {
        return mvc.perform(post("/requisitions/" + requisitionId + "/reject")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"%s\"}".formatted(reason)));
    }

    /** Pushes pending JPA writes out so the raw-JDBC assertions below can see them. */
    private void flush() {
        em.flush();
    }

    private int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM " + sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    private String idOf(ResultActions result) throws Exception {
        String body = result.andReturn().getResponse().getContentAsString();
        return body.split("\"requisitionId\":\"")[1].split("\"")[0];
    }

    // -------------------------------------------------------------------------
    // The recomputed seed variances (docs/REVISION-2-DELTA.md)
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("seed variances, recomputed server-side at week 10 of 16")
    class SeedVariances {

        @Test
        @DisplayName("RQ-1021 A4: 10 reams on H_base 2 is +700.0% and ABNORMAL/LOCKED")
        void a4SevenHundredPercent() throws Exception {
            submit("A4", 10)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.baselineVolume").value(2))
                    .andExpect(jsonPath("$.expectedVolume").value(1.25))
                    .andExpect(jsonPath("$.currentTermVolume").value(10))
                    .andExpect(jsonPath("$.variancePercent").value(700.0))
                    .andExpect(jsonPath("$.band").value("ABNORMAL"))
                    .andExpect(jsonPath("$.status").value("LOCKED"))
                    .andExpect(jsonPath("$.weeksElapsed").value(10))
                    .andExpect(jsonPath("$.weeksInTerm").value(16));
        }

        @Test
        @DisplayName("RQ-1022 PLA: 5 spools on H_base 8 with 8 used is +160.0% and ABNORMAL/LOCKED")
        void plaOneSixtyPercent() throws Exception {
            submit("PLA", 5)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.expectedVolume").value(5.0))
                    .andExpect(jsonPath("$.currentTermVolume").value(13))
                    .andExpect(jsonPath("$.variancePercent").value(160.0))
                    .andExpect(jsonPath("$.band").value("ABNORMAL"))
                    .andExpect(jsonPath("$.status").value("LOCKED"));
        }

        @Test
        @DisplayName("RQ-1019 TNR: 2 cartridges on H_base 8 with 5 used is +40.0% and ELEVATED")
        void tnrFortyPercent() throws Exception {
            submit(assistantToken, "TNR", 2, OWN_LAB, "Special Capstone Defense Week")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.expectedVolume").value(5.0))
                    .andExpect(jsonPath("$.currentTermVolume").value(7))
                    .andExpect(jsonPath("$.variancePercent").value(40.0))
                    .andExpect(jsonPath("$.band").value("ELEVATED"))
                    .andExpect(jsonPath("$.status").value("PROCESSED"));
        }

        @Test
        @DisplayName("RQ-1017 CTN: 1 cartridge on H_base 16 with 10 used is +10.0% and NORMAL/PROCESSED")
        void ctnTenPercent() throws Exception {
            submit("CTN", 1)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.expectedVolume").value(10.0))
                    .andExpect(jsonPath("$.currentTermVolume").value(11))
                    .andExpect(jsonPath("$.variancePercent").value(10.0))
                    .andExpect(jsonPath("$.band").value("NORMAL"))
                    .andExpect(jsonPath("$.status").value("PROCESSED"));
        }

        @Test
        @DisplayName("RQ-1016 DRM: 1 unit on H_base 2 is -20.0% and NORMAL/PROCESSED")
        void drmMinusTwentyPercent() throws Exception {
            submit("DRM", 1)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.expectedVolume").value(1.25))
                    .andExpect(jsonPath("$.currentTermVolume").value(1))
                    .andExpect(jsonPath("$.variancePercent").value(-20.0))
                    .andExpect(jsonPath("$.band").value("NORMAL"))
                    .andExpect(jsonPath("$.status").value("PROCESSED"));
        }

        @Test
        @DisplayName("RQ-1023 THRM: no baseline gives null V, NO_BASELINE and LOCKED manual review")
        void thermalPaperNoBaseline() throws Exception {
            submit("THRM", 6)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.baselineVolume").value(0))
                    .andExpect(jsonPath("$.expectedVolume").value(org.hamcrest.Matchers.nullValue()))
                    .andExpect(jsonPath("$.currentTermVolume").value(6))
                    .andExpect(jsonPath("$.variancePercent").value(org.hamcrest.Matchers.nullValue()))
                    .andExpect(jsonPath("$.band").value("NO_BASELINE"))
                    .andExpect(jsonPath("$.status").value("LOCKED"));
        }

        @Test
        @DisplayName("the computed values are stored on the row, not just returned (SDD §5.1)")
        void computedValuesArePersisted() throws Exception {
            String id = idOf(submit("A4", 10).andExpect(status().isOk()));
            flush();

            assertThat(count("requisitions WHERE requisition_id = ? AND lab_id = ?"
                    + " AND baseline_volume = 2 AND expected_volume = 1.25"
                    + " AND current_term_volume = 10 AND variance_percent = 700.00"
                    + " AND band = 'ABNORMAL' AND status = 'LOCKED'"
                    + " AND weeks_elapsed = 10 AND weeks_in_term = 16", id, OWN_LAB))
                    .isEqualTo(1);
        }

        @Test
        @DisplayName("a new requisition takes the next RQ number after the seed's RQ-1023")
        void allocatesNextRequisitionId() throws Exception {
            assertThat(idOf(submit("A4", 10).andExpect(status().isOk()))).isEqualTo("RQ-1024");
        }
    }

    // -------------------------------------------------------------------------
    // Bands, statuses and the justification rule
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("band determines status")
    class BandToStatus {

        @Test
        @DisplayName("ELEVATED without a justification is a validation error, not a stored row")
        void elevatedRequiresJustification() throws Exception {
            submit(assistantToken, "TNR", 2, OWN_LAB, null)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("justification"));
            flush();

            // The seed's own RQ-1019 is an elevated TNR row, so scope this to what the test submitted.
            assertThat(count("requisitions WHERE item_id = 'TNR' AND requested_by = 'usr_04'"))
                    .isZero();
        }

        @Test
        @DisplayName("ELEVATED with a justification is PROCESSED and keeps the justification")
        void elevatedWithJustificationIsProcessed() throws Exception {
            // FR-1.12 / SDD 5.1: a justified elevated request is processed at submission and never
            // enters the review queue. APPROVED is a Custodian decision on a LOCKED row only.
            submit(assistantToken, "TNR", 2, OWN_LAB, "Special Capstone Defense Week")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.band").value("ELEVATED"))
                    .andExpect(jsonPath("$.status").value("PROCESSED"))
                    .andExpect(jsonPath("$.justification").value("Special Capstone Defense Week"));
        }

        @Test
        @DisplayName("NORMAL needs no justification")
        void normalNeedsNoJustification() throws Exception {
            submit("CTN", 1)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("PROCESSED"));
        }

        @Test
        @DisplayName("ABNORMAL writes a VARIANCE audit flag through AuditFlagService")
        void abnormalWritesVarianceFlag() throws Exception {
            int before = count("audit_flags WHERE type = 'VARIANCE'");

            String id = idOf(submit("A4", 10).andExpect(status().isOk()));
            flush();

            assertThat(count("audit_flags WHERE type = 'VARIANCE'")).isEqualTo(before + 1);
            assertThat(count("audit_flags WHERE type = 'VARIANCE' AND entity_id = ?"
                    + " AND reviewed = false", id)).isEqualTo(1);
        }

        @Test
        @DisplayName("NO_BASELINE locks for manual review without a VARIANCE flag")
        void noBaselineLocksWithoutFlag() throws Exception {
            int before = count("audit_flags WHERE type = 'VARIANCE'");

            submit("THRM", 6)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("LOCKED"));
            flush();

            assertThat(count("audit_flags WHERE type = 'VARIANCE'")).isEqualTo(before);
        }

        @Test
        @DisplayName("NORMAL and ELEVATED write no VARIANCE flag")
        void nonAbnormalWritesNoFlag() throws Exception {
            int before = count("audit_flags WHERE type = 'VARIANCE'");

            submit("CTN", 1).andExpect(status().isOk());
            submit(assistantToken, "TNR", 2, OWN_LAB, "Capstone defense week").andExpect(status().isOk());
            flush();

            assertThat(count("audit_flags WHERE type = 'VARIANCE'")).isEqualTo(before);
        }
    }

    // -------------------------------------------------------------------------
    // Submission validation and lab scope
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("POST /requisitions validation and scope")
    class Submission {

        @Test
        @DisplayName("quantity below 1 is rejected")
        void quantityTooLow() throws Exception {
            submit("CTN", 0)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.fieldErrors[?(@.field == 'quantity')]").exists());
        }

        @Test
        @DisplayName("quantity above 100 is rejected")
        void quantityTooHigh() throws Exception {
            submit("CTN", 101)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.fieldErrors[?(@.field == 'quantity')]").exists());
        }

        @Test
        @DisplayName("quantity 1 and quantity 100 are both accepted")
        void quantityBoundsAreInclusive() throws Exception {
            submit("CTN", 1).andExpect(status().isOk());
            submit(assistantToken, "A4", 100, OWN_LAB, null).andExpect(status().isOk());
        }

        @Test
        @DisplayName("an unknown item is a 404")
        void unknownItem() throws Exception {
            submit("NOPE", 1)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        }

        @Test
        @DisplayName("a LAB_MANAGER may submit for their own lab")
        void labManagerMaySubmit() throws Exception {
            submit(managerToken, "CTN", 1, OTHER_LAB, null)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.labId").value(OTHER_LAB));
        }

        @Test
        @DisplayName("a lab user submitting for another lab is forbidden and stores nothing")
        void crossLabSubmissionForbidden() throws Exception {
            submit(assistantToken, "CTN", 1, OTHER_LAB, null)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
            flush();

            // The seed has no CTN requisition in WIL-LAB-1, so nothing should exist.
            assertThat(count("requisitions WHERE lab_id = ? AND item_id = 'CTN'", OTHER_LAB))
                    .isZero();
        }

        @Test
        @DisplayName("the CENTRAL_CUSTODIAN does not raise lab requisitions")
        void custodianMayNotSubmit() throws Exception {
            submit(custodianToken, "CTN", 1, OWN_LAB, null)
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("every submission is audited with the submitting user")
        void submissionIsAudited() throws Exception {
            String id = idOf(submit("CTN", 1).andExpect(status().isOk()));
            flush();

            assertThat(count("audit_log WHERE entity_type = 'REQUISITION' AND entity_id = ?"
                    + " AND action = 'REQUISITION_SUBMITTED' AND actor_id = 'usr_04'", id))
                    .isEqualTo(1);
        }
    }

    // -------------------------------------------------------------------------
    // Reads
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("GET /requisitions and GET /requisitions/{id}")
    class Reads {

        @Test
        @DisplayName("the custodian sees every lab's requisitions, in a page envelope")
        void custodianListsAll() throws Exception {
            mvc.perform(get("/requisitions").header("Authorization", "Bearer " + custodianToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.page").value(0))
                    .andExpect(jsonPath("$.size").value(20))
                    .andExpect(jsonPath("$.totalElements").value(6))
                    .andExpect(jsonPath("$.totalPages").value(1))
                    .andExpect(jsonPath("$.content[?(@.requisitionId == 'RQ-1021')]").exists())
                    .andExpect(jsonPath("$.content[?(@.requisitionId == 'RQ-1022')]").exists())
                    .andExpect(jsonPath("$.content[?(@.requisitionId == 'RQ-1023')]").exists());
        }

        @Test
        @DisplayName("newest first")
        void newestFirst() throws Exception {
            // RQ-1023 was requested 2026-11-20, RQ-1016 on 2026-11-16.
            mvc.perform(get("/requisitions").header("Authorization", "Bearer " + custodianToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[0].requisitionId").value("RQ-1023"))
                    .andExpect(jsonPath("$.content[5].requisitionId").value("RQ-1016"));
        }

        @Test
        @DisplayName("page and size walk the list without overlap")
        void paginates() throws Exception {
            mvc.perform(get("/requisitions?page=0&size=4")
                            .header("Authorization", "Bearer " + custodianToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.page").value(0))
                    .andExpect(jsonPath("$.size").value(4))
                    .andExpect(jsonPath("$.totalElements").value(6))
                    .andExpect(jsonPath("$.totalPages").value(2))
                    .andExpect(jsonPath("$.content.length()").value(4));

            mvc.perform(get("/requisitions?page=1&size=4")
                            .header("Authorization", "Bearer " + custodianToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.page").value(1))
                    .andExpect(jsonPath("$.content.length()").value(2))
                    .andExpect(jsonPath("$.content[0].requisitionId").value("RQ-1017"))
                    .andExpect(jsonPath("$.content[1].requisitionId").value("RQ-1016"));
        }

        @Test
        @DisplayName("a page past the end is an empty page, not a 404")
        void pagePastTheEnd() throws Exception {
            mvc.perform(get("/requisitions?page=9&size=20")
                            .header("Authorization", "Bearer " + custodianToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content.length()").value(0))
                    .andExpect(jsonPath("$.totalElements").value(6));
        }

        @Test
        @DisplayName("size is clamped to the maximum rather than rejected")
        void sizeIsClamped() throws Exception {
            mvc.perform(get("/requisitions?size=5000")
                            .header("Authorization", "Bearer " + custodianToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.size").value(100));
        }

        @Test
        @DisplayName("a negative page or a zero size is a validation error")
        void invalidPaging() throws Exception {
            mvc.perform(get("/requisitions?page=-1")
                            .header("Authorization", "Bearer " + custodianToken))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
            mvc.perform(get("/requisitions?size=0")
                            .header("Authorization", "Bearer " + custodianToken))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }

        @Test
        @DisplayName("status= filters the page and its total")
        void filtersByStatus() throws Exception {
            mvc.perform(get("/requisitions?status=LOCKED")
                            .header("Authorization", "Bearer " + custodianToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(3))
                    .andExpect(jsonPath("$.content[?(@.status != 'LOCKED')]").doesNotExist())
                    .andExpect(jsonPath("$.content[?(@.requisitionId == 'RQ-1021')]").exists())
                    .andExpect(jsonPath("$.content[?(@.requisitionId == 'RQ-1023')]").exists())
                    .andExpect(jsonPath("$.content[?(@.requisitionId == 'RQ-1017')]").doesNotExist());
        }

        @Test
        @DisplayName("an unknown status value is a 400, not an empty page")
        void unknownStatusFilter() throws Exception {
            mvc.perform(get("/requisitions?status=PENDING")
                            .header("Authorization", "Bearer " + custodianToken))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }

        @Test
        @DisplayName("a lab user's page is scoped to their own lab")
        void labListIsScoped() throws Exception {
            // WIL-LAB-3 holds RQ-1021, RQ-1017 and RQ-1023 in the seed.
            mvc.perform(get("/requisitions").header("Authorization", "Bearer " + assistantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(3))
                    .andExpect(jsonPath("$.content[?(@.labId != '" + OWN_LAB + "')]").doesNotExist())
                    .andExpect(jsonPath("$.content[?(@.requisitionId == 'RQ-1021')]").exists())
                    .andExpect(jsonPath("$.content[?(@.requisitionId == 'RQ-1022')]").doesNotExist());
        }

        @Test
        @DisplayName("a lab user may read their own lab's requisition")
        void labUserReadsOwnLab() throws Exception {
            mvc.perform(get("/requisitions/RQ-1021")
                            .header("Authorization", "Bearer " + assistantToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.requisitionId").value("RQ-1021"))
                    .andExpect(jsonPath("$.variancePercent").value(700.0));
        }

        @Test
        @DisplayName("a lab user reading another lab's requisition is forbidden")
        void labUserCannotReadOtherLab() throws Exception {
            // RQ-1022 belongs to WIL-LAB-1; the assistant belongs to WIL-LAB-3.
            mvc.perform(get("/requisitions/RQ-1022")
                            .header("Authorization", "Bearer " + assistantToken))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }

        @Test
        @DisplayName("the custodian may read any lab's requisition")
        void custodianReadsAnyLab() throws Exception {
            mvc.perform(get("/requisitions/RQ-1022")
                            .header("Authorization", "Bearer " + custodianToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.labId").value(OTHER_LAB));
        }

        @Test
        @DisplayName("an unknown requisition is a 404")
        void unknownRequisition() throws Exception {
            mvc.perform(get("/requisitions/RQ-9999")
                            .header("Authorization", "Bearer " + custodianToken))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        }

        @Test
        @DisplayName("a read writes no audit entry")
        void readsAreNotAudited() throws Exception {
            int before = count("audit_log WHERE entity_id = 'RQ-1021'");

            mvc.perform(get("/requisitions/RQ-1021")
                            .header("Authorization", "Bearer " + custodianToken))
                    .andExpect(status().isOk());
            flush();

            assertThat(count("audit_log WHERE entity_id = 'RQ-1021'")).isEqualTo(before);
        }
    }

    // -------------------------------------------------------------------------
    // Custodian decisions
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("POST /requisitions/{id}/approve")
    class Approve {

        @Test
        @DisplayName("the custodian approves a LOCKED requisition")
        void approvesLocked() throws Exception {
            approve(custodianToken, "RQ-1021")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("APPROVED"));
            flush();

            assertThat(count("requisitions WHERE requisition_id = 'RQ-1021'"
                    + " AND status = 'APPROVED' AND decided_by = 'usr_01'"
                    + " AND decided_at IS NOT NULL")).isEqualTo(1);
        }

        @Test
        @DisplayName("a NO_BASELINE requisition can be approved after manual review")
        void approvesNoBaseline() throws Exception {
            approve(custodianToken, "RQ-1023")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("APPROVED"));
        }

        @Test
        @DisplayName("approving a requisition that is not LOCKED is a conflict")
        void onlyLockedMayBeApproved() throws Exception {
            // RQ-1017 is PROCESSED.
            approve(custodianToken, "RQ-1017")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("INVALID_STATUS_TRANSITION"));
        }

        @Test
        @DisplayName("a decided requisition cannot be decided again")
        void decisionIsTerminal() throws Exception {
            approve(custodianToken, "RQ-1021").andExpect(status().isOk());
            approve(custodianToken, "RQ-1021").andExpect(status().isConflict());
            reject(custodianToken, "RQ-1021", "Reconsidered after review")
                    .andExpect(status().isConflict());
        }

        @Test
        @DisplayName("a lab user cannot approve")
        void labUserCannotApprove() throws Exception {
            approve(assistantToken, "RQ-1021").andExpect(status().isForbidden());
            approve(managerToken, "RQ-1022").andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("the approval is audited with the deciding custodian")
        void approvalIsAudited() throws Exception {
            approve(custodianToken, "RQ-1021").andExpect(status().isOk());
            flush();

            assertThat(count("audit_log WHERE entity_type = 'REQUISITION'"
                    + " AND entity_id = 'RQ-1021' AND action = 'REQUISITION_APPROVED'"
                    + " AND actor_id = 'usr_01'")).isEqualTo(1);
        }
    }

    @Nested
    @DisplayName("POST /requisitions/{id}/reject")
    class Reject {

        @Test
        @DisplayName("a reason shorter than 10 characters is a validation error")
        void reasonTooShort() throws Exception {
            reject(custodianToken, "RQ-1021", "Too much")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.fieldErrors[?(@.field == 'reason')]").exists());
            flush();

            assertThat(count("requisitions WHERE requisition_id = 'RQ-1021' AND status = 'LOCKED'"))
                    .isEqualTo(1);
        }

        @Test
        @DisplayName("a reason of exactly 10 characters is accepted")
        void reasonAtMinimumLength() throws Exception {
            reject(custodianToken, "RQ-1021", "Over-order")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("REJECTED"));
        }

        @Test
        @DisplayName("a blank reason is a validation error")
        void blankReason() throws Exception {
            reject(custodianToken, "RQ-1021", "          ")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }

        @Test
        @DisplayName("the reason is stored on the row")
        void storesReason() throws Exception {
            reject(custodianToken, "RQ-1021", "Unjustified 700% spike against baseline")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("REJECTED"));
            flush();

            assertThat(count("requisitions WHERE requisition_id = 'RQ-1021'"
                    + " AND status = 'REJECTED' AND decided_by = 'usr_01'"
                    + " AND decision_reason = 'Unjustified 700% spike against baseline'"))
                    .isEqualTo(1);
        }

        @Test
        @DisplayName("rejecting a requisition that is not LOCKED is a conflict")
        void onlyLockedMayBeRejected() throws Exception {
            reject(custodianToken, "RQ-1016", "Not under review at all")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("INVALID_STATUS_TRANSITION"));
        }

        @Test
        @DisplayName("a lab user cannot reject")
        void labUserCannotReject() throws Exception {
            reject(assistantToken, "RQ-1021", "Changed my mind about this")
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("the rejection is audited with the reason")
        void rejectionIsAudited() throws Exception {
            reject(custodianToken, "RQ-1021", "Unjustified spike against baseline")
                    .andExpect(status().isOk());
            flush();

            assertThat(count("audit_log WHERE entity_type = 'REQUISITION'"
                    + " AND entity_id = 'RQ-1021' AND action = 'REQUISITION_REJECTED'"
                    + " AND actor_id = 'usr_01' AND detail LIKE '%Unjustified spike%'"))
                    .isEqualTo(1);
        }
    }

    // -------------------------------------------------------------------------
    // Term report (FR-1.16)
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("GET /requisitions/term-report")
    class TermReport {

        @Test
        @DisplayName("the seed term starts at 3 flagged, 0 confirmed, 0 rejected, 3 pending")
        void seedCounts() throws Exception {
            // Flagged = ABNORMAL or NO_BASELINE: RQ-1021, RQ-1022, RQ-1023, all still LOCKED.
            mvc.perform(get("/requisitions/term-report")
                            .header("Authorization", "Bearer " + custodianToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.flagged").value(3))
                    .andExpect(jsonPath("$.confirmed").value(0))
                    .andExpect(jsonPath("$.rejected").value(0))
                    .andExpect(jsonPath("$.pending").value(3));
        }

        @Test
        @DisplayName("rejecting RQ-1023 gives the delta's 3 flagged / 0 confirmed / 1 rejected / 2 pending")
        void afterRejectingNoBaseline() throws Exception {
            reject(custodianToken, "RQ-1023", "No baseline and no justification supplied")
                    .andExpect(status().isOk());

            mvc.perform(get("/requisitions/term-report")
                            .header("Authorization", "Bearer " + custodianToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.flagged").value(3))
                    .andExpect(jsonPath("$.confirmed").value(0))
                    .andExpect(jsonPath("$.rejected").value(1))
                    .andExpect(jsonPath("$.pending").value(2));
        }

        @Test
        @DisplayName("an approval moves a flagged requisition from pending to confirmed")
        void approvalCountsAsConfirmed() throws Exception {
            approve(custodianToken, "RQ-1021").andExpect(status().isOk());

            mvc.perform(get("/requisitions/term-report")
                            .header("Authorization", "Bearer " + custodianToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.flagged").value(3))
                    .andExpect(jsonPath("$.confirmed").value(1))
                    .andExpect(jsonPath("$.pending").value(2));
        }

        @Test
        @DisplayName("a new abnormal requisition raises flagged and pending")
        void newAbnormalRaisesFlagged() throws Exception {
            submit("A4", 10).andExpect(status().isOk());

            mvc.perform(get("/requisitions/term-report")
                            .header("Authorization", "Bearer " + custodianToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.flagged").value(4))
                    .andExpect(jsonPath("$.pending").value(4));
        }

        @Test
        @DisplayName("a lab user cannot read the term report or the term list")
        void labUserCannotReadTermReport() throws Exception {
            mvc.perform(get("/requisitions/term-report")
                            .header("Authorization", "Bearer " + assistantToken))
                    .andExpect(status().isForbidden());
            mvc.perform(get("/terms").header("Authorization", "Bearer " + assistantToken))
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("GET /terms lists the terms newest first and marks the current one; an unknown term is 404")
        void termList() throws Exception {
            String current = jdbc.queryForObject("SELECT term_id FROM terms WHERE is_current", String.class);
            mvc.perform(get("/terms").header("Authorization", "Bearer " + custodianToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[?(@.current == true)].termId").value(org.hamcrest.Matchers.contains(current)))
                    .andExpect(jsonPath("$[0].label").isNotEmpty());
            mvc.perform(get("/requisitions/term-report?term=" + current)
                            .header("Authorization", "Bearer " + custodianToken))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.flagged").value(3));
            mvc.perform(get("/requisitions/term-report?term=NO-SUCH-TERM")
                            .header("Authorization", "Bearer " + custodianToken))
                    .andExpect(status().isNotFound());
        }
    }
}
