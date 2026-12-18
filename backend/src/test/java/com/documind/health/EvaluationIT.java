package com.documind.health;

import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import com.documind.auth.*;
import com.documind.document.DocumentDeletionService;
import com.documind.ingestion.IngestionWorker;
import com.documind.embedding.EmbeddingGateway;
import com.documind.llm.LlmGateway;
import com.documind.storage.DocumentStorage;
import com.documind.rag.RagDtos;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.*;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.utility.DockerImageName;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"documind.auth.jwt-secret=test-only-signing-secret-at-least-32-bytes","documind.ingestion.enabled=false","documind.evaluation.enabled=true"})
@AutoConfigureMockMvc @Testcontainers
class EvaluationIT {
    @Container static final PostgreSQLContainer<?> DB=new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:0.8.1-pg16").asCompatibleSubstituteFor("postgres"));
    static final Path STORAGE;
    static {try{STORAGE=Files.createTempDirectory("documind-eval-it-");}catch(IOException e){throw new ExceptionInInitializerError(e);}}
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry){registry.add("spring.datasource.url",DB::getJdbcUrl);registry.add("spring.datasource.username",DB::getUsername);registry.add("spring.datasource.password",DB::getPassword);registry.add("documind.documents.storage-path",STORAGE::toString);}
    @Autowired MockMvc mvc;@Autowired ObjectMapper json;@Autowired JdbcTemplate jdbc;@Autowired AuthService auth;@Autowired IngestionWorker worker;@Autowired DocumentStorage storage;@Autowired DocumentDeletionService deletion;
    @MockitoSpyBean LlmGateway llm;@MockitoSpyBean EmbeddingGateway embeddings;
    record User(UUID id,String access,UUID collection){}
    static final String QUESTION="How many days is annual leave?",FACT="Annual leave is twenty days.";
    User user(){var token=auth.register(new AuthDtos.Register(UUID.randomUUID()+"@example.com","a-long-test-password","Evaluation test"));UUID collection=UUID.randomUUID();jdbc.update("INSERT INTO knowledge_collections(id,owner_user_id,name) VALUES (?,?,'Evaluation')",collection,token.response().user().id());return new User(token.response().user().id(),token.response().accessToken(),collection);}
    UUID upload(User user,String name,String text) throws Exception{
        var result=mvc.perform(multipart("/api/collections/"+user.collection()+"/documents").file(new MockMultipartFile("file",name,"text/plain",text.getBytes(StandardCharsets.UTF_8))).header("Authorization","Bearer "+user.access())).andExpect(status().isAccepted()).andReturn();
        UUID id=UUID.fromString(json.readTree(result.getResponse().getContentAsString()).get("id").asText());assertThat(worker.runOne()).isTrue();return id;
    }
    ResultActions ask(User user,UUID collection) throws Exception{return mvc.perform(post("/api/collections/"+collection+"/evaluation/questions").header("Authorization","Bearer "+user.access()).contentType("application/json").content(json.writeValueAsString(Map.of("question",QUESTION))));}
    JsonNode body(ResultActions action) throws Exception{return json.readTree(action.andReturn().getResponse().getContentAsString());}
    @AfterEach void cleanup() throws Exception{reset(llm,embeddings);for(UUID id:jdbc.queryForList("SELECT id FROM documents",UUID.class))storage.delete(id);jdbc.update("DELETE FROM document_chunks");jdbc.update("DELETE FROM documents");jdbc.update("DELETE FROM knowledge_collections");jdbc.update("DELETE FROM app_users");}
    @AfterAll static void removeStorage() throws IOException{try(var paths=Files.walk(STORAGE)){for(Path path:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
    @Test void exportsEveryDisclosedContextIncludingUncitedEvidenceFromTheActualProviderCall() throws Exception{
        User user=user();upload(user,"policy.txt",FACT);upload(user,"requests.txt","Annual leave requests are reviewed every month.");
        doAnswer(call->{List<com.documind.retrieval.EvidenceSource> sources=call.getArgument(1);var source=sources.stream().filter(item->item.text().contains(FACT)).findFirst().orElseThrow();
            return json.writeValueAsString(Map.of("answerable",true,"claims",List.of(Map.of("text","According to the documents, "+FACT,"sourceId",source.id(),"quote",FACT))));}).when(llm).generateAnswer(anyString(),anyList());
        var trace=body(ask(user,user.collection()).andExpect(status().isOk()));assertThat(trace.get("contextStage").asText()).isEqualTo("GENERATION_INPUT");assertThat(trace.get("generationInvoked").asBoolean()).isTrue();
        assertThat(trace.get("contexts")).hasSize(2);assertThat(trace.get("answer").get("citations")).hasSize(1);
        List<String> disclosed=new ArrayList<>();trace.get("contexts").forEach(source->{disclosed.add(source.get("text").asText());assertThat(source.get("ownerId").asText()).isEqualTo(user.id().toString());assertThat(source.get("collectionId").asText()).isEqualTo(user.collection().toString());assertThat(source.get("documentChecksum").asText()).hasSize(64);});
        verify(llm).generateAnswer(eq(QUESTION),argThat(sources->sources.stream().map(com.documind.retrieval.EvidenceSource::text).toList().equals(disclosed)));
        assertThat(trace.get("configuration").get("retrieval").get("rrfK").asInt()).isEqualTo(60);assertThat(trace.toString()).doesNotContain("apiKey","jwt-secret","baseUrl");
    }
    @Test void emptyEvidenceExportsNoFakeContextOrSemanticScoreAndSkipsProviders() throws Exception{
        User user=user();clearInvocations(llm,embeddings);var trace=body(ask(user,user.collection()).andExpect(status().isOk()));
        assertThat(trace.get("contexts")).isEmpty();assertThat(trace.get("generationInvoked").asBoolean()).isFalse();assertThat(trace.get("answer").get("answer").asText()).isEqualTo(RagDtos.ABSTENTION);
        assertThat(trace.has("ragas")).isFalse();verify(llm,never()).generateAnswer(anyString(),anyList());verify(embeddings,never()).embed(anyList());
    }
    @Test void configurationAllowsModePreflightWithoutAnyProviderOrQuestionQuotaUse() throws Exception{
        User user=user();var config=body(mvc.perform(get("/api/evaluation/configuration").header("Authorization","Bearer "+user.access())).andExpect(status().isOk()));
        assertThat(config.get("llmProvider").asText()).isEqualTo("mock");assertThat(config.get("embeddingProvider").asText()).isEqualTo("mock");assertThat(config.get("developmentMode").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM rag_request_events",Integer.class)).isZero();verify(llm,never()).generateAnswer(anyString(),anyList());verify(embeddings,never()).embed(anyList());
    }
    @Test void anotherUserCannotCollectContextsFromAnOwnedCollection() throws Exception{
        User alice=user(),bob=user();upload(alice,"private.txt",FACT);clearInvocations(llm,embeddings);
        ask(bob,alice.collection()).andExpect(status().isNotFound());verify(llm,never()).generateAnswer(anyString(),anyList());verify(embeddings,never()).embed(anyList());
    }
    @Test void providerErrorsAreNotExportedAsAbstentionsOrContextSnapshots() throws Exception{
        User user=user();upload(user,"private.txt",FACT);doThrow(new RuntimeException("private-provider-key")).when(llm).generateAnswer(anyString(),anyList());
        var error=body(ask(user,user.collection()).andExpect(status().isServiceUnavailable()));assertThat(error.toString()).doesNotContain(FACT,"private-provider-key","contexts");
    }
    @Test void deletionDuringGenerationRefusesToExportStaleContext() throws Exception{
        User user=user();UUID document=upload(user,"private.txt",FACT);var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
        doAnswer(call->{entered.countDown();if(!release.await(10,TimeUnit.SECONDS))throw new IllegalStateException("Test timeout");return call.callRealMethod();}).when(llm).generateAnswer(anyString(),anyList());
        try(var executor=Executors.newSingleThreadExecutor()){
            var future=executor.submit(()->ask(user,user.collection()));try{assertThat(entered.await(5,TimeUnit.SECONDS)).isTrue();deletion.deleteDocument(user.id(),document);}finally{release.countDown();}
            future.get(10,TimeUnit.SECONDS).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("EVALUATION_SOURCE_CHANGED"))
                    .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(FACT))));
        }
    }
}
