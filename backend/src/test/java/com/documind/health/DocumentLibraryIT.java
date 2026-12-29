package com.documind.health;

import java.util.UUID;
import com.documind.auth.*;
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
        "documind.auth.cookie-secure=false","documind.ingestion.enabled=false","documind.semantic.worker-enabled=false"})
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
        User owner=user();
        for(String[] input:new String[][]{{"status","INVALID"},{"page","-1"},{"size","0"},{"size","101"},{"q","x".repeat(256)}}) {
            mvc.perform(get("/api/documents").param(input[0],input[1]).header("Authorization","Bearer "+owner.token()))
                    .andExpect(status().isBadRequest());
        }
    }
}
