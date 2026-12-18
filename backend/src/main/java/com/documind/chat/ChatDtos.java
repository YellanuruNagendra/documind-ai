package com.documind.chat;

import java.time.Instant;
import java.util.*;
import jakarta.validation.constraints.*;
import com.documind.rag.RagDtos.Answer;

public final class ChatDtos {
    private ChatDtos() {}
    public record Create(@Size(max=120) String title) {public Create {title=title==null || title.isBlank()?"New conversation":title.strip();}}
    public record Rename(@NotBlank @Size(max=120) String title) {public Rename {title=title==null?null:title.strip();}}
    public record Send(@NotNull UUID clientRequestId,@NotBlank @Size(max=2000) String content) {public Send {content=content==null?null:content.strip();}}
    public record FeedbackInput(@NotNull @Min(-1) @Max(1) @com.fasterxml.jackson.databind.annotation.JsonDeserialize(using=FeedbackRatingDeserializer.class) Integer rating,@Size(max=1000) String reason) {public FeedbackInput {reason=reason==null?"":reason.strip();}}
    public record Session(UUID id,UUID collectionId,String collectionName,String title,boolean processing,Instant createdAt,Instant updatedAt) {}
    public record SessionPage(List<Session> items,int page,int size,long total) {}
    public record Feedback(int rating,String reason,Instant updatedAt) {}
    public record Message(UUID id,UUID sessionId,UUID clientRequestId,long sequence,String role,String status,String content,
                          Answer answer,String failureCode,Feedback feedback,Instant createdAt) {}
    public record MessagePage(List<Message> items,Long nextBefore,boolean hasMore) {}
    public record Turn(Message user,Message assistant) {}
}
