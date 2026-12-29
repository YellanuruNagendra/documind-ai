package com.documind.ingestion;

import java.util.*;
import com.documind.document.*;
import com.documind.embedding.*;
import com.documind.storage.DocumentStorage;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
public class IngestionWorker {
    private static final Logger LOG=LoggerFactory.getLogger(IngestionWorker.class);
    private final DocumentRepository repository;
    private final DocumentStorage storage;
    private final DocumentParser parser;
    private final TextChunker chunker;
    private final EmbeddingGateway embeddings;
    private final EmbeddingProfileGuard guard;
    private final DocumentDeletionService deletion;
    private final TransactionTemplate transactions;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public IngestionWorker(DocumentRepository repository,DocumentStorage storage,DocumentParser parser,TextChunker chunker,
                           EmbeddingGateway embeddings,EmbeddingProfileGuard guard,DocumentDeletionService deletion,
                           TransactionTemplate transactions,JdbcTemplate jdbc,ObjectMapper json) {
        this.repository=repository;this.storage=storage;this.parser=parser;this.chunker=chunker;this.embeddings=embeddings;
        this.guard=guard;this.deletion=deletion;this.transactions=transactions;this.jdbc=jdbc;this.json=json;
    }
    public boolean runOne() {
        var claimed=transactions.execute(status->repository.claim());
        if(claimed==null || claimed.isEmpty())return false;
        var job=claimed.get();var document=job.document().view();
        try {
            var parsed=parser.parse(storage.readSource(document.id()),document.mimeType(),()->repository.touch(job));
            var chunks=chunker.split(document.id(),parsed.pages());
            List<float[]> vectors=new ArrayList<>();
            for(int offset=0;offset<chunks.size();offset+=32) {
                if(!repository.touch(job))return true;
                vectors.addAll(embeddings.embed(chunks.subList(offset,Math.min(offset+32,chunks.size())).stream().map(TextChunker.Chunk::text).toList()));
            }
            if(vectors.size()!=chunks.size())throw new IllegalStateException("Invalid embedding count");
            transactions.executeWithoutResult(status->{
                if(!repository.lockCollection(job.document().owner(),document.collectionId()))return;
                if(!repository.lockJob(job))return;
                guard.ensureCompatible();
                try {if(parsed.preview()!=null)storage.writePreview(document.id(),parsed.preview());}
                catch(java.io.IOException exception) {throw new java.io.UncheckedIOException(exception);}
                jdbc.update("DELETE FROM document_chunks WHERE document_id=?",document.id());
                jdbc.update("DELETE FROM document_ocr_pages WHERE document_id=?",document.id());
                for(var page:parsed.ocrPages().entrySet()) {
                    var result=page.getValue();
                    jdbc.update("""
                            INSERT INTO document_ocr_pages(document_id,collection_id,owner_user_id,page_number,text,engine,languages,confidence)
                            VALUES (?,?,?,?,?,?,?,?)
                            """,document.id(),document.collectionId(),job.document().owner(),page.getKey(),result.text(),result.engine(),result.languages(),result.confidence());
                }
                List<Object[]> rows=new ArrayList<>();
                for(int i=0;i<chunks.size();i++) {
                    var chunk=chunks.get(i);
                    var metadata=new LinkedHashMap<String,Object>(Map.of("userId",job.document().owner(),"collectionId",document.collectionId(),"documentId",document.id(),
                            "chunkId",chunk.id(),"pageStart",chunk.pageStart(),"pageEnd",chunk.pageEnd(),"pageKind",parsed.pageKind(),"tokenizer","cl100k_base"));
                    var recognized=parsed.ocrPages().get(chunk.pageStart());
                    metadata.put("textSource",recognized==null?"NATIVE":"OCR");
                    if(recognized!=null) {
                        metadata.put("ocrEngine",recognized.engine());metadata.put("ocrLanguages",recognized.languages());metadata.put("ocrConfidence",recognized.confidence());
                    }
                    String serialized;
                    try {serialized=json.writeValueAsString(metadata);} catch(JsonProcessingException exception) {throw new IllegalStateException(exception);}
                    rows.add(new Object[]{chunk.id(),document.id(),document.collectionId(),job.document().owner(),chunk.index(),chunk.text(),
                            chunk.pageStart(),chunk.pageEnd(),chunk.tokens(),embeddings.provider(),embeddings.model(),embeddings.dimensions(),
                            SpringAiEmbeddingGateway.vectorLiteral(vectors.get(i)),serialized});
                }
                jdbc.batchUpdate("""
                        INSERT INTO document_chunks(id,document_id,collection_id,owner_user_id,chunk_index,text,page_start,page_end,
                        token_count,embedding_provider,embedding_model,embedding_dimensions,embedding,metadata)
                        VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?::vector,?::jsonb)
                        """,rows);
                jdbc.update("""
                        UPDATE documents SET status='READY',page_kind=?,page_count=?,ocr_page_count=?,chunk_count=?,embedding_provider=?,embedding_model=?,
                        embedding_dimensions=?,error_message=null,job_token=null,lease_until=null,updated_at=now() WHERE id=?
                        """,parsed.pageKind(),parsed.pages().size(),parsed.ocrPages().size(),chunks.size(),embeddings.provider(),embeddings.model(),embeddings.dimensions(),document.id());
                jdbc.update("UPDATE semantic_index_jobs SET status='QUEUED',generation=gen_random_uuid(),attempts=0,error_message=null,updated_at=now() WHERE collection_id=? AND enabled AND status='READY'",document.collectionId());
            });
        } catch(IngestionFailure exception) {repository.fail(job,exception.status(),exception.getMessage());}
        catch(EmbeddingProviderUnavailableException exception) {
            LOG.warn("Document ingestion failed for {} (embedding provider HTTP {})",document.id(),exception.status());
            repository.fail(job,"FAILED",exception.status()==429
                    ?"The AI embedding provider's rate limit or quota is exhausted after retries. Wait before retrying; if this continues, check the provider quota. Your uploaded file is saved."
                    :"The AI embedding provider is temporarily unavailable after retries. Retry ingestion shortly. Your uploaded file is saved.");
        }
        catch(Exception exception) {
            LOG.warn("Document ingestion failed for {} ({})",document.id(),exception.getClass().getSimpleName());
            repository.fail(job,"FAILED","Ingestion failed. The file may be malformed or the embedding/storage provider unavailable. Check configuration and retry.");
        }
        return true;
    }
    private int cleanupTicks=0;
    public void cleanupOrphans() {
        try {
            jdbc.update("DELETE FROM document_upload_events WHERE created_at<now()-interval '1 day'");
            for(UUID id:storage.staleDirectories(java.time.Instant.now().minusSeconds(3600))) {
                if(!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM documents WHERE id=?)",Boolean.class,id)))storage.delete(id);
            }
        } catch(java.io.IOException exception) {LOG.warn("Orphan document cleanup will retry ({})",exception.getClass().getSimpleName());}
    }
    public void tick() {
        deletion.cleanupPending();
        if(cleanupTicks++%60==0)cleanupOrphans();
        runOne();
    }
}
