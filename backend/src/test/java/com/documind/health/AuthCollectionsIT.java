package com.documind.health;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.documind.auth.AuthService;
import com.documind.common.ApiException;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.*;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"documind.auth.jwt-secret=test-only-signing-secret-at-least-32-bytes","documind.auth.cookie-secure=false","documind.auth.register-per-minute=200","documind.ingestion.enabled=false","documind.demo.email=demo@documind.demo","documind.documents.storage-path=${java.io.tmpdir}/documind-baseline-tests"})
@AutoConfigureMockMvc
@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class AuthCollectionsIT {
    @Container static final PostgreSQLContainer<?> DB = new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:0.8.1-pg16").asCompatibleSubstituteFor("postgres"));
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DB::getJdbcUrl);
        registry.add("spring.datasource.username", DB::getUsername);
        registry.add("spring.datasource.password", DB::getPassword);
    }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtEncoder encoder;
    @Autowired JwtDecoder decoder;
    @Autowired AuthService auth;
    record Account(String email,String access,Cookie refresh,JsonNode user) {}
    Account register() throws Exception {
        String email=UUID.randomUUID()+"@example.com";
        MvcResult result=mvc.perform(post("/api/auth/register").with(csrf()).contentType("application/json")
                .content(json.writeValueAsString(Map.of("email",email,"password","a-long-private-password","displayName","Test Person"))))
                .andExpect(status().isCreated()).andReturn();
        JsonNode body=json.readTree(result.getResponse().getContentAsString());
        return new Account(email,body.get("accessToken").asText(),cookie(result),body.get("user"));
    }
    Account registerWithEmail(String email) throws Exception {
        MvcResult result=mvc.perform(post("/api/auth/register").with(csrf()).contentType("application/json")
                .content(json.writeValueAsString(Map.of("email",email,"password","a-long-private-password","displayName","Demo Person"))))
                .andExpect(status().isCreated()).andReturn();
        JsonNode body=json.readTree(result.getResponse().getContentAsString());
        return new Account(email,body.get("accessToken").asText(),cookie(result),body.get("user"));
    }
    Cookie cookie(MvcResult result) {
        String value=result.getResponse().getHeaders("Set-Cookie").stream().filter(header->header.startsWith("documind_refresh=")).findFirst().orElseThrow();
        return new Cookie("documind_refresh",value.substring("documind_refresh=".length()).split(";",2)[0]);
    }
    String create(Account account,String name) throws Exception {
        MvcResult result=mvc.perform(post("/api/collections").with(csrf()).header("Authorization","Bearer "+account.access())
                .contentType("application/json").content(json.writeValueAsString(Map.of("name",name,"description","Private notes"))))
                .andExpect(status().isCreated()).andReturn();
        return json.readTree(result.getResponse().getContentAsString()).get("id").asText();
    }
    @Test void registrationHashesPasswordAndLoginNormalizesEmail() throws Exception {
        Account account=register();
        String hash=jdbc.queryForObject("SELECT password_hash FROM app_users WHERE email=?",String.class,account.email());
        assertThat(hash).startsWith("$2").doesNotContain("private-password");
        mvc.perform(post("/api/auth/login").with(csrf()).contentType("application/json").content(json.writeValueAsString(
                Map.of("email","  "+account.email().toUpperCase(Locale.ROOT)+"  ","password","a-long-private-password"))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.user.email").value(account.email()))
                .andExpect(jsonPath("$.refreshToken").doesNotExist()).andExpect(jsonPath("$.user.passwordHash").doesNotExist());
        mvc.perform(post("/api/auth/login").with(csrf()).contentType("application/json").content(json.writeValueAsString(
                Map.of("email",account.email(),"password","incorrect-password")))).andExpect(status().isUnauthorized());
    }
    @Test void validatesRegistrationDuplicateAndUnknownOwnerFields() throws Exception {
        Account account=register();
        mvc.perform(post("/api/auth/register").with(csrf()).contentType("application/json").content(json.writeValueAsString(
                Map.of("email",account.email(),"password","a-long-private-password","displayName","Duplicate"))))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/auth/register").with(csrf()).contentType("application/json").content("{\"email\":\"bad\",\"password\":\"short\",\"displayName\":\" \"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/collections").with(csrf()).header("Authorization","Bearer "+account.access()).contentType("application/json")
                .content("{\"name\":\"Injected owner\",\"ownerUserId\":\""+UUID.randomUUID()+"\"}"))
                .andExpect(status().isBadRequest());
    }
    @Test void collectionLifecycleAndPagingStayPrivate() throws Exception {
        Account owner=register(), other=register(); String id=create(owner,"Research");
        mvc.perform(get("/api/collections").header("Authorization","Bearer "+other.access())).andExpect(jsonPath("$.total").value(0));
        mvc.perform(get("/api/collections?page=0&size=1").header("Authorization","Bearer "+owner.access()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(id)).andExpect(jsonPath("$.total").value(1));
        mvc.perform(patch("/api/collections/"+id).with(csrf()).header("Authorization","Bearer "+owner.access())
                .contentType("application/json").content("{\"name\":\"Renamed\",\"description\":\"Updated\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Renamed"));
        mvc.perform(delete("/api/collections/"+id).with(csrf()).header("Authorization","Bearer "+owner.access())).andExpect(status().isNoContent());
        mvc.perform(get("/api/collections/"+id).header("Authorization","Bearer "+owner.access())).andExpect(status().isNotFound());
    }
    @Test void guessedCollectionIdsCannotBeReadChangedOrDeleted() throws Exception {
        Account owner=register(),other=register(); String id=create(owner,"Private");
        mvc.perform(get("/api/collections/"+id).header("Authorization","Bearer "+other.access())).andExpect(status().isNotFound());
        mvc.perform(patch("/api/collections/"+id).with(csrf()).header("Authorization","Bearer "+other.access())
                .contentType("application/json").content("{\"name\":\"Stolen\"}")).andExpect(status().isNotFound());
        mvc.perform(delete("/api/collections/"+id).with(csrf()).header("Authorization","Bearer "+other.access())).andExpect(status().isNotFound());
        mvc.perform(get("/api/collections/"+id).header("Authorization","Bearer "+owner.access())).andExpect(jsonPath("$.name").value("Private"));
    }
    @Test void invalidCollectionInputsAndAnonymousRequestsFail() throws Exception {
        Account account=register();
        mvc.perform(get("/api/collections")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/collections?page=-1&size=101").header("Authorization","Bearer "+account.access())).andExpect(status().isBadRequest());
        mvc.perform(get("/api/collections/not-a-uuid").header("Authorization","Bearer "+account.access())).andExpect(status().isBadRequest());
        mvc.perform(post("/api/collections").with(csrf()).header("Authorization","Bearer "+account.access()).contentType("application/json").content("{\"name\":\" \"}"))
                .andExpect(status().isBadRequest());
    }
    private static String refreshTokenHash(String rawToken) throws NoSuchAlgorithmException {
        // Match AuthService.hash: SHA-256 of UTF-8 bytes, formatted as lowercase hex.
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(rawToken.getBytes(StandardCharsets.UTF_8)));
    }

    private int validRefreshTokenCount(String tokenHash) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM refresh_tokens token
                JOIN auth_sessions session ON session.id = token.session_id
                WHERE token.token_hash = ? AND NOT token.consumed
                  AND NOT session.revoked AND session.expires_at > now()
                """, Integer.class, tokenHash);
    }

    @Test void refreshRotatesAndReplayRevokesWholeSession() throws Exception {
        Account account = register();
        String originalHash = refreshTokenHash(account.refresh().getValue());
        assertThat(validRefreshTokenCount(originalHash)).as("Original token is initially valid").isEqualTo(1);

        MvcResult refreshed = mvc.perform(post("/api/auth/refresh").with(csrf()).cookie(account.refresh()))
                .andExpect(status().isOk()).andReturn();
        Cookie rotated = cookie(refreshed);
        assertThat(rotated.getValue()).isNotEqualTo(account.refresh().getValue());
        String rotatedHash = refreshTokenHash(rotated.getValue());
        String access = json.readTree(refreshed.getResponse().getContentAsString()).get("accessToken").asText();
        UUID sessionId = UUID.fromString(decoder.decode(access).getClaimAsString("sid"));

        // Prove that the correct hashed row exists and belongs to this session before replay.
        assertThat(jdbc.queryForObject("SELECT session_id FROM refresh_tokens WHERE token_hash = ?",
                UUID.class, rotatedHash)).isEqualTo(sessionId);
        assertThat(jdbc.queryForObject("SELECT session_id FROM refresh_tokens WHERE token_hash = ?",
                UUID.class, originalHash)).isEqualTo(sessionId);
        assertThat(jdbc.queryForObject("SELECT consumed FROM refresh_tokens WHERE token_hash = ?",
                Boolean.class, originalHash)).isTrue();
        assertThat(jdbc.queryForObject("SELECT consumed FROM refresh_tokens WHERE token_hash = ?",
                Boolean.class, rotatedHash)).isFalse();
        assertThat(validRefreshTokenCount(originalHash)).as("Rotation consumes the original token").isZero();
        assertThat(validRefreshTokenCount(rotatedHash)).as("Rotated token is valid before replay").isEqualTo(1);
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + access))
                .andExpect(status().isOk());

        // Reusing the consumed original must fail and commit revocation of its entire session.
        mvc.perform(post("/api/auth/refresh").with(csrf()).cookie(account.refresh()))
                .andExpect(status().isUnauthorized());
        assertThat(validRefreshTokenCount(rotatedHash))
                .as("Replay must leave no valid rotated token in the database").isZero();
        assertThat(jdbc.queryForObject("SELECT revoked FROM auth_sessions WHERE id = ?",
                Boolean.class, sessionId)).as("Replay revocation must be committed").isTrue();
        assertThat(validRefreshTokenCount(originalHash)).isZero();

        // Rows are retained for replay detection; revocation is on their parent session, not deletion.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE session_id = ?",
                Integer.class, sessionId)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT consumed FROM refresh_tokens WHERE token_hash = ?",
                Boolean.class, originalHash)).isTrue();
        assertThat(jdbc.queryForObject("SELECT consumed FROM refresh_tokens WHERE token_hash = ?",
                Boolean.class, rotatedHash)).isFalse();
        mvc.perform(post("/api/auth/refresh").with(csrf()).cookie(rotated))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + access))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + account.access()))
                .andExpect(status().isUnauthorized());
    }
    @Test void logoutClearsCookieAndRevokesAccessAndRefresh() throws Exception {
        Account account=register();
        mvc.perform(post("/api/auth/logout").with(csrf()).cookie(account.refresh())).andExpect(status().isNoContent())
                .andExpect(header().string("Set-Cookie",org.hamcrest.Matchers.containsString("Max-Age=0")));
        mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+account.access())).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/refresh").with(csrf()).cookie(account.refresh())).andExpect(status().isUnauthorized());
    }
    @Test void csrfAndRefreshCookieFlagsAreEnforced() throws Exception {
        mvc.perform(post("/api/auth/login").contentType("application/json").content("{}")).andExpect(status().isForbidden());
        Account account=register();
        MvcResult result=mvc.perform(post("/api/auth/refresh").with(csrf()).cookie(account.refresh())).andExpect(status().isOk()).andReturn();
        assertThat(result.getResponse().getHeader("Set-Cookie")).contains("HttpOnly","SameSite=Strict","Path=/api/auth");
        mvc.perform(get("/api/auth/csrf")).andExpect(status().isOk()).andExpect(jsonPath("$.token").isNotEmpty());
    }
    @Test void expiredTamperedAndRevokedTokensAreRejected() throws Exception {
        Account account=register(); Jwt original=decoder.decode(account.access());
        String expired=encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),JwtClaimsSet.builder()
                .issuer("documind").subject(original.getSubject()).audience(List.of("documind-api")).claim("sid",original.getClaimAsString("sid"))
                .issuedAt(Instant.now().minusSeconds(600)).expiresAt(Instant.now().minusSeconds(120)).build())).getTokenValue();
        mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+expired)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").header("Authorization","Bearer broken."+account.access())).andExpect(status().isUnauthorized());
        jdbc.update("UPDATE auth_sessions SET expires_at=now()-interval '1 second' WHERE id=?",UUID.fromString(original.getClaimAsString("sid")));
        mvc.perform(post("/api/auth/refresh").with(csrf()).cookie(account.refresh())).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+account.access())).andExpect(status().isUnauthorized());
    }
    @Test void profileUpdateCannotModifyAnotherUser() throws Exception {
        Account first=register(),second=register();
        mvc.perform(patch("/api/auth/me").with(csrf()).header("Authorization","Bearer "+first.access()).contentType("application/json")
                .content("{\"displayName\":\"New Name\"}")).andExpect(status().isOk()).andExpect(jsonPath("$.displayName").value("New Name"));
        mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+second.access())).andExpect(jsonPath("$.displayName").value("Test Person"));
    }
    @Test void concurrentRefreshCannotCreateTwoValidTokenBranches() throws Exception {
        Account account=register();
        try(var executor=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var tasks=List.<java.util.concurrent.Callable<Boolean>>of(
                    ()->{try {auth.refresh(account.refresh().getValue());return true;}catch(ApiException e){return false;}},
                    ()->{try {auth.refresh(account.refresh().getValue());return true;}catch(ApiException e){return false;}});
            var results=executor.invokeAll(tasks);
            assertThat(results.get(0).get() ^ results.get(1).get()).isTrue();
        }
        mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+account.access())).andExpect(status().isUnauthorized());
    }
    @Test @Order(1) void demoLoginUnavailableBeforeDemoUserSeeded() throws Exception {
        mvc.perform(post("/api/auth/demo-login").with(csrf()))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("DEMO_UNAVAILABLE"));
    }
    @Test @Order(2) void demoLoginIssuesReadOnlySession() throws Exception {
        Account seeded=registerWithEmail("demo@documind.demo");
        // The operator's ordinary password session carries no demo claim (the seed script uses it).
        assertThat(Boolean.TRUE.equals(decoder.decode(seeded.access()).getClaim("demo"))).isFalse();
        MvcResult result=mvc.perform(post("/api/auth/demo-login").with(csrf())).andExpect(status().isOk()).andReturn();
        JsonNode body=json.readTree(result.getResponse().getContentAsString());
        String demoAccess=body.get("accessToken").asText();
        assertThat(body.get("user").get("id").asText()).isEqualTo(seeded.user().get("id").asText());
        assertThat(Boolean.TRUE.equals(decoder.decode(demoAccess).getClaim("demo"))).isTrue();
        MvcResult refreshed=mvc.perform(post("/api/auth/refresh").with(csrf()).cookie(cookie(result))).andExpect(status().isOk()).andReturn();
        assertThat(Boolean.TRUE.equals(decoder.decode(json.readTree(refreshed.getResponse().getContentAsString()).get("accessToken").asText()).getClaim("demo"))).isTrue();
        mvc.perform(get("/api/collections").header("Authorization","Bearer "+demoAccess)).andExpect(status().isOk());
        mvc.perform(post("/api/collections").with(csrf()).header("Authorization","Bearer "+demoAccess)
                .contentType("application/json").content("{\"name\":\"Must Not Create\"}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("DEMO_READONLY"));
        // Stateless questions pass the read-only boundary and reach normal collection handling (404 here).
        mvc.perform(post("/api/collections/"+UUID.randomUUID()+"/questions").with(csrf()).header("Authorization","Bearer "+demoAccess)
                .contentType("application/json").content("{\"question\":\"Anything?\"}"))
                .andExpect(status().isNotFound());
    }
}
