package com.documind.chat;

import java.util.UUID;
import com.documind.chat.ChatDtos.*;
import com.documind.chat.ChatDtos.Session;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
public class ChatController {
    private final ChatService chats;
    public ChatController(ChatService chats){this.chats=chats;}
    private UUID owner(Jwt jwt){return UUID.fromString(jwt.getSubject());}
    @PostMapping("/api/collections/{collection}/chats") @ResponseStatus(HttpStatus.CREATED)
    public Session create(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID collection,@Valid @RequestBody Create input){return chats.create(owner(jwt),collection,input);}
    @GetMapping("/api/chats") public SessionPage list(@AuthenticationPrincipal Jwt jwt,@RequestParam(required=false) UUID collectionId,
            @RequestParam(defaultValue="0") @Min(0) int page,@RequestParam(defaultValue="20") @Min(1) @Max(100) int size){return chats.list(owner(jwt),collectionId,page,size);}
    @GetMapping("/api/chats/{id}") public Session get(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id){return chats.get(owner(jwt),id);}
    @PatchMapping("/api/chats/{id}") public Session rename(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id,@Valid @RequestBody Rename input){return chats.rename(owner(jwt),id,input);}
    @DeleteMapping("/api/chats/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) public void delete(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id){chats.delete(owner(jwt),id);}
    @GetMapping("/api/chats/{id}/messages") public MessagePage messages(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id,
            @RequestParam(required=false) @Min(1) Long before,@RequestParam(defaultValue="40") @Min(1) @Max(100) int size){return chats.messages(owner(jwt),id,before,size);}
    @PostMapping("/api/chats/{id}/messages") public Turn send(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id,@Valid @RequestBody Send input){return chats.send(owner(jwt),id,input);}
    @PostMapping("/api/messages/{id}/feedback") public Feedback feedback(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id,@Valid @RequestBody FeedbackInput input){return chats.feedback(owner(jwt),id,input);}
    @DeleteMapping("/api/messages/{id}/feedback") @ResponseStatus(HttpStatus.NO_CONTENT) public void removeFeedback(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id){chats.removeFeedback(owner(jwt),id);}
}
