package com.documind.config;

import java.util.Map;
import java.util.List;
import com.documind.auth.AuthThrottle;
import com.documind.auth.AuthThrottleFilter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;

@Configuration
public class SecurityConfig {
    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, ObjectMapper mapper, AuthThrottle throttle,
            @Value("${documind.auth.cookie-secure:true}") boolean secure, @Value("${documind.public-origin:}") String publicOrigin) throws Exception {
        AuthenticationEntryPoint unauthorized=(request,response,exception)->{
            response.setStatus(401); response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            mapper.writeValue(response.getOutputStream(),Map.of("code","UNAUTHORIZED","message","Authentication is required."));
        };
        AccessDeniedHandler forbidden=(request,response,exception)->{
            response.setStatus(403); response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            mapper.writeValue(response.getOutputStream(),Map.of("code","FORBIDDEN","message","Request is not permitted. Refresh the page and try again."));
        };
        var csrf=new CookieCsrfTokenRepository();
        csrf.setCookieCustomizer(cookie->cookie.httpOnly(true).secure(secure).sameSite("Strict").path("/api"));
        return http
                .addFilterBefore(sameOriginCors(mapper,publicOrigin),org.springframework.security.web.csrf.CsrfFilter.class)
                .addFilterBefore(new AuthThrottleFilter(throttle,mapper),BearerTokenAuthenticationFilter.class)
                .sessionManagement(session->session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache->cache.disable())
                .csrf(config->config.csrfTokenRepository(csrf))
                .authorizeHttpRequests(auth->auth
                        .requestMatchers(HttpMethod.GET,"/api/health","/api/auth/csrf").permitAll()
                        .requestMatchers(HttpMethod.POST,"/api/auth/register","/api/auth/login","/api/auth/demo-login","/api/auth/refresh","/api/auth/logout").permitAll()
                        .requestMatchers(HttpMethod.GET,"/api/documents","/api/storage","/api/collections/*/questions/examples").authenticated()
                        .requestMatchers("/api/auth/me","/api/collections","/api/collections/*",
                                "/api/collections/*/documents","/api/collections/*/questions","/api/documents/*","/api/documents/*/chunks",
                                "/api/documents/*/file","/api/documents/*/retry","/api/documents/*/pages/*","/api/documents/*/pages/*/image",
                                "/api/collections/*/chats","/api/chats","/api/chats/*","/api/chats/*/messages","/api/messages/*/feedback",
                                "/api/collections/*/search","/api/collections/*/search/status","/api/collections/*/search/reindex","/api/collections/*/search/semantic",
                                "/api/collections/*/evaluation/questions","/api/evaluation/configuration").authenticated()
                        .anyRequest().denyAll())
                .exceptionHandling(errors->errors.authenticationEntryPoint(unauthorized).accessDeniedHandler(forbidden))
                .oauth2ResourceServer(oauth->oauth.jwt(jwt->{}).authenticationEntryPoint(unauthorized).accessDeniedHandler(forbidden))
                .headers(headers->headers.cacheControl(cache->{})
                        .contentSecurityPolicy(csp->csp.policyDirectives("default-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'"))
                        .referrerPolicy(policy->policy.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                        .permissionsPolicy(policy->policy.policy("camera=(), microphone=(), geolocation=()")))
                .build();
    }
    private static org.springframework.web.filter.CorsFilter sameOriginCors(ObjectMapper mapper,String publicOrigin) {
        String origin="";
        if(!publicOrigin.isBlank()) {
            var uri=ProviderEndpoint.require(publicOrigin);
            if(uri.getPath()!=null && !uri.getPath().isEmpty() && !uri.getPath().equals("/"))throw new IllegalStateException("PUBLIC_ORIGIN must not contain a path");
            origin=uri.getScheme()+"://"+uri.getRawAuthority();
        }
        final String allowedOrigin=origin;
        var filter=new org.springframework.web.filter.CorsFilter(request->{
            var config=new org.springframework.web.cors.CorsConfiguration();
            config.setAllowedOrigins(allowedOrigin.isEmpty()?List.of():List.of(allowedOrigin));
            config.setAllowCredentials(true);
            config.setAllowedMethods(List.of("GET","POST","PUT","PATCH","DELETE","OPTIONS","HEAD"));
            config.setAllowedHeaders(List.of("Authorization","Content-Type","X-XSRF-TOKEN"));
            config.setExposedHeaders(List.of("X-Request-ID"));
            return config;
        });
        filter.setCorsProcessor(new org.springframework.web.cors.DefaultCorsProcessor() {
            @Override protected void rejectRequest(org.springframework.http.server.ServerHttpResponse response) throws java.io.IOException {
                response.setStatusCode(org.springframework.http.HttpStatus.FORBIDDEN);
                response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
                mapper.writeValue(response.getBody(),Map.of("code","FORBIDDEN","message","Cross-origin requests are not permitted."));
                response.flush();
            }
        });
        return filter;
    }
}
