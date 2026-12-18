package com.documind.embedding;

import java.util.*;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class SemanticIndexWorker {
    record Job(UUID collection,UUID owner,UUID generation,UUID token,String provider,String model,int dimensions) {}
    record Chunk(UUID id,UUID document,String text,String checksum) {}
    private static final Logger LOG=LoggerFactory.getLogger(SemanticIndexWorker.class);
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final SemanticEmbeddings semantic;
    private final boolean scheduled;
    public SemanticIndexWorker(JdbcTemplate jdbc,TransactionTemplate transactions,SemanticEmbeddings semantic,
                               @Value("${documind.semantic.worker-enabled:true}") boolean scheduled){this.jdbc=jdbc;this.transactions=transactions;this.semantic=semantic;this.scheduled=scheduled;}
    @Scheduled(fixedDelayString="${documind.semantic.poll-ms:2000}") public void tick(){if(scheduled && semantic.configured())runOne();}
    public boolean runOne() {
        if(!semantic.configured())return false;
        var job=transactions.execute(tx->{
            jdbc.update("DELETE FROM semantic_index_events WHERE created_at<now()-interval '1 day'");
            jdbc.update("""
                    UPDATE semantic_index_jobs j SET status='QUEUED',generation=gen_random_uuid(),attempts=0,error_message=null,updated_at=now()
                    WHERE enabled AND status='READY' AND EXISTS (
                      SELECT 1 FROM document_chunks k JOIN documents d ON d.id=k.document_id WHERE k.collection_id=j.collection_id AND d.status='READY'
                      AND NOT EXISTS (SELECT 1 FROM semantic_vectors s WHERE s.chunk_id=k.id AND s.generation=j.active_generation AND s.text_checksum=md5(k.text)))
                    """);
            jdbc.update("UPDATE semantic_index_jobs SET status='FAILED',job_token=null,lease_until=null,error_message='Search rebuild repeatedly interrupted. Retry the rebuild.' WHERE status='PROCESSING' AND lease_until<now() AND attempts>=3");
            var jobs=jdbc.queryForList("""
                    SELECT j.* FROM semantic_index_jobs j JOIN knowledge_collections c ON c.id=j.collection_id
                    WHERE j.enabled AND NOT c.deleting AND (j.status='QUEUED' OR (j.status='PROCESSING' AND j.lease_until<now() AND j.attempts<3))
                    ORDER BY j.updated_at,j.collection_id LIMIT 1 FOR UPDATE OF j SKIP LOCKED
                    """);
            if(jobs.isEmpty())return null;
            var row=jobs.getFirst();UUID token=UUID.randomUUID();
            jdbc.update("UPDATE semantic_index_jobs SET status='PROCESSING',attempts=attempts+1,job_token=?,lease_until=now()+interval '5 minutes',updated_at=now() WHERE collection_id=?",token,row.get("collection_id"));
            return new Job((UUID)row.get("collection_id"),(UUID)row.get("owner_user_id"),(UUID)row.get("generation"),token,(String)row.get("provider"),(String)row.get("model"),(Integer)row.get("dimensions"));
        });
        if(job==null)return false;
        try {
            var gateway=semantic.gateway();
            if(!job.provider().equals(gateway.provider()) || !job.model().equals(gateway.model()) || job.dimensions()!=gateway.dimensions())throw new IllegalStateException("Semantic profile changed");
            while(true) {
                var chunks=jdbc.query("""
                        SELECT k.id,k.document_id,k.text,md5(k.text) AS fingerprint FROM document_chunks k JOIN documents d ON d.id=k.document_id
                        WHERE k.collection_id=? AND k.owner_user_id=? AND d.status='READY' AND NOT EXISTS
                        (SELECT 1 FROM semantic_vectors s WHERE s.chunk_id=k.id AND s.generation=? AND s.text_checksum=md5(k.text))
                        ORDER BY k.document_id,k.chunk_index LIMIT 32
                        """,(rs,i)->new Chunk(rs.getObject("id",UUID.class),rs.getObject("document_id",UUID.class),rs.getString("text"),rs.getString("fingerprint")),job.collection(),job.owner(),job.generation());
                if(chunks.isEmpty()) {
                    transactions.executeWithoutResult(tx->{
                        if(!lock(job))return;
                        long missing=jdbc.queryForObject("""
                                SELECT count(*) FROM document_chunks k JOIN documents d ON d.id=k.document_id WHERE k.collection_id=? AND d.status='READY'
                                AND NOT EXISTS (SELECT 1 FROM semantic_vectors s WHERE s.chunk_id=k.id AND s.generation=? AND s.text_checksum=md5(k.text))
                                """,Long.class,job.collection(),job.generation());
                        long pending=jdbc.queryForObject("SELECT count(*) FROM documents WHERE collection_id=? AND status IN ('QUEUED','PROCESSING')",Long.class,job.collection());
                        if(missing>0 || pending>0) {
                            jdbc.update("UPDATE semantic_index_jobs SET status='QUEUED',attempts=0,job_token=null,lease_until=null WHERE collection_id=?",job.collection());return;
                        }
                        jdbc.update("UPDATE semantic_index_jobs SET status='READY',active_generation=generation,job_token=null,lease_until=null,error_message=null,updated_at=now() WHERE collection_id=?",job.collection());
                        jdbc.update("DELETE FROM semantic_vectors WHERE collection_id=? AND generation<>?",job.collection(),job.generation());
                    });
                    return true;
                }
                var vectors=gateway.embed(chunks.stream().map(Chunk::text).toList());
                if(vectors==null || vectors.size()!=chunks.size())throw new IllegalStateException("Invalid semantic vector count");
                for(var vector:vectors) {
                    if(vector==null || vector.length!=job.dimensions())throw new IllegalStateException("Invalid semantic dimensions");
                    double norm=0;for(float value:vector){if(!Float.isFinite(value))throw new IllegalStateException("Invalid semantic vector");norm+=(double)value*value;}
                    if(norm==0)throw new IllegalStateException("Invalid semantic norm");
                }
                boolean stored=Boolean.TRUE.equals(transactions.execute(tx->{
                    if(!lock(job))return false;
                    jdbc.queryForList("SELECT id FROM documents WHERE collection_id=? AND status='READY' ORDER BY id FOR SHARE",job.collection());
                    for(int i=0;i<chunks.size();i++) {
                        var chunk=chunks.get(i);
                        jdbc.update("""
                                INSERT INTO semantic_vectors(chunk_id,document_id,collection_id,owner_user_id,generation,provider,model,dimensions,text_checksum,embedding)
                                SELECT k.id,k.document_id,k.collection_id,k.owner_user_id,?,?,?,?,?,?::vector FROM document_chunks k JOIN documents d ON d.id=k.document_id
                                WHERE k.id=? AND k.collection_id=? AND k.owner_user_id=? AND md5(k.text)=? AND d.status='READY'
                                ON CONFLICT(chunk_id,generation) DO UPDATE SET text_checksum=excluded.text_checksum,embedding=excluded.embedding
                                """,job.generation(),job.provider(),job.model(),job.dimensions(),chunk.checksum(),SpringAiEmbeddingGateway.vectorLiteral(vectors.get(i)),
                                chunk.id(),job.collection(),job.owner(),chunk.checksum());
                    }
                    jdbc.update("UPDATE semantic_index_jobs SET lease_until=now()+interval '5 minutes',updated_at=now() WHERE collection_id=? AND job_token=?",job.collection(),job.token());return true;
                }));
                if(!stored)return true;
            }
        } catch(RuntimeException failure) {
            LOG.warn("Semantic rebuild failed collection={} kind={}",job.collection(),failure.getClass().getSimpleName());
            jdbc.update("UPDATE semantic_index_jobs SET status='FAILED',job_token=null,lease_until=null,error_message='Semantic indexing failed. The existing index is retained. Check the embedding service and retry.',updated_at=now() WHERE collection_id=? AND job_token=? AND enabled",job.collection(),job.token());
        }
        return true;
    }
    private boolean lock(Job job) {
        if(jdbc.queryForList("SELECT id FROM knowledge_collections WHERE id=? AND owner_user_id=? AND NOT deleting FOR SHARE",job.collection(),job.owner()).isEmpty())return false;
        return !jdbc.queryForList("SELECT collection_id FROM semantic_index_jobs WHERE collection_id=? AND owner_user_id=? AND job_token=? AND enabled AND status='PROCESSING' AND generation=? AND lease_until>now() FOR UPDATE",job.collection(),job.owner(),job.token(),job.generation()).isEmpty();
    }
}
