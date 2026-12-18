package com.documind.retrieval;

import java.util.*;
import org.springframework.jdbc.core.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class VectorRetrievalRepository {
    static final String COLUMNS="""
            k.id,k.document_id,k.collection_id,k.owner_user_id,k.text,k.page_start,k.page_end,
            k.embedding_provider,k.embedding_model,k.embedding_dimensions,d.original_filename,d.checksum,d.page_kind,d.page_count
            """;
    static final String JOIN="""
            FROM search_chunks k
            JOIN documents d ON d.id=k.document_id AND d.collection_id=k.collection_id AND d.owner_user_id=k.owner_user_id
            JOIN knowledge_collections c ON c.id=k.collection_id AND c.owner_user_id=k.owner_user_id
            """;
    static final RowMapper<RetrievedChunk> ROW=(rs,index)->new RetrievedChunk(
            rs.getObject("id",UUID.class),rs.getObject("document_id",UUID.class),rs.getObject("collection_id",UUID.class),
            rs.getObject("owner_user_id",UUID.class),rs.getString("original_filename"),rs.getString("checksum"),rs.getString("text"),
            rs.getInt("page_start"),rs.getInt("page_end"),rs.getInt("page_count"),rs.getString("page_kind"),
            rs.getString("embedding_provider"),rs.getString("embedding_model"),rs.getInt("embedding_dimensions"),rs.getDouble("similarity"));
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    public VectorRetrievalRepository(JdbcTemplate jdbc) {this.jdbc=jdbc;this.named=new NamedParameterJdbcTemplate(jdbc);}
    public boolean ownsCollection(UUID owner,UUID collection) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM knowledge_collections WHERE id=? AND owner_user_id=? AND NOT deleting)",Boolean.class,collection,owner));
    }
    public boolean hasEvidence(UUID owner,UUID collection,String provider,String model,int dimensions) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 "+JOIN+"""
                WHERE k.owner_user_id=? AND k.collection_id=? AND NOT c.deleting AND d.status='READY'
                  AND k.embedding_provider=? AND k.embedding_model=? AND k.embedding_dimensions=?)
                """,Boolean.class,owner,collection,provider,model,dimensions));
    }
    @org.springframework.transaction.annotation.Transactional(readOnly=true,timeout=10)
    public List<RetrievedChunk> nearest(UUID owner,UUID collection,String vector,String provider,String model,int dimensions,int limit) {
        // Materialize authorization/profile filters before evaluating distance, including for differing vector dimensions.
        return jdbc.query("WITH scoped AS MATERIALIZED (SELECT "+COLUMNS+",k.embedding "+JOIN+"""
                WHERE k.owner_user_id=? AND k.collection_id=? AND NOT c.deleting AND d.status='READY'
                  AND k.embedding_provider=? AND k.embedding_model=? AND k.embedding_dimensions=?
)
                SELECT scoped.*,1-(embedding <=> ?::vector) AS similarity FROM scoped
                ORDER BY embedding <=> ?::vector,id LIMIT ?
                """,ROW,owner,collection,provider,model,dimensions,vector,vector,limit);
    }
    /** Called in the response transaction; lock collection then documents in deterministic order, matching deletion. */
    public Map<UUID,RetrievedChunk> currentSources(UUID owner,UUID collection,List<EvidenceSource> sources) {
        return currentChunks(owner,collection,sources.stream().map(source->source.chunk().documentId()).distinct().toList(),
                sources.stream().map(source->source.chunk().id()).toList(),sources.isEmpty()?null:sources.getFirst().chunk());
    }
    public Map<UUID,RetrievedChunk> currentCitations(UUID owner,UUID collection,List<com.documind.rag.RagDtos.Citation> citations) {
        return currentChunks(owner,collection,citations.stream().map(com.documind.rag.RagDtos.Citation::documentId).distinct().toList(),
                citations.stream().map(com.documind.rag.RagDtos.Citation::chunkId).toList(),null);
    }
    private Map<UUID,RetrievedChunk> currentChunks(UUID owner,UUID collection,List<UUID> documentIds,List<UUID> chunkIds,RetrievedChunk profile) {
        if(chunkIds.isEmpty())return Map.of();
        if(jdbc.queryForList("SELECT id FROM knowledge_collections WHERE id=? AND owner_user_id=? AND NOT deleting FOR SHARE",collection,owner).isEmpty())return Map.of();
        var parameters=Map.of("owner",owner,"collection",collection,"documents",documentIds,
                "chunks",chunkIds);
        named.queryForList("""
                SELECT id FROM documents WHERE owner_user_id=:owner AND collection_id=:collection AND status='READY'
                AND id IN (:documents) ORDER BY id FOR SHARE
                """,parameters);
        String profileFilter=profile==null?"":" AND k.embedding_provider=:provider AND k.embedding_model=:model AND k.embedding_dimensions=:dimensions";
        var scopedParameters=new HashMap<String,Object>(parameters);
        if(profile!=null){scopedParameters.put("provider",profile.embeddingProvider());scopedParameters.put("model",profile.embeddingModel());scopedParameters.put("dimensions",profile.dimensions());}
        var rows=named.query("SELECT "+COLUMNS+",0.0 AS similarity "+(profile==null?JOIN.replace("search_chunks","document_chunks"):JOIN)+"""
                WHERE k.owner_user_id=:owner AND k.collection_id=:collection AND NOT c.deleting AND d.status='READY'
                  AND k.id IN (:chunks)
                """+profileFilter,scopedParameters,ROW);
        Map<UUID,RetrievedChunk> result=new HashMap<>();for(var row:rows)result.put(row.id(),row);return result;
    }
}
