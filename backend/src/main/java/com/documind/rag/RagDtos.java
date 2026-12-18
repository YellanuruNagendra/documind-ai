package com.documind.rag;

import java.util.List;
import java.util.UUID;
import jakarta.validation.constraints.*;

public final class RagDtos {
    private RagDtos() {}
    public static final String ABSTENTION="I don’t know. The uploaded documents do not contain sufficient information to answer this question.";
    public record Question(@NotBlank @Size(max=2000) String question) {
        public Question {question=question==null?null:question.strip();}
    }
    public record Citation(int number,String sourceId,UUID documentId,String documentName,UUID chunkId,
                           int pageStart,int pageEnd,String pageKind,String excerpt,double similarity,Double bm25Score,Double fusionScore,Double rerankScore) {}
    public record Retrieval(int candidateCount,int contextCount,double minSimilarity,String strategy,int vectorCount,int bm25Count,
                            int mergedCount,String rerankStatus,String rerankProvider,String rerankModel) {}
    public record Answer(UUID requestId,UUID collectionId,String status,String answer,List<Citation> citations,
                         String reason,Retrieval retrieval,String llmProvider,String llmModel,String embeddingProvider,
                         String embeddingModel,boolean developmentMode) {}
}
