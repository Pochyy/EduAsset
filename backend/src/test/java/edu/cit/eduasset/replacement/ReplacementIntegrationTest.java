package edu.cit.eduasset.replacement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.mock.web.MockMultipartFile;
import edu.cit.eduasset.units.StorageService;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/**
 * Verified replacement over HTTP against the dev seed (FR-3.18 to FR-3.23, FR-3.25). Seed request
 * RR-0043 replaces KB-0007 (requested 2026-11-17); KB-0150 to KB-0154 arrived 2026-11-18; KB-0101
 * arrived before the request; KB-0099 has been issued. Photo storage is mocked.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"test", "dev"})
// Each test rolls back: audit_log is append-only, so it cannot be cleaned between tests.
@Transactional
class ReplacementIntegrationTest {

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
    @MockitoBean StorageService storage;

    private String custodian;
    private String assistant;
    private String approver;

    @BeforeEach
    void setUp() throws Exception {
        custodian = tokenFor("custodian@cit.edu", "CENTRAL");
        assistant = tokenFor("lab.assistant@cit.edu", "LAB");
        approver = tokenFor("inventory.staff@cit.edu", "CENTRAL");
        when(storage.upload(any(), eq("replacements"), any())).thenAnswer(call -> "replacements/" + call.getArgument(2));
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

    private String field(String sql) {
        em.flush();
        return jdbc.queryForObject(sql, String.class);
    }

    private ResultActions step(String token, String path, String json) throws Exception {
        return postJson(token, "/replacements/" + path, json);
    }

    private ResultActions submit(String id, boolean photos, String approverId) throws Exception {
        var request = multipart("/replacements/" + id + "/submit");
        request.header("Authorization", "Bearer " + custodian);
        if (photos) {
            request.file(new MockMultipartFile("oldPhoto", "old.jpg", "image/jpeg", new byte[] {(byte) 0xff, (byte) 0xd8}))
                   .file(new MockMultipartFile("newPhoto", "new.jpg", "image/jpeg", new byte[] {(byte) 0xff, (byte) 0xd8}));
        }
        if (approverId != null) {
            request.param("secondApproverId", approverId);
        }
        return mvc.perform(request);
    }

    /** RR-0043 with KB-0007 scanned and {@code newId} verified. */
    private void readyWith(String newId) throws Exception {
        step(custodian, "RR-0043/scan-old", "{\"assetId\":\"KB-0007\"}").andExpect(status().isOk());
        step(custodian, "RR-0043/verify-new", "{\"newAssetId\":\"" + newId + "\"}").andExpect(status().isOk());
    }

    @Test
    @DisplayName("candidates are the same item, IN_STOCK, never issued, delivered after the request (FR-3.19)")
    void candidates() throws Exception {
        mvc.perform(get("/replacements/candidates?requestId=RR-0043").header("Authorization", "Bearer " + custodian))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(5))
                .andExpect(jsonPath("$[*].assetId", hasItem("KB-0152")))
                .andExpect(jsonPath("$[?(@.assetId == 'KB-0101')]").isEmpty())
                .andExpect(jsonPath("$[?(@.assetId == 'KB-0099')]").isEmpty());
    }

    @Test
    @DisplayName("the full flow: scan old, verify new, submit with photos, second approver confirms (FR-3.18 to 3.23)")
    void happyPath() throws Exception {
        step(custodian, "RR-0043/scan-old", "{\"assetId\":\"KB-0007\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OLD_UNIT_VERIFIED"));
        step(custodian, "RR-0043/verify-new", "{\"newAssetId\":\"KB-0152\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.rules.length()").value(4));
        submit("RR-0043", true, "usr_02")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING_SECOND_APPROVAL"))
                .andExpect(jsonPath("$.secondApproverName").value("Inventory Staff A"))
                .andExpect(jsonPath("$.photos.length()").value(2));
        step(approver, "RR-0043/confirm", "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.verifiedBy").value("Inventory Staff A"))
                .andExpect(jsonPath("$.completedAt").exists());

        assertThat(field("SELECT inventory_status || '/' || location FROM units WHERE asset_id = 'KB-0152'"))
                .isEqualTo("IN_USE/WIL workstation 5");
        assertThat(field("SELECT inventory_status FROM units WHERE asset_id = 'KB-0007'")).isEqualTo("RETIRED");
        assertThat(count("item_issuances WHERE asset_id = 'KB-0152' AND source = 'REPLACEMENT'")).isEqualTo(1);
        assertThat(count("replacement_evidence WHERE replacement_id = 'RR-0043'")).isEqualTo(2);
    }

    @Test
    @DisplayName("scanning a different unit than the old one is 409 OLD_UNIT_MISMATCH, and it is logged")
    void oldMismatch() throws Exception {
        step(custodian, "RR-0043/scan-old", "{\"assetId\":\"KB-0099\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("OLD_UNIT_MISMATCH"));
        assertThat(count("audit_log WHERE action = 'REPLACEMENT_OLD_SCAN_MISMATCH'")).isEqualTo(1);
        assertThat(field("SELECT status FROM replacements WHERE replacement_id = 'RR-0043'")).isEqualTo("DRAFT");
    }

    @Test
    @DisplayName("each broken rule is 422 and named: used unit, delivered before the request, same ID (FR-3.21, 3.22)")
    void brokenRules() throws Exception {
        step(custodian, "RR-0043/scan-old", "{\"assetId\":\"KB-0007\"}").andExpect(status().isOk());
        step(custodian, "RR-0043/verify-new", "{\"newAssetId\":\"KB-0099\"}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("REPLACEMENT_RULE_FAILED"))
                .andExpect(jsonPath("$.fieldErrors[?(@.field == 'NEW_UNUSED')]").exists());
        step(custodian, "RR-0043/verify-new", "{\"newAssetId\":\"KB-0101\"}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fieldErrors[?(@.field == 'DELIVERED_AFTER_REQUEST')]").exists());
        step(custodian, "RR-0043/verify-new", "{\"newAssetId\":\"KB-0007\"}")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.fieldErrors[?(@.field == 'DIFFERENT_ID')]").exists());
        assertThat(field("SELECT coalesce(new_asset_id, '-') FROM replacements WHERE replacement_id = 'RR-0043'")).isEqualTo("-");
        // Each refused attempt is flagged for the audit queue, and the request stays open.
        for (String refused : new String[] {"KB-0099", "KB-0101", "KB-0007"}) {
            assertThat(count("audit_flags WHERE type = 'REJECTED_REPLACEMENT' AND entity_id = '" + refused + "' AND NOT reviewed"))
                    .as(refused).isEqualTo(1);
        }
        assertThat(field("SELECT status FROM replacements WHERE replacement_id = 'RR-0043'")).isEqualTo("OLD_UNIT_VERIFIED");
    }

    @Test
    @DisplayName("submit needs both photos and a second approver who is someone else (FR-3.23)")
    void submitRules() throws Exception {
        readyWith("KB-0152");
        submit("RR-0043", false, "usr_02")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[?(@.field == 'oldPhoto')]").exists())
                .andExpect(jsonPath("$.fieldErrors[?(@.field == 'newPhoto')]").exists());
        submit("RR-0043", true, "usr_01").andExpect(status().isBadRequest());
        submit("RR-0043", true, "usr_03").andExpect(status().isBadRequest());
        submit("RR-0043", true, null).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("only the second approver confirms, never the custodian, and only after submission")
    void confirmRules() throws Exception {
        readyWith("KB-0152");
        step(approver, "RR-0043/confirm", "").andExpect(status().isConflict());
        submit("RR-0043", true, "usr_02").andExpect(status().isOk());
        step(custodian, "RR-0043/confirm", "").andExpect(status().isForbidden());
        step(assistant, "RR-0043/confirm", "").andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("a rejection is logged and flagged REJECTED_REPLACEMENT on the unit (FR-3.22, 3.25)")
    void reject() throws Exception {
        readyWith("KB-0153");
        step(custodian, "RR-0043/reject", "{\"reason\":\"Wrong keyboard model picked.\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"))
                .andExpect(jsonPath("$.rejectedReason").value("Wrong keyboard model picked."));
        assertThat(count("audit_flags WHERE type = 'REJECTED_REPLACEMENT' AND entity_id = 'KB-0153' AND NOT reviewed"))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("the same new unit in two live replacements is flagged DUPLICATE_REPLACEMENT (FR-3.25)")
    void duplicate() throws Exception {
        readyWith("KB-0153");
        String second = createFor("KB-0031");
        jdbc.update("UPDATE replacements SET requested_at = '2026-11-01T09:00:00+08:00' WHERE replacement_id = ?", second);
        step(custodian, second + "/scan-old", "{\"assetId\":\"KB-0031\"}").andExpect(status().isOk());
        step(custodian, second + "/verify-new", "{\"newAssetId\":\"KB-0153\"}").andExpect(status().isOk());
        assertThat(count("audit_flags WHERE type = 'DUPLICATE_REPLACEMENT' AND entity_id = 'KB-0153' AND NOT reviewed"))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("a 'new' unit delivered before the unit it replaces is flagged UNIT_AGE (FR-3.25)")
    void unitAge() throws Exception {
        // A spare keyboard delivered 2026-02-01, before KB-0031 (2026-03-10).
        jdbc.update("INSERT INTO delivery_records (delivery_record_id, type, delivered_on) VALUES ('DR-TEST-OLD', 'DR', '2026-02-01')");
        jdbc.execute("CREATE TEMP TABLE spare_kb ON COMMIT DROP AS SELECT * FROM units WHERE asset_id = 'KB-0150'");
        jdbc.update("UPDATE spare_kb SET asset_id = 'KB-0400', qr_payload = '/items/KB-0400', delivery_record_id = 'DR-TEST-OLD'");
        jdbc.execute("INSERT INTO units SELECT * FROM spare_kb");
        String id = createFor("KB-0031");
        jdbc.update("UPDATE replacements SET requested_at = '2026-01-15T09:00:00+08:00' WHERE replacement_id = ?", id);

        step(custodian, id + "/scan-old", "{\"assetId\":\"KB-0031\"}").andExpect(status().isOk());
        step(custodian, id + "/verify-new", "{\"newAssetId\":\"KB-0400\"}").andExpect(status().isOk());
        assertThat(count("audit_flags WHERE type = 'UNIT_AGE' AND entity_id = 'KB-0400' AND NOT reviewed")).isEqualTo(1);
    }

    private String createFor(String oldAssetId) throws Exception {
        String body = postJson(custodian, "/replacements",
                        "{\"oldAssetId\":\"" + oldAssetId + "\",\"reason\":\"Keys stuck after a spill.\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andReturn().getResponse().getContentAsString();
        return body.split("\"replacementId\":\"")[1].split("\"")[0];
    }
}
