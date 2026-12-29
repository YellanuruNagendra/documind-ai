package com.documind.auth;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class SessionRepository {
    public record Session(UUID id, UUID userId, Instant expiresAt, boolean revoked, boolean demo) {}
    public record Token(UUID sessionId, boolean consumed) {}
    private final JdbcTemplate jdbc;
    public SessionRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    public void create(UUID id, UUID userId, Instant expiresAt, boolean demo) {
        jdbc.update("INSERT INTO auth_sessions(id,user_id,expires_at,demo) VALUES (?,?,?,?)", id, userId, java.sql.Timestamp.from(expiresAt), demo);
    }
    public boolean active(UUID sessionId, UUID userId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM auth_sessions WHERE id=? AND user_id=? AND NOT revoked AND expires_at > now())", Boolean.class, sessionId, userId));
    }
    public Optional<Session> lock(UUID id) {
        return jdbc.query("SELECT * FROM auth_sessions WHERE id=? FOR UPDATE", (rs, i) -> new Session(
                rs.getObject("id",UUID.class), rs.getObject("user_id",UUID.class), rs.getTimestamp("expires_at").toInstant(), rs.getBoolean("revoked"), rs.getBoolean("demo")), id).stream().findFirst();
    }
    public Optional<Token> token(String hash) {
        return jdbc.query("SELECT session_id,consumed FROM refresh_tokens WHERE token_hash=?", (rs,i) ->
                new Token(rs.getObject("session_id",UUID.class),rs.getBoolean("consumed")),hash).stream().findFirst();
    }
    public void addToken(String hash, UUID sessionId) { jdbc.update("INSERT INTO refresh_tokens(token_hash,session_id) VALUES (?,?)",hash,sessionId); }
    public void consume(String hash) { jdbc.update("UPDATE refresh_tokens SET consumed=true WHERE token_hash=?",hash); }
    public void revoke(UUID id) { jdbc.update("UPDATE auth_sessions SET revoked=true WHERE id=?",id); }
}
