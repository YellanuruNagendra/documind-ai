package com.documind.auth;

import com.documind.common.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AuthThrottleFilterTest {
    @Test void decodedRegistrationAliasUsesTheSameAuthBudget() throws Exception {
        var throttle=mock(AuthThrottle.class);
        when(throttle.enter("127.0.0.1","register")).thenThrow(new ApiException(HttpStatus.TOO_MANY_REQUESTS,"AUTH_LIMIT","Retry later."));
        var request=new MockHttpServletRequest("POST","/api/auth/%72egister");request.setServletPath("/api/auth/register");request.setRemoteAddr("127.0.0.1");
        var response=new MockHttpServletResponse();var chain=new MockFilterChain();new AuthThrottleFilter(throttle,new ObjectMapper()).doFilter(request,response,chain);
        assertThat(response.getStatus()).isEqualTo(429);assertThat(chain.getRequest()).isNull();verify(throttle).enter("127.0.0.1","register");
    }
}
