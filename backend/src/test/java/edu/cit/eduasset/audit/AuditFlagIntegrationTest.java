package edu.cit.eduasset.audit;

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
 * The audit queue (API-CONTRACT §7 {@code /audit-flags}) over HTTP, against the real schema and
 * the dev seed's ten flags: eight reviewable here and two {@code VARIANCE} anomalies that
 * docs/HANDOFF.md routes to Requisition Review instead.
 *
 * <p>The seed loader staggers {@code created_at} in file order, so {@code f1} is the newest flag
 * and {@code f10} the oldest. The orderings asserted below are therefore the seed's own order, and
 * the paging assertions mean something.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"test", "dev"})
// Each test rolls back: audit_log is append-only, so it cannot be cleaned between tests.
@Transactional
class AuditFlagIntegrationTest {

    /** The seed's ten flags, newest first. */
    private static final String[] NEWEST_FIRST =
            {"f1", "f2", "f3", "f4", "f5", "f6", "f7", "f8", "f9", "f10"};

    /** A reviewable flag (DUPLICATE_REPLACEMENT on KB-0152). */
    private static final String REVIEWABLE = "f1";
    /** The VARIANCE flag on RQ-1021. */
    private static final String VARIANCE_FLAG = "f5";
    /** The VARIANCE flag on RQ-1022. */
    private static final String OTHER_VARIANCE_FLAG = "f6";

    private static final String GOOD_NOTE =
            "Checked the replacement request and confirmed the duplicate.";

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

    private ResultActions list(String token, String query) throws Exception {
        return mvc.perform(get("/audit-flags" + query)
                .header("Authorization", "Bearer " + token));
    }

    private ResultActions list(String query) throws Exception {
        return list(custodianToken, query);
    }

    private ResultActions getFlag(String token, String id) throws Exception {
        return mvc.perform(get("/audit-flags/" + id)
                .header("Authorization", "Bearer " + token));
    }

