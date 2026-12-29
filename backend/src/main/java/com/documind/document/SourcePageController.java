package com.documind.document;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
public class SourcePageController {
    private final SourcePageService pages;
    public SourcePageController(SourcePageService pages){this.pages=pages;}
    @GetMapping("/api/documents/{id}/pages/{page}")
    public SourcePageService.Page text(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id,@PathVariable int page){return pages.text(UUID.fromString(jwt.getSubject()),id,page);}
    @GetMapping("/api/documents/{id}/pages/{page}/image")
    public ResponseEntity<byte[]> image(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id,@PathVariable int page){
        byte[] body=pages.image(UUID.fromString(jwt.getSubject()),id,page);
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG)
                .cacheControl(CacheControl.maxAge(3600,TimeUnit.SECONDS).cachePrivate())
                .eTag("\""+contentHash(body)+"\"")
                .header("X-Content-Type-Options","nosniff").body(body);
    }
    private static String contentHash(byte[] body) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body)).substring(0,32); }
        catch (NoSuchAlgorithmException exception) { throw new IllegalStateException("SHA-256 unavailable",exception); }
    }
}
