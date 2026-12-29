package com.documind.storage;

import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
public class StorageUsageController {
    public record Usage(boolean available,Long usedBytes,Long limitBytes,Long ownBytes) {}
    private final JdbcTemplate jdbc;
    private final String provider;
    private final long limit;
    public StorageUsageController(JdbcTemplate jdbc,@Value("${documind.documents.storage-provider:file}") String provider,
            @Value("${documind.documents.storage-max-bytes:209715200}") long limit) {
        this.jdbc=jdbc;this.provider=provider;this.limit=limit;
    }
    @GetMapping("/api/storage")
    public Usage usage(@AuthenticationPrincipal Jwt jwt) {
        if(!provider.equals("postgres"))return new Usage(false,null,null,null);
        UUID owner=UUID.fromString(jwt.getSubject());
        // Match the shared quota enforced by PostgresDocumentStorage, including
        // previews and orphaned uploads awaiting cleanup. Do not fetch file bytes.
        return jdbc.queryForObject("""
                SELECT coalesce(sum(octet_length(b.content)),0) AS used,
                       coalesce(sum(CASE WHEN d.owner_user_id=? THEN octet_length(b.content) ELSE 0 END),0) AS own
                FROM document_blobs b LEFT JOIN documents d ON d.id=b.document_id
                """,(rs,row)->new Usage(true,rs.getLong("used"),limit,rs.getLong("own")),owner);
    }
}
