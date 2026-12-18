package com.documind.health;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class HealthService {
    private final JdbcTemplate jdbc;

    public HealthService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public HealthResponse check() {
        boolean available = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM pg_extension WHERE extname = 'vector')", Boolean.class));
        if (!available) {
            throw new IllegalStateException("Required database extension is unavailable");
        }
        return new HealthResponse("UP", "UP", "UP");
    }
}
