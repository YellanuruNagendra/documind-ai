package com.documind.auth;

import java.util.List;
import java.util.UUID;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import static org.assertj.core.api.Assertions.*;

class DemoReadOnlyInterceptorTest {
    private final DemoReadOnlyInterceptor interceptor=new DemoReadOnlyInterceptor(new ObjectMapper());
    @AfterEach void clearContext(){SecurityContextHolder.clearContext();}
    private void authenticate(boolean demo) {
        Jwt.Builder builder=Jwt.withTokenValue("token").header("alg","none").subject(UUID.randomUUID().toString());
        if (demo) builder.claim("demo",true);
        AbstractAuthenticationToken authentication=new JwtAuthenticationToken(builder.build(),List.of());
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }
    private boolean allowed(String method,String path) throws Exception {
        var request=new MockHttpServletRequest(method,path);request.setServletPath(path);
        return interceptor.preHandle(request,new MockHttpServletResponse(),new Object());
    }
    @Test void demoSessionCannotMutateWorkspaceContent() throws Exception {
        authenticate(true);
        assertThat(allowed("POST","/api/collections")).isFalse();
        assertThat(allowed("POST","/api/collections/"+UUID.randomUUID()+"/documents")).isFalse();
        assertThat(allowed("POST","/api/collections/"+UUID.randomUUID()+"/chats")).isFalse();
        assertThat(allowed("POST","/api/messages/"+UUID.randomUUID()+"/feedback")).isFalse();
        assertThat(allowed("PATCH","/api/auth/me")).isFalse();
        assertThat(allowed("DELETE","/api/collections/"+UUID.randomUUID())).isFalse();
    }
    @Test void demoBlockExplainsReadOnlyBoundary() throws Exception {
        authenticate(true);
        var request=new MockHttpServletRequest("POST","/api/collections");request.setServletPath("/api/collections");
        var response=new MockHttpServletResponse();
        assertThat(interceptor.preHandle(request,response,new Object())).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("DEMO_READONLY","read-only");
    }
    @Test void demoSessionMayReadAndAskStatelessQuestions() throws Exception {
        authenticate(true);
        assertThat(allowed("GET","/api/collections")).isTrue();
        assertThat(allowed("GET","/api/documents/"+UUID.randomUUID()+"/pages/1/image")).isTrue();
        assertThat(allowed("POST","/api/collections/"+UUID.randomUUID()+"/questions")).isTrue();
        assertThat(allowed("POST","/api/collections/"+UUID.randomUUID()+"/search")).isTrue();
        assertThat(allowed("POST","/api/auth/logout")).isTrue();
        assertThat(allowed("POST","/api/auth/refresh")).isTrue();
    }
    @Test void regularAndUnauthenticatedRequestsAreUnaffected() throws Exception {
        authenticate(false);
        assertThat(allowed("POST","/api/collections")).isTrue();
        SecurityContextHolder.clearContext();
        assertThat(allowed("POST","/api/collections")).isTrue();
    }
}
