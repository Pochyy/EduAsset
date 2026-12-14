package edu.cit.eduasset.lots;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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

/**
 * Lots and issuance (FR-1.02, FR-3.28; API-CONTRACT section 7 {@code GET /lots}, SDD
 * {@code POST /issuances}), over HTTP against the dev seed.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"test", "dev"})
// Each test rolls back: audit_log is append-only, so it cannot be cleaned between tests.
@Transactional
class LotIntegrationTest {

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

    private static final String THRM_LOT = "LOT-THRM-2026-001";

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

    private ResultActions issue(String token, String json) throws Exception {
        return postJson(token, "/issuances", json);
    }

    private int count(String sql) {
        em.flush();
        Integer n = jdbc.queryForObject("SELECT count(*) FROM " + sql, Integer.class);
        return n == null ? 0 : n;
    }

    private int onHand(String lotId) {
        em.flush();
        return jdbc.queryForObject("SELECT qty_on_hand FROM consumable_lots WHERE lot_id = ?", Integer.class, lotId);
    }

    @Nested
    @DisplayName("GET /lots")
    class ListLots {

        @Test
        @DisplayName("the custodian and lab users see the lots, with the item name and unit")
        void list() throws Exception {
            for (String token : List.of(custodian, assistant)) {
                mvc.perform(get("/lots").header("Authorization", "Bearer " + token))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$[*].lotId", hasItem(THRM_LOT)))
                        .andExpect(jsonPath("$[*].lotId", hasItem("LOT-A4-2026-001")));
            }
            mvc.perform(get("/lots?itemId=thrm").header("Authorization", "Bearer " + custodian))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(1))
                    .andExpect(jsonPath("$[0].itemName").value("Thermal paper roll"))
                    .andExpect(jsonPath("$[0].qtyOnHand").value(10));
        }
    }

    @Nested
    @DisplayName("POST /issuances from a lot (FR-3.28, FR-1.02)")
    class FromLot {

        @Test
        @DisplayName("issuing 3 of 10 leaves 7 and records a LOT_ISSUE for the user's lab")
        void issueReducesLotAndRecordsUse() throws Exception {
            issue(assistant, "{\"lotId\":\"" + THRM_LOT + "\",\"quantity\":3}")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.source").value("LOT_ISSUE"))
                    .andExpect(jsonPath("$.labId").value("WIL-LAB-3"))
                    .andExpect(jsonPath("$.lot.qtyOnHand").value(7));
            assertThat(onHand(THRM_LOT)).isEqualTo(7);
            assertThat(count("item_issuances WHERE lot_id = '" + THRM_LOT + "' AND source = 'LOT_ISSUE'"
                    + " AND quantity = 3 AND lab_id = 'WIL-LAB-3'")).isEqualTo(1);
        }

        @Test
        @DisplayName("more than is on hand, or zero, is refused and nothing changes")
        void quantityLimits() throws Exception {
            issue(assistant, "{\"lotId\":\"" + THRM_LOT + "\",\"quantity\":11}")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.fieldErrors[0].message").value("Enter a whole number from 1 to 10."));
            issue(assistant, "{\"lotId\":\"" + THRM_LOT + "\",\"quantity\":0}")
                    .andExpect(status().isBadRequest());
            assertThat(onHand(THRM_LOT)).isEqualTo(10);
            assertThat(count("item_issuances WHERE lot_id = '" + THRM_LOT + "'")).isZero();
        }

        @Test
        @DisplayName("a lab user cannot issue into another lab; the custodian must name one")
        void destinationLab() throws Exception {
            issue(assistant, "{\"lotId\":\"" + THRM_LOT + "\",\"quantity\":1,\"labId\":\"WIL-LAB-1\"}")
                    .andExpect(status().isForbidden());
            issue(custodian, "{\"lotId\":\"" + THRM_LOT + "\",\"quantity\":1}")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.fieldErrors[?(@.field == 'labId')]").exists());
            issue(custodian, "{\"lotId\":\"" + THRM_LOT + "\",\"quantity\":2,\"labId\":\"WIL-LAB-1\"}")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.labId").value("WIL-LAB-1"));
        }

        @Test
        @DisplayName("an unknown lot is 404; a lot and a unit together, or neither, is 400")
        void badRequests() throws Exception {
            issue(assistant, "{\"lotId\":\"LOT-NOPE-1\",\"quantity\":1}").andExpect(status().isNotFound());
            issue(assistant, "{\"lotId\":\"" + THRM_LOT + "\",\"quantity\":1,\"assetId\":\"KB-0150\"}")
                    .andExpect(status().isBadRequest());
            issue(assistant, "{}").andExpect(status().isBadRequest());
        }
    }

    @Nested
    @DisplayName("POST /issuances by unit scan (FR-1.02)")
    class ByUnit {

        @Test
        @DisplayName("a per-unit consumable that is not 1-to-1 goes IN_USE in the lab and records a UNIT_ISSUE")
        void unitIssue() throws Exception {
            postJson(custodian, "/intake", """
                    {"deliveryRecordId":"PO-2026-0031","name":"Laminating film box","category":"CONSUMABLE",
                     "quantity":1,"unitCost":900,"unit":"box","confirmed":true}
                    """).andExpect(status().isCreated());

            issue(assistant, "{\"assetId\":\"LAMINA-0001\"}")
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.source").value("UNIT_ISSUE"))
                    .andExpect(jsonPath("$.assetId").value("LAMINA-0001"));
            assertThat(count("units WHERE asset_id = 'LAMINA-0001' AND inventory_status = 'IN_USE'"
                    + " AND lab_id = 'WIL-LAB-3' AND location = 'WIL Lab 3'")).isEqualTo(1);
            assertThat(count("item_issuances WHERE asset_id = 'LAMINA-0001' AND source = 'UNIT_ISSUE'")).isEqualTo(1);
        }

        @Test
        @DisplayName("a 1-to-1 consumable or a durable cannot be issued this way")
        void refused() throws Exception {
            issue(assistant, "{\"assetId\":\"TNR-WIL-2026-003\"}").andExpect(status().isConflict());
            issue(assistant, "{\"assetId\":\"KB-0150\"}").andExpect(status().isConflict());
        }
    }
}
