package com.documind.auth;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import com.documind.auth.AuthDtos.*;
import com.documind.user.ProfileService;
import com.documind.user.UserRepository.Profile;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final AuthService auth;
    private final ProfileService profiles;
    private final boolean secure;
    public AuthController(AuthService auth, ProfileService profiles, @Value("${documind.auth.cookie-secure:true}") boolean secure) {
        this.auth=auth; this.profiles=profiles; this.secure=secure;
    }
    @GetMapping("/csrf") public Map<String,String> csrf(CsrfToken token) {
        return Map.of("token",token.getToken(),"headerName",token.getHeaderName());
    }
    @PostMapping("/register") @ResponseStatus(HttpStatus.CREATED)
    public AuthResponse register(@Valid @RequestBody Register input, HttpServletResponse response) { return respond(auth.register(input),response); }
    @PostMapping("/login") public AuthResponse login(@Valid @RequestBody Login input, HttpServletResponse response) { return respond(auth.login(input),response); }
    @PostMapping("/demo-login") public AuthResponse demoLogin(HttpServletResponse response) { return respond(auth.demoLogin(),response); }
    @PostMapping("/refresh") public AuthResponse refresh(@CookieValue(name="documind_refresh",required=false) String token, HttpServletResponse response) {
        return respond(auth.refresh(token),response);
    }
    @PostMapping("/logout") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(@CookieValue(name="documind_refresh",required=false) String token, HttpServletResponse response) {
        auth.logout(token);
        response.addHeader(HttpHeaders.SET_COOKIE,cookie("",Duration.ZERO).toString());
    }
    @GetMapping("/me") public Profile me(@AuthenticationPrincipal Jwt jwt) { return profiles.get(UUID.fromString(jwt.getSubject())); }
    @PatchMapping("/me") public Profile update(@AuthenticationPrincipal Jwt jwt,@Valid @RequestBody UpdateProfile input) {
        return profiles.update(UUID.fromString(jwt.getSubject()),input.displayName());
    }
    private AuthResponse respond(Tokens tokens,HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE,cookie(tokens.refreshToken(),Duration.between(Instant.now(),tokens.sessionExpiresAt())).toString());
        return tokens.response();
    }
    private ResponseCookie cookie(String token,Duration age) {
        return ResponseCookie.from("documind_refresh",token).path("/api/auth").httpOnly(true).secure(secure).sameSite("Strict").maxAge(age).build();
    }
}
