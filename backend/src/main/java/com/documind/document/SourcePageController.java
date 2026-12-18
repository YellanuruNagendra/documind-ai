package com.documind.document;

import java.util.UUID;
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
    public ResponseEntity<byte[]> image(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id,@PathVariable int page){return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG)
            .header("X-Content-Type-Options","nosniff").body(pages.image(UUID.fromString(jwt.getSubject()),id,page));}
}
