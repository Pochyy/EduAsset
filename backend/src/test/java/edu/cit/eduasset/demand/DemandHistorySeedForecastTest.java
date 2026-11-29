package edu.cit.eduasset.demand;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.math.BigDecimal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Checks that the dev database seeded by
 * {@link edu.cit.eduasset.config.seed.DemandHistorySeedLoader} reproduces the frontend
 * prototype's forecast numbers for every item in its sample.
 *
 * <p>The expectations below are <b>not</b> derived from the backend's calculator. Each one is the
 * value the frontend's own helpers in {@code src/data/reorder.ts} produce for that row, worked out
 * by hand from the row's {@code stock}, {@code issues14}, {@code issues42}, {@code lastTermIssues},
 * {@code lead} and {@code buffer} and written out as a literal. The derivation is spelled out per
 * item in {@link #samples()} so a reader can check it without running anything. If the backend's
 * computation and the prototype's ever part ways, this test fails.
 *
 * <h2>The two definitions of projected demand</h2>
 * They differ, deliberately, and this test pins both:
 * <ul>
 *   <li>API-CONTRACT §5 / {@code ForecastDto.projectedDemand} is the demand over one lead time plus
 *       buffer: {@code ceil(BR * triggerDays)}. For TNR that is 6, the contract's documented value.</li>
 *   <li>{@code projectedDemand} in {@code reorder.ts} is the shortfall to order, which subtracts
 *       what is already on hand: {@code max(0, ceil(BR * triggerDays) - stock)}. For TNR that is 4.</li>
 * </ul>
 * Because {@code stock} is a whole number, the second is exactly
 * {@code max(0, contractValue - stock)}, so one API field pins both and the test asserts the
 * relation too.
 *
 * <p>The seed loader is a {@code CommandLineRunner} that ran once when this context started, and
 * these tests only read, so — unlike {@link ForecastIntegrationTest} — nothing here clears
 * {@code item_issuances}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"test", "dev"})
@Transactional
class DemandHistorySeedForecastTest {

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

    private String token;

