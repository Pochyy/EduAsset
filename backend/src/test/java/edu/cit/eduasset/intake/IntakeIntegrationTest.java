package edu.cit.eduasset.intake;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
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

/**
 * Delivery records, intake and QR labels (SDD Module 4 and section 6.1; FR-3.01, FR-3.03, FR-3.04,
 * FR-3.07, FR-3.28, FR-4.01, FR-4.05 to FR-4.08), over HTTP against the dev seed.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"test", "dev"})
// Each test rolls back: audit_log is append-only, so it cannot be cleaned between tests.
@Transactional
class IntakeIntegrationTest {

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

    private ResultActions intake(String json) throws Exception {
        return postJson(custodian, "/intake", json);
    }

    private int count(String sql, Object... args) {
        em.flush();
        Integer n = jdbc.queryForObject("SELECT count(*) FROM " + sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("delivery records (GET/POST /deliveries, FR-3.07, FR-4.01)")
    class Deliveries {

        @Test
        @DisplayName("the custodian lists the delivery records; a lab user may not")
        void list() throws Exception {
            mvc.perform(get("/deliveries").header("Authorization", "Bearer " + custodian))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[*].deliveryRecordId", hasItem("DR-118")))
                    .andExpect(jsonPath("$[*].deliveryRecordId", hasItem("PO-2026-0031")));
            mvc.perform(get("/deliveries?type=PO").header("Authorization", "Bearer " + custodian))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$[*].type", org.hamcrest.Matchers.everyItem(
                            org.hamcrest.Matchers.is("PO"))));
            mvc.perform(get("/deliveries").header("Authorization", "Bearer " + assistant))
                    .andExpect(status().isForbidden());
        }

        @Test
        @DisplayName("a new DR is recorded; a duplicate, a bad ID and a future date are refused")
        void create() throws Exception {
            postJson(custodian, "/deliveries",
                    "{\"deliveryRecordId\":\"dr-120\",\"deliveredOn\":\"2026-12-01\",\"supplier\":\"Peripherals Inc.\"}")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.deliveryRecordId").value("DR-120"))
                    .andExpect(jsonPath("$.type").value("DR"));
            postJson(custodian, "/deliveries", "{\"deliveryRecordId\":\"DR-120\",\"deliveredOn\":\"2026-12-01\"}")
                    .andExpect(status().isConflict());
            postJson(custodian, "/deliveries", "{\"deliveryRecordId\":\"INV-1\",\"deliveredOn\":\"2026-12-01\"}")
                    .andExpect(status().isBadRequest());
            postJson(custodian, "/deliveries", "{\"deliveryRecordId\":\"DR-121\",\"deliveredOn\":\"2099-01-01\"}")
                    .andExpect(status().isBadRequest());
        }
    }

    @Nested
    @DisplayName("POST /intake saves a confirmed intake (FR-4.05 to FR-4.08)")
    class Intake {

        @Test
        @DisplayName("5 keyboards from DR-118 become 5 IN_STOCK units continuing the KB- numbers")
        void unitsBranch() throws Exception {
            intake("""
                    {"deliveryRecordId":"DR-118","itemId":"KB_USB","name":"Keyboard (USB)",
                     "category":"DURABLE_PERIPHERAL","quantity":5,"confirmed":true,
                     "serials":["SN-A","","SN-C"]}
                    """)
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.recordedAs").value("UNITS"))
                    .andExpect(jsonPath("$.itemId").value("KB_USB"))
                    .andExpect(jsonPath("$.units.length()").value(5))
                    .andExpect(jsonPath("$.units[0].assetId").value("KB-0155"))
                    .andExpect(jsonPath("$.units[4].assetId").value("KB-0159"))
                    .andExpect(jsonPath("$.units[0].qrPayload").value("/items/KB-0155"))
                    .andExpect(jsonPath("$.units[0].serialNumber").value("SN-A"))
                    .andExpect(jsonPath("$.units[1].serialNumber").doesNotExist())
                    .andExpect(jsonPath("$.lot").doesNotExist());

            assertThat(count("units WHERE asset_id BETWEEN 'KB-0155' AND 'KB-0159'"
                    + " AND inventory_status = 'IN_STOCK' AND health_state = 'OPERATIONAL'"
                    + " AND delivery_record_id = 'DR-118' AND intake_id IS NOT NULL")).isEqualTo(5);
            assertThat(count("unit_history WHERE asset_id = 'KB-0155' AND event = 'RECEIVED'")).isEqualTo(1);
            assertThat(count("intake_sessions WHERE status = 'CONFIRMED' AND quantity = 5")).isEqualTo(1);
            assertThat(count("audit_log WHERE action = 'INTAKE_CONFIRMED'")).isEqualTo(1);
        }

        @Test
        @DisplayName("a 1-to-1 toner gets units in its own ID pattern, not a lot")
        void oneToOneConsumableIsUnits() throws Exception {
            intake("""
                    {"deliveryRecordId":"DR-118","itemId":"TNR","name":"HP LaserJet Toner W9004MC",
                     "category":"CONSUMABLE","quantity":2,"confirmed":true}
                    """)
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.recordedAs").value("UNITS"))
                    .andExpect(jsonPath("$.units[0].assetId").value("TNR-WIL-2026-004"));
            assertThat(count("units WHERE asset_id = 'TNR-WIL-2026-004' AND health_state = 'NOT_APPLICABLE'"))
                    .isEqualTo(1);
        }

        @Test
        @DisplayName("10 reams of paper at ₱250 (at or below the ₱500 cut-off) become one lot, no QR codes")
        void lotBranch() throws Exception {
            intake("""
                    {"deliveryRecordId":"PO-2026-0031","name":"Bond paper A4 (ream)","category":"CONSUMABLE",
                     "quantity":10,"unitCost":250,"confirmed":true}
                    """)
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.recordedAs").value("LOT"))
                    .andExpect(jsonPath("$.units.length()").value(0))
                    .andExpect(jsonPath("$.lot.itemId").value("A4"))
                    .andExpect(jsonPath("$.lot.qtyReceived").value(10))
                    .andExpect(jsonPath("$.lot.qtyOnHand").value(10))
                    .andExpect(jsonPath("$.lot.lotId").value(org.hamcrest.Matchers.startsWith("LOT-A4-")));
            assertThat(count("consumable_lots WHERE item_id = 'A4' AND qty_received = 10")).isEqualTo(1);
            assertThat(count("intake_sessions WHERE lot_id IS NOT NULL")).isEqualTo(1);
        }

        @Test
        @DisplayName("a consumable above the cut-off is tracked per unit")
        void aboveCutoffIsUnits() throws Exception {
            intake("""
                    {"deliveryRecordId":"PO-2026-0031","name":"Laminating film box","category":"CONSUMABLE",
                     "quantity":2,"unitCost":900,"unit":"box","confirmed":true}
                    """)
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.recordedAs").value("UNITS"))
                    .andExpect(jsonPath("$.itemId").value("LAMINATING_FILM_BOX"))
                    .andExpect(jsonPath("$.units[0].assetId").value("LAMINA-0001"));
        }

        @Test
        @DisplayName("a new item is added to the catalogue and numbered from its own code")
        void newItem() throws Exception {
            intake("""
                    {"deliveryRecordId":"DR-118","name":"Webcam HD","category":"DURABLE_PERIPHERAL",
                     "quantity":2,"unitCost":1800,"confirmed":true}
                    """)
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.itemId").value("WEBCAM_HD"))
                    .andExpect(jsonPath("$.units[0].assetId").value("WEBCAM-0001"))
                    .andExpect(jsonPath("$.units[1].assetId").value("WEBCAM-0002"));
            assertThat(count("items WHERE item_id = 'WEBCAM_HD' AND category = 'DURABLE_PERIPHERAL'"
                    + " AND replacement_value = 1800")).isEqualTo(1);
        }

        @Test
        @DisplayName("nothing is saved without staff confirmation (FR-4.07)")
        void needsConfirmation() throws Exception {
            intake("""
                    {"deliveryRecordId":"DR-118","itemId":"KB_USB","name":"Keyboard (USB)",
                     "category":"DURABLE_PERIPHERAL","quantity":1}
                    """)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.fieldErrors[?(@.field == 'confirmed')]").exists());
            assertThat(count("intake_sessions")).isZero();
        }

        @Test
        @DisplayName("an unknown delivery record is 404; units enter only through one (FR-3.07)")
        void unknownDelivery() throws Exception {
            intake("""
                    {"deliveryRecordId":"DR-999","itemId":"KB_USB","name":"Keyboard (USB)",
                     "category":"DURABLE_PERIPHERAL","quantity":1,"confirmed":true}
                    """)
                    .andExpect(status().isNotFound());
        }

        @Test
        @DisplayName("quantity must be typed and 1 to 500 (FR-4.06)")
        void quantityRange() throws Exception {
            for (String quantity : List.of("0", "501", "null")) {
                intake("""
                        {"deliveryRecordId":"DR-118","itemId":"KB_USB","name":"Keyboard (USB)",
                         "category":"DURABLE_PERIPHERAL","quantity":%s,"confirmed":true}
                        """.formatted(quantity))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.fieldErrors[?(@.field == 'quantity')]").exists());
            }
        }

        @Test
        @DisplayName("a durable item cannot be re-registered as a consumable, or made 1-to-1")
        void categoryRules() throws Exception {
            intake("""
                    {"deliveryRecordId":"DR-118","itemId":"KB_USB","name":"Keyboard (USB)",
                     "category":"CONSUMABLE","quantity":1,"confirmed":true}
                    """)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.fieldErrors[?(@.field == 'category')]").exists());
            intake("""
                    {"deliveryRecordId":"DR-118","itemId":"KB_USB","name":"Keyboard (USB)",
                     "category":"DURABLE_PERIPHERAL","quantity":1,"requireOneToOne":true,"confirmed":true}
                    """)
                    .andExpect(status().isBadRequest());
        }

        @Test
        @DisplayName("lab users cannot receive items")
        void labUserForbidden() throws Exception {
            postJson(assistant, "/intake", """
                    {"deliveryRecordId":"DR-118","itemId":"KB_USB","name":"Keyboard (USB)",
                     "category":"DURABLE_PERIPHERAL","quantity":1,"confirmed":true}
                    """)
                    .andExpect(status().isForbidden());
        }
    }

    @Nested
    @DisplayName("QR label PDFs (GET /units/{id}/qr, POST /qr-sheets; FR-3.03, FR-3.04)")
    class Labels {

        @Test
        @DisplayName("a single label and a sheet come back as PDFs")
        void pdfs() throws Exception {
            byte[] one = mvc.perform(get("/units/KB-0150/qr").header("Authorization", "Bearer " + custodian))
                    .andExpect(status().isOk())
                    .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                    .andReturn().getResponse().getContentAsByteArray();
            assertThat(new String(one, 0, 5, StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");

            byte[] sheet = postJson(custodian, "/qr-sheets", "{\"assetIds\":[\"KB-0150\",\"KB-0151\",\"WS-0301\"]}")
                    .andExpect(status().isOk())
                    .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                    .andReturn().getResponse().getContentAsByteArray();
            assertThat(new String(sheet, 0, 5, StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");
        }

        @Test
        @DisplayName("an unknown asset ID is 404, an empty list is 400, and lab users may not print")
        void refusals() throws Exception {
            postJson(custodian, "/qr-sheets", "{\"assetIds\":[\"KB-0150\",\"KB-9999\"]}")
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("KB-9999")));
            postJson(custodian, "/qr-sheets", "{\"assetIds\":[]}").andExpect(status().isBadRequest());
            mvc.perform(get("/units/KB-0150/qr").header("Authorization", "Bearer " + assistant))
                    .andExpect(status().isForbidden());
        }
    }
}
