package com.documind.document;

import java.io.IOException;
import java.util.UUID;
import com.documind.common.ApiException;
import com.documind.storage.DocumentStorage;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class DocumentDeletionService {
    private final JdbcTemplate jdbc;
    private final DocumentStorage storage;
    private final TransactionTemplate transactions;
    public DocumentDeletionService(JdbcTemplate jdbc,DocumentStorage storage,TransactionTemplate transactions) {
        this.jdbc=jdbc;this.storage=storage;this.transactions=transactions;
    }
    public void deleteDocument(UUID owner,UUID id) {
        transactions.executeWithoutResult(status->{
            if(jdbc.queryForList("SELECT id FROM documents WHERE id=? AND owner_user_id=? FOR UPDATE",id,owner).isEmpty())throw ApiException.notFound();
            jdbc.update("UPDATE documents SET status='DELETING',job_token=null,lease_until=null,chunk_count=0,updated_at=now() WHERE id=?",id);
            jdbc.update("DELETE FROM document_chunks WHERE document_id=?",id);
            jdbc.update("DELETE FROM document_ocr_pages WHERE document_id=?",id);
        });
        if(!removeFilesAndRow(id))throw pendingDeletion();
    }
    public void deleteCollection(UUID owner,UUID collection) {
        transactions.executeWithoutResult(status->{
            if(jdbc.queryForList("SELECT id FROM knowledge_collections WHERE id=? AND owner_user_id=? FOR UPDATE",collection,owner).isEmpty())throw ApiException.notFound();
            jdbc.update("UPDATE knowledge_collections SET deleting=true WHERE id=?",collection);
            jdbc.update("UPDATE documents SET status='DELETING',job_token=null,lease_until=null,chunk_count=0,updated_at=now() WHERE collection_id=?",collection);
            jdbc.update("DELETE FROM document_chunks WHERE collection_id=?",collection);
            jdbc.update("DELETE FROM document_ocr_pages WHERE collection_id=?",collection);
        });
        boolean success=true;
        for(UUID id:jdbc.queryForList("SELECT id FROM documents WHERE collection_id=?",UUID.class,collection))success=removeFilesAndRow(id)&&success;
        cleanupCollections();
        if(!success)throw pendingDeletion();
    }
    public void cleanupPending() {
        for(UUID id:jdbc.queryForList("SELECT id FROM documents WHERE status='DELETING' ORDER BY updated_at LIMIT 50",UUID.class))removeFilesAndRow(id);
        cleanupCollections();
    }
    private boolean removeFilesAndRow(UUID id) {
        try {storage.delete(id);jdbc.update("DELETE FROM documents WHERE id=? AND status='DELETING'",id);return true;}
        catch(IOException exception) {
            jdbc.update("UPDATE documents SET error_message='File cleanup pending. The worker will retry.' WHERE id=? AND status='DELETING'",id);
            return false;
        }
    }
    private void cleanupCollections() {
        jdbc.update("DELETE FROM knowledge_collections c WHERE deleting AND NOT EXISTS(SELECT 1 FROM documents d WHERE d.collection_id=c.id)");
    }
    private ApiException pendingDeletion() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE,"DELETION_PENDING","Search data was removed; file cleanup is pending and will retry.");
    }
}
