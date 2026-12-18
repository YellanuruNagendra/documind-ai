package com.documind.user;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class UserRepository {
    public record User(UUID id, String email, String passwordHash, String displayName) {}
    public record Profile(UUID id, String email, String displayName) {}
    private final JdbcTemplate jdbc;
    public UserRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    public Optional<User> findByEmail(String email) {
        return jdbc.query("SELECT * FROM app_users WHERE email = ?", (rs, i) -> new User(
                rs.getObject("id", UUID.class), rs.getString("email"), rs.getString("password_hash"), rs.getString("display_name")), email).stream().findFirst();
    }
    public void insert(UUID id, String email, String hash, String name) {
        jdbc.update("INSERT INTO app_users(id,email,password_hash,display_name) VALUES (?,?,?,?)", id, email, hash, name);
    }
    public Optional<Profile> profile(UUID id) {
        return jdbc.query("SELECT id,email,display_name FROM app_users WHERE id = ?", (rs, i) ->
                new Profile(rs.getObject("id", UUID.class), rs.getString("email"), rs.getString("display_name")), id).stream().findFirst();
    }
    public void updateName(UUID id, String name) { jdbc.update("UPDATE app_users SET display_name = ? WHERE id = ?", name, id); }
}
