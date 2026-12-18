package com.documind.embedding;

import java.util.UUID;
import com.documind.rag.RagDtos.Question;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/collections/{collection}/search")
public class SemanticSearchController {
    private final SemanticSearchService search;
    public SemanticSearchController(SemanticSearchService search){this.search=search;}
    private UUID owner(Jwt jwt){return UUID.fromString(jwt.getSubject());}
    @GetMapping("/status") public SemanticSearchService.Status status(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID collection){return search.status(owner(jwt),collection);}
    @PostMapping("/reindex") @ResponseStatus(HttpStatus.ACCEPTED)
    public SemanticSearchService.Status rebuild(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID collection){return search.rebuild(owner(jwt),collection);}
    @DeleteMapping("/semantic") public SemanticSearchService.Status disable(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID collection){return search.disable(owner(jwt),collection);}
    @PostMapping public SemanticSearchService.Results find(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID collection,@Valid @RequestBody Question question){return search.search(owner(jwt),collection,question.question());}
}
