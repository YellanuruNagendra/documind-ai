package com.documind.document;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class DocumentDtos {
    private DocumentDtos() {}
    public record View(UUID id,UUID collectionId,String name,String mimeType,long size,String status,
                       String pageKind,Integer pageCount,int chunkCount,String embeddingProvider,String embeddingModel,
                       Integer embeddingDimensions,String errorMessage,Instant createdAt,int ocrPageCount) {}
    public record Page(List<View> items,int page,int size,long total) {}
    public enum StatusFilter { ALL, QUEUED, PROCESSING, READY, FAILED, OCR_REQUIRED, DELETING }
    public record LibraryItem(View document,String collectionName) {}
    public record LibraryPage(List<LibraryItem> items,int page,int size,long total) {}
    public record QuestionExamples(List<String> questions) {}
    public record ChunkView(UUID id,UUID documentId,UUID collectionId,String text,int pageStart,int pageEnd,int tokenCount) {}
    public record ChunkPage(List<ChunkView> items,int page,int size,long total) {}
}
