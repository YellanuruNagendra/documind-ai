package com.documind.storage;

import java.io.IOException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.utility.DockerImageName;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(properties={"documind.auth.jwt-secret=test-only-signing-secret-at-least-32-bytes",
    "documind.documents.storage-provider=postgres","documind.documents.storage-max-bytes=128",
    "documind.ingestion.enabled=false"})
@Testcontainers
class PostgresDocumentStorageIT {
    @Container static final PostgreSQLContainer<?> DB=new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:0.8.1-pg16").asCompatibleSubstituteFor("postgres"));
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",DB::getJdbcUrl);
        registry.add("spring.datasource.username",DB::getUsername);
        registry.add("spring.datasource.password",DB::getPassword);
    }
    @Autowired DocumentStorage storage;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate transactions;
    @AfterEach void cleanup(){jdbc.update("DELETE FROM document_page_cache");jdbc.update("DELETE FROM document_blobs");}
    @Test void persistsAcrossAdapterRecreationAndReplacesOnlyPreview() throws Exception {
        UUID id=UUID.randomUUID();storage.writeSource(id,new byte[]{1,2});storage.writePreview(id,new byte[]{3});
        var restarted=new PostgresDocumentStorage(jdbc,transactions,128);
        assertThat(restarted.readSource(id)).containsExactly((byte)1,(byte)2);
        restarted.writePreview(id,new byte[]{4,5});
        assertThat(storage.readPreview(id)).containsExactly((byte)4,(byte)5);
        assertThatThrownBy(()->storage.writeSource(id,new byte[]{9})).isInstanceOf(IOException.class);
        assertThat(storage.readSource(id)).containsExactly((byte)1,(byte)2);
    }
    @Test void enforcesTotalCapacityAndAllowsSpaceReclamation() throws Exception {
        UUID first=UUID.randomUUID(),second=UUID.randomUUID();storage.writeSource(first,new byte[100]);
        assertThatThrownBy(()->storage.writeSource(second,new byte[29])).isInstanceOf(IOException.class);
        assertThatThrownBy(()->storage.readSource(second)).isInstanceOf(IOException.class);
        storage.writePreview(first,new byte[28]);storage.writePreview(first,new byte[1]);
        storage.writeSource(second,new byte[27]);storage.delete(first);
        assertThatThrownBy(()->storage.readPreview(first)).isInstanceOf(IOException.class);
        storage.delete(first);
    }
    @Test void participatesInUploadTransactionAndFindsOnlyOldOrphans() throws Exception {
        UUID rolledBack=UUID.randomUUID();
        transactions.executeWithoutResult(status->{
            try {storage.writeSource(rolledBack,new byte[]{1});}catch(IOException e){throw new java.io.UncheckedIOException(e);}
            status.setRollbackOnly();
        });
        assertThatThrownBy(()->storage.readSource(rolledBack)).isInstanceOf(IOException.class);
        UUID orphan=UUID.randomUUID();storage.writeSource(orphan,new byte[]{2});
        assertThat(storage.staleDirectories(Instant.now().minusSeconds(3600))).isEmpty();
        jdbc.update("UPDATE document_blobs SET created_at=now()-interval '2 hours' WHERE document_id=?",orphan);
        assertThat(storage.staleDirectories(Instant.now().minusSeconds(3600))).containsExactly(orphan);
    }
    @Test void pageCacheRoundTripsAndIsDeletedWithDocument() throws Exception {
        UUID id=UUID.randomUUID();
        assertThatThrownBy(()->storage.readPageCache(id,"p1-deadbeefdeadbeef.png")).isInstanceOf(IOException.class);
        storage.writePageCache(id,"p1-deadbeefdeadbeef.png",new byte[]{7,8});
        assertThat(storage.readPageCache(id,"p1-deadbeefdeadbeef.png")).containsExactly((byte)7,(byte)8);
        storage.writePageCache(id,"p1-deadbeefdeadbeef.png",new byte[]{9});
        assertThat(storage.readPageCache(id,"p1-deadbeefdeadbeef.png")).containsExactly((byte)9);
        assertThatThrownBy(()->storage.writePageCache(id,"../outside",new byte[]{1})).isInstanceOf(IOException.class);
        assertThatThrownBy(()->storage.writePageCache(id,"p2-deadbeefdeadbeef.png",new byte[2*1024*1024+1])).isInstanceOf(IOException.class);
        storage.delete(id);
        assertThatThrownBy(()->storage.readPageCache(id,"p1-deadbeefdeadbeef.png")).isInstanceOf(IOException.class);
    }
}
