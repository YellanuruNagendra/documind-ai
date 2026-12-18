package com.documind.collection;

import java.util.UUID;
import com.documind.collection.CollectionDtos.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/collections")
public class CollectionController {
    private final CollectionService service;
    public CollectionController(CollectionService service) { this.service=service; }
    @GetMapping public Page list(@AuthenticationPrincipal Jwt jwt,@RequestParam(defaultValue="0") @Min(0) int page,
                                @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
        return service.list(UUID.fromString(jwt.getSubject()),page,size);
    }
    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    public CollectionDtos.Collection create(@AuthenticationPrincipal Jwt jwt,@Valid @RequestBody Input input) {
        return service.create(UUID.fromString(jwt.getSubject()),input);
    }
    @GetMapping("/{id}") public CollectionDtos.Collection get(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id) {
        return service.get(UUID.fromString(jwt.getSubject()),id);
    }
    @PatchMapping("/{id}") public CollectionDtos.Collection update(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id,@Valid @RequestBody Input input) {
        return service.update(UUID.fromString(jwt.getSubject()),id,input);
    }
    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id) { service.delete(UUID.fromString(jwt.getSubject()),id); }
}
