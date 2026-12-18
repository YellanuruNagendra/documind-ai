package com.documind.retrieval;

import java.util.*;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class Bm25RetrievalRepository {
    public record Hit(RetrievedChunk chunk,double score) {}
    private final NamedParameterJdbcTemplate jdbc;
    public Bm25RetrievalRepository(NamedParameterJdbcTemplate jdbc) {this.jdbc=jdbc;}
    @Transactional(readOnly=true,timeout=10)
    public List<Hit> search(UUID owner,UUID collection,String question,String vector,String provider,String model,int dimensions,
                            int limit,double k1,double b) {
        var parameters=new HashMap<String,Object>();parameters.put("owner",owner);parameters.put("collection",collection);
        parameters.put("question",question);parameters.put("vector",vector);parameters.put("provider",provider);parameters.put("model",model);
        parameters.put("dimensions",dimensions);parameters.put("limit",limit);parameters.put("k1",k1);parameters.put("b",b);
        return jdbc.query("WITH scoped AS MATERIALIZED (SELECT "+VectorRetrievalRepository.COLUMNS+",k.embedding,k.bm25_stats "+VectorRetrievalRepository.JOIN+"""
                WHERE k.owner_user_id=:owner AND k.collection_id=:collection AND NOT c.deleting AND d.status='READY'
                  AND k.embedding_provider=:provider AND k.embedding_model=:model AND k.embedding_dimensions=:dimensions
),
                query_terms AS MATERIALIZED (
                    SELECT term FROM jsonb_object_keys(documind_bm25_stats(:question)->'terms') AS term ORDER BY term LIMIT 64
                ), corpus AS (
                    SELECT count(*)::double precision AS n,avg((bm25_stats->>'length')::double precision) AS avgdl FROM scoped
                ), matches AS MATERIALIZED (
                    SELECT s.id,q.term,(s.bm25_stats->'terms'->>q.term)::double precision AS tf,
                           (s.bm25_stats->>'length')::double precision AS dl
                    FROM scoped s JOIN query_terms q ON jsonb_exists(s.bm25_stats->'terms',q.term)
                ), frequencies AS (
                    SELECT term,count(*)::double precision AS df FROM matches GROUP BY term
                ), scores AS (
                    SELECT m.id,sum(ln(1+(c.n-f.df+0.5)/(f.df+0.5)) *
                        (m.tf*(:k1+1))/(m.tf+:k1*(1-:b+:b*m.dl/nullif(c.avgdl,0)))) AS bm25_score
                    FROM matches m JOIN frequencies f ON f.term=m.term CROSS JOIN corpus c GROUP BY m.id
                )
                SELECT s.*,scores.bm25_score,1-(s.embedding <=> :vector::vector) AS similarity
                FROM scores JOIN scoped s ON s.id=scores.id WHERE scores.bm25_score>0
                ORDER BY scores.bm25_score DESC,s.id LIMIT :limit
                """,parameters,(rs,index)->new Hit(VectorRetrievalRepository.ROW.mapRow(rs,index),rs.getDouble("bm25_score")));
    }
}
