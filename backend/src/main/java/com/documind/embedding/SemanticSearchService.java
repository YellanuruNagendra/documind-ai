package com.documind.embedding;

import java.util.*;
import com.documind.common.ApiException;
import com.documind.llm.LlmGateway;
import com.documind.retrieval.*;
import com.documind.rag.QuestionLimiter;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class SemanticSearchService {
    public record Status(boolean configured,boolean enabled,String state,String searchMode,long indexedChunks,long totalChunks,
                         String model,String answerProvider,boolean developmentAnswers,String error) {}
    public record Hit(UUID documentId,UUID chunkId,String documentName,int pageStart,int pageEnd,String pageKind,String excerpt,double similarity) {}
    public record Results(String searchMode,List<Hit> passages) {}
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final EmbeddingGateway legacy;
    private final SemanticEmbeddings semantic;
    private final LlmGateway llm;
    private final HybridRetriever retrieval;
    private final VectorRetrievalRepository sources;
    private final QuestionLimiter limiter;
    private final java.util.concurrent.Semaphore requests=new java.util.concurrent.Semaphore(2);
    public SemanticSearchService(JdbcTemplate jdbc,TransactionTemplate transactions,EmbeddingGateway legacy,SemanticEmbeddings semantic,
                                 LlmGateway llm,HybridRetriever retrieval,VectorRetrievalRepository sources,QuestionLimiter limiter) {
        this.jdbc=jdbc;this.transactions=transactions;this.legacy=legacy;this.semantic=semantic;this.llm=llm;this.retrieval=retrieval;this.sources=sources;this.limiter=limiter;
    }
    private void owns(UUID owner,UUID collection,boolean lock) {
        if(jdbc.queryForList("SELECT id FROM knowledge_collections WHERE id=? AND owner_user_id=? AND NOT deleting"+(lock?" FOR UPDATE":""),collection,owner).isEmpty())throw ApiException.notFound();
    }
    public Status status(UUID owner,UUID collection) {
        owns(owner,collection,false);
        long total=jdbc.queryForObject("SELECT count(*) FROM document_chunks k JOIN documents d ON d.id=k.document_id WHERE k.collection_id=? AND k.owner_user_id=? AND d.status='READY'",Long.class,collection,owner);
        var jobs=jdbc.queryForList("SELECT * FROM semantic_index_jobs WHERE collection_id=? AND owner_user_id=?",collection,owner);
        boolean configured=semantic.configured(),enabled=!jobs.isEmpty() && Boolean.TRUE.equals(jobs.getFirst().get("enabled"));
        String state=enabled?(String)jobs.getFirst().get("status"):"DISABLED";
        long count=0,active=0;boolean published=false;
        if(enabled && configured) {
            var job=jobs.getFirst();var gateway=semantic.gateway();
            count=coverage(owner,collection,(UUID)job.get("generation"),gateway);
            if(job.get("active_generation")!=null) {
                active=coverage(owner,collection,(UUID)job.get("active_generation"),gateway);
                published=active==total && (total>0 || (gateway.provider().equals(job.get("provider")) && gateway.model().equals(job.get("model"))));
            }
        }
        return new Status(configured,enabled,state,published?"SEMANTIC":"LEGACY",state.equals("READY")?active:count,total,
                configured?semantic.gateway().model():null,llm.provider(),llm.provider().equals("mock"),enabled?(String)jobs.getFirst().get("error_message"):null);
    }
    private long coverage(UUID owner,UUID collection,UUID generation,EmbeddingGateway gateway) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM semantic_vectors s JOIN document_chunks k ON k.id=s.chunk_id AND s.text_checksum=md5(k.text)
                JOIN documents d ON d.id=k.document_id WHERE s.owner_user_id=? AND s.collection_id=? AND s.generation=?
                  AND s.provider=? AND s.model=? AND s.dimensions=? AND d.status='READY'
                """,Long.class,owner,collection,generation,gateway.provider(),gateway.model(),gateway.dimensions());
    }
    public EmbeddingGateway resolve(UUID owner,UUID collection) {
        return status(owner,collection).searchMode().equals("SEMANTIC")?semantic.gateway():legacy;
    }
    public Status rebuild(UUID owner,UUID collection) {
        return transactions.execute(tx->{
            jdbc.queryForList("SELECT id FROM app_users WHERE id=? FOR UPDATE",owner);owns(owner,collection,true);
            if(!semantic.configured())throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,"SEMANTIC_NOT_CONFIGURED","Semantic embeddings are not configured. See the local semantic setup guide.");
            var current=jdbc.queryForList("SELECT * FROM semantic_index_jobs WHERE collection_id=? FOR UPDATE",collection);
            if(!current.isEmpty() && Boolean.TRUE.equals(current.getFirst().get("enabled")) && Set.of("QUEUED","PROCESSING").contains(current.getFirst().get("status")))return status(owner,collection);
            if(jdbc.queryForObject("SELECT count(*) FROM semantic_index_events WHERE owner_user_id=? AND created_at>now()-interval '1 hour'",Long.class,owner)>=10)
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,"REINDEX_LIMIT","Search rebuild limit reached. Try again later.");
            var gateway=semantic.gateway();
            jdbc.update("""
                    INSERT INTO semantic_index_jobs(collection_id,owner_user_id,status,generation,provider,model,dimensions)
                    VALUES (?,?,'QUEUED',?,?,?,?) ON CONFLICT(collection_id) DO UPDATE SET enabled=true,status='QUEUED',generation=excluded.generation,
                    provider=excluded.provider,model=excluded.model,dimensions=excluded.dimensions,attempts=0,job_token=null,lease_until=null,error_message=null,updated_at=now()
                    """,collection,owner,UUID.randomUUID(),gateway.provider(),gateway.model(),gateway.dimensions());
            jdbc.update("DELETE FROM semantic_vectors s USING semantic_index_jobs j WHERE s.collection_id=j.collection_id AND j.collection_id=? AND s.generation IS DISTINCT FROM j.active_generation",collection);
            jdbc.update("INSERT INTO semantic_index_events(owner_user_id) VALUES (?)",owner);
            return status(owner,collection);
        });
    }
    public Status disable(UUID owner,UUID collection) {
        return transactions.execute(tx->{
            owns(owner,collection,true);
            jdbc.update("UPDATE semantic_index_jobs SET enabled=false,status='DISABLED',active_generation=null,job_token=null,lease_until=null,error_message=null,updated_at=now() WHERE collection_id=? AND owner_user_id=?",collection,owner);
            jdbc.update("DELETE FROM semantic_vectors WHERE collection_id=? AND owner_user_id=?",collection,owner);
            return status(owner,collection);
        });
    }
    public Results search(UUID owner,UUID collection,String question) {
        owns(owner,collection,false);
        if(question.codePoints().anyMatch(cp->Character.isISOControl(cp) && cp!='\n' && cp!='\t'))throw new ApiException(HttpStatus.BAD_REQUEST,"VALIDATION_ERROR","The question contains unsupported control characters.");
        if(!requests.tryAcquire())throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,"SEARCH_BUSY","Search is busy. Please retry.");
        try {
        limiter.reserve(owner,collection);
        var gateway=resolve(owner,collection);
        if(!sources.hasEvidence(owner,collection,gateway.provider(),gateway.model(),gateway.dimensions()))return new Results(gateway==legacy?"LEGACY":"SEMANTIC",List.of());
        List<float[]> vector;
        try {vector=gateway.embed(List.of(question));}
        catch(RuntimeException failure) {throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,"SEARCH_PROVIDER_UNAVAILABLE","The search provider is unavailable. Please retry.");}
        if(vector==null || vector.size()!=1 || vector.getFirst()==null || vector.getFirst().length!=gateway.dimensions())throw new ApiException(HttpStatus.BAD_GATEWAY,"INVALID_SEARCH_RESPONSE","The search provider returned invalid vectors.");
        double norm=0;for(float value:vector.getFirst()){if(!Float.isFinite(value))throw new ApiException(HttpStatus.BAD_GATEWAY,"INVALID_SEARCH_RESPONSE","The search provider returned invalid vectors.");norm+=(double)value*value;}
        if(norm==0)throw new ApiException(HttpStatus.BAD_GATEWAY,"INVALID_SEARCH_RESPONSE","The search provider returned invalid vectors.");
        var batch=retrieval.retrieve(owner,collection,question,SpringAiEmbeddingGateway.vectorLiteral(vector.getFirst()),gateway.provider(),gateway.model(),gateway.dimensions());
        var evidence=batch.candidates().stream().limit(5).map(c->new EvidenceSource(c.chunk().id().toString(),c.chunk(),c.chunk().text(),c.scores())).toList();
        return transactions.execute(tx->{
            var current=sources.currentSources(owner,collection,evidence);
            if(evidence.stream().anyMatch(e->!e.chunk().sameSource(current.get(e.chunk().id()))))throw new ApiException(HttpStatus.CONFLICT,"SEARCH_SOURCE_CHANGED","Source documents changed. Repeat the search.");
            return new Results(gateway==legacy?"LEGACY":"SEMANTIC",evidence.stream().map(e->{var c=e.chunk();int end=Math.min(1600,c.text().length());if(end<c.text().length() && Character.isHighSurrogate(c.text().charAt(end-1)))end--;return new Hit(c.documentId(),c.id(),c.documentName(),c.pageStart(),c.pageEnd(),c.pageKind(),c.text().substring(0,end),c.similarity());}).toList());
        });
        } finally {requests.release();}
    }
}
