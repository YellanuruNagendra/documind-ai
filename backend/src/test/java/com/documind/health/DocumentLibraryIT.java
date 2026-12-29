package com.documind.health;

import java.util.UUID;
import com.documind.auth.*;
import com.documind.storage.DocumentStorage;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.utility.DockerImageName;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"documind.auth.jwt-secret=library-test-signing-secret-at-least-32-bytes",
        "documind.auth.cookie-secure=false","documind.ingestion.enabled=false","documind.semantic.worker-enabled=false",
        "documind.documents.storage-provider=postgres","documind.documents.storage-max-bytes=128"})
@AutoConfigureMockMvc
@Testcontainers
@Transactional
class DocumentLibraryIT {
    @Container static final PostgreSQLContainer<?> DB=new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:0.8.1-pg16").asCompatibleSubstituteFor("postgres"));
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",DB::getJdbcUrl);registry.add("spring.datasource.username",DB::getUsername);
        registry.add("spring.datasource.password",DB::getPassword);
    }
    @Autowired MockMvc mvc; @Autowired AuthService auth; @Autowired JdbcTemplate jdbc;
    @Autowired DocumentStorage storage;
    record User(UUID id,String token) {}
    User user() {
        var response=auth.register(new AuthDtos.Register(UUID.randomUUID()+"@example.com","a-long-library-test-password","Library Test")).response();
        return new User(response.user().id(),response.accessToken());
    }
    UUID collection(User user,String name,boolean deleting) {
        UUID id=UUID.randomUUID();jdbc.update("INSERT INTO knowledge_collections(id,owner_user_id,name,deleting) VALUES (?,?,?,?)",id,user.id(),name,deleting);return id;
    }
    UUID document(User user,UUID collection,String name,String status) {
        UUID id=UUID.randomUUID();jdbc.update("""
                INSERT INTO documents(id,collection_id,owner_user_id,original_filename,mime_type,file_size,checksum,status)
                VALUES (?,?,?,?,?,1,?,?)
                """,id,collection,user.id(),name,"text/plain","a".repeat(64),status);return id;
    }
    @Test void listsAcrossCollectionsWithPaginationAndNeverIncludesOtherUsersOrDeletingCollections() throws Exception {
        User owner=user(),other=user();
        UUID first=collection(owner,"Research",false),second=collection(owner,"Interviews",false);
        document(owner,first,"alpha.pdf","READY");document(owner,second,"beta.txt","FAILED");
        document(other,collection(other,"Private",false),"secret.txt","READY");
        document(owner,collection(owner,"Being deleted",true),"removed.txt","READY");
        mvc.perform(get("/api/documents").header("Authorization","Bearer "+owner.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[*].collectionName",containsInAnyOrder("Research","Interviews")))
                .andExpect(jsonPath("$.items[*].document.name",containsInAnyOrder("alpha.pdf","beta.txt")));
        mvc.perform(get("/api/documents").param("size","1").param("page","1").header("Authorization","Bearer "+owner.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(2)).andExpect(jsonPath("$.items",hasSize(1)))
                .andExpect(jsonPath("$.page").value(1));
        mvc.perform(get("/api/documents").param("page","20").header("Authorization","Bearer "+owner.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items",empty())).andExpect(jsonPath("$.total").value(2));
    }
    @Test void appliesCaseInsensitiveLiteralFilenameSearchAndStatusBeforePagination() throws Exception {
        User owner=user();UUID first=collection(owner,"First",false),second=collection(owner,"Second",false);
        document(owner,first,"Quarterly REPORT.pdf","READY");document(owner,second,"Report draft.txt","FAILED");
        document(owner,second,"Budget 100%_final.txt","READY");
        mvc.perform(get("/api/documents").param("q","  REPORT  ").param("status","READY").param("size","1").header("Authorization","Bearer "+owner.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].document.name").value("Quarterly REPORT.pdf"));
        mvc.perform(get("/api/documents").param("q","%_").header("Authorization","Bearer "+owner.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].document.name").value("Budget 100%_final.txt"));
        mvc.perform(get("/api/documents").param("q","absent").header("Authorization","Bearer "+owner.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0)).andExpect(jsonPath("$.items",empty()));
    }
    @Test void requiresAuthenticationAndRejectsInvalidFiltersAndPagination() throws Exception {
        mvc.perform(get("/api/documents")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/storage")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/collections/"+UUID.randomUUID()+"/questions/examples")).andExpect(status().isUnauthorized());
        User owner=user();
        for(String[] input:new String[][]{{"status","INVALID"},{"page","-1"},{"size","0"},{"size","101"},{"q","x".repeat(256)}}) {
            mvc.perform(get("/api/documents").param(input[0],input[1]).header("Authorization","Bearer "+owner.token()))
                    .andExpect(status().isBadRequest());
        }
    }
    @Test void storageMeterCountsSharedSourcesPreviewsAndOrphansButScopesOwnBytes() throws Exception {
        User owner=user(),other=user();
        UUID first=document(owner,collection(owner,"Mine",false),"mine.txt","READY");
        UUID second=document(other,collection(other,"Other",false),"other.txt","READY");
        storage.writeSource(first,new byte[3]);storage.writePreview(first,new byte[2]);
        storage.writeSource(second,new byte[7]);storage.writeSource(UUID.randomUUID(),new byte[11]);
        storage.writePageCache(first,"p1-deadbeefdeadbeef.png",new byte[50]);
        mvc.perform(get("/api/storage").header("Authorization","Bearer "+owner.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.available").value(true))
                .andExpect(jsonPath("$.usedBytes").value(23)).andExpect(jsonPath("$.ownBytes").value(5))
                .andExpect(jsonPath("$.limitBytes").value(128));
        storage.writePreview(first,new byte[10]);
        mvc.perform(get("/api/storage").header("Authorization","Bearer "+owner.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.usedBytes").value(31)).andExpect(jsonPath("$.ownBytes").value(13));
        storage.delete(first);
        mvc.perform(get("/api/storage").header("Authorization","Bearer "+owner.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.usedBytes").value(18)).andExpect(jsonPath("$.ownBytes").value(0));
    }
    void chunk(User user,UUID collection,UUID document,String text) {
        jdbc.update("""
                INSERT INTO document_chunks(id,document_id,collection_id,owner_user_id,chunk_index,text,page_start,page_end,
                token_count,embedding_provider,embedding_model,embedding_dimensions,embedding,metadata)
                VALUES (?,?,?,?,0,?,1,1,1,'mock','documind-dev-hash-v1',64,?::vector,'{}'::jsonb)
                """,UUID.randomUUID(),document,collection,user.id(),text,"[1"+",0".repeat(63)+"]");
    }
    @Test void questionExamplesUseReadyOwnedEvidenceAndHideOtherCollections() throws Exception {
        User owner=user(),other=user();UUID collection=collection(owner,"Study",false);
        UUID ready=document(owner,collection,"shortcuts.pdf","READY"),failed=document(owner,collection,"failed.txt","FAILED");
        chunk(owner,collection,ready,"Shortcut # 13 – Average\nAn average example.");
        chunk(owner,collection,failed,"Shortcut #99 - Unready topic\n");
        mvc.perform(get("/api/collections/"+collection+"/questions/examples").header("Authorization","Bearer "+owner.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.questions",hasSize(2)))
                .andExpect(jsonPath("$.questions[0]").value("What is Shortcut #13 (Average)?"));
        mvc.perform(get("/api/collections/"+collection+"/questions/examples").header("Authorization","Bearer "+other.token()))
                .andExpect(status().isNotFound());
        UUID empty=collection(owner,"Empty",false);
        mvc.perform(get("/api/collections/"+empty+"/questions/examples").header("Authorization","Bearer "+owner.token()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.questions",empty()));
    }
}
