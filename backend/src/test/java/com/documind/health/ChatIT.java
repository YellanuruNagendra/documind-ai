package com.documind.health;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import javax.imageio.ImageIO;
import com.documind.auth.*;
import com.documind.document.DocumentDeletionService;
import com.documind.ingestion.IngestionWorker;
import com.documind.llm.LlmGateway;
import com.documind.rag.*;
import com.documind.storage.DocumentStorage;
import com.fasterxml.jackson.databind.*;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.font.*;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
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

@SpringBootTest(properties={"documind.auth.jwt-secret=test-only-signing-secret-at-least-32-bytes","documind.auth.cookie-secure=false","documind.ingestion.enabled=false"})
@AutoConfigureMockMvc @Testcontainers
class ChatIT {
    @Container static final PostgreSQLContainer<?> DB=new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:0.8.1-pg16").asCompatibleSubstituteFor("postgres"));
    static final Path STORAGE;
    static {try{STORAGE=Files.createTempDirectory("documind-chat-it-");}catch(IOException e){throw new ExceptionInInitializerError(e);}}
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry){
        registry.add("spring.datasource.url",DB::getJdbcUrl);registry.add("spring.datasource.username",DB::getUsername);registry.add("spring.datasource.password",DB::getPassword);
        registry.add("documind.documents.storage-path",STORAGE::toString);
    }
    @Autowired MockMvc mvc;@Autowired ObjectMapper json;@Autowired JdbcTemplate jdbc;@Autowired AuthService auth;
    @Autowired IngestionWorker worker;@MockitoSpyBean DocumentStorage storage;@Autowired DocumentDeletionService deletion;
    @MockitoSpyBean LlmGateway llm;@MockitoSpyBean RagService rag;
    static final String QUESTION="How many days is annual leave?",FACT="Annual leave is twenty days.";
    record User(UUID id,String access,UUID collection) {}
    User user() throws Exception {
        var token=auth.register(new AuthDtos.Register(UUID.randomUUID()+"@example.com","a-long-test-password","Chat test"));
        UUID collection=UUID.fromString(body(mvc.perform(post("/api/collections").header("Authorization","Bearer "+token.response().accessToken())
                .contentType("application/json").content("{\"name\":\"Chat documents\"}")).andExpect(status().isCreated())).get("id").asText());
        return new User(token.response().user().id(),token.response().accessToken(),collection);
    }
    JsonNode body(ResultActions result) throws Exception{return json.readTree(result.andReturn().getResponse().getContentAsString());}
    UUID create(User user) throws Exception{return UUID.fromString(body(mvc.perform(post("/api/collections/"+user.collection()+"/chats").header("Authorization","Bearer "+user.access()).contentType("application/json").content("{}"))
            .andExpect(status().isCreated())).get("id").asText());}
    ResultActions send(User user,UUID chat,UUID request,String question) throws Exception{return mvc.perform(post("/api/chats/"+chat+"/messages").header("Authorization","Bearer "+user.access())
            .contentType("application/json").content(json.writeValueAsString(Map.of("clientRequestId",request,"content",question))));}
    JsonNode send(User user,UUID chat,String question) throws Exception{return body(send(user,chat,UUID.randomUUID(),question).andExpect(status().isOk()));}
    JsonNode history(User user,UUID chat) throws Exception{return body(mvc.perform(get("/api/chats/"+chat+"/messages").header("Authorization","Bearer "+user.access())).andExpect(status().isOk()));}
    UUID upload(User user,String name,String mime,byte[] bytes) throws Exception {
        UUID id=UUID.fromString(body(mvc.perform(multipart("/api/collections/"+user.collection()+"/documents").file(new MockMultipartFile("file",name,mime,bytes))
                .header("Authorization","Bearer "+user.access())).andExpect(status().isAccepted())).get("id").asText());
        assertThat(worker.runOne()).isTrue();assertThat(jdbc.queryForObject("SELECT status FROM documents WHERE id=?",String.class,id)).isEqualTo("READY");return id;
    }
    UUID text(User user) throws Exception{return upload(user,"leave.txt","text/plain",FACT.getBytes(StandardCharsets.UTF_8));}
    byte[] pdf() throws IOException {
        try(var document=new PDDocument();var output=new ByteArrayOutputStream()){
            for(String text:List.of("The cafeteria serves lunch.",FACT)){
                var page=new PDPage();document.addPage(page);try(var content=new PDPageContentStream(document,page)){
                    content.beginText();content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA),12);content.newLineAtOffset(50,700);content.showText(text);content.endText();
                }
            }document.save(output);return output.toByteArray();
        }
    }
    @AfterEach void cleanup() throws Exception{
        reset(llm,rag,storage);jdbc.update("DELETE FROM chat_sessions");for(UUID id:jdbc.queryForList("SELECT id FROM documents",UUID.class))storage.delete(id);
        jdbc.update("DELETE FROM document_chunks");jdbc.update("DELETE FROM documents");jdbc.update("DELETE FROM knowledge_collections");jdbc.update("DELETE FROM app_users");
    }
    @AfterAll static void removeStorage() throws IOException{try(var paths=Files.walk(STORAGE)){for(Path path:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
    @Test void persistsOrderedMessagesGeneratedAnswerCitationsAndMetadataAcrossRequests() throws Exception {
        User user=user();UUID doc=upload(user,"policy.pdf","application/pdf",pdf()),chat=create(user);
        var turn=send(user,chat,QUESTION);assertThat(turn.get("user").get("content").asText()).isEqualTo(QUESTION);
        var assistant=turn.get("assistant");assertThat(assistant.get("status").asText()).isEqualTo("COMPLETE");
        assertThat(assistant.get("content").asText()).isEqualTo("According to the documents, "+FACT+" [1]");
        var citation=assistant.get("answer").get("citations").get(0);assertThat(citation.get("documentId").asText()).isEqualTo(doc.toString());assertThat(citation.get("pageStart").asInt()).isEqualTo(2);
        var history=history(user,chat);assertThat(history.get("items")).hasSize(2);assertThat(history.get("items").get(1)).isEqualTo(assistant);
        assertThat(history.get("items").get(0).get("sequence").asInt()).isEqualTo(1);assertThat(history.get("items").get(1).get("sequence").asInt()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT excerpt FROM chat_citations WHERE message_id=?",String.class,UUID.fromString(assistant.get("id").asText()))).isEqualTo(FACT);
        mvc.perform(get("/api/chats/"+chat).header("Authorization","Bearer "+user.access())).andExpect(jsonPath("$.title").value(QUESTION)).andExpect(jsonPath("$.processing").value(false));
    }
    @Test void retriesAreIdempotentAndRequestIdsCannotChangeTheQuestion() throws Exception {
        User user=user();text(user);UUID chat=create(user),request=UUID.randomUUID();clearInvocations(llm);
        var first=body(send(user,chat,request,QUESTION).andExpect(status().isOk()));var second=body(send(user,chat,request,QUESTION).andExpect(status().isOk()));
        assertThat(second).isEqualTo(first);assertThat(history(user,chat).get("items")).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM rag_request_events WHERE owner_user_id=?",Integer.class,user.id())).isEqualTo(1);
        verify(llm,times(1)).generateAnswer(anyString(),anyList());send(user,chat,request,"Changed question").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REQUEST_CONFLICT"));
    }
    @Test void followupsRewriteIntentButStillRetrieveCurrentDocumentEvidence() throws Exception {
        User user=user();UUID doc=text(user),chat=create(user);send(user,chat,QUESTION);clearInvocations(llm);
        var answer=send(user,chat,"How many days is that?").get("assistant").get("answer");assertThat(answer.get("status").asText()).isEqualTo("ANSWERED");
        assertThat(answer.get("citations").get(0).get("documentId").asText()).isEqualTo(doc.toString());
        verify(llm).rewriteQuestion(eq("How many days is that?"),argThat(history->history.size()==2 && history.getFirst().content().equals(QUESTION)));
        verify(llm).generateAnswer(eq(QUESTION),anyList());
        deletion.deleteDocument(user.id(),doc);clearInvocations(llm);
        var removed=send(user,chat,"How many days is that?").get("assistant").get("answer");assertThat(removed.get("answer").asText()).isEqualTo(RagDtos.ABSTENTION);
        verify(llm,never()).rewriteQuestion(anyString(),anyList());verify(llm,never()).generateAnswer(anyString(),anyList());
    }
    @Test void persistsExactAbstentionAndSafeFailuresWithoutFabricatedAnswers() throws Exception {
        User user=user();UUID chat=create(user);var empty=send(user,chat,QUESTION).get("assistant");
        assertThat(empty.get("content").asText()).isEqualTo(RagDtos.ABSTENTION);assertThat(empty.get("answer").get("citations")).isEmpty();
        text(user);doThrow(new IllegalStateException("secret-provider-body")).when(llm).rewriteQuestion(anyString(),anyList());UUID request=UUID.randomUUID();
        send(user,chat,request,QUESTION).andExpect(status().isServiceUnavailable());var stored=history(user,chat).get("items").get(3);
        assertThat(stored.get("status").asText()).isEqualTo("FAILED");assertThat(stored.get("answer").isNull()).isTrue();assertThat(stored.toString()).doesNotContain("secret-provider-body");
        assertThat(body(send(user,chat,request,QUESTION).andExpect(status().isOk())).get("assistant")).isEqualTo(stored);
    }
    @Test void rejectsCrossUserChatMessageFeedbackAndViewerAccessBeforeProviders() throws Exception {
        User alice=user(),bob=user();UUID doc=text(alice),chat=create(alice);var answer=send(alice,chat,QUESTION);String message=answer.get("assistant").get("id").asText();clearInvocations(llm);
        for(String path:List.of("/api/chats/"+chat,"/api/chats/"+chat+"/messages","/api/documents/"+doc+"/pages/1","/api/documents/"+doc+"/pages/1/image","/api/chats?collectionId="+alice.collection()))
            mvc.perform(get(path).header("Authorization","Bearer "+bob.access())).andExpect(status().isNotFound());
        send(bob,chat,UUID.randomUUID(),QUESTION).andExpect(status().isNotFound());
        mvc.perform(post("/api/collections/"+alice.collection()+"/chats").header("Authorization","Bearer "+bob.access()).contentType("application/json").content("{}")).andExpect(status().isNotFound());
        mvc.perform(patch("/api/chats/"+chat).header("Authorization","Bearer "+bob.access()).contentType("application/json").content("{\"title\":\"Forged\"}")).andExpect(status().isNotFound());
        mvc.perform(delete("/api/chats/"+chat).header("Authorization","Bearer "+bob.access())).andExpect(status().isNotFound());
        mvc.perform(post("/api/messages/"+message+"/feedback").header("Authorization","Bearer "+bob.access()).contentType("application/json").content("{\"rating\":1}")).andExpect(status().isNotFound());
        mvc.perform(delete("/api/messages/"+message+"/feedback").header("Authorization","Bearer "+bob.access())).andExpect(status().isNotFound());
        assertThat(body(mvc.perform(get("/api/chats").header("Authorization","Bearer "+bob.access())).andExpect(status().isOk())).get("items")).isEmpty();
        verifyNoInteractionsWithQuestionCalls();
    }
    void verifyNoInteractionsWithQuestionCalls(){verify(llm,never()).generateAnswer(anyString(),anyList());verify(llm,never()).rewriteQuestion(anyString(),anyList());}
    @Test void feedbackIsValidatedPrivateUpsertedAndRemovable() throws Exception {
        User user=user();text(user);UUID chat=create(user);var turn=send(user,chat,QUESTION);String assistant=turn.get("assistant").get("id").asText(),human=turn.get("user").get("id").asText();
        mvc.perform(post("/api/messages/"+assistant+"/feedback").header("Authorization","Bearer "+user.access()).contentType("application/json").content("{\"rating\":1,\"reason\":\"Useful source\"}")).andExpect(status().isOk());
        mvc.perform(post("/api/messages/"+assistant+"/feedback").header("Authorization","Bearer "+user.access()).contentType("application/json").content("{\"rating\":-1,\"reason\":\"Needs detail\"}")).andExpect(status().isOk());
        assertThat(history(user,chat).get("items").get(1).get("feedback").get("rating").asInt()).isEqualTo(-1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM message_feedback",Integer.class)).isEqualTo(1);
        mvc.perform(post("/api/messages/"+human+"/feedback").header("Authorization","Bearer "+user.access()).contentType("application/json").content("{\"rating\":1}")).andExpect(status().isConflict());
        for(String content:List.of("{\"rating\":0}","{\"rating\":2}","{\"rating\":null}","{\"rating\":1.9}","{\"rating\":\"1\"}",json.writeValueAsString(Map.of("rating",1,"reason","x".repeat(1001))),"{\"rating\":1,\"ownerUserId\":\"forged\"}"))
            mvc.perform(post("/api/messages/"+assistant+"/feedback").header("Authorization","Bearer "+user.access()).contentType("application/json").content(content)).andExpect(status().isBadRequest());
        mvc.perform(delete("/api/messages/"+assistant+"/feedback").header("Authorization","Bearer "+user.access())).andExpect(status().isNoContent());
        assertThat(history(user,chat).get("items").get(1).get("feedback").isNull()).isTrue();
    }
    @Test void deletingCitedSourceRedactsSavedAnswerExcerptAndFeedback() throws Exception {
        User user=user();UUID doc=text(user),chat=create(user);var turn=send(user,chat,QUESTION);String message=turn.get("assistant").get("id").asText();
        mvc.perform(post("/api/messages/"+message+"/feedback").header("Authorization","Bearer "+user.access()).contentType("application/json").content("{\"rating\":1}")).andExpect(status().isOk());
        deletion.deleteDocument(user.id(),doc);var history=history(user,chat);var answer=history.get("items").get(1);
        assertThat(answer.get("status").asText()).isEqualTo("SOURCE_REMOVED");assertThat(answer.get("answer").isNull()).isTrue();assertThat(answer.get("feedback").isNull()).isTrue();assertThat(history.toString()).doesNotContain(FACT,doc.toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_citations",Integer.class)).isZero();assertThat(jdbc.queryForObject("SELECT count(*) FROM message_feedback",Integer.class)).isZero();
        mvc.perform(post("/api/messages/"+message+"/feedback").header("Authorization","Bearer "+user.access()).contentType("application/json").content("{\"rating\":1}")).andExpect(status().isConflict());
    }
    @Test void deletionBetweenRagValidationAndHistoryCommitCannotSaveStaleCitations() throws Exception {
        User user=user();UUID doc=text(user),chat=create(user);
        doAnswer(call->{var answer=call.callRealMethod();deletion.deleteDocument(user.id(),doc);return answer;}).when(rag).ask(eq(user.id()),eq(user.collection()),eq(QUESTION),anyList());
        var assistant=send(user,chat,QUESTION).get("assistant");assertThat(assistant.get("answer").get("answer").asText()).isEqualTo(RagDtos.ABSTENTION);
        assertThat(assistant.get("answer").get("citations")).isEmpty();assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_citations",Integer.class)).isZero();
    }
    @Test void sourceTextChangesAlsoRedactCompleteSavedAnswers() throws Exception {
        User user=user();text(user);UUID chat=create(user);send(user,chat,QUESTION);
        jdbc.update("UPDATE document_chunks SET text='A changed source.' WHERE owner_user_id=?",user.id());
        assertThat(history(user,chat).get("items").get(1).get("status").asText()).isEqualTo("SOURCE_REMOVED");
        assertThat(jdbc.queryForObject("SELECT answer IS NULL FROM chat_messages WHERE role='ASSISTANT'",Boolean.class)).isTrue();
    }
    @Test void renameListPaginationMessageCursorsAndSessionDeletionWork() throws Exception {
        User user=user();UUID first=create(user),second=create(user);send(user,first,QUESTION);
        mvc.perform(patch("/api/chats/"+first).header("Authorization","Bearer "+user.access()).contentType("application/json").content("{\"title\":\"Policy discussion\"}")).andExpect(status().isOk()).andExpect(jsonPath("$.title").value("Policy discussion"));
        var list=body(mvc.perform(get("/api/chats?size=1&collectionId="+user.collection()).header("Authorization","Bearer "+user.access())).andExpect(status().isOk()));assertThat(list.get("items")).hasSize(1);assertThat(list.get("total").asInt()).isEqualTo(2);
        var last=body(mvc.perform(get("/api/chats/"+first+"/messages?size=1").header("Authorization","Bearer "+user.access())).andExpect(status().isOk()));assertThat(last.get("items").get(0).get("role").asText()).isEqualTo("ASSISTANT");assertThat(last.get("nextBefore").asInt()).isEqualTo(2);
        var previous=body(mvc.perform(get("/api/chats/"+first+"/messages?size=1&before=2").header("Authorization","Bearer "+user.access())).andExpect(status().isOk()));assertThat(previous.get("items").get(0).get("role").asText()).isEqualTo("USER");assertThat(previous.get("hasMore").asBoolean()).isFalse();
        mvc.perform(delete("/api/chats/"+first).header("Authorization","Bearer "+user.access())).andExpect(status().isNoContent());mvc.perform(get("/api/chats/"+first).header("Authorization","Bearer "+user.access())).andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_messages",Integer.class)).isZero();assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_sessions WHERE id=?",Integer.class,second)).isEqualTo(1);
    }
    @Test void collectionDeletionCascadesHistoryEvenWhileFileCleanupIsPending() throws Exception {
        User user=user();UUID doc=text(user),chat=create(user);send(user,chat,QUESTION);
        doThrow(new IOException("fixture storage outage")).when(storage).delete(doc);
        mvc.perform(delete("/api/collections/"+user.collection()).header("Authorization","Bearer "+user.access())).andExpect(status().isServiceUnavailable());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_sessions",Integer.class)).isZero();assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_messages",Integer.class)).isZero();
        mvc.perform(get("/api/chats/"+chat+"/messages").header("Authorization","Bearer "+user.access())).andExpect(status().isNotFound());
    }
    @Test void chatRequestsShareTheExistingPerUserQuestionQuotaAcrossSessions() throws Exception {
        User user=user();UUID first=create(user),second=create(user);
        for(int i=0;i<10;i++)assertThat(send(user,i%2==0?first:second,QUESTION).get("assistant").get("content").asText()).isEqualTo(RagDtos.ABSTENTION);
        send(user,second,UUID.randomUUID(),QUESTION).andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.code").value("QUESTION_LIMIT"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM rag_request_events WHERE owner_user_id=?",Integer.class,user.id())).isEqualTo(10);
    }
    @Test void concurrentTurnsAreSerializedAndExpiredRequestsAreFenced() throws Exception {
        User user=user();text(user);UUID chat=create(user),request=UUID.randomUUID();var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
        doAnswer(call->{entered.countDown();if(!release.await(10,TimeUnit.SECONDS))throw new IllegalStateException("Test timeout");return call.callRealMethod();}).when(llm).generateAnswer(anyString(),anyList());
        try(var executor=Executors.newSingleThreadExecutor()){
            var running=executor.submit(()->send(user,chat,request,QUESTION));
            try {
                assertThat(entered.await(5,TimeUnit.SECONDS)).isTrue();send(user,chat,UUID.randomUUID(),QUESTION).andExpect(status().isConflict());send(user,chat,request,QUESTION).andExpect(status().isConflict());
                jdbc.update("UPDATE chat_sessions SET lease_until=now()-interval '1 second' WHERE id=?",chat);
                assertThat(history(user,chat).get("items").get(1).get("failureCode").asText()).isEqualTo("TURN_INTERRUPTED");
            }finally{release.countDown();}
            running.get(10,TimeUnit.SECONDS).andExpect(status().isConflict());
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_messages",Integer.class)).isEqualTo(2);assertThat(history(user,chat).get("items").get(1).get("status").asText()).isEqualTo("FAILED");
    }
    @Test void deletingChatDuringGenerationNeverResurrectsHistory() throws Exception {
        User user=user();text(user);UUID chat=create(user);var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
        doAnswer(call->{entered.countDown();if(!release.await(10,TimeUnit.SECONDS))throw new IllegalStateException("Test timeout");return call.callRealMethod();}).when(llm).generateAnswer(anyString(),anyList());
        try(var executor=Executors.newSingleThreadExecutor()){
            var running=executor.submit(()->send(user,chat,UUID.randomUUID(),QUESTION));
            try {assertThat(entered.await(5,TimeUnit.SECONDS)).isTrue();mvc.perform(delete("/api/chats/"+chat).header("Authorization","Bearer "+user.access())).andExpect(status().isNoContent());}finally{release.countDown();}
            running.get(10,TimeUnit.SECONDS).andExpect(status().isNotFound());
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_messages",Integer.class)).isZero();assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_citations",Integer.class)).isZero();
    }
    @Test void pageViewerReturnsOriginalPdfPageAndActualPngWithNavigationBounds() throws Exception {
        User user=user();UUID doc=upload(user,"policy.pdf","application/pdf",pdf());
        var first=body(mvc.perform(get("/api/documents/"+doc+"/pages/1").header("Authorization","Bearer "+user.access())).andExpect(status().isOk()));assertThat(first.get("text").asText()).contains("cafeteria").doesNotContain(FACT);
        var second=body(mvc.perform(get("/api/documents/"+doc+"/pages/2").header("Authorization","Bearer "+user.access())).andExpect(status().isOk()));assertThat(second.get("text").asText()).contains(FACT);assertThat(second.get("pageKind").asText()).isEqualTo("ORIGINAL_PDF");assertThat(second.get("pageCount").asInt()).isEqualTo(2);
        byte[] bytes=mvc.perform(get("/api/documents/"+doc+"/pages/2/image").header("Authorization","Bearer "+user.access())).andExpect(status().isOk()).andExpect(content().contentType("image/png")).andReturn().getResponse().getContentAsByteArray();
        var image=ImageIO.read(new ByteArrayInputStream(bytes));assertThat(image).isNotNull();assertThat(image.getWidth()).isLessThanOrEqualTo(1600);assertThat(image.getHeight()).isLessThanOrEqualTo(2200);
        for(int page:List.of(0,3))mvc.perform(get("/api/documents/"+doc+"/pages/"+page).header("Authorization","Bearer "+user.access())).andExpect(status().isBadRequest());
        deletion.deleteDocument(user.id(),doc);mvc.perform(get("/api/documents/"+doc+"/pages/1").header("Authorization","Bearer "+user.access())).andExpect(status().isNotFound());
    }
    @Test void docxAndTxtViewerUsesLabeledCanonicalPreviewPages() throws Exception {
        User user=user();UUID txt=upload(user,"notes.txt","text/plain",("Unrelated shipping notes.\n".repeat(48)+FACT).getBytes(StandardCharsets.UTF_8));
        mvc.perform(get("/api/documents/"+txt+"/pages/2").header("Authorization","Bearer "+user.access())).andExpect(status().isOk()).andExpect(jsonPath("$.pageKind").value("TEXT_PREVIEW")).andExpect(jsonPath("$.text").value(org.hamcrest.Matchers.containsString(FACT)));
        byte[] bytes;try(var document=new XWPFDocument();var output=new ByteArrayOutputStream()){document.createParagraph().createRun().setText(FACT);document.write(output);bytes=output.toByteArray();}
        UUID docx=upload(user,"notes.docx","application/vnd.openxmlformats-officedocument.wordprocessingml.document",bytes);
        mvc.perform(get("/api/documents/"+docx+"/pages/1").header("Authorization","Bearer "+user.access())).andExpect(status().isOk()).andExpect(jsonPath("$.pageKind").value("TEXT_PREVIEW")).andExpect(jsonPath("$.text").value(org.hamcrest.Matchers.containsString(FACT)));
    }
    @Test void malformedRequestsAndAnonymousOperationsAreRejected() throws Exception {
        User user=user();UUID chat=create(user);
        for(String content:List.of("{}",json.writeValueAsString(Map.of("clientRequestId",UUID.randomUUID(),"content"," ")),json.writeValueAsString(Map.of("clientRequestId",UUID.randomUUID(),"content","x".repeat(2001))),json.writeValueAsString(Map.of("clientRequestId",UUID.randomUUID(),"content","\u0000")),"{\"content\":\"Hi\",\"ownerUserId\":\"forged\"}"))
            mvc.perform(post("/api/chats/"+chat+"/messages").header("Authorization","Bearer "+user.access()).contentType("application/json").content(content)).andExpect(status().isBadRequest());
        for(String path:List.of("/api/chats","/api/chats/"+chat,"/api/chats/"+chat+"/messages","/api/documents/"+UUID.randomUUID()+"/pages/1"))mvc.perform(get(path)).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_messages",Integer.class)).isZero();
    }
    @Test void queuedSourcesAndStorageErrorsNeverRenderMisleadingPages() throws Exception {
        User user=user();UUID queued=UUID.fromString(body(mvc.perform(multipart("/api/collections/"+user.collection()+"/documents").file(new MockMultipartFile("file","queued.pdf","application/pdf",pdf()))
                .header("Authorization","Bearer "+user.access())).andExpect(status().isAccepted())).get("id").asText());
        mvc.perform(get("/api/documents/"+queued+"/pages/1").header("Authorization","Bearer "+user.access())).andExpect(status().isConflict());
        assertThat(worker.runOne()).isTrue();doThrow(new IOException("private-storage-path")).when(storage).readSource(queued);
        mvc.perform(get("/api/documents/"+queued+"/pages/1/image").header("Authorization","Bearer "+user.access())).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SOURCE_UNAVAILABLE")).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("private-storage-path"))));
    }
}
