package com.documind.storage;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Bounded persistent storage for small deployments on hosts with ephemeral disks. */
@Component
@ConditionalOnProperty(name="documind.documents.storage-provider",havingValue="postgres")
public class PostgresDocumentStorage implements DocumentStorage {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final long maxBytes;
    public PostgresDocumentStorage(JdbcTemplate jdbc,TransactionTemplate transactions,
            @Value("${documind.documents.storage-max-bytes:209715200}") long maxBytes) {
        if(maxBytes<1)throw new IllegalStateException("Document storage budget must be positive");
        this.jdbc=jdbc;this.transactions=transactions;this.maxBytes=maxBytes;
    }
    @Override public void writeSource(UUID id,byte[] bytes) throws IOException {write(id,"source",bytes,false);}
    @Override public void writePreview(UUID id,byte[] bytes) throws IOException {write(id,"preview",bytes,true);}
    private void write(UUID id,String kind,byte[] bytes,boolean replace) throws IOException {
        try {
            transactions.executeWithoutResult(status->{
                // Serialize quota decisions across all app instances without holding a JVM lock.
                jdbc.execute("SELECT pg_advisory_xact_lock(1145916749, 1)");
                Long used=jdbc.queryForObject("SELECT coalesce(sum(octet_length(content)),0) FROM document_blobs",Long.class);
                Long previous=replace?jdbc.queryForObject("SELECT coalesce(sum(octet_length(content)),0) FROM document_blobs WHERE document_id=? AND kind=?",Long.class,id,kind):0L;
                if(bytes.length>maxBytes || used-previous>maxBytes-bytes.length)
                    throw new UncheckedIOException(new IOException("Document storage capacity reached. Remove unused documents and retry."));
                String sql="INSERT INTO document_blobs(document_id,kind,content) VALUES (?,?,?)";
                if(replace)sql+=" ON CONFLICT(document_id,kind) DO UPDATE SET content=excluded.content";
                jdbc.update(sql,id,kind,bytes);
            });
        } catch(UncheckedIOException exception) {throw exception.getCause();}
        catch(DataAccessException exception) {throw new IOException("Document storage is unavailable.",exception);}
    }
    @Override public byte[] readSource(UUID id) throws IOException {return read(id,"source");}
    @Override public byte[] readPreview(UUID id) throws IOException {return read(id,"preview");}
    @Override public byte[] readPageCache(UUID id,String name) throws IOException {
        validateCacheName(name);
        try {
            var rows=jdbc.query("SELECT content FROM document_page_cache WHERE document_id=? AND cache_name=?",(rs,row)->rs.getBytes(1),id,name);
            if(rows.isEmpty())throw new IOException("Page cache miss.");
            return rows.getFirst();
        } catch(DataAccessException exception) {throw new IOException("Document storage is unavailable.",exception);}
    }
    @Override public void writePageCache(UUID id,String name,byte[] bytes) throws IOException {
        validateCacheName(name);
        if(bytes.length>2*1024*1024)throw new IOException("Page cache entry too large.");
        try {
            jdbc.update("INSERT INTO document_page_cache(document_id,cache_name,content) VALUES (?,?,?) ON CONFLICT(document_id,cache_name) DO UPDATE SET content=excluded.content",id,name,bytes);
        } catch(DataAccessException exception) {throw new IOException("Document storage is unavailable.",exception);}
    }
    private static void validateCacheName(String name) throws IOException {
        if(!name.matches("[A-Za-z0-9._-]+"))throw new IOException("Invalid cache file name.");
    }
    private byte[] read(UUID id,String kind) throws IOException {
        try {
            var rows=jdbc.query("SELECT content FROM document_blobs WHERE document_id=? AND kind=?",(rs,row)->rs.getBytes(1),id,kind);
            if(rows.isEmpty())throw new IOException("Document file is unavailable.");
            return rows.getFirst();
        } catch(DataAccessException exception) {throw new IOException("Document storage is unavailable.",exception);}
    }
    @Override public List<UUID> staleDirectories(Instant olderThan) throws IOException {
        try {
            return jdbc.query("""
                SELECT document_id FROM (
                SELECT b.document_id FROM document_blobs b WHERE b.created_at<?
                UNION
                SELECT c.document_id FROM document_page_cache c WHERE c.created_at<?
                ) candidates
                WHERE NOT EXISTS(SELECT 1 FROM documents d WHERE d.id=candidates.document_id)
                LIMIT 50
                """,(rs,row)->rs.getObject(1,UUID.class),java.sql.Timestamp.from(olderThan),java.sql.Timestamp.from(olderThan));
        } catch(DataAccessException exception) {throw new IOException("Document storage is unavailable.",exception);}
    }
    @Override public void delete(UUID id) throws IOException {
        try {jdbc.update("DELETE FROM document_page_cache WHERE document_id=?",id);jdbc.update("DELETE FROM document_blobs WHERE document_id=?",id);}
        catch(DataAccessException exception) {throw new IOException("Document storage is unavailable.",exception);}
    }
}
