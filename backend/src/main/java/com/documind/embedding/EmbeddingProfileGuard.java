package com.documind.embedding;

import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@DependsOnDatabaseInitialization
public class EmbeddingProfileGuard implements InitializingBean {
    private final JdbcTemplate jdbc;
    private final EmbeddingGateway embeddings;
    private final TransactionTemplate transactions;
    public EmbeddingProfileGuard(JdbcTemplate jdbc,EmbeddingGateway embeddings,TransactionTemplate transactions) {
        this.jdbc=jdbc; this.embeddings=embeddings; this.transactions=transactions;
    }
    @Override public void afterPropertiesSet() { ensureCompatible(); }
    public void ensureCompatible() {
        transactions.executeWithoutResult(status->{
            jdbc.update("INSERT INTO embedding_configuration(singleton,provider,model,dimensions) VALUES (true,?,?,?) ON CONFLICT DO NOTHING",
                    embeddings.provider(),embeddings.model(),embeddings.dimensions());
            var profile=jdbc.queryForMap("SELECT * FROM embedding_configuration WHERE singleton FOR UPDATE");
            boolean matches=embeddings.provider().equals(profile.get("provider")) && embeddings.model().equals(profile.get("model"))
                    && Integer.valueOf(embeddings.dimensions()).equals(profile.get("dimensions"));
            if(!matches) {
                if(jdbc.queryForObject("SELECT count(*) FROM document_chunks",Long.class)>0) {
                    throw new IllegalStateException("Embedding profile differs from indexed data. Delete/reindex existing documents before changing providers, models or dimensions.");
                }
                jdbc.update("UPDATE embedding_configuration SET provider=?,model=?,dimensions=? WHERE singleton",
                        embeddings.provider(),embeddings.model(),embeddings.dimensions());
            }
        });
    }
}
