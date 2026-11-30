package edu.cit.eduasset.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import edu.cit.eduasset.common.AuthenticatedUser;
import edu.cit.eduasset.common.enums.Role;
import edu.cit.eduasset.common.error.ApiException;
import edu.cit.eduasset.common.error.ErrorCode;
import edu.cit.eduasset.units.StorageService;
import edu.cit.eduasset.units.UnitStatusService;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code POST /incidents} and {@code GET /work-orders} (API-CONTRACT section 7, FR-3.10 to
 * FR-3.12) over HTTP, against the dev seed. {@link StorageService} is a mock, so no request
 * reaches Supabase.
 *
 * <p>Seed facts used: {@code lab.assistant} is in WIL-LAB-3, where {@code WIL-PRN-01},
 * {@code SHR-0003} and {@code WS-0301} are OPERATIONAL durables and {@code TNR-WIL-2026-001} is a
 * consumable. {@code lab.manager} is in WIL-LAB-1, where {@code WIL-3DP-002} is UNDER_REPAIR with
 * {@code WO-0029} open. The seed has three work orders: WO-0031 (WIL-LAB-2, dispatched), WO-0029
 * (WIL-LAB-1, awaiting decision) and WO-0024 (WIL-LAB-1, closed).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"test", "dev"})
// Each test rolls back: audit_log is append-only, so it cannot be cleaned between tests.
@Transactional
class IncidentIntegrationTest {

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

    private static final String PHOTO_PATH = "incidents/0000-test.jpg";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired UnitStatusService unitStatus;
    @Autowired MaintenanceController controller;
    @MockitoBean StorageService storage;

    private String assistant;
    private String manager;
    private String custodian;

