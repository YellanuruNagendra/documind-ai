package com.documind.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class AuthMaintenance {
    private static final Logger LOG=LoggerFactory.getLogger(AuthMaintenance.class);
    private final JdbcTemplate jdbc;
    public AuthMaintenance(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Scheduled(initialDelay=60000,fixedDelay=60000)
    public void cleanup() {
        try {
            jdbc.update("DELETE FROM auth_rate_buckets WHERE window_start<now()-interval '2 minutes'");
            // Retain consumed tokens for every live session: deleting them would break replay detection.
            jdbc.update("DELETE FROM auth_sessions WHERE expires_at<now()-interval '1 day'");
            jdbc.update("DELETE FROM rag_request_events WHERE created_at<now()-interval '1 day'");
        }catch(org.springframework.dao.DataAccessException exception){LOG.warn("auth_maintenance_failed category={}",exception.getClass().getSimpleName());}
    }
}
