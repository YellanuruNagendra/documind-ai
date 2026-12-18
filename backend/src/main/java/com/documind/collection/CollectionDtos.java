package com.documind.collection;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import jakarta.validation.constraints.*;

public final class CollectionDtos {
    private CollectionDtos() {}
    public record Input(@NotBlank @Size(max=120) String name, @Size(max=2000) String description) {
        public Input { name=name==null?null:name.strip(); description=description==null?"":description.strip(); }
    }
    public record Collection(UUID id, String name, String description, Instant createdAt, Instant updatedAt) {}
    public record Page(List<Collection> items,int page,int size,long total) {}
}