    @BeforeEach
    void setUp() throws Exception {
        assistant = tokenFor("lab.assistant@cit.edu", "LAB");
        manager = tokenFor("lab.manager@cit.edu", "LAB");
        custodian = tokenFor("custodian@cit.edu", "CENTRAL");
        when(storage.upload(any(), eq("incidents"), any())).thenReturn(PHOTO_PATH);
        when(storage.signedUrl(PHOTO_PATH)).thenReturn("https://signed.example/" + PHOTO_PATH);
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

    private static MockMultipartFile photo() {
        return new MockMultipartFile("photo", "jam.jpg", "image/jpeg", new byte[] {1, 2, 3});
    }

    private ResultActions report(String token, String assetId, String type, boolean recurring,
                                 String description) throws Exception {
        return mvc.perform(multipart("/incidents").file(photo())
                .param("assetId", assetId)
                .param("type", type)
                .param("recurring", String.valueOf(recurring))
                .param("description", description)
                .header("Authorization", "Bearer " + token));
    }

    /** Flushes first: AuditLogService writes through JPA, and these reads use raw JDBC. */
    private int count(String sql, Object... args) {
        em.flush();
        Integer n = jdbc.queryForObject("SELECT count(*) FROM " + sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    private String health(String assetId) {
        return jdbc.queryForObject("SELECT health_state FROM units WHERE asset_id = ?", String.class, assetId);
    }

    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("POST /incidents")
    class Report {

        @Test
        @DisplayName("recurring on an OPERATIONAL unit sets NEEDS_MAINTENANCE and dispatches WO-0032")
        void recurringOpensWorkOrder() throws Exception {
            report(assistant, "wil-prn-01", "JAM", true, "Paper jams at tray 1 on every duplex job.")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.incidentId", is("INC-0001")))
                    .andExpect(jsonPath("$.assetId", is("WIL-PRN-01")))
                    .andExpect(jsonPath("$.workOrderId", is("WO-0032")))
                    .andExpect(jsonPath("$.workOrderCreated", is(true)))
                    .andExpect(jsonPath("$.healthState", is("NEEDS_MAINTENANCE")))
                    .andExpect(jsonPath("$.photoUrl", is("https://signed.example/" + PHOTO_PATH)));

            assertThat(health("WIL-PRN-01")).isEqualTo("NEEDS_MAINTENANCE");
            assertThat(jdbc.queryForMap("SELECT status, title FROM work_orders WHERE work_order_id = 'WO-0032'"))
                    .containsEntry("status", "TICKET_DISPATCHED")
                    .containsEntry("title", "Paper jams at tray 1");
            assertThat(jdbc.queryForObject("SELECT photo_path FROM incidents WHERE incident_id = 'INC-0001'",
                    String.class)).isEqualTo(PHOTO_PATH);
            assertThat(count("unit_history WHERE asset_id = 'WIL-PRN-01' AND event IN ('INCIDENT_REPORTED', 'HEALTH_CHANGED')"))
                    .isEqualTo(2);
            assertThat(count("audit_log WHERE action = 'INCIDENT_REPORTED' AND entity_id = 'WIL-PRN-01'")).isEqualTo(1);
            assertThat(count("audit_log WHERE action = 'WORK_ORDER_CREATED' AND entity_id = 'WO-0032'")).isEqualTo(1);
        }

        @Test
        @DisplayName("a one-off jam is logged in history only: no work order, no health change")
        void oneOffJam() throws Exception {
            report(assistant, "SHR-0003", "JAM", false, "Jammed once on a stapled sheet.")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.workOrderId", nullValue()))
                    .andExpect(jsonPath("$.workOrderCreated", is(false)))
                    .andExpect(jsonPath("$.healthState", is("OPERATIONAL")));

            assertThat(count("work_orders WHERE asset_id = 'SHR-0003'")).isZero();
            assertThat(count("unit_history WHERE asset_id = 'SHR-0003' AND event = 'INCIDENT_REPORTED'")).isEqualTo(1);
        }

        @Test
        @DisplayName("a one-off BROKEN report opens a work order for inspection but leaves health alone")
        void brokenOpensWorkOrder() throws Exception {
            report(assistant, "WS-0301", "BROKEN", false, "Monitor hinge snapped off the stand.")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.workOrderCreated", is(true)))
                    .andExpect(jsonPath("$.healthState", is("OPERATIONAL")));
        }

        @Test
        @DisplayName("a second report joins the unit's open work order instead of opening another")
        void joinsOpenWorkOrder() throws Exception {
            report(manager, "WIL-3DP-002", "DEFECT", true, "Bed still will not heat after the repair.")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.workOrderId", is("WO-0029")))
                    .andExpect(jsonPath("$.workOrderCreated", is(false)))
                    .andExpect(jsonPath("$.healthState", is("UNDER_REPAIR")));

            assertThat(count("work_orders WHERE asset_id = 'WIL-3DP-002'")).isEqualTo(1);
            assertThat(health("WIL-3DP-002")).isEqualTo("UNDER_REPAIR");
        }

        @Test
        @DisplayName("recurring on a unit already NEEDS_MAINTENANCE does not 409")
        void recurringTwice() throws Exception {
            report(assistant, "WIL-PRN-01", "JAM", true, "Paper jams at tray 1 on every duplex job.")
                    .andExpect(status().isCreated());
            report(assistant, "WIL-PRN-01", "JAM", true, "Jammed again this morning, same tray.")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.incidentId", is("INC-0002")))
                    .andExpect(jsonPath("$.workOrderId", is("WO-0032")))
                    .andExpect(jsonPath("$.workOrderCreated", is(false)));
        }

        @Test
        @DisplayName("recurring on a consumable is 400 on recurring; a one-off report on it is fine")
        void consumable() throws Exception {
            report(assistant, "TNR-WIL-2026-001", "DEFECT", true, "Toner streaks on every page printed.")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.fieldErrors[0].field", is("recurring")));
            report(assistant, "TNR-WIL-2026-001", "DEFECT", false, "Toner streaks on every page printed.")
                    .andExpect(status().isCreated());
        }

        @Test
        @DisplayName("missing fields and a missing photo are 400 with one error per field, and nothing is uploaded")
        void validation() throws Exception {
            mvc.perform(multipart("/incidents")
                            .param("type", "SMASHED")
                            .param("description", "short")
                            .header("Authorization", "Bearer " + assistant))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code", is("VALIDATION_FAILED")))
                    .andExpect(jsonPath("$.fieldErrors[*].field", contains("assetId", "type", "description", "photo")));
            verify(storage, never()).upload(any(), anyString(), any());
        }

        @Test
        @DisplayName("a unit in another lab or in central storage is 403; an unknown unit is 404")
        void scope() throws Exception {
            report(assistant, "WIL-PRN-02", "JAM", false, "Jams at tray 2 every 20 pages.")
                    .andExpect(status().isForbidden());
            report(assistant, "KB-0150", "DEFECT", false, "Keys stick after a spill.")
                    .andExpect(status().isForbidden());
            report(assistant, "KB-9999", "DEFECT", false, "Keys stick after a spill.")
                    .andExpect(status().isNotFound());
            verify(storage, never()).upload(any(), anyString(), any());
        }

        @Test
        @DisplayName("a unit moved out of the reporter's lab during the upload is 403 and nothing is written")
        void movedDuringUpload() throws Exception {
            when(storage.upload(any(), eq("incidents"), any())).thenAnswer(call -> {
                jdbc.update("UPDATE units SET lab_id = 'WIL-LAB-2' WHERE asset_id = 'WIL-PRN-01'");
                return PHOTO_PATH;
            });

            report(assistant, "WIL-PRN-01", "JAM", true, "Paper jams at tray 1 on every duplex job.")
                    .andExpect(status().isForbidden());
            assertThat(count("incidents WHERE asset_id = 'WIL-PRN-01'")).isZero();
            assertThat(health("WIL-PRN-01")).isEqualTo("OPERATIONAL");
        }

        @Test
        @DisplayName("a condemned unit is 409")
        void condemned() throws Exception {
            unitStatus.condemn("SHR-0003",
                    new AuthenticatedUser("usr_01", "Custodian", "custodian@cit.edu", Role.CENTRAL_CUSTODIAN, null),
                    "test setup");
            report(assistant, "SHR-0003", "BROKEN", false, "Blades seized and the motor smells burnt.")
                    .andExpect(status().isConflict());
        }

        @Test
        @DisplayName("only lab roles may report")
        void roles() throws Exception {
            report(custodian, "WIL-PRN-01", "JAM", false, "Jammed once on a stapled sheet.")
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("a storage outage is 503 and writes nothing")
        void storageDown() throws Exception {
            when(storage.upload(any(), eq("incidents"), any())).thenThrow(new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE, ErrorCode.STORAGE_UNAVAILABLE, "Photo storage is unavailable."));

            report(assistant, "WIL-PRN-01", "JAM", true, "Paper jams at tray 1 on every duplex job.")
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code", is("STORAGE_UNAVAILABLE")));
            assertThat(count("incidents")).isZero();
            assertThat(health("WIL-PRN-01")).isEqualTo("OPERATIONAL");
        }

        @Test
        @DisplayName("a signing failure after the save still returns 201 with a null photoUrl")
        void signingFails() throws Exception {
            when(storage.signedUrl(PHOTO_PATH)).thenThrow(new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE, ErrorCode.STORAGE_UNAVAILABLE, "Photo storage is unavailable."));

            report(assistant, "SHR-0003", "JAM", false, "Jammed once on a stapled sheet.")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.photoUrl", nullValue()));
            assertThat(count("incidents WHERE asset_id = 'SHR-0003'")).isEqualTo(1);
        }
    }

    @Nested
    @DisplayName("GET /work-orders")
    class WorkOrders {

        private ResultActions list(String token, String query) throws Exception {
            return mvc.perform(get("/work-orders" + query).header("Authorization", "Bearer " + token));
        }

        @Test
        @DisplayName("the custodian sees all three seed work orders, newest first")
        void custodianSeesAll() throws Exception {
            list(custodian, "")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.totalElements", is(3)))
                    .andExpect(jsonPath("$.content[*].workOrderId", contains("WO-0031", "WO-0029", "WO-0024")))
                    .andExpect(jsonPath("$.content[1].quoteAmount", is(5000.0)))
                    .andExpect(jsonPath("$.content[1].labId", is("WIL-LAB-1")));
        }

        @Test
        @DisplayName("lab users see only their own lab's work orders")
        void labScoped() throws Exception {
            list(manager, "").andExpect(jsonPath("$.content[*].workOrderId", contains("WO-0029", "WO-0024")));
            list(assistant, "").andExpect(jsonPath("$.totalElements", is(0)));
        }

        @Test
        @DisplayName("a lab user with no lab sees nothing, never every lab (fail closed)")
        void labUserWithoutLab() {
            var orphan = new AuthenticatedUser("usr_99", "No Lab", "nolab@cit.edu", Role.LAB_ASSISTANT, null);
            var context = org.springframework.security.core.context.SecurityContextHolder.getContext();
            context.setAuthentication(new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                    orphan, null, orphan.getAuthorities()));
            try {
                assertThat(controller.list(null, null, 100, orphan).totalElements()).isZero();
            } finally {
                org.springframework.security.core.context.SecurityContextHolder.clearContext();
            }
        }

        @Test
        @DisplayName("status filters by one or more tokens; an unknown token is 400")
        void statusFilter() throws Exception {
            list(custodian, "?status=CLOSED_REPAIRED")
                    .andExpect(jsonPath("$.content[*].workOrderId", contains("WO-0024")));
            list(custodian, "?status=ticket_dispatched,AWAITING_DECISION")
                    .andExpect(jsonPath("$.totalElements", is(2)));
            list(custodian, "?status=TICKET_DISPATCHED&status=QUOTE_RECEIVED")
                    .andExpect(jsonPath("$.totalElements", is(1)));
            list(custodian, "?status=OPEN")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.fieldErrors[0].field", is("status")));
        }

        @Test
        @DisplayName("a new incident's work order appears in the reporter's list")
        void newWorkOrderListed() throws Exception {
            report(assistant, "WIL-PRN-01", "JAM", true, "Paper jams at tray 1 on every duplex job.");
            list(assistant, "?status=TICKET_DISPATCHED")
                    .andExpect(jsonPath("$.content[*].workOrderId", contains("WO-0032")));
        }
    }
}
