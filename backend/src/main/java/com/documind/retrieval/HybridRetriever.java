package com.documind.retrieval;

import java.util.*;
import com.documind.common.ApiException;
import com.documind.rag.RagSettings;
import com.documind.reranking.Reranker;
import org.slf4j.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class HybridRetriever {
    public record Batch(List<RankedCandidate> candidates,int vectorCount,int bm25Count,int mergedCount,String strategy,String rerankStatus) {
        public static Batch empty(String strategy,String status){return new Batch(List.of(),0,0,0,strategy,status);}
    }
    private static final Logger LOG=LoggerFactory.getLogger(HybridRetriever.class);
    private final VectorRetrievalRepository vectors;
    private final Bm25RetrievalRepository keywords;
    private final RetrievalSettings settings;
    private final RagSettings rag;
    private final Reranker reranker;
    public HybridRetriever(VectorRetrievalRepository vectors,Bm25RetrievalRepository keywords,RetrievalSettings settings,RagSettings rag,Reranker reranker) {
        this.vectors=vectors;this.keywords=keywords;this.settings=settings;this.rag=rag;this.reranker=reranker;
        if(settings.rerankEnabled() && settings.rerankTopK()<rag.minEvidence())throw new IllegalStateException("Rerank top K must satisfy minimum evidence");
    }
    public String strategy(){return settings.hybridEnabled()?"HYBRID_RRF":"VECTOR_COSINE";}
    public String initialRerankStatus(){return settings.rerankEnabled()?"SKIPPED_NO_CANDIDATES":"DISABLED";}
    public String rerankProvider(){return reranker.provider();}
    public String rerankModel(){return reranker.model();}
    public Batch retrieve(UUID owner,UUID collection,String question,String vector,String provider,String model,int dimensions) {
        var vectorHits=vectors.nearest(owner,collection,vector,provider,model,dimensions,rag.vectorTopK());
        var keywordHits=settings.hybridEnabled()?keywords.search(owner,collection,question,vector,provider,model,dimensions,
                settings.bm25TopK(),settings.k1(),settings.b()):List.<Bm25RetrievalRepository.Hit>of();
        for(var chunk:vectorHits)validate(chunk,owner,collection,provider,model,dimensions);
        for(var hit:keywordHits) {
            validate(hit.chunk(),owner,collection,provider,model,dimensions);
            if(!Double.isFinite(hit.score()) || hit.score()<=0)throw invalidEvidence();
        }
        var eligibleVectors=vectorHits.stream().filter(chunk->chunk.similarity()>=rag.minSimilarity()).toList();
        var eligibleKeywords=keywordHits.stream().filter(hit->hit.score()>=settings.minBm25Score()).toList();
        List<RankedCandidate> merged;
        try {merged=settings.hybridEnabled()?HybridMerger.merge(eligibleVectors,eligibleKeywords,settings.rrfK(),settings.hybridTopK()):
                eligibleVectors.stream().map(chunk->new RankedCandidate(chunk,RetrievalScores.NONE)).toList();}
        catch(IllegalStateException exception){throw invalidEvidence();}
        int mergedCount=merged.size();String status=initialRerankStatus();
        if(settings.rerankEnabled() && !merged.isEmpty()) {
            List<Reranker.Result> scores;int limit=Math.min(settings.rerankTopK(),merged.size());
            try {scores=reranker.rerank(question,merged.stream().map(RankedCandidate::passage).toList(),limit);}
            catch(Reranker.InvalidResponse exception) {throw invalidRerank();}
            catch(RuntimeException exception) {
                LOG.warn("Rerank provider failed ({})",exception.getClass().getSimpleName());
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,"RERANK_PROVIDER_UNAVAILABLE","The reranking provider is unavailable. Please try again later.");
            }
            if(scores==null || scores.size()!=limit)throw invalidRerank();
            List<RankedCandidate> ranked=new ArrayList<>();Set<Integer> seen=new HashSet<>();
            for(var score:scores) {
                if(score==null || score.index()<0 || score.index()>=merged.size() || !seen.add(score.index())
                        || !Double.isFinite(score.score()) || score.score()<0 || score.score()>1)throw invalidRerank();
                if(score.score()<settings.minRerankScore())continue;
                var candidate=merged.get(score.index());
                ranked.add(new RankedCandidate(candidate.chunk(),new RetrievalScores(candidate.scores().bm25(),candidate.scores().fusion(),score.score())));
            }
            ranked.sort(Comparator.<RankedCandidate>comparingDouble(value->value.scores().rerank()).reversed()
                    .thenComparing(value->value.chunk().id().toString()));
            merged=List.copyOf(ranked);status="APPLIED";
        }
        return new Batch(merged,vectorHits.size(),keywordHits.size(),mergedCount,strategy(),status);
    }
    private void validate(RetrievedChunk chunk,UUID owner,UUID collection,String provider,String model,int dimensions) {
        if(chunk==null || !chunk.validFor(owner,collection,provider,model,dimensions))throw invalidEvidence();
    }
    private ApiException invalidEvidence(){return new ApiException(HttpStatus.SERVICE_UNAVAILABLE,"EVIDENCE_UNAVAILABLE","Retrieved evidence could not be validated. Please retry.");}
    private ApiException invalidRerank(){return new ApiException(HttpStatus.BAD_GATEWAY,"INVALID_RERANK_RESPONSE","The reranking provider returned an unusable response. Please retry.");}
}
