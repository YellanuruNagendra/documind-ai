package com.documind.health;

import java.nio.file.*;
import java.util.*;
import com.documind.auth.*;
import com.documind.document.*;
import com.documind.embedding.*;
import com.documind.ingestion.IngestionWorker;
import com.documind.retrieval.*;
import com.documind.storage.DocumentStorage;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.utility.DockerImageName;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"documind.auth.jwt-secret=test-only-signing-secret-at-least-32-bytes","documind.auth.cookie-secure=false","documind.ingestion.enabled=false","documind.semantic.worker-enabled=false","documind.ingestion.chunk-size=32","documind.ingestion.chunk-overlap=4"})
@AutoConfigureMockMvc @Testcontainers
class SemanticSearchIT {
 @Container static final PostgreSQLContainer<?> DB=new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:0.8.1-pg16").asCompatibleSubstituteFor("postgres"));
 static final Path STORAGE;
 static {try {STORAGE=Files.createTempDirectory("documind-semantic-it-");}catch(Exception e){throw new ExceptionInInitializerError(e);}}
 @DynamicPropertySource static void properties(DynamicPropertyRegistry r){r.add("spring.datasource.url",DB::getJdbcUrl);r.add("spring.datasource.username",DB::getUsername);r.add("spring.datasource.password",DB::getPassword);r.add("documind.documents.storage-path",STORAGE::toString);}
 @Autowired JdbcTemplate jdbc;@Autowired AuthService auth;@Autowired MockMvc mvc;@Autowired DocumentService docs;@Autowired DocumentDeletionService deletion;@Autowired DocumentStorage storage;@Autowired IngestionWorker ingestion;@Autowired SemanticIndexWorker worker;@Autowired SemanticSearchService search;@Autowired VectorRetrievalRepository retrieval;
 @MockitoBean SemanticEmbeddings semantic;
 @Autowired com.documind.rag.RagService rag;
 EmbeddingGateway target;
 record User(UUID id,String token,UUID collection){}
 User user() throws Exception {
  var session=auth.register(new AuthDtos.Register(UUID.randomUUID()+"@example.com","a-long-test-password","Semantic test"));
  UUID collection=UUID.randomUUID();jdbc.update("INSERT INTO knowledge_collections(id,owner_user_id,name) VALUES (?,?,'Semantic test')",collection,session.response().user().id());
  return new User(session.response().user().id(),session.response().accessToken(),collection);
 }
 UUID upload(User u,String text)throws Exception {var d=docs.upload(u.id(),u.collection(),new MockMultipartFile("file","semantic.txt","text/plain",text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));assertThat(ingestion.runOne()).isTrue();assertThat(docs.get(u.id(),d.id()).status()).isEqualTo("READY");return d.id();}
 void normal(){doAnswer(inv->((List<?>)inv.getArgument(0)).stream().map(x->new float[]{1,0,0}).toList()).when(target).embed(anyList());}
 long published(){return jdbc.queryForObject("SELECT count(*) FROM search_chunks WHERE embedding_provider='semantic-test'",Long.class);}
 @BeforeEach void setup(){target=mock(EmbeddingGateway.class);when(target.provider()).thenReturn("semantic-test");when(target.model()).thenReturn("semantic-test-v1");when(target.dimensions()).thenReturn(3);normal();when(semantic.configured()).thenReturn(true);when(semantic.gateway()).thenReturn(target);}
 @AfterEach void cleanup()throws Exception {for(UUID id:jdbc.queryForList("SELECT id FROM documents",UUID.class))storage.delete(id);jdbc.update("DELETE FROM document_chunks");jdbc.update("DELETE FROM documents");jdbc.update("DELETE FROM knowledge_collections");jdbc.update("DELETE FROM app_users");}
 @AfterAll static void files()throws Exception {try(var paths=Files.walk(STORAGE)){for(Path p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
 @Test void stagesVectorsThenAtomicallyPublishesWithoutChangingOriginalsChunksPagesOrLegacyProfile()throws Exception {
  var u=user();UUID document=upload(u,"Annual leave is twenty days.");byte[] original=storage.readSource(document);
  var before=jdbc.queryForList("SELECT * FROM document_chunks WHERE document_id=? ORDER BY chunk_index",document).toString();
  assertThat(search.rebuild(u.id(),u.collection()).state()).isEqualTo("QUEUED");assertThat(search.resolve(u.id(),u.collection()).provider()).isEqualTo("mock");
  when(target.embed(anyList())).thenAnswer(inv->{assertThat(published()).isZero();assertThat(search.resolve(u.id(),u.collection()).provider()).isEqualTo("mock");return ((List<?>)inv.getArgument(0)).stream().map(x->new float[]{1,0,0}).toList();});
  assertThat(worker.runOne()).isTrue();assertThat(search.status(u.id(),u.collection()).state()).isEqualTo("READY");assertThat(search.resolve(u.id(),u.collection())).isSameAs(target);
  assertThat(storage.readSource(document)).isEqualTo(original);assertThat(jdbc.queryForList("SELECT * FROM document_chunks WHERE document_id=? ORDER BY chunk_index",document).toString()).isEqualTo(before);
  assertThat(jdbc.queryForObject("SELECT provider FROM embedding_configuration",String.class)).isEqualTo("mock");
  var hits=retrieval.nearest(u.id(),u.collection(),"[1,0,0]",target.provider(),target.model(),3,5);assertThat(hits).hasSize(1);var hit=hits.getFirst();
  assertThat(hit.documentId()).isEqualTo(document);assertThat(hit.pageStart()).isEqualTo(1);assertThat(hit.ownerId()).isEqualTo(u.id());
  normal();var results=search.search(u.id(),u.collection(),"yearly vacation allowance");assertThat(results.searchMode()).isEqualTo("SEMANTIC");assertThat(results.passages().getFirst().excerpt()).contains("twenty days");
  var answer=rag.ask(u.id(),u.collection(),"How many days is annual leave?");assertThat(answer.status()).isEqualTo("ANSWERED");assertThat(answer.embeddingProvider()).isEqualTo("semantic-test");assertThat(answer.citations().getFirst().documentId()).isEqualTo(document);
 }
 @Test void everyOperationEnforcesOwnerAndAuthenticationAndValidatesQuestions()throws Exception {
  var u=user();var other=user();upload(u,"Annual leave is twenty days.");
  for(String suffix:List.of("/status","/reindex","/semantic","")){
   var call=suffix.equals("/status")?get("/api/collections/"+u.collection()+"/search"+suffix):suffix.equals("/semantic")?delete("/api/collections/"+u.collection()+"/search"+suffix):post("/api/collections/"+u.collection()+"/search"+suffix).contentType("application/json").content("{\"question\":\"annual leave\"}");
   mvc.perform(call.with(csrf()).header("Authorization","Bearer "+other.token())).andExpect(status().isNotFound());
  }
  mvc.perform(get("/api/collections/"+u.collection()+"/search/status")).andExpect(status().isUnauthorized());
  mvc.perform(post("/api/collections/"+u.collection()+"/search").with(csrf()).header("Authorization","Bearer "+u.token()).contentType("application/json").content("{\"question\":\"\"}")).andExpect(status().isBadRequest());
  verify(target,never()).embed(anyList());
 }
 @Test void providerFailureDuringRebuildKeepsPreviouslyPublishedIndexAndOriginalFile()throws Exception {
  var u=user();UUID doc=upload(u,"Annual leave is twenty days.");search.rebuild(u.id(),u.collection());worker.runOne();UUID active=jdbc.queryForObject("SELECT active_generation FROM semantic_index_jobs",UUID.class);
  byte[] original=storage.readSource(doc);search.rebuild(u.id(),u.collection());when(target.embed(anyList())).thenThrow(new IllegalStateException("synthetic provider error"));worker.runOne();
  assertThat(search.status(u.id(),u.collection()).state()).isEqualTo("FAILED");assertThat(search.status(u.id(),u.collection()).searchMode()).isEqualTo("SEMANTIC");assertThat(jdbc.queryForObject("SELECT active_generation FROM semantic_index_jobs",UUID.class)).isEqualTo(active);assertThat(published()).isEqualTo(1);assertThat(storage.readSource(doc)).isEqualTo(original);
 }
 @Test void failedPartialBatchIsNotPublishedAndRetryReplacesStagingData()throws Exception {
  var u=user();upload(u,"Annual leave is twenty days. Payroll is monthly. ".repeat(300));assertThat(docs.list(u.id(),u.collection(),0,10).items().getFirst().chunkCount()).isGreaterThan(32);
  search.rebuild(u.id(),u.collection());var calls=new java.util.concurrent.atomic.AtomicInteger();when(target.embed(anyList())).thenAnswer(inv->{if(calls.incrementAndGet()>1)throw new IllegalStateException("fixture outage");return ((List<?>)inv.getArgument(0)).stream().map(x->new float[]{1,0,0}).toList();});worker.runOne();
  assertThat(search.status(u.id(),u.collection()).state()).isEqualTo("FAILED");assertThat(published()).isZero();assertThat(search.resolve(u.id(),u.collection()).provider()).isEqualTo("mock");assertThat(jdbc.queryForObject("SELECT count(*) FROM semantic_vectors",Long.class)).isEqualTo(32);
  normal();search.rebuild(u.id(),u.collection());worker.runOne();assertThat(search.status(u.id(),u.collection()).searchMode()).isEqualTo("SEMANTIC");assertThat(search.status(u.id(),u.collection()).indexedChunks()).isEqualTo(search.status(u.id(),u.collection()).totalChunks());
 }
 @Test void newReadyDocumentsAutomaticallyRebuildAndDeletedDocumentsCannotBeResurrected()throws Exception {
  var u=user();upload(u,"Annual leave is twenty days.");search.rebuild(u.id(),u.collection());worker.runOne();UUID added=upload(u,"Payroll is monthly.");assertThat(search.resolve(u.id(),u.collection()).provider()).isEqualTo("mock");worker.runOne();assertThat(search.status(u.id(),u.collection()).searchMode()).isEqualTo("SEMANTIC");
  search.rebuild(u.id(),u.collection());when(target.embed(anyList())).thenAnswer(inv->{deletion.deleteDocument(u.id(),added);return ((List<?>)inv.getArgument(0)).stream().map(x->new float[]{1,0,0}).toList();});worker.runOne();assertThat(jdbc.queryForObject("SELECT count(*) FROM semantic_vectors WHERE document_id=?",Long.class,added)).isZero();assertThat(jdbc.queryForObject("SELECT count(*) FROM documents WHERE id=?",Long.class,added)).isZero();
 }
 @Test void disablingDuringProviderCallCancelsPromotionWithoutDeletingDocuments()throws Exception {
  var u=user();UUID doc=upload(u,"Annual leave is twenty days.");search.rebuild(u.id(),u.collection());when(target.embed(anyList())).thenAnswer(inv->{search.disable(u.id(),u.collection());return ((List<?>)inv.getArgument(0)).stream().map(x->new float[]{1,0,0}).toList();});worker.runOne();
  assertThat(search.status(u.id(),u.collection()).state()).isEqualTo("DISABLED");assertThat(published()).isZero();assertThat(docs.get(u.id(),doc).status()).isEqualTo("READY");
 }
 @ParameterizedTest @ValueSource(strings={"dimension","nan","zero","count"}) void invalidVectorsNeverPromote(String kind)throws Exception {
  var u=user();upload(u,"Annual leave is twenty days.");search.rebuild(u.id(),u.collection());when(target.embed(anyList())).thenReturn(kind.equals("count")?List.of():List.of(kind.equals("dimension")?new float[]{1}:kind.equals("nan")?new float[]{Float.NaN,0,0}:new float[]{0,0,0}));worker.runOne();assertThat(search.status(u.id(),u.collection()).state()).isEqualTo("FAILED");assertThat(published()).isZero();
 }
 @Test void expiredLeaseResumesAndCollectionDeletionCascadesAllSemanticData()throws Exception {
  var u=user();upload(u,"Annual leave is twenty days.");search.rebuild(u.id(),u.collection());jdbc.update("UPDATE semantic_index_jobs SET status='PROCESSING',attempts=1,job_token=gen_random_uuid(),lease_until=now()-interval '1 minute'");worker.runOne();assertThat(search.status(u.id(),u.collection()).state()).isEqualTo("READY");deletion.deleteCollection(u.id(),u.collection());assertThat(jdbc.queryForObject("SELECT count(*) FROM semantic_vectors",Long.class)).isZero();assertThat(jdbc.queryForObject("SELECT count(*) FROM semantic_index_jobs",Long.class)).isZero();
 }
 @Test void unconfiguredServiceFailsClearlyAndRebuildQuotaIsEnforced()throws Exception {
  var u=user();when(semantic.configured()).thenReturn(false);
  mvc.perform(post("/api/collections/"+u.collection()+"/search/reindex").with(csrf()).header("Authorization","Bearer "+u.token())).andExpect(status().isServiceUnavailable());
  when(semantic.configured()).thenReturn(true);for(int i=0;i<10;i++)jdbc.update("INSERT INTO semantic_index_events(owner_user_id) VALUES (?)",u.id());
  mvc.perform(post("/api/collections/"+u.collection()+"/search/reindex").with(csrf()).header("Authorization","Bearer "+u.token())).andExpect(status().isTooManyRequests());
 }
}
