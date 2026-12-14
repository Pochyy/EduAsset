package edu.cit.eduasset.intake;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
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
 * {@code POST /intake/suggest} over HTTP with the vision AI replaced by a mock (no network):
 * photo rules, the monthly cap, and the fallback to manual registration (FR-4.02 to FR-4.04,
 * FR-4.09, NFR-P3, NFR-R1).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"test", "dev"})
@Transactional
class AiSuggestionIntegrationTest {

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
        // Never the real key in tests, whatever backend/.env holds.
        registry.add("eduasset.ai.api-key", () -> "test-key");
        registry.add("eduasset.ai.cost-per-request-php", () -> "0.10");
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @MockitoBean VisionAiClient ai;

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

    private ResultActions suggest(String token, MockMultipartFile photo) throws Exception {
        return mvc.perform(multipart("/intake/suggest").file(photo).header("Authorization", "Bearer " + token));
    }

    private static MockMultipartFile jpeg() {
        return new MockMultipartFile("photo", "keyboard.jpg", "image/jpeg", new byte[] {(byte) 0xff, (byte) 0xd8});
    }

    private int auditCount(String action) {
        em.flush();
        Integer n = jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE action = ?", Integer.class, action);
        return n == null ? 0 : n;
    }

    @Test
    @DisplayName("a JPEG gets the AI's name and category, and the request is counted")
    void success() throws Exception {
        when(ai.suggest(any(), anyString(), anyList()))
                .thenReturn(new VisionAiClient.AiSuggestion("Keyboard", "DURABLE_PERIPHERAL"));

        suggest(custodian, jpeg())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.suggestedName").value("Keyboard"))
                .andExpect(jsonPath("$.suggestedCategory").value("DURABLE_PERIPHERAL"))
                .andExpect(jsonPath("$.quantity").doesNotExist());
        assertThat(auditCount(AiSuggestionService.REQUESTED)).isEqualTo(1);
    }

    @Test
    @DisplayName("AI unavailable (timeout, 429, error) is 503 AI_UNAVAILABLE so the screen goes manual")
    void unavailable() throws Exception {
        when(ai.suggest(any(), anyString(), anyList()))
                .thenThrow(new VisionAiClient.AiUnavailableException("The AI service did not answer within 10 seconds."));

        suggest(custodian, jpeg())
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("AI_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("manually")));
        assertThat(auditCount("AI_SUGGESTION_FAILED")).isEqualTo(1);
    }

    @Test
    @DisplayName("when this month's spend reaches the cap it is 503 AI_CAP_REACHED and the AI is not called")
    void capReached() throws Exception {
        jdbc.update("UPDATE policy_settings SET ai_monthly_cap = 0");

        suggest(custodian, jpeg())
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("AI_CAP_REACHED"));
        verify(ai, never()).suggest(any(), anyString(), anyList());
    }

    @Test
    @DisplayName("the cap counts this month's requests times the cost per request")
    void capCountsRequests() throws Exception {
        when(ai.suggest(any(), anyString(), anyList()))
                .thenReturn(new VisionAiClient.AiSuggestion("Keyboard", "DURABLE_PERIPHERAL"));
        jdbc.update("UPDATE policy_settings SET ai_monthly_cap = 0.20"); // two requests at ₱0.10

        // Each request commits its own audit entry in the running app; this test shares one
        // transaction, so flush the entries for the count to see them.
        suggest(custodian, jpeg()).andExpect(status().isOk());
        em.flush();
        suggest(custodian, jpeg()).andExpect(status().isOk());
        em.flush();
        suggest(custodian, jpeg())
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("AI_CAP_REACHED"));
    }

    @Test
    @DisplayName("only JPEG or PNG up to 5 MB; a missing photo is 400; nothing is sent to the AI")
    void photoRules() throws Exception {
        suggest(custodian, new MockMultipartFile("photo", "a.gif", "image/gif", new byte[] {1}))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors[0].field").value("photo"));
        suggest(custodian, new MockMultipartFile("photo", "big.jpg", "image/jpeg",
                new byte[(int) AiSuggestionService.MAX_PHOTO_BYTES + 1]))
                .andExpect(status().isBadRequest());
        mvc.perform(multipart("/intake/suggest").header("Authorization", "Bearer " + custodian))
                .andExpect(status().isBadRequest());
        verify(ai, never()).suggest(any(), anyString(), anyList());
    }

    @Test
    @DisplayName("lab users cannot ask for suggestions")
    void labUserForbidden() throws Exception {
        suggest(assistant, jpeg()).andExpect(status().isForbidden());
    }
}
