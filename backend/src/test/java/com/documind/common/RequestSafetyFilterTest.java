package com.documind.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequestWrapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.*;
import static org.assertj.core.api.Assertions.*;

class RequestSafetyFilterTest {
    @Test void unknownContentLengthCannotBypassBodyLimit() throws Exception {
        var request=new MockHttpServletRequest("POST","/api/auth/login");request.setContentType("application/json");request.setContent(new byte[65537]);
        var chunked=new HttpServletRequestWrapper(request){@Override public long getContentLengthLong(){return -1;}@Override public int getContentLength(){return -1;}};
        var response=new MockHttpServletResponse();var chain=new MockFilterChain();
        new RequestSafetyFilter(new ObjectMapper()).doFilter(chunked,response,chain);
        assertThat(response.getStatus()).isEqualTo(413);assertThat(chain.getRequest()).isNull();assertThat(response.getHeader("X-Request-ID")).isNotBlank();
    }
    @Test void oversizedKnownLengthIsRejectedWithoutReadingTheBody() throws Exception {
        var request=new MockHttpServletRequest("POST","/api/auth/login");request.setContent(new byte[65537]);
        var response=new MockHttpServletResponse();new RequestSafetyFilter(new ObjectMapper()).doFilter(request,response,new MockFilterChain());
        assertThat(response.getStatus()).isEqualTo(413);assertThat(request.getInputStream().read()).isEqualTo(0);
    }
    @Test void decodedServletPathCannotBypassTheBodyLimit() throws Exception {
        var request=new MockHttpServletRequest("POST","/%61pi/auth/login");request.setServletPath("/api/auth/login");request.setContent(new byte[65537]);
        var response=new MockHttpServletResponse();var chain=new MockFilterChain();
        new RequestSafetyFilter(new ObjectMapper()).doFilter(request,response,chain);
        assertThat(response.getStatus()).isEqualTo(413);assertThat(chain.getRequest()).isNull();
    }
    @Test void securityFilterInfrastructureFailuresAreSanitized() throws Exception {
        var request=new MockHttpServletRequest("GET","/api/collections");var response=new MockHttpServletResponse();
        new RequestSafetyFilter(new ObjectMapper()).doFilter(request,response,(req,res)->{throw new org.springframework.dao.DataAccessResourceFailureException("secret-connection-string");});
        assertThat(response.getStatus()).isEqualTo(503);assertThat(response.getContentAsString()).doesNotContain("secret");
    }
}
