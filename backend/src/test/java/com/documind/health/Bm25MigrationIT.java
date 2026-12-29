package com.documind.health;

import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.utility.DockerImageName;
import static org.assertj.core.api.Assertions.*;

@Testcontainers
class Bm25MigrationIT {
    @Container static final PostgreSQLContainer<?> DB=new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:0.8.1-pg16").asCompatibleSubstituteFor("postgres"));
    @Test void upgradesV4BackfillsExistingChunksAndMaintainsAtomicUpdatesAndDeletion() {
        Flyway.configure().dataSource(DB.getJdbcUrl(),DB.getUsername(),DB.getPassword()).target("4").load().migrate();
        var jdbc=new JdbcTemplate(new DriverManagerDataSource(DB.getJdbcUrl(),DB.getUsername(),DB.getPassword()));
        UUID owner=UUID.randomUUID(),collection=UUID.randomUUID(),document=UUID.randomUUID(),chunk=UUID.randomUUID();
        jdbc.update("INSERT INTO app_users(id,email,password_hash,display_name) VALUES (?,'migration@example.com','fixture-hash','Fixture')",owner);
        jdbc.update("INSERT INTO knowledge_collections(id,owner_user_id,name) VALUES (?,?,'Migration')",collection,owner);
        jdbc.update("""
                INSERT INTO documents(id,collection_id,owner_user_id,original_filename,mime_type,file_size,checksum,status)
                VALUES (?,?,?,'fixture.txt','text/plain',30,?,'READY')
                """,document,collection,owner,"a".repeat(64));
        jdbc.update("""
                INSERT INTO document_chunks(id,document_id,collection_id,owner_user_id,chunk_index,text,page_start,page_end,token_count,embedding_provider,embedding_model,embedding_dimensions,embedding,metadata)
                VALUES (?,?,?,?,0,'Alpha alpha beta',1,1,3,'fixture','fixture',2,'[1,0]'::vector,'{}'::jsonb)
                """,chunk,document,collection,owner);
        var flyway=Flyway.configure().dataSource(DB.getJdbcUrl(),DB.getUsername(),DB.getPassword()).load();
        assertThat(flyway.migrate().migrationsExecuted).isGreaterThanOrEqualTo(1);flyway.validate();
        assertThat(Integer.parseInt(flyway.info().current().getVersion().getVersion())).isGreaterThanOrEqualTo(5);
        assertThat(jdbc.queryForObject("SELECT (bm25_stats->'terms'->>'alpha')::int FROM document_chunks WHERE id=?",Integer.class,chunk)).isEqualTo(2);
        jdbc.update("UPDATE document_chunks SET text='Beta beta beta' WHERE id=?",chunk);
        assertThat(jdbc.queryForObject("SELECT bm25_stats->'terms'->>'alpha' FROM document_chunks WHERE id=?",String.class,chunk)).isNull();
        assertThat(jdbc.queryForObject("SELECT (bm25_stats->>'length')::int FROM document_chunks WHERE id=?",Integer.class,chunk)).isEqualTo(3);
        assertThat(flyway.migrate().migrationsExecuted).isZero();
        jdbc.update("DELETE FROM documents WHERE id=?",document);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM document_chunks WHERE id=?",Integer.class,chunk)).isZero();
    }
}