    private ResultActions review(String token, String id, String note) throws Exception {
        return mvc.perform(post("/audit-flags/" + id + "/review")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"note\":\"%s\"}".formatted(note)));
    }

    private ResultActions review(String id, String note) throws Exception {
        return review(custodianToken, id, note);
    }

    /** Pushes pending JPA writes out so the raw-JDBC assertions below can see them. */
    private void flush() {
        em.flush();
    }

    private boolean reviewedInDb(String id) {
        flush();
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT reviewed FROM audit_flags WHERE id = ?", Boolean.class, id));
    }

    private String noteInDb(String id) {
        flush();
        return jdbc.queryForObject("SELECT review_note FROM audit_flags WHERE id = ?",
                String.class, id);
    }

    private int count(String sql, Object... args) {
        flush();
        Integer n = jdbc.queryForObject("SELECT count(*) FROM " + sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    private static String bodyOf(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private ResultActions approve(String token, String requisitionId) throws Exception {
        return mvc.perform(post("/requisitions/" + requisitionId + "/approve")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"));
    }

    private ResultActions reject(String token, String requisitionId, String reason)
            throws Exception {
        return mvc.perform(post("/requisitions/" + requisitionId + "/reject")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"%s\"}".formatted(reason)));
    }

    // -------------------------------------------------------------------------
    // Filters
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("GET /audit-flags filters")
    class Filters {

        @Test
        @DisplayName("unfiltered returns the seed's ten flags, newest first")
        void unfiltered() throws Exception {
            ResultActions result = list("")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(10))
                    .andExpect(jsonPath("$.content.length()").value(10))
                    .andExpect(jsonPath("$.page").value(0))
                    .andExpect(jsonPath("$.size").value(20))
                    .andExpect(jsonPath("$.totalPages").value(1));

            for (int i = 0; i < NEWEST_FIRST.length; i++) {
                result.andExpect(jsonPath("$.content[%d].id".formatted(i)).value(NEWEST_FIRST[i]));
            }
        }

        @Test
        @DisplayName("each row carries the fields the Audit Queue tabs render")
        void rowShape() throws Exception {
            getFlag(custodianToken, REVIEWABLE)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(REVIEWABLE))
                    .andExpect(jsonPath("$.type").value("DUPLICATE_REPLACEMENT"))
                    .andExpect(jsonPath("$.severity").value("HIGH"))
                    .andExpect(jsonPath("$.entityId").value("KB-0152"))
                    .andExpect(jsonPath("$.title").isNotEmpty())
                    .andExpect(jsonPath("$.detail").isNotEmpty())
                    .andExpect(jsonPath("$.createdAt").isNotEmpty())
                    .andExpect(jsonPath("$.reviewed").value(false))
                    .andExpect(jsonPath("$.requisitionId").doesNotExist());
        }

        @Test
        @DisplayName("reviewed=false is the whole queue and reviewed=true is empty on a fresh seed")
        void byReviewed() throws Exception {
            list("?reviewed=false")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(10));
            list("?reviewed=true")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(0))
                    .andExpect(jsonPath("$.totalPages").value(0));
        }

        @Test
        @DisplayName("type picks out one tab's flags")
        void byType() throws Exception {
            list("?type=DORMANT")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(2))
                    .andExpect(jsonPath("$.content[0].id").value("f3"))
                    .andExpect(jsonPath("$.content[1].id").value("f4"));
        }

        @Test
        @DisplayName("a lowercase type token is accepted")
        void typeIsCaseInsensitive() throws Exception {
            list("?type=dormant")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(2));
        }

        @Test
        @DisplayName("a VARIANCE flag names its requisition so the tab can link to the review")
        void varianceCarriesRequisitionId() throws Exception {
            list("?type=VARIANCE")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(2))
                    .andExpect(jsonPath("$.content[0].id").value(VARIANCE_FLAG))
                    .andExpect(jsonPath("$.content[0].requisitionId").value("RQ-1021"))
                    .andExpect(jsonPath("$.content[1].requisitionId").value("RQ-1022"));
        }

        @Test
        @DisplayName("the two filters combine on one predicate")
        void typeAndReviewed() throws Exception {
            list("?type=DORMANT&reviewed=true")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(0));
        }

        @Test
        @DisplayName("an unknown type is a 400 field error, not an empty page")
        void unknownType() throws Exception {
            list("?type=NOT_A_FLAG")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("type"));
        }

        @Test
        @DisplayName("an unknown flag ID is a 404")
        void unknownId() throws Exception {
            getFlag(custodianToken, "no-such-flag")
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        }
    }

    // -------------------------------------------------------------------------
    // Paging
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("GET /audit-flags paging")
    class Paging {

        @Test
        @DisplayName("size splits the queue and the totals describe the whole of it")
        void pages() throws Exception {
            list("?page=0&size=4")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content.length()").value(4))
                    .andExpect(jsonPath("$.page").value(0))
                    .andExpect(jsonPath("$.size").value(4))
                    .andExpect(jsonPath("$.totalElements").value(10))
                    .andExpect(jsonPath("$.totalPages").value(3))
                    .andExpect(jsonPath("$.content[0].id").value("f1"))
                    .andExpect(jsonPath("$.content[3].id").value("f4"));

            list("?page=1&size=4")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content.length()").value(4))
                    .andExpect(jsonPath("$.page").value(1))
                    .andExpect(jsonPath("$.content[0].id").value("f5"))
                    .andExpect(jsonPath("$.content[3].id").value("f8"));

            list("?page=2&size=4")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content.length()").value(2))
                    .andExpect(jsonPath("$.content[0].id").value("f9"))
                    .andExpect(jsonPath("$.content[1].id").value("f10"));
        }

        @Test
        @DisplayName("a page past the end is empty, not an error")
        void pastTheEnd() throws Exception {
            list("?page=9&size=4")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content.length()").value(0))
                    .andExpect(jsonPath("$.totalElements").value(10));
        }

        @Test
        @DisplayName("a negative page is a 400 field error")
        void negativePage() throws Exception {
            list("?page=-1")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("page"));
        }

        @Test
        @DisplayName("the filtered page's total counts only the filtered rows")
        void filteredTotal() throws Exception {
            list("?type=DORMANT&size=1")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content.length()").value(1))
                    .andExpect(jsonPath("$.totalElements").value(2))
                    .andExpect(jsonPath("$.totalPages").value(2));
        }
    }

    // -------------------------------------------------------------------------
    // Review
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("POST /audit-flags/{id}/review")
    class Review {

        @Test
        @DisplayName("a note of at least ten characters stores the reviewer and the timestamp")
        void reviewsTheFlag() throws Exception {
            review(REVIEWABLE, GOOD_NOTE)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(REVIEWABLE))
                    .andExpect(jsonPath("$.reviewed").value(true))
                    .andExpect(jsonPath("$.reviewNote").value(GOOD_NOTE))
                    .andExpect(jsonPath("$.reviewedBy").value(org.hamcrest.Matchers.startsWith("usr_")))
                    .andExpect(jsonPath("$.reviewedByName").value("Property Custodian"))
                    .andExpect(jsonPath("$.reviewedAt").isNotEmpty());

            assertThat(reviewedInDb(REVIEWABLE)).isTrue();
            assertThat(noteInDb(REVIEWABLE)).isEqualTo(GOOD_NOTE);
        }

        @Test
        @DisplayName("a reviewed flag leaves the queue and joins the Reviewed tab")
        void movesBetweenTabs() throws Exception {
            review(REVIEWABLE, GOOD_NOTE).andExpect(status().isOk());

            list("?reviewed=false")
                    .andExpect(jsonPath("$.totalElements").value(9));
            list("?reviewed=true")
                    .andExpect(jsonPath("$.totalElements").value(1))
                    .andExpect(jsonPath("$.content[0].id").value(REVIEWABLE));
        }

        @Test
        @DisplayName("every review writes an audit entry")
        void writesAuditEntry() throws Exception {
            review(REVIEWABLE, GOOD_NOTE).andExpect(status().isOk());

            assertThat(count("audit_log WHERE entity_type = 'AUDIT_FLAG' AND entity_id = ?"
                    + " AND action = 'AUDIT_FLAG_REVIEWED'", REVIEWABLE)).isEqualTo(1);
        }

        @Test
        @DisplayName("a note under ten characters is a 400 field error")
        void noteTooShort() throws Exception {
            review(REVIEWABLE, "Too short")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("note"));

            assertThat(reviewedInDb(REVIEWABLE)).isFalse();
        }

        @Test
        @DisplayName("ten spaces do not satisfy the ten-character floor")
        void noteOfWhitespace() throws Exception {
            review(REVIEWABLE, "          ")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("note"));

            assertThat(reviewedInDb(REVIEWABLE)).isFalse();
        }

        @Test
        @DisplayName("a missing note is a 400 field error")
        void noteMissing() throws Exception {
            mvc.perform(post("/audit-flags/" + REVIEWABLE + "/review")
                            .header("Authorization", "Bearer " + custodianToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("note"));
        }

        @Test
        @DisplayName("a ten-character note is accepted at the boundary")
        void noteAtTheBoundary() throws Exception {
            review(REVIEWABLE, "Duplicate.")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.reviewed").value(true));
        }

        @Test
        @DisplayName("reviewing an already-reviewed flag is a 409")
        void doubleReview() throws Exception {
            review(REVIEWABLE, GOOD_NOTE).andExpect(status().isOk());

            review(REVIEWABLE, "A second look at the same duplicate.")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("CONFLICT"));

            // The first review's note survives the refused second one.
            assertThat(noteInDb(REVIEWABLE)).isEqualTo(GOOD_NOTE);
        }

        @Test
        @DisplayName("reviewing an unknown flag is a 404")
        void unknownFlag() throws Exception {
            review("no-such-flag", GOOD_NOTE)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        }
    }

    // -------------------------------------------------------------------------
    // VARIANCE routing (docs/HANDOFF.md: "Variance anomalies route to Requisition Review")
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("VARIANCE flags are not reviewed in the audit queue")
    class VarianceRouting {

        private static final String NOTE = "Looked at the surge and it seems justified.";

        @Test
        @DisplayName("reviewing one is a 409 that names the requisition")
        void refusedWithRequisitionId() throws Exception {
            review(VARIANCE_FLAG, NOTE)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("VARIANCE_REVIEWED_IN_REQUISITIONS"))
                    .andExpect(jsonPath("$.requisitionId").value("RQ-1021"));

            assertThat(reviewedInDb(VARIANCE_FLAG)).isFalse();
        }

        @Test
        @DisplayName("the refusal mentions the requisition in its message too")
        void messageNamesTheRequisition() throws Exception {
            String body = bodyOf(review(VARIANCE_FLAG, NOTE).andExpect(status().isConflict()));
            assertThat(body).contains("RQ-1021");
        }

        @Test
        @DisplayName("no audit entry is written for a refused review")
        void noAuditEntry() throws Exception {
            review(VARIANCE_FLAG, NOTE).andExpect(status().isConflict());

            assertThat(count("audit_log WHERE entity_type = 'AUDIT_FLAG' AND entity_id = ?",
                    VARIANCE_FLAG)).isZero();
        }

        @Test
        @DisplayName("the flag is still readable and still in the VARIANCE tab")
        void stillListed() throws Exception {
            review(VARIANCE_FLAG, NOTE).andExpect(status().isConflict());

            list("?type=VARIANCE&reviewed=false")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements").value(2));
        }
    }

    // -------------------------------------------------------------------------
    // The requisition decision closes the flag
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("A LOCKED requisition's decision closes its VARIANCE flag")
    class RequisitionDecisionClosesFlag {

        @Test
        @DisplayName("approving RQ-1021 marks f5 reviewed with the approval as the note")
        void approveCloses() throws Exception {
            approve(custodianToken, "RQ-1021").andExpect(status().isOk());

            assertThat(reviewedInDb(VARIANCE_FLAG)).isTrue();
            assertThat(noteInDb(VARIANCE_FLAG)).contains("Approved").contains("RQ-1021");
            list("?type=VARIANCE&reviewed=false")
                    .andExpect(jsonPath("$.totalElements").value(1))
                    .andExpect(jsonPath("$.content[0].id").value(OTHER_VARIANCE_FLAG));
        }

        @Test
        @DisplayName("rejecting RQ-1022 marks f6 reviewed with the rejection reason as the note")
        void rejectCloses() throws Exception {
            String reason = "Last term's spools are still on the shelf.";
            reject(custodianToken, "RQ-1022", reason).andExpect(status().isOk());

            assertThat(reviewedInDb(OTHER_VARIANCE_FLAG)).isTrue();
            assertThat(noteInDb(OTHER_VARIANCE_FLAG)).contains(reason);
        }

        @Test
        @DisplayName("the closed flag records the deciding custodian and its own audit entry")
        void closedFlagIsAttributed() throws Exception {
            approve(custodianToken, "RQ-1021").andExpect(status().isOk());

            assertThat(count("audit_flags WHERE id = ? AND reviewed_by IS NOT NULL"
                    + " AND reviewed_at IS NOT NULL", VARIANCE_FLAG)).isEqualTo(1);
            assertThat(count("audit_log WHERE entity_type = 'AUDIT_FLAG' AND entity_id = ?"
                    + " AND action = 'AUDIT_FLAG_REVIEWED'", VARIANCE_FLAG)).isEqualTo(1);
        }

        @Test
        @DisplayName("one decision closes only that requisition's flag")
        void closesOnlyItsOwn() throws Exception {
            approve(custodianToken, "RQ-1021").andExpect(status().isOk());

            assertThat(reviewedInDb(OTHER_VARIANCE_FLAG)).isFalse();
            assertThat(count("audit_flags WHERE reviewed = true")).isEqualTo(1);
        }

        @Test
        @DisplayName("a refused decision closes nothing")
        void noFlagToClose() throws Exception {
            // RQ-1019 is PROCESSED (ELEVATED with a justification) and never raised a flag, so the
            // decision is refused on status grounds and nothing is closed.
            approve(custodianToken, "RQ-1019").andExpect(status().isConflict());

            assertThat(count("audit_flags WHERE reviewed = true")).isZero();
        }
    }

    // -------------------------------------------------------------------------
    // Roles (API-CONTRACT §2: the queue is the Custodian's)
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("CENTRAL_CUSTODIAN only")
    class Roles {

        @Test
        @DisplayName("a lab user listing the queue gets 403")
        void labCannotList() throws Exception {
            list(assistantToken, "")
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }

        @Test
        @DisplayName("a lab user opening a flag gets 403")
        void labCannotGet() throws Exception {
            getFlag(assistantToken, REVIEWABLE)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        }

        @Test
        @DisplayName("a lab user reviewing a flag gets 403 and the flag is untouched")
        void labCannotReview() throws Exception {
            review(assistantToken, REVIEWABLE, GOOD_NOTE)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FORBIDDEN"));

            assertThat(reviewedInDb(REVIEWABLE)).isFalse();
        }

        @Test
        @DisplayName("an unauthenticated caller gets 401")
        void anonymous() throws Exception {
            mvc.perform(get("/audit-flags"))
                    .andExpect(status().isUnauthorized());
        }
    }
}
