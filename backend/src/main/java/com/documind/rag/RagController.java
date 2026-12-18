package com.documind.rag;

import java.util.UUID;
import com.documind.rag.RagDtos.*;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
public class RagController {
    private final RagService rag;
    public RagController(RagService rag) {this.rag=rag;}
    @PostMapping("/api/collections/{collection}/questions")
    public Answer ask(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID collection,@Valid @RequestBody Question input) {
        return rag.ask(UUID.fromString(jwt.getSubject()),collection,input.question());
    }
}
