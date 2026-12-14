package edu.cit.eduasset.auth;

import edu.cit.eduasset.config.EduAssetProperties;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.nio.charset.StandardCharsets;
import java.time.temporal.ChronoUnit;
import java.util.Date;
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

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Integration tests for POST /auth/login and GET /auth/me.
 * Uses the same embedded-Postgres + dev seed as Phase0MigrationTest.
 * Seed password for all users: DevPassword1! (set by eduasset.seed.user-password).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"test", "dev"})
class AuthIntegrationTest {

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
    @Autowired EduAssetProperties props;
    @Autowired JdbcTemplate jdbc;

    private String tokenFor(String email, String portal) throws Exception {
        String body = mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"DevPassword1!\",\"portal\":\"%s\"}"
                                .formatted(email, portal)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return com.jayway.jsonpath.JsonPath.read(body, "$.token");
    }

    // -------------------------------------------------------------------------
    // 1. Login success — CENTRAL_CUSTODIAN
    // -------------------------------------------------------------------------
    @Test
    void loginSuccess_returnTokenAndUser() throws Exception {
        mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {"email":"custodian@cit.edu","password":"DevPassword1!","portal":"CENTRAL"}
                            """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.user.role").value("CENTRAL_CUSTODIAN"))
                .andExpect(jsonPath("$.user.portal").value("CENTRAL"))
                .andExpect(jsonPath("$.user.labId").isEmpty());
    }

    // -------------------------------------------------------------------------
    // 1b. A lab user's login and /auth/me both carry their lab
    // -------------------------------------------------------------------------
    @Test
    void labUserLoginAndMe_carryLabId() throws Exception {
        String body = mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {"email":"lab.assistant@cit.edu","password":"DevPassword1!","portal":"LAB"}
                            """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.portal").value("LAB"))
                .andExpect(jsonPath("$.user.labId").value("WIL-LAB-3"))
                .andReturn().getResponse().getContentAsString();
        String token = com.jayway.jsonpath.JsonPath.read(body, "$.token");

        mvc.perform(get("/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.labId").value("WIL-LAB-3"));
    }

    // -------------------------------------------------------------------------
    // 2. Email not found — same 401 INVALID_CREDENTIALS as a wrong password
    // -------------------------------------------------------------------------
    @Test
    void loginUnknownEmail_returns401SameAsWrongPassword() throws Exception {
        mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {"email":"nobody@cit.edu","password":"DevPassword1!","portal":"CENTRAL"}
                            """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    // -------------------------------------------------------------------------
    // 4. Wrong password
    // -------------------------------------------------------------------------
    @Test
    void loginWrongPassword_returns401() throws Exception {
        mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {"email":"custodian@cit.edu","password":"wrong-password","portal":"CENTRAL"}
                            """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    // -------------------------------------------------------------------------
    // 5. WRONG_PORTAL — lab user trying to log in through the CENTRAL portal
    // -------------------------------------------------------------------------
    @Test
    void loginWrongPortal_returns403() throws Exception {
        mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {"email":"lab.assistant@cit.edu","password":"DevPassword1!","portal":"CENTRAL"}
                            """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("WRONG_PORTAL"));
    }

    // -------------------------------------------------------------------------
    // 6. Expired token — JwtAuthFilter returns null; SecurityConfig rejects with 401
    // -------------------------------------------------------------------------
    @Test
    void expiredToken_returns401OnProtectedEndpoint() throws Exception {
        String secret = props.jwt().secret();
        var key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        Date past = Date.from(new Date().toInstant().minus(1, ChronoUnit.HOURS));
        String expiredToken = Jwts.builder()
                .subject("usr_01")
                .claim("name", "Property Custodian")
                .claim("account", "custodian@cit.edu")
                .claim("role", "CENTRAL_CUSTODIAN")
                .claim("labId", (String) null)
                .issuedAt(Date.from(past.toInstant().minus(8, ChronoUnit.HOURS)))
                .expiration(past)
                .signWith(key)
                .compact();

        mvc.perform(get("/auth/me")
                        .header("Authorization", "Bearer " + expiredToken))
                .andExpect(status().isUnauthorized());
    }

    // -------------------------------------------------------------------------
    // 7. Role refused — LAB_ASSISTANT hitting a CENTRAL_CUSTODIAN-only endpoint
    // -------------------------------------------------------------------------
    @Test
    void labUserAccessesCentralEndpoint_returns403() throws Exception {
        // First, log in as lab assistant to get a valid token
        var result = mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {"email":"lab.assistant@cit.edu","password":"DevPassword1!","portal":"LAB"}
                            """))
                .andExpect(status().isOk())
                .andReturn();

        String body = result.getResponse().getContentAsString();
        // extract token: {"token":"<value>","user":{...}}
        String token = body.split("\"token\":\"")[1].split("\"")[0];

        mvc.perform(get("/auth/admin-check")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    // -------------------------------------------------------------------------
    // 8. Login by user ID — the second approver confirming at the custodian's screen (FR-3.23)
    // -------------------------------------------------------------------------
    @Test
    void loginByUserId_checksThePasswordLikeAnEmailLogin() throws Exception {
        mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                            {"userId":"usr_02","password":"DevPassword1!","portal":"CENTRAL"}
                            """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.user.id").value("usr_02"));

        for (String body : new String[] {
                "{\"userId\":\"usr_02\",\"password\":\"wrong-password\",\"portal\":\"CENTRAL\"}",
                "{\"userId\":\"usr_99\",\"password\":\"DevPassword1!\",\"portal\":\"CENTRAL\"}"}) {
            mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
        }
    }

    @Test
    void loginNeedsExactlyOneOfEmailAndUserId() throws Exception {
        for (String body : new String[] {
                "{\"password\":\"DevPassword1!\",\"portal\":\"CENTRAL\"}",
                "{\"email\":\"custodian@cit.edu\",\"userId\":\"usr_02\",\"password\":\"DevPassword1!\",\"portal\":\"CENTRAL\"}"}) {
            mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("email"));
        }
    }

    // -------------------------------------------------------------------------
    // 9. GET /users?role=SECOND_APPROVER — the approver picker (FR-3.23)
    // -------------------------------------------------------------------------
    @Test
    void secondApprovers_onlyActiveOnes_onlyIdAndName() throws Exception {
        jdbc.update("""
                INSERT INTO users (id, name, email, role, portal, active)
                VALUES ('usr_90', 'Former Staff', 'former.staff@cit.edu', 'SECOND_APPROVER', 'CENTRAL', false)
                """);
        try {
            mvc.perform(get("/users").param("role", "SECOND_APPROVER")
                            .header("Authorization", "Bearer " + tokenFor("custodian@cit.edu", "CENTRAL")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(1))
                    .andExpect(jsonPath("$[0].length()").value(2))
                    .andExpect(jsonPath("$[0].id").value("usr_02"))
                    .andExpect(jsonPath("$[0].name").value("Inventory Staff A"))
                    .andExpect(content().string(not(containsString("@"))));
        } finally {
            jdbc.update("DELETE FROM users WHERE id = 'usr_90'");
        }
    }

    @Test
    void secondApprovers_custodianOnly() throws Exception {
        for (String token : new String[] {
                tokenFor("lab.assistant@cit.edu", "LAB"),
                tokenFor("lab.manager@cit.edu", "LAB"),
                tokenFor("inventory.staff@cit.edu", "CENTRAL")}) {
            mvc.perform(get("/users").param("role", "SECOND_APPROVER")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isForbidden());
        }
    }
}
