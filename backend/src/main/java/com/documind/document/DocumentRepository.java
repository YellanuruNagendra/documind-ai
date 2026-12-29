package com.documind.document;

import java.time.Instant;
import java.util.*;
import com.documind.document.DocumentDtos.*;
import org.springframework.jdbc.core.*;
import org.springframework.stereotype.Repository;

@Repository
public class DocumentRepository {
    public record Stored(View view,UUID owner,int attempts) {}
    public record Job(Stored document,UUID token) {}
    private static final RowMapper<Stored> ROW=(rs,index)->new Stored(new View(
            rs.getObject("id",UUID.class),rs.getObject("collection_id",UUID.class),rs.getString("original_filename"),
            rs.getString("mime_type"),rs.getLong("file_size"),rs.getString("status"),rs.getString("page_kind"),
            (Integer)rs.getObject("page_count"),rs.getInt("chunk_count"),rs.getString("embedding_provider"),
            rs.getString("embedding_model"),(Integer)rs.getObject("embedding_dimensions"),rs.getString("error_message"),
            rs.getTimestamp("created_at").toInstant(),rs.getInt("ocr_page_count")),rs.getObject("owner_user_id",UUID.class),rs.getInt("attempts"));
    private final JdbcTemplate jdbc;
    public DocumentRepository(JdbcTemplate jdbc) {this.jdbc=jdbc;}
    public Optional<Stored> owned(UUID owner,UUID id) {
        return jdbc.query("""
                SELECT d.* FROM documents d JOIN knowledge_collections c ON c.id=d.collection_id
                WHERE d.id=? AND d.owner_user_id=? AND NOT c.deleting
                """,ROW,id,owner).stream().findFirst();
    }
    public List<View> list(UUID owner,UUID collection,int size,long offset) {
        return jdbc.query("SELECT * FROM documents WHERE owner_user_id=? AND collection_id=? ORDER BY created_at DESC,id LIMIT ? OFFSET ?",
                ROW,owner,collection,size,offset).stream().map(Stored::view).toList();
    }
    public long count(UUID owner,UUID collection) {
        return jdbc.queryForObject("SELECT count(*) FROM documents WHERE owner_user_id=? AND collection_id=?",Long.class,owner,collection);
    }
    private static final String LIBRARY_SCOPE="""
            FROM documents d JOIN knowledge_collections c ON c.id=d.collection_id AND c.owner_user_id=d.owner_user_id
            WHERE d.owner_user_id=? AND NOT c.deleting
              AND position(lower(?) in lower(d.original_filename))>0 AND (?='ALL' OR d.status=?)
            """;
    public List<LibraryItem> library(UUID owner,String query,StatusFilter filter,int size,long offset) {
        return jdbc.query("SELECT d.*,c.name AS collection_name "+LIBRARY_SCOPE+" ORDER BY d.created_at DESC,d.id LIMIT ? OFFSET ?",
                (rs,index)->new LibraryItem(ROW.mapRow(rs,index).view(),rs.getString("collection_name")),
                owner,query,filter.name(),filter.name(),size,offset);
    }
    public long libraryCount(UUID owner,String query,StatusFilter filter) {
        return jdbc.queryForObject("SELECT count(*) "+LIBRARY_SCOPE,Long.class,owner,query,filter.name(),filter.name());
    }
    public List<String> examplePassages(UUID owner,UUID collection) {
        return jdbc.query("""
                SELECT k.text FROM document_chunks k JOIN documents d ON d.id=k.document_id
                WHERE k.owner_user_id=? AND k.collection_id=? AND d.status='READY'
                ORDER BY d.created_at DESC,d.id,k.chunk_index LIMIT 200
                """,(rs,row)->rs.getString(1),owner,collection);
    }
    public boolean lockCollection(UUID owner,UUID collection) {
        return !jdbc.queryForList("SELECT id FROM knowledge_collections WHERE id=? AND owner_user_id=? AND NOT deleting FOR UPDATE",collection,owner).isEmpty();
    }
    public void lockOwner(UUID owner) {jdbc.queryForList("SELECT id FROM app_users WHERE id=? FOR UPDATE",owner);}
    public long recentUploads(UUID owner) {
        return jdbc.queryForObject("SELECT count(*) FROM document_upload_events WHERE owner_user_id=? AND created_at>now()-interval '1 minute'",Long.class,owner);
    }
    public void insert(UUID id,UUID owner,UUID collection,String name,String mime,long size,String checksum) {
        jdbc.update("""
                INSERT INTO documents(id,owner_user_id,collection_id,original_filename,mime_type,file_size,checksum)
                VALUES (?,?,?,?,?,?,?)
                """,id,owner,collection,name,mime,size,checksum);
        jdbc.update("INSERT INTO document_upload_events(id,owner_user_id) VALUES (?,?)",UUID.randomUUID(),owner);
    }
    public Optional<Job> claim() {
        jdbc.update("""
                UPDATE documents SET status='FAILED',error_message='Ingestion repeatedly interrupted. Retry the document.',lease_until=null,job_token=null
                WHERE status='PROCESSING' AND lease_until<now() AND attempts>=3
                """);
        var candidates=jdbc.query("""
                SELECT * FROM documents WHERE status='QUEUED' OR
                (status='PROCESSING' AND lease_until<now() AND attempts<3)
                ORDER BY created_at,id LIMIT 1 FOR UPDATE SKIP LOCKED
                """,ROW);
        if(candidates.isEmpty())return Optional.empty();
        var document=candidates.getFirst();UUID token=UUID.randomUUID();
        jdbc.update("UPDATE documents SET status='PROCESSING',attempts=attempts+1,job_token=?,lease_until=now()+interval '5 minutes',updated_at=now() WHERE id=?",token,document.view().id());
        return Optional.of(new Job(document,token));
    }
    public boolean touch(Job job) {
        return jdbc.update("UPDATE documents SET lease_until=now()+interval '5 minutes' WHERE id=? AND job_token=? AND status='PROCESSING'",job.document().view().id(),job.token())==1;
    }
    public boolean lockJob(Job job) {
        return !jdbc.queryForList("SELECT id FROM documents WHERE id=? AND job_token=? AND status='PROCESSING' FOR UPDATE",job.document().view().id(),job.token()).isEmpty();
    }
    public void fail(Job job,String status,String message) {
        jdbc.update("UPDATE documents SET status=?,error_message=?,job_token=null,lease_until=null,updated_at=now() WHERE id=? AND job_token=? AND status='PROCESSING'",status,message,job.document().view().id(),job.token());
    }
    public List<ChunkView> chunks(UUID owner,UUID document,int size,long offset) {
        return jdbc.query("""
                SELECT * FROM document_chunks WHERE owner_user_id=? AND document_id=? ORDER BY chunk_index LIMIT ? OFFSET ?
                """,(rs,i)->new ChunkView(rs.getObject("id",UUID.class),rs.getObject("document_id",UUID.class),rs.getObject("collection_id",UUID.class),
                rs.getString("text"),rs.getInt("page_start"),rs.getInt("page_end"),rs.getInt("token_count")),owner,document,size,offset);
    }
    public int retry(UUID owner,UUID id) {
        return jdbc.update("UPDATE documents SET status='QUEUED',attempts=0,error_message=null,updated_at=now() WHERE id=? AND owner_user_id=? AND status IN ('FAILED','OCR_REQUIRED')",id,owner);
    }
}
