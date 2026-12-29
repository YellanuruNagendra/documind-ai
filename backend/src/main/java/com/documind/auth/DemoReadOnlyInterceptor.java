package com.documind.auth;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import com.documind.common.RequestPaths;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/** Enforces the seeded demo account's read-only boundary on the server, independent of UI hiding.
    Demo sessions may browse and run stateless questions/search (no stored content), but every other
    mutation — collections, documents, chats, feedback, profile — is rejected. */
@Component
public class DemoReadOnlyInterceptor implements HandlerInterceptor {
    private static final Set<String> SAFE_METHODS=Set.of("GET","HEAD","OPTIONS");
    private static final Pattern STATELESS_POST=Pattern.compile("^/api/collections/[^/]+/(questions|search)$");
    private final ObjectMapper json;
    public DemoReadOnlyInterceptor(ObjectMapper json){this.json=json;}
    @Override public boolean preHandle(HttpServletRequest request,HttpServletResponse response,Object handler) throws IOException {
        if (SAFE_METHODS.contains(request.getMethod()))return true;
        var authentication=SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication!=null && authentication.getPrincipal() instanceof Jwt jwt) || !Boolean.TRUE.equals(jwt.getClaim("demo")))return true;
        String path=RequestPaths.routed(request);
        if (path.equals("/api/auth/logout") || path.equals("/api/auth/refresh") || STATELESS_POST.matcher(path).matches())return true;
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType("application/json");
        json.writeValue(response.getOutputStream(),Map.of("code","DEMO_READONLY","message","This demo workspace is read-only. Create your own account to upload documents and save changes."));
        return false;
    }
}
