package com.documind.evaluation;

import java.util.*;
import com.documind.common.ApiException;
import com.documind.rag.*;
import com.documind.rag.RagDtos.*;
import com.documind.retrieval.RetrievalSettings;
import com.documind.embedding.EmbeddingGateway;
import com.documind.llm.LlmGateway;
import com.documind.reranking.Reranker;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

/** Optional authenticated data collection only. Ragas and judge calls stay in the offline Python utility. */
@RestController
public class EvaluationController {
    public record Context(String sourceId,UUID ownerId,UUID collectionId,UUID documentId,String documentName,String documentChecksum,
                          UUID chunkId,int pageStart,int pageEnd,String pageKind,String text,double similarity,
                          Double bm25Score,Double fusionScore,Double rerankScore,String embeddingProvider,String embeddingModel,int embeddingDimensions) {}
    public record Configuration(RagSettings rag,RetrievalSettings retrieval) {}
    public record Trace(int schemaVersion,String contextStage,boolean generationInvoked,Answer answer,List<Context> contexts,Configuration configuration) {}
    public record Pipeline(Configuration configuration,String llmProvider,String llmModel,String embeddingProvider,String embeddingModel,
                           int embeddingDimensions,boolean developmentMode,String strategy,String rerankProvider,String rerankModel) {}
    private final RagService rag;
    private final RagSettings settings;
    private final RetrievalSettings retrieval;
    private final boolean enabled;
    private final LlmGateway llm;
    private final EmbeddingGateway embeddings;
    private final Reranker reranker;
    public EvaluationController(RagService rag,RagSettings settings,RetrievalSettings retrieval,LlmGateway llm,EmbeddingGateway embeddings,Reranker reranker,
                                @Value("${documind.evaluation.enabled:false}") boolean enabled){
        this.rag=rag;this.settings=settings;this.retrieval=retrieval;this.enabled=enabled;this.llm=llm;this.embeddings=embeddings;this.reranker=reranker;
    }
    @GetMapping("/api/evaluation/configuration")
    public Pipeline configuration(@AuthenticationPrincipal Jwt jwt) {
        if(!enabled)throw ApiException.notFound();
        return new Pipeline(new Configuration(settings,retrieval),llm.provider(),llm.model(),embeddings.provider(),embeddings.model(),embeddings.dimensions(),
                llm.provider().equals("mock") || embeddings.provider().equals("mock"),retrieval.hybridEnabled()?"HYBRID_RRF":"VECTOR_COSINE",reranker.provider(),reranker.model());
    }
    @PostMapping("/api/collections/{collection}/evaluation/questions")
    public Trace collect(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID collection,@Valid @RequestBody Question input) {
        if(!enabled)throw ApiException.notFound();
        var captured=rag.capture(UUID.fromString(jwt.getSubject()),collection,input.question());
        var contexts=captured.contexts().stream().map(source->{var chunk=source.chunk();return new Context(source.id(),chunk.ownerId(),chunk.collectionId(),
                chunk.documentId(),chunk.documentName(),chunk.checksum(),chunk.id(),chunk.pageStart(),chunk.pageEnd(),chunk.pageKind(),source.text(),chunk.similarity(),
                source.scores().bm25(),source.scores().fusion(),source.scores().rerank(),chunk.embeddingProvider(),chunk.embeddingModel(),chunk.dimensions());}).toList();
        return new Trace(1,"GENERATION_INPUT",!contexts.isEmpty(),captured.answer(),contexts,new Configuration(settings,retrieval));
    }
}
