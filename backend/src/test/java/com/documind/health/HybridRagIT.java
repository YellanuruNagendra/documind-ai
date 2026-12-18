package com.documind.health;

import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import com.documind.auth.*;
import com.documind.document.DocumentDeletionService;
import com.documind.embedding.*;
import com.documind.llm.LlmGateway;
import com.documind.rag.RagDtos;
import com.documind.reranking.Reranker;
import com.documind.retrieval.*;
import com.fasterxml.jackson.databind.*;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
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

@SpringBootTest(properties={"documind.auth.jwt-secret=test-only-signing-secret-at-least-32-bytes","documind.ingestion.enabled=false",
        "documind.rag.rerank-enabled=true","documind.rerank.cohere-key=fixture-key","documind.rerank.model=fixture-model",
        "documind.documents.storage-path=${java.io.tmpdir}/documind-hybrid-test-fixtures"})
@AutoConfigureMockMvc @Testcontainers
class HybridRagIT {
    @Container static final PostgreSQLContainer<?> DB=new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:0.8.1-pg16").asCompatibleSubstituteFor("postgres"));
    static final ObjectMapper JSON=new ObjectMapper();
    static final List<JsonNode> REQUESTS=new CopyOnWriteArrayList<>();
    static final AtomicReference<String> MODE=new AtomicReference<>("normal"),TARGET=new AtomicReference<>("");
    static final HttpServer SERVER;
    static {
        try {
            SERVER=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            SERVER.createContext("/v2/rerank",exchange->{
                var request=JSON.readTree(exchange.getRequestBody());REQUESTS.add(request);String mode=MODE.get();
                int status=mode.equals("unavailable")?503:200;
                List<Map<String,Object>> results=new ArrayList<>();int count=request.get("documents").size();
                for(int index=0;index<count;index++)results.add(Map.of("index",index,"relevance_score",
                        !mode.equals("weak") && request.get("documents").get(index).asText().contains(TARGET.get())?0.95:0.01));
                results.sort(Comparator.<Map<String,Object>>comparingDouble(item->((Number)item.get("relevance_score")).doubleValue()).reversed());
                if(mode.equals("invalid"))results=List.of(Map.of("index",99999,"relevance_score",0.99));
                byte[] body=JSON.writeValueAsBytes(Map.of("results",results.stream().limit(request.get("top_n").asInt()).toList()));
                exchange.getResponseHeaders().set("Content-Type","application/json");exchange.sendResponseHeaders(status,body.length);exchange.getResponseBody().write(body);exchange.close();
            });SERVER.start();
        }catch(java.io.IOException exception){throw new ExceptionInInitializerError(exception);}
    }
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",DB::getJdbcUrl);registry.add("spring.datasource.username",DB::getUsername);registry.add("spring.datasource.password",DB::getPassword);
        registry.add("documind.rerank.base-url",()->"http://127.0.0.1:"+SERVER.getAddress().getPort());
    }
    @Autowired JdbcTemplate jdbc;@Autowired Bm25RetrievalRepository bm25;@Autowired VectorRetrievalRepository vectors;
    @Autowired com.documind.rag.RagSettings ragSettings;@Autowired HybridRetriever hybrid;
    @Autowired MockMvc mvc;@Autowired AuthService auth;@Autowired DocumentDeletionService deletion;
    @MockitoSpyBean EmbeddingGateway embeddings;@MockitoSpyBean LlmGateway llm;@MockitoSpyBean Reranker reranker;
    record User(UUID id,String access,UUID collection) {}
    record Chunk(UUID id,UUID document) {}
    User user() {
        var token=auth.register(new AuthDtos.Register(UUID.randomUUID()+"@example.com","a-long-test-password","Hybrid Test"));
        UUID collection=UUID.randomUUID();jdbc.update("INSERT INTO knowledge_collections(id,owner_user_id,name) VALUES (?,?,?)",collection,token.response().user().id(),"Fixture collection");
        return new User(token.response().user().id(),token.response().accessToken(),collection);
    }
    float[] vector(int axis){float[] vector=new float[64];vector[axis]=1;return vector;}
    Chunk seed(User user,String text,int axis) {
        UUID doc=UUID.randomUUID(),chunk=UUID.randomUUID();
        jdbc.update("""
                INSERT INTO documents(id,collection_id,owner_user_id,original_filename,mime_type,file_size,checksum,status,page_kind,page_count,chunk_count,embedding_provider,embedding_model,embedding_dimensions)
                VALUES (?,?,?,'fixture.pdf','application/pdf',100,?,'READY','ORIGINAL_PDF',2,1,?,?,?)
                """,doc,user.collection(),user.id(),"a".repeat(64),embeddings.provider(),embeddings.model(),embeddings.dimensions());
        jdbc.update("""
                INSERT INTO document_chunks(id,document_id,collection_id,owner_user_id,chunk_index,text,page_start,page_end,token_count,embedding_provider,embedding_model,embedding_dimensions,embedding,metadata)
                VALUES (?,?,?,?,0,?,2,2,1,?,?,?,?::vector,'{}'::jsonb)
                """,chunk,doc,user.collection(),user.id(),text,embeddings.provider(),embeddings.model(),embeddings.dimensions(),SpringAiEmbeddingGateway.vectorLiteral(vector(axis)));
        return new Chunk(chunk,doc);
    }
    List<Bm25RetrievalRepository.Hit> search(User user,String question) {
        return bm25.search(user.id(),user.collection(),question,SpringAiEmbeddingGateway.vectorLiteral(vector(0)),embeddings.provider(),embeddings.model(),64,20,1.2,0.75);
    }
    JsonNode ask(User user,String question) throws Exception {
        return JSON.readTree(mvc.perform(post("/api/collections/"+user.collection()+"/questions").header("Authorization","Bearer "+user.access())
                .contentType("application/json").content(JSON.writeValueAsString(Map.of("question",question)))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }
    @BeforeEach void setup(){MODE.set("normal");TARGET.set("Annual leave is twenty days.");REQUESTS.clear();}
    @AfterEach void cleanup() {
        reset(embeddings,llm,reranker);jdbc.update("DELETE FROM document_chunks");jdbc.update("DELETE FROM documents");jdbc.update("DELETE FROM knowledge_collections");jdbc.update("DELETE FROM app_users");
    }
    @AfterAll static void stop(){SERVER.stop(0);}
    @Test void bm25UsesActualTfLengthIdfAndScopedCorpusStatistics() {
        User user=user();var first=seed(user,"quasar quasar alpha",0);var second=seed(user,"quasar beta beta beta beta beta",1);seed(user,"gamma",1);
        var hits=search(user,"QUASAR");assertThat(hits).extracting(hit->hit.chunk().id()).containsExactly(first.id(),second.id());
        double expected=Math.log(1+(3-2+0.5)/(2+0.5))*(2*2.2)/(2+1.2*(1-0.75+0.75*3/(10.0/3)));
        assertThat(hits.getFirst().score()).isCloseTo(expected,within(1e-12));
        double expectedSecond=Math.log(1+(3-2+0.5)/(2+0.5))*2.2/(1+1.2*(1-0.75+0.75*6/(10.0/3)));
        assertThat(hits.get(1).score()).isCloseTo(expectedSecond,within(1e-12));
        // With b=0 there is no length penalty; k1 still controls saturation for repeated terms.
        var unnormalized=bm25.search(user.id(),user.collection(),"quasar",SpringAiEmbeddingGateway.vectorLiteral(vector(0)),
                embeddings.provider(),embeddings.model(),64,20,1.2,0);
        assertThat(unnormalized).extracting(hit->hit.chunk().id()).containsExactly(first.id(),second.id());
        double idf=Math.log(1+(3-2+0.5)/(2+0.5));
        assertThat(unnormalized.getFirst().score()).isCloseTo(idf*4.4/3.2,within(1e-12));
        assertThat(unnormalized.get(1).score()).isCloseTo(idf,within(1e-12));
        User foreign=user();seed(foreign,"quasar ".repeat(400),0);
        assertThat(search(user,"quasar").getFirst().score()).isEqualTo(hits.getFirst().score());
    }
    @Test void storedFrequenciesAreUncappedAndQueriesShareUnicodeCaseAndIdentifierTokenization() {
        User user=user();var row=seed(user,"quasar ".repeat(410)+"CAFÉ ZXQ-491",1);
        assertThat(jdbc.queryForObject("SELECT (bm25_stats->'terms'->>'quasar')::int FROM document_chunks WHERE id=?",Integer.class,row.id())).isEqualTo(410);
        assertThat(jdbc.queryForObject("SELECT (bm25_stats->>'length')::int FROM document_chunks WHERE id=?",Integer.class,row.id())).isEqualTo(413);
        assertThat(search(user,"café zxq-491")).extracting(hit->hit.chunk().id()).containsExactly(row.id());
        assertThat(search(user,"???' OR 1=1 --")).isEmpty();
        assertThat(search(user,"   ")).isEmpty();assertThat(search(user,"nonexistentterm")).isEmpty();
    }
    @Test void exactKeywordRescuesWeakVectorAndActualRerankOrderReachesValidatedAnswer() throws Exception {
        User user=user();var relevant=seed(user,"Annual leave is twenty days.",1);seed(user,"Annual report is filed monthly.",0);
        doReturn(List.of(vector(0))).when(embeddings).embed(List.of("How many days is annual leave?"));
        var answer=ask(user,"How many days is annual leave?");assertThat(answer.get("status").asText()).isEqualTo("ANSWERED");
        var citation=answer.get("citations").get(0);assertThat(citation.get("chunkId").asText()).isEqualTo(relevant.id().toString());
        assertThat(citation.get("similarity").asDouble()).isZero();assertThat(citation.get("bm25Score").asDouble()).isGreaterThan(0);
        assertThat(citation.get("fusionScore").asDouble()).isGreaterThan(0);assertThat(citation.get("rerankScore").asDouble()).isEqualTo(0.95);
        assertThat(citation.get("excerpt").asText()).isEqualTo("Annual leave is twenty days.");assertThat(citation.get("pageStart").asInt()).isEqualTo(2);
        assertThat(answer.get("retrieval").get("strategy").asText()).isEqualTo("HYBRID_RRF");
        assertThat(answer.get("retrieval").get("rerankStatus").asText()).isEqualTo("APPLIED");assertThat(REQUESTS).hasSize(1);
        verify(llm).generateAnswer(anyString(),argThat(sources->sources.getFirst().chunk().id().equals(relevant.id()) && sources.size()==1));
    }
    @Test void vectorParaphraseWithoutAnyLexicalOverlapStillReachesReranker() throws Exception {
        User user=user();String question="How many vacation days are employees entitled to?";String fact="Annual leave allowance is twenty.";
        var relevant=seed(user,fact,0);TARGET.set(fact);doReturn(List.of(vector(0))).when(embeddings).embed(List.of(question));
        assertThat(search(user,question)).isEmpty();
        var answer=ask(user,question);assertThat(answer.get("retrieval").get("bm25Count").asInt()).isZero();assertThat(REQUESTS).hasSize(1);
        assertThat(REQUESTS.getFirst().get("documents").get(0).asText()).isEqualTo(fact);
        verify(llm).generateAnswer(eq(question),argThat(sources->sources.getFirst().chunk().id().equals(relevant.id())));
        // The development chat fixture has no paraphrase semantics; no real-model quality is asserted.
        assertThat(answer.get("answer").asText()).isEqualTo(RagDtos.ABSTENTION);
    }
    @Test void excludesOtherOwnersCollectionsPendingDocumentsAndIncompatibleProfilesBeforeBothStages() throws Exception {
        User alice=user(),bob=user();var good=seed(alice,TARGET.get(),0);var foreign=seed(bob,TARGET.get()+" BOB-SECRET",0);
        UUID extra=UUID.randomUUID();jdbc.update("INSERT INTO knowledge_collections(id,owner_user_id,name) VALUES (?,?,'Other')",extra,alice.id());
        var other=seed(new User(alice.id(),alice.access(),extra),TARGET.get()+" OTHER-COLLECTION",0);
        var pending=seed(alice,TARGET.get()+" NOT-READY",0);jdbc.update("UPDATE documents SET status='PROCESSING' WHERE id=?",pending.document());
        var incompatible=seed(alice,TARGET.get()+" WRONG-PROFILE",0);jdbc.update("UPDATE document_chunks SET embedding_model='other-model' WHERE id=?",incompatible.id());
        assertThat(search(alice,"annual leave")).extracting(hit->hit.chunk().id()).containsExactly(good.id());
        doReturn(List.of(vector(0))).when(embeddings).embed(anyList());var answer=ask(alice,"How many days is annual leave?");
        assertThat(answer.get("citations")).hasSize(1);assertThat(REQUESTS).hasSize(1);assertThat(REQUESTS.getFirst().get("documents")).hasSize(1);
        assertThat(REQUESTS.getFirst().toString()).doesNotContain("SECRET","OTHER-COLLECTION","NOT-READY","WRONG-PROFILE");
        assertThat(answer.get("retrieval").get("mergedCount").asInt()).isEqualTo(1);
        int calls=REQUESTS.size();
        mvc.perform(post("/api/collections/"+alice.collection()+"/questions").header("Authorization","Bearer "+bob.access()).contentType("application/json").content("{\"question\":\"Annual leave?\"}"))
                .andExpect(status().isNotFound());assertThat(REQUESTS).hasSize(calls);
    }
    @Test void weakRerankEvidenceAbstainsAndEmptyCollectionsNeverCallReranker() throws Exception {
        User user=user();assertThat(ask(user,"Annual leave?").get("answer").asText()).isEqualTo(RagDtos.ABSTENTION);assertThat(REQUESTS).isEmpty();
        seed(user,TARGET.get(),0);MODE.set("weak");doReturn(List.of(vector(0))).when(embeddings).embed(anyList());clearInvocations(llm);
        var answer=ask(user,"Annual leave?");assertThat(answer.get("answer").asText()).isEqualTo(RagDtos.ABSTENTION);assertThat(answer.get("citations")).isEmpty();
        verify(llm,never()).generateAnswer(anyString(),anyList());
    }
    @Test void rerankOutagesAndFabricatedIndexesFailSafelyWithoutCallingChat() throws Exception {
        User user=user();seed(user,TARGET.get(),0);doReturn(List.of(vector(0))).when(embeddings).embed(anyList());
        for(String mode:List.of("unavailable","invalid")) {
            MODE.set(mode);mvc.perform(post("/api/collections/"+user.collection()+"/questions").header("Authorization","Bearer "+user.access())
                    .contentType("application/json").content("{\"question\":\"Annual leave?\"}"))
                    .andExpect(status().is(mode.equals("unavailable")?503:502))
                    .andExpect(jsonPath("$.code").value(mode.equals("unavailable")?"RERANK_PROVIDER_UNAVAILABLE":"INVALID_RERANK_RESPONSE"));
        }
        verify(llm,never()).generateAnswer(anyString(),anyList());assertThat(REQUESTS).hasSize(3);
    }
    @Test void deletionDuringRerankingInvalidatesCitationsAndRemovesFutureBm25Evidence() throws Exception {
        User user=user();var doc=seed(user,TARGET.get(),0);doReturn(List.of(vector(0))).when(embeddings).embed(anyList());
        doAnswer(call->{var results=call.callRealMethod();deletion.deleteDocument(user.id(),doc.document());return results;})
                .when(reranker).rerank(anyString(),anyList(),anyInt());
        var answer=ask(user,"How many days is annual leave?");assertThat(answer.get("answer").asText()).isEqualTo(RagDtos.ABSTENTION);assertThat(answer.get("citations")).isEmpty();
        assertThat(search(user,"annual leave")).isEmpty();int previous=REQUESTS.size();
        assertThat(ask(user,"Annual leave?").get("answer").asText()).isEqualTo(RagDtos.ABSTENTION);assertThat(REQUESTS).hasSize(previous);
    }
    @Test void evaluatesCuratedAlgorithmFixturesAndWritesAnExplicitlyScopedReport() throws Exception {
        User user=user();JsonNode dataset;
        try(var input=getClass().getResourceAsStream("/retrieval-cases.json")){dataset=JSON.readTree(input);}
        var cases=dataset.get("cases");List<UUID> expected=new ArrayList<>();int index=0;
        for(var item:cases) {
            var row=seed(user,item.get("text").asText(),item.get("axis").asInt());UUID stable=new UUID(0,++index);
            jdbc.update("UPDATE document_chunks SET id=? WHERE id=?",stable,row.id());expected.add(stable);
        }
        for(int id:List.of(90,91)) {
            var row=seed(user,"Unrelated telemetry shipping metrics.",0);jdbc.update("UPDATE document_chunks SET id=? WHERE id=?",new UUID(0,id),row.id());
        }
        var noRerank=new HybridRetriever(vectors,bm25,new RetrievalSettings(true,20,40,1.2,0.75,0.1,60,false,5,0.1),ragSettings,reranker);
        List<Map<String,Object>> rows=new ArrayList<>();double vectorMrr=0,hybridMrr=0,rerankMrr=0;index=0;
        for(var item:cases) {
            String question=item.get("question").asText(),query=SpringAiEmbeddingGateway.vectorLiteral(vector(item.get("queryAxis").asInt()));
            UUID relevant=expected.get(index++);TARGET.set(item.get("text").asText());
            var vectorIds=vectors.nearest(user.id(),user.collection(),query,embeddings.provider(),embeddings.model(),64,20).stream()
                    .filter(chunk->chunk.similarity()>=ragSettings.minSimilarity()).map(RetrievedChunk::id).toList();
            var hybridIds=noRerank.retrieve(user.id(),user.collection(),question,query,embeddings.provider(),embeddings.model(),64).candidates().stream().map(candidate->candidate.chunk().id()).toList();
            var rerankIds=hybrid.retrieve(user.id(),user.collection(),question,query,embeddings.provider(),embeddings.model(),64).candidates().stream().map(candidate->candidate.chunk().id()).toList();
            double v=reciprocalRank(vectorIds,relevant),h=reciprocalRank(hybridIds,relevant),r=reciprocalRank(rerankIds,relevant);
            vectorMrr+=v;hybridMrr+=h;rerankMrr+=r;rows.add(Map.of("question",question,"vectorReciprocalRank",v,"hybridReciprocalRank",h,"scriptedCohereReciprocalRank",r));
        }
        Map<String,Object> report=Map.of("scope",dataset.get("scope").asText(),"cases",rows,"vectorMrr",vectorMrr/cases.size(),
                "hybridMrr",hybridMrr/cases.size(),"scriptedCohereMrr",rerankMrr/cases.size(),"liveCohereQualityVerified",false);
        java.nio.file.Files.writeString(java.nio.file.Path.of("target","hybrid-retrieval-evaluation.json"),JSON.writerWithDefaultPrettyPrinter().writeValueAsString(report));
        assertThat(hybridMrr).isGreaterThan(vectorMrr);assertThat(rerankMrr).isGreaterThanOrEqualTo(hybridMrr);
    }
    double reciprocalRank(List<UUID> ids,UUID expected){int index=ids.indexOf(expected);return index<0?0:1.0/(index+1);}
}
