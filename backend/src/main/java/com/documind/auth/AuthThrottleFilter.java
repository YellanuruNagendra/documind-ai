package com.documind.auth;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import com.documind.common.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.dao.DataAccessException;
import org.springframework.web.filter.OncePerRequestFilter;

/** Runs after CSRF and before authentication work; forwarded client-address headers are never trusted. */
public class AuthThrottleFilter extends OncePerRequestFilter {
    private static final Set<String> PATHS=Set.of("/api/auth/login","/api/auth/register","/api/auth/refresh","/api/auth/logout","/api/auth/demo-login");
    private final AuthThrottle throttle;private final ObjectMapper json;
    public AuthThrottleFilter(AuthThrottle throttle,ObjectMapper json){this.throttle=throttle;this.json=json;}
    @Override protected boolean shouldNotFilter(HttpServletRequest request){return !request.getMethod().equals("POST") || !PATHS.contains(com.documind.common.RequestPaths.routed(request));}
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain) throws IOException,ServletException {
        request.setAttribute(org.springframework.web.servlet.HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE,com.documind.common.RequestPaths.routed(request));
        AuthThrottle.Permit permit;
        try {permit=throttle.enter(request.getRemoteAddr(),com.documind.common.RequestPaths.routed(request).substring("/api/auth/".length()));}
        catch(ApiException exception){response.setStatus(429);response.setHeader("Retry-After","60");response.setContentType("application/json");json.writeValue(response.getOutputStream(),Map.of("code",exception.code(),"message",exception.getMessage()));return;}
        catch(DataAccessException exception){response.setStatus(503);response.setContentType("application/json");json.writeValue(response.getOutputStream(),Map.of("code","SERVICE_UNAVAILABLE","message","A required service is unavailable."));return;}
        try(permit){chain.doFilter(request,response);}
    }
}
