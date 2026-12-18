package com.documind.auth;

import java.time.Instant;
import java.util.Locale;
import com.documind.user.UserRepository.Profile;
import jakarta.validation.constraints.*;

public final class AuthDtos {
    private AuthDtos() {}
    public record Register(@NotBlank @Email @Size(max=254) String email,
                           @NotBlank @Size(min=12,max=72) String password,
                           @NotBlank @Size(max=80) String displayName) {
        public Register { email = normalize(email); displayName = displayName == null ? null : displayName.strip(); }
        @Override public String toString() { return "Register[redacted]"; }
    }
    public record Login(@NotBlank @Email @Size(max=254) String email, @NotBlank @Size(max=72) String password) {
        public Login { email = normalize(email); }
        @Override public String toString() { return "Login[redacted]"; }
    }
    public record UpdateProfile(@NotBlank @Size(max=80) String displayName) {
        public UpdateProfile { displayName = displayName == null ? null : displayName.strip(); }
    }
    public record AuthResponse(String accessToken, Instant expiresAt, Profile user) {
        @Override public String toString() { return "AuthResponse[redacted]"; }
    }
    public record Tokens(AuthResponse response, String refreshToken, Instant sessionExpiresAt) {
        @Override public String toString() { return "Tokens[redacted]"; }
    }
    private static String normalize(String email) { return email == null ? null : email.strip().toLowerCase(Locale.ROOT); }
}
