package com.documind.health;

import com.documind.config.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(HealthController.class)
@Import(SecurityConfig.class)
class HealthControllerTest {
    @MockitoBean org.springframework.security.oauth2.jwt.JwtDecoder jwtDecoder;
    @MockitoBean com.documind.auth.AuthThrottle throttle;
    @Autowired MockMvc mvc;
    @MockitoBean HealthService service;

    @Test void exposesOnlySafeReadinessFields() throws Exception {
        when(service.check()).thenReturn(new HealthResponse("UP", "UP", "UP"));
        mvc.perform(get("/api/health")).andExpect(status().isOk())
                .andExpect(content().json("{\"status\":\"UP\",\"database\":\"UP\",\"vectorExtension\":\"UP\"}", true));
    }

    @Test void deniesOtherEndpoints() throws Exception {
        mvc.perform(get("/api/collections")).andExpect(status().isUnauthorized());
    }

    @Test void databaseFailureDoesNotLeakDetails() throws Exception {
        when(service.check()).thenThrow(new DataAccessResourceFailureException("secret database URL"));
        mvc.perform(get("/api/health")).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("secret"))));
    }
}