    @BeforeEach
    void login() throws Exception {
        String body = mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"custodian@cit.edu","password":"DevPassword1!","portal":"CENTRAL"}
                                """))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        token = body.split("\"token\":\"")[1].split("\"")[0];
    }

    /**
     * One expected forecast, as the frontend computes it.
     *
     * @param itemId         the item
     * @param stock          {@code row.stock}
     * @param brWindow       {@code burnRateWindow}, to 2 decimals
     * @param brSeason       {@code burnRateSeason}, to 2 decimals
     * @param burnRate       {@code burnRate} = max of the two, to 2 decimals
     * @param windowDays     {@code windowDays}
     * @param basis          {@code burnRateBasis}, as the contract's wire token
     * @param daysToDepletion {@code daysLeft} to 1 decimal, or null for no recent use
     * @param triggerDays    {@code triggerDays} = lead + buffer
     * @param status         ALERT_PR_DRAFTED / OK / NO_RECENT_USE from {@code isAlert}/{@code isNoRecentUse}
     * @param contractDemand {@code ceil(BR * triggerDays)} — the API field
     * @param frontendDemand {@code projectedDemand} in reorder.ts, which also subtracts stock
     */
    record Expected(String itemId, int stock, String brWindow, String brSeason, String burnRate,
                    int windowDays, String basis, String daysToDepletion, int triggerDays,
                    String status, int contractDemand, int frontendDemand) { }

    static Stream<Expected> samples() {
        return Stream.of(
                // TNR: stock 2, issues14 3, issues42 8, lastTerm 4, lead 21 + buffer 7 = 28.
                // 3 is not below the low-volume threshold of 3, so w = 14: BR_w = 3/14 = 0.2142...
                // BR_season = 4/28 = 0.1428..., so BR = 0.2142... on the 14-day basis.
                // dtd = 2 / (3/14) = 9.333 -> 9.3 <= 28 -> alert.
                // demand = ceil(3/14 * 28) = 6; reorder.ts subtracts stock: 6 - 2 = 4.
                // This row is the API-CONTRACT §5 worked example.
                new Expected("TNR", 2, "0.21", "0.14", "0.21", 14, "14_DAY",
                        "9.3", 28, "ALERT_PR_DRAFTED", 6, 4),

                // A4: stock 40 (lot-tracked), issues14 22, issues42 55, lastTerm 30, trigger 28.
                // w = 14: BR_w = 22/14 = 1.5714...; BR_season = 30/28 = 1.0714...; BR = 1.5714...
                // dtd = 40 / (22/14) = 25.4545 -> 25.5 <= 28 -> alert.
                // demand = ceil(22/14 * 28) = 44; 44 - 40 = 4.
                new Expected("A4", 40, "1.57", "1.07", "1.57", 14, "14_DAY",
                        "25.5", 28, "ALERT_PR_DRAFTED", 44, 4),

                // CTN: stock 4, issues14 2, issues42 6, lastTerm 3, trigger 28.
                // 2 < 3, so the low-volume window applies: w = 42, BR_w = 6/42 = 0.1428...
                // BR_season = 3/28 = 0.1071..., so the window still wins.
                // dtd = 4 / (6/42) = 28.0, exactly on the trigger, and the rule is <= -> alert.
                // demand = ceil(6/42 * 28) = 4; 4 - 4 = 0.
                new Expected("CTN", 4, "0.14", "0.11", "0.14", 42, "42_DAY_LOW_VOLUME",
                        "28.0", 28, "ALERT_PR_DRAFTED", 4, 0),

                // PLA: stock 12, issues14 4, issues42 9, lastTerm 6, lead 14 + buffer 7 = 21.
                // w = 14: BR_w = 4/14 = 0.2857...; BR_season = 6/21 = 0.2857... — equal, and the
                // basis only flips to seasonal when it is strictly greater, so the basis is 14-day.
                // dtd = 12 / (4/14) = 42.0 > 21 -> OK.
                // demand = ceil(4/14 * 21) = 6, which stock already covers: 6 - 12 -> 0.
                new Expected("PLA", 12, "0.29", "0.29", "0.29", 14, "14_DAY",
                        "42.0", 21, "OK", 6, 0),

                // DRM: stock 3, issues14 1, issues42 3, lastTerm 2, trigger 28.
                // 1 < 3 -> w = 42: BR_w = 3/42 = 0.0714...; BR_season = 2/28 = 0.0714... — equal
                // again, so the low-volume window keeps the basis.
                // dtd = 3 / (3/42) = 42.0 > 28 -> OK. demand = ceil(3/42 * 28) = 2; 2 - 3 -> 0.
                new Expected("DRM", 3, "0.07", "0.07", "0.07", 42, "42_DAY_LOW_VOLUME",
                        "42.0", 28, "OK", 2, 0),

                // THRM: stock 10 (lot-tracked) and no history at all. Both rates are zero, so the
                // basis and status are NO_RECENT_USE, dtd is null and no PR is drafted.
                // w is still 42 because 0 < 3.
                new Expected("THRM", 10, "0.00", "0.00", "0.00", 42, "NO_RECENT_USE",
                        null, 28, "NO_RECENT_USE", 0, 0));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("samples")
    @DisplayName("each sample item's forecast matches the frontend's computed values")
    void forecastMatchesFrontend(Expected e) throws Exception {
        String json = mvc.perform(get("/items/{id}/forecast", e.itemId())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        com.fasterxml.jackson.databind.JsonNode f = MAPPER.readTree(json);

        assertThat(f.get("itemId").asText()).isEqualTo(e.itemId());
        assertThat(f.get("stock").asInt()).as("%s stock", e.itemId()).isEqualTo(e.stock());

        assertDecimal(e.itemId(), "brWindow", f, e.brWindow());
        assertDecimal(e.itemId(), "brSeason", f, e.brSeason());
        assertDecimal(e.itemId(), "burnRate", f, e.burnRate());

        assertThat(f.get("windowDays").asInt()).as("%s windowDays", e.itemId())
                .isEqualTo(e.windowDays());
        assertThat(f.get("basis").asText()).as("%s basis", e.itemId()).isEqualTo(e.basis());
        assertThat(f.get("triggerDays").asInt()).as("%s triggerDays", e.itemId())
                .isEqualTo(e.triggerDays());
        assertThat(f.get("status").asText()).as("%s status", e.itemId()).isEqualTo(e.status());

        if (e.daysToDepletion() == null) {
            assertThat(f.get("daysToDepletion").isNull())
                    .as("%s daysToDepletion is null for no recent use", e.itemId()).isTrue();
        } else {
            assertDecimal(e.itemId(), "daysToDepletion", f, e.daysToDepletion());
        }

        assertThat(f.get("projectedDemand").asInt())
                .as("%s projectedDemand (contract: ceil(BR * triggerDays))", e.itemId())
                .isEqualTo(e.contractDemand());

        // reorder.ts reports the shortfall to order, which is the same figure less what is on hand.
        assertThat(Math.max(0, f.get("projectedDemand").asInt() - f.get("stock").asInt()))
                .as("%s projectedDemand as reorder.ts defines it", e.itemId())
                .isEqualTo(e.frontendDemand());
    }

    /**
     * Reads JSON numbers as BigDecimal rather than double, so a rate of 0.2142857 could never
     * compare equal to the 0.21 the contract asks for.
     */
    private static final com.fasterxml.jackson.databind.ObjectMapper MAPPER =
            new com.fasterxml.jackson.databind.ObjectMapper().enable(
                    com.fasterxml.jackson.databind.DeserializationFeature
                            .USE_BIG_DECIMAL_FOR_FLOATS);

    /** Compares a JSON number by numeric value. */
    private static void assertDecimal(String itemId, String field,
                                      com.fasterxml.jackson.databind.JsonNode node,
                                      String expected) {
        assertThat(node.get(field).decimalValue())
                .as("%s %s", itemId, field)
                .isEqualByComparingTo(new BigDecimal(expected));
    }

    // -------------------------------------------------------------------------
    // The seed itself
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("the seed writes a prior term, so BR_season is a real number and not zero")
    void priorTermExists() {
        List<java.time.LocalDate> starts = jdbc.queryForList(
                "SELECT starts_on FROM terms ORDER BY starts_on", java.time.LocalDate.class);
        assertThat(starts).as("a current term and one before it").hasSizeGreaterThanOrEqualTo(2);

        Integer seasonal = jdbc.queryForObject("""
                SELECT count(*) FROM item_issuances
                 WHERE actor_id = 'seed_demand' AND issued_at < now() - interval '42 days'
                """, Integer.class);
        assertThat(seasonal).as("last-term issuances sit outside the 42-day window")
                .isEqualTo(4 + 30 + 3 + 6 + 2);   // TNR, A4, CTN, PLA, DRM lastTermIssues
    }

    @Test
    @DisplayName("the seeded windows hold exactly the sample's issues14 and issues42 counts")
    void windowCountsMatchTheSample() {
        assertWindow("TNR", 3, 8);
        assertWindow("A4", 22, 55);
        assertWindow("CTN", 2, 6);
        assertWindow("PLA", 4, 9);
        assertWindow("DRM", 1, 3);
        assertWindow("THRM", 0, 0);
    }

    private void assertWindow(String itemId, int issues14, int issues42) {
        assertThat(issuedWithin(itemId, 14)).as("%s issues14", itemId).isEqualTo(issues14);
        assertThat(issuedWithin(itemId, 42)).as("%s issues42", itemId).isEqualTo(issues42);
    }

    private int issuedWithin(String itemId, int days) {
        Integer n = jdbc.queryForObject("""
                SELECT coalesce(sum(quantity), 0) FROM item_issuances
                 WHERE item_id = ? AND issued_at >= now() - (? || ' days')::interval
                """, Integer.class, itemId, days);
        return n == null ? 0 : n;
    }

    @Test
    @DisplayName("re-running the seed step changes nothing")
    void seedStepIsIdempotent() throws Exception {
        int issuancesBefore = countAll("item_issuances");
        int unitsBefore = countAll("units");
        int termsBefore = countAll("terms");

        String before = mvc.perform(get("/items/TNR/forecast")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        loader.run();

        assertThat(countAll("item_issuances")).as("issuances").isEqualTo(issuancesBefore);
        assertThat(countAll("units")).as("units").isEqualTo(unitsBefore);
        assertThat(countAll("terms")).as("terms").isEqualTo(termsBefore);

        String after = mvc.perform(get("/items/TNR/forecast")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(after).isEqualTo(before);
    }

    @Autowired edu.cit.eduasset.config.seed.DemandHistorySeedLoader loader;

    private int countAll(String table) {
        Integer n = jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
        return n == null ? 0 : n;
    }
}
