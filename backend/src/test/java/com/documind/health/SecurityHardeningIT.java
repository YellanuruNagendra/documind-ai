package com.documind.health;

import java.util.*;
import java.util.concurrent.*;
import javax.crypto.SecretKey;
import com.documind.auth.*;
import com.documind.common.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.*;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.utility.DockerImageName;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"documind.auth.jwt-secret=test-only-hardening-secret-at-least-32-bytes","documind.ingestion.enabled=false",
        "documind.public-origin=https://trusted.example","documind.auth.account-per-minute=3","documind.auth.register-per-minute=3","documind.auth.peer-per-minute=6",
        "documind.documents.storage-path=${java.io.tmpdir}/documind-hardening-tests"})
@AutoConfigureMockMvc @Testcontainers
class SecurityHardeningIT {
    @Container static final PostgreSQLContainer<?> DB=new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:0.8.1-pg16").asCompatibleSubstituteFor("postgres"));
    @DynamicPropertySource static void properties(DynamicPropertyRegistry r){r.add("spring.datasource.url",DB::getJdbcUrl);r.add("spring.datasource.username",DB::getUsername);r.add("spring.datasource.password",DB::getPassword);}
    @Autowired MockMvc mvc;@Autowired JdbcTemplate jdbc;@Autowired ObjectMapper json;@Autowired AuthThrottle throttle;@Autowired AuthService auth;@Autowired AuthMaintenance maintenance;@Autowired SecretKey key;
    @MockitoSpyBean PasswordEncoder passwords;@MockitoSpyBean HealthService health;
    static final String PASSWORD="test-only-private-password";
    @BeforeEach void clear(){jdbc.update("DELETE FROM auth_rate_buckets");jdbc.update("DELETE FROM app_users");clearInvocations(passwords);}
    @AfterEach void resetSpies(){reset(health);}
    ResultActions login(String email,String peer) throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf()).with(r->{r.setRemoteAddr(peer);return r;}).contentType("application/json")
                .content(json.writeValueAsString(Map.of("email",email,"password",PASSWORD))));
    }
    @Test void accountLimitRunsBeforePasswordCheckAcrossDifferentPeers() throws Exception {
        String email="unknown@example.test";
        for(int i=0;i<3;i++)login(email,"192.0.2."+(i+1)).andExpect(status().isUnauthorized());
        login(email,"192.0.2.4").andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After","60"));
        verify(passwords,times(3)).matches(eq(PASSWORD),anyString());
    }
    @Test void registrationBudgetCannotBeBypassedWithForwardedHeaders() throws Exception {
        for(int i=0;i<4;i++) {
            var result=mvc.perform(post("/api/auth/register").with(csrf()).header("X-Forwarded-For","198.51.100."+i)
                    .header("Forwarded","for=198.51.100."+i).contentType("application/json")
                    .content(json.writeValueAsString(Map.of("email","fixture"+i+"@example.test","password",PASSWORD,"displayName","Fixture"))));
            if(i<3)result.andExpect(status().isCreated());else result.andExpect(status().isTooManyRequests());
        }
        verify(passwords,times(3)).encode(PASSWORD);
    }
    @Test void sharedAtomicBudgetDoesNotOvershootUnderConcurrency() throws Exception {
        try(var executor=Executors.newFixedThreadPool(8)) {
            var start=new CountDownLatch(1);List<Future<Boolean>> futures=new ArrayList<>();
            for(int i=0;i<8;i++)futures.add(executor.submit(()->{start.await();try{throttle.login("concurrent@example.test");return true;}catch(ApiException e){assertThat(e.status().value()).isEqualTo(429);return false;}}));
            start.countDown();int accepted=0;for(var future:futures)if(future.get(10,TimeUnit.SECONDS))accepted++;
            assertThat(accepted).isEqualTo(3);assertThat(jdbc.queryForObject("SELECT max(attempts) FROM auth_rate_buckets",Integer.class)).isEqualTo(3);
        }
    }
    @Test void countersArePrivatePersistAcrossInstancesAndExpire() {
        String email="private-identity@example.test";for(int i=0;i<3;i++)throttle.login(email);
        var other=new AuthThrottle(jdbc,key,6,3,3,4);
        assertThatThrownBy(()->other.login(email)).isInstanceOf(ApiException.class);
        var hashes=jdbc.queryForList("SELECT key_hash FROM auth_rate_buckets",String.class);
        assertThat(hashes).allMatch(value->value.matches("[a-f0-9]{64}") && !value.contains(email));
        jdbc.update("UPDATE auth_rate_buckets SET window_start=now()-interval '2 minutes'");other.login(email);
        assertThat(jdbc.queryForObject("SELECT attempts FROM auth_rate_buckets",Integer.class)).isEqualTo(1);
    }
    @Test void authConcurrencyIsBoundedAndPermitsReleaseExactlyOnce() {
        List<AuthThrottle.Permit> permits=new ArrayList<>();
        try {
            for(int i=0;i<4;i++)permits.add(throttle.enter("peer-"+i,"login"));
            assertThatThrownBy(()->throttle.enter("overflow","login")).isInstanceOf(ApiException.class);
            permits.getFirst().close();permits.getFirst().close();
            try(var restored=throttle.enter("replacement","login")) {
                assertThatThrownBy(()->throttle.enter("still-full","login")).isInstanceOf(ApiException.class);
            }
        }finally{permits.forEach(AuthThrottle.Permit::close);}
    }
    @Test void retentionPreservesLiveConsumedTokensAndReplayRevocation() {
        var tokens=auth.register(new AuthDtos.Register("retention@example.test",PASSWORD,"Fixture"));
        UUID active=jdbc.queryForObject("SELECT id FROM auth_sessions WHERE user_id=?",UUID.class,tokens.response().user().id());
        jdbc.update("UPDATE refresh_tokens SET consumed=true WHERE session_id=?",active);
        UUID expired=UUID.randomUUID();jdbc.update("INSERT INTO auth_sessions(id,user_id,expires_at) VALUES (?,?,now()-interval '2 days')",expired,tokens.response().user().id());
        jdbc.update("INSERT INTO refresh_tokens(token_hash,session_id) VALUES (?,?)","e".repeat(64),expired);
        jdbc.update("INSERT INTO auth_rate_buckets(key_hash,window_start,attempts) VALUES (?,now()-interval '3 minutes',1)","a".repeat(64));
        maintenance.cleanup();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM auth_sessions WHERE id=?",Integer.class,expired)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE session_id=? AND consumed",Integer.class,active)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM auth_rate_buckets",Integer.class)).isZero();
        assertThatThrownBy(()->auth.refresh(tokens.refreshToken())).isInstanceOf(ApiException.class);
        assertThat(jdbc.queryForObject("SELECT revoked FROM auth_sessions WHERE id=?",Boolean.class,active)).isTrue();
    }
    @Test void strictJsonRejectsDuplicatesTrailingTokensCoercionAndOversizedBodies() throws Exception {
        String normal="{\"email\":\"json@example.test\",\"password\":\""+PASSWORD+"\",\"displayName\":\"Fixture\"}";
        for(String raw:List.of(normal+"{}",normal.replace("\"Fixture\"","123"),normal.replace("\"displayName\":\"Fixture\"","\"displayName\":\"A\",\"displayName\":\"B\""),"[".repeat(40)+"0"+"]".repeat(40))) {
            mvc.perform(post("/api/auth/register").with(csrf()).with(r->{r.setRemoteAddr(UUID.randomUUID().toString());return r;}).contentType("application/json").content(raw)).andExpect(status().isBadRequest());
        }
        mvc.perform(post("/api/auth/register").with(csrf()).contentType("application/json").content("x".repeat(65537)))
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("REQUEST_TOO_LARGE"));
        verify(passwords,never()).encode(anyString());
    }
    @Test void safeHeadersCorsAndUnexpectedErrorsDoNotDiscloseSecrets() throws Exception {
        String secret="private-provider-key-and-document-text";
        var logger=(ch.qos.logback.classic.Logger)org.slf4j.LoggerFactory.getLogger(com.documind.common.RequestSafetyFilter.class);
        var handler=(ch.qos.logback.classic.Logger)org.slf4j.LoggerFactory.getLogger(com.documind.common.ApiExceptionHandler.class);
        var appender=new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();appender.start();logger.addAppender(appender);handler.addAppender(appender);
        try {
            doThrow(new NullPointerException(secret)).when(health).check();
            var result=mvc.perform(get("/api/health").queryParam("api_key",secret).header("X-Request-ID",secret))
                    .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                    .andExpect(header().string("X-Frame-Options","DENY")).andExpect(header().string("Referrer-Policy","no-referrer"))
                    .andExpect(header().exists("Content-Security-Policy")).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(secret)))).andReturn();
            assertThat(UUID.fromString(result.getResponse().getHeader("X-Request-ID"))).isNotNull();
            assertThat(appender.list).anyMatch(event->event.getFormattedMessage().contains("route=/api/health status=500"));
            assertThat(appender.list).allMatch(event->!event.getFormattedMessage().contains(secret));
            assertThat(org.slf4j.MDC.get("requestId")).isNull();
        }finally{logger.detachAppender(appender);handler.detachAppender(appender);appender.stop();}
        mvc.perform(get("/api/auth/csrf").header("Origin","https://hostile.example"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN")).andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }
    @Test void configuredHttpsOriginWorksAcrossTheInternalHttpHopWithoutTrustingForwardedHeaders() throws Exception {
        mvc.perform(get("/api/auth/csrf").header("Origin","https://trusted.example").header("X-Forwarded-Proto","https"))
                .andExpect(status().isOk()).andExpect(header().string("Access-Control-Allow-Origin","https://trusted.example"))
                .andExpect(header().string("Access-Control-Allow-Credentials","true"));
        mvc.perform(get("/api/auth/csrf").header("Origin","https://forged.example").header("X-Forwarded-Host","trusted.example"))
                .andExpect(status().isForbidden()).andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }
    @Test void methodAndMediaTypeErrorsRemainSafeAndConsistent() throws Exception {
        var token=auth.register(new AuthDtos.Register("methods@example.test",PASSWORD,"Fixture")).response().accessToken();
        mvc.perform(put("/api/collections").header("Authorization","Bearer "+token).contentType("application/json").content("{}"))
                .andExpect(status().isMethodNotAllowed()).andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
        mvc.perform(post("/api/collections").header("Authorization","Bearer "+token).contentType("application/xml").content("<secret/>"))
                .andExpect(status().isUnsupportedMediaType()).andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
    }
}
