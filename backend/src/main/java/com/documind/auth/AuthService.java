package com.documind.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import com.documind.auth.AuthDtos.*;
import com.documind.common.ApiException;
import com.documind.user.UserRepository;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class AuthService {
    private final UserRepository users;
    private final SessionRepository sessions;
    private final PasswordEncoder passwords;
    private final AuthThrottle throttle;
    private final JwtEncoder encoder;
    private final TransactionTemplate transactions;
    private final SecureRandom random = new SecureRandom();
    private final String dummyHash;
    private final String demoEmail;

    public AuthService(UserRepository users, SessionRepository sessions, PasswordEncoder passwords,
                       JwtEncoder encoder, TransactionTemplate transactions, AuthThrottle throttle,
                       @org.springframework.beans.factory.annotation.Value("${documind.demo.email:demo@documind.demo}") String demoEmail) {
        this.users=users; this.sessions=sessions; this.passwords=passwords;this.throttle=throttle; this.encoder=encoder; this.transactions=transactions;
        this.demoEmail=demoEmail.trim().toLowerCase(Locale.ROOT);
        this.dummyHash=passwords.encode(UUID.randomUUID().toString());
    }
    public Tokens register(Register input) {
        checkPasswordBytes(input.password());
        String hash = passwords.encode(input.password());
        try {
            return transactions.execute(status -> {
                UUID userId=UUID.randomUUID();
                users.insert(userId,input.email(),hash,input.displayName());
                return newSession(userId,false);
            });
        } catch (DuplicateKeyException exception) {
            throw new ApiException(HttpStatus.CONFLICT,"REGISTRATION_CONFLICT","Unable to register with these details.");
        }
    }
    public Tokens login(Login input) {
        checkPasswordBytes(input.password());
        throttle.login(input.email());
        var user=users.findByEmail(input.email());
        boolean matches=passwords.matches(input.password(),user.map(UserRepository.User::passwordHash).orElse(dummyHash));
        if (user.isEmpty() || !matches) throw ApiException.unauthorized();
        return transactions.execute(status -> newSession(user.get().id(),false));
    }
    /** Passwordless sign-in for the seeded read-only demo account. Only sessions issued here carry the
        demo claim (persisted on the session row so refresh preserves it); the operator's ordinary
        password session for the same account, used by the seed script, remains fully privileged. */
    public Tokens demoLogin() {
        throttle.login(demoEmail);
        var user=users.findByEmail(demoEmail);
        if (user.isEmpty()) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,"DEMO_UNAVAILABLE","The demo workspace is not configured yet.");
        return transactions.execute(status -> newSession(user.get().id(),true));
    }
    public Tokens refresh(String raw) {
        if (raw == null || raw.length() > 128) throw ApiException.unauthorized();
        String hash=hash(raw);
        // Return failure outside the transaction so replay revocation is committed.
        Tokens result=transactions.execute(status -> {
            var token=sessions.token(hash);
            if (token.isEmpty()) return null;
            var session=sessions.lock(token.get().sessionId()).orElse(null);
            if (session == null || session.revoked() || !session.expiresAt().isAfter(Instant.now())) return null;
            if (sessions.token(hash).orElseThrow().consumed()) {
                sessions.revoke(session.id());
                return null;
            }
            sessions.consume(hash);
            return issue(session.id(),session.userId(),session.expiresAt(),session.demo());
        });
        if (result == null) throw ApiException.unauthorized();
        return result;
    }
    public void logout(String raw) {
        if (raw == null || raw.length()>128) return;
        transactions.executeWithoutResult(status -> sessions.token(hash(raw)).ifPresent(token -> {
            sessions.lock(token.sessionId());
            sessions.revoke(token.sessionId());
        }));
    }
    private Tokens newSession(UUID userId, boolean demo) {
        UUID sessionId=UUID.randomUUID();
        Instant expires=Instant.now().plus(30,ChronoUnit.DAYS);
        sessions.create(sessionId,userId,expires,demo);
        return issue(sessionId,userId,expires,demo);
    }
    private Tokens issue(UUID sessionId, UUID userId, Instant sessionExpiresAt, boolean demo) {
        byte[] bytes=new byte[32]; random.nextBytes(bytes);
        String refresh=Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        sessions.addToken(hash(refresh),sessionId);
        Instant now=Instant.now();
        Instant expires=now.plus(15,ChronoUnit.MINUTES);
        if (expires.isAfter(sessionExpiresAt)) expires=sessionExpiresAt;
        var profile=users.profile(userId).orElseThrow(ApiException::unauthorized);
        var claims=JwtClaimsSet.builder().issuer("documind").subject(userId.toString()).audience(List.of("documind-api"))
                .issuedAt(now).expiresAt(expires).id(UUID.randomUUID().toString()).claim("sid",sessionId.toString());
        if (demo) claims.claim("demo",true);
        String access=encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),claims.build())).getTokenValue();
        return new Tokens(new AuthResponse(access,expires,profile),refresh,sessionExpiresAt);
    }
    private static void checkPasswordBytes(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length>72) {
            throw new ApiException(HttpStatus.BAD_REQUEST,"VALIDATION_ERROR","Password must be at most 72 UTF-8 bytes.");
        }
    }
    private static String hash(String token) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException exception) { throw new IllegalStateException("SHA-256 unavailable",exception); }
    }
}
