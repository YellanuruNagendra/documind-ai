package com.documind.auth;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.concurrent.Semaphore;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import com.documind.common.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Shared fixed-minute budgets; authentication CPU concurrency is bounded per application instance. */
@Component
public class AuthThrottle {
    private final JdbcTemplate jdbc;
    private final SecretKey key;
    private final int peerLimit,accountLimit,registrationLimit;
    private final Semaphore active;
    public AuthThrottle(JdbcTemplate jdbc,SecretKey key,
                        @Value("${documind.auth.peer-per-minute:120}") int peer,
                        @Value("${documind.auth.account-per-minute:10}") int account,
                        @Value("${documind.auth.register-per-minute:10}") int registration,
                        @Value("${documind.auth.concurrent-requests:4}") int concurrent) {
        if(peer<1 || peer>10000 || account<1 || account>1000 || registration<1 || registration>1000 || concurrent<1 || concurrent>16)
            throw new IllegalStateException("Invalid authentication rate/concurrency configuration");
        this.jdbc=jdbc;this.key=key;this.peerLimit=peer;this.accountLimit=account;this.registrationLimit=registration;this.active=new Semaphore(concurrent);
    }
    public Permit enter(String peer,String operation) {
        if(!active.tryAcquire())throw limited();
        try {
            consume("peer:"+peer,peerLimit);
            if(operation.equals("register"))consume("registration:"+peer,registrationLimit);
            return new Permit();
        } catch(RuntimeException exception) {active.release();throw exception;}
    }
    public void login(String normalizedEmail) {consume("account:"+normalizedEmail,accountLimit);}
    private void consume(String identifier,int limit) {
        String hash;
        try {
            Mac mac=Mac.getInstance("HmacSHA256");mac.init(key);
            hash=HexFormat.of().formatHex(mac.doFinal(("documind-auth-budget-v1:"+identifier).getBytes(StandardCharsets.UTF_8)));
        }catch(java.security.GeneralSecurityException exception){throw new IllegalStateException("Authentication budget unavailable");}
        var rows=jdbc.queryForList("""
                INSERT INTO auth_rate_buckets AS current(key_hash,window_start,attempts)
                VALUES (?,date_trunc('minute',clock_timestamp()),1)
                ON CONFLICT(key_hash) DO UPDATE SET window_start=EXCLUDED.window_start,
                    attempts=CASE WHEN current.window_start=EXCLUDED.window_start THEN current.attempts+1 ELSE 1 END
                WHERE current.window_start<>EXCLUDED.window_start OR current.attempts<?
                RETURNING attempts
                """,Integer.class,hash,limit);
        if(rows.isEmpty())throw limited();
    }
    private static ApiException limited() {
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS,"AUTH_LIMIT","Authentication limit reached. Please try again in a minute.");
    }
    public final class Permit implements AutoCloseable {
        private boolean released;
        @Override public void close(){if(!released){released=true;active.release();}}
    }
}
