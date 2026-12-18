package com.documind.health;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import com.documind.auth.*;
import com.documind.document.*;
import com.documind.embedding.*;
import com.documind.ingestion.*;
import com.documind.storage.DocumentStorage;
import com.fasterxml.jackson.databind.*;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.font.*;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.encryption.*;
import org.apache.pdfbox.text.PDFTextStripper;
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
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"documind.auth.jwt-secret=test-only-signing-secret-at-least-32-bytes","documind.auth.cookie-secure=false",
        "documind.ingestion.enabled=false","documind.ingestion.chunk-size=32","documind.ingestion.chunk-overlap=4"})
@AutoConfigureMockMvc
@Testcontainers
class DocumentIngestionIT {
    @Container static final PostgreSQLContainer<?> DB=new PostgreSQLContainer<>(DockerImageName.parse("pgvector/pgvector:0.8.1-pg16").asCompatibleSubstituteFor("postgres"));
    static final Path STORAGE;
    static {try {STORAGE=Files.createTempDirectory("documind-ingestion-it-");}catch(IOException exception){throw new ExceptionInInitializerError(exception);}}
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",DB::getJdbcUrl);registry.add("spring.datasource.username",DB::getUsername);registry.add("spring.datasource.password",DB::getPassword);
        registry.add("documind.documents.storage-path",STORAGE::toString);
    }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired AuthService auth;
    @Autowired IngestionWorker worker;
    @Autowired DocumentRepository repository;
    @Autowired DocumentDeletionService deletion;
    @Autowired TransactionTemplate transactions;
    @Autowired org.springframework.boot.autoconfigure.web.servlet.MultipartProperties multipartLimits;
    @MockitoSpyBean EmbeddingGateway embeddings;
    @MockitoSpyBean DocumentStorage storage;
    record User(UUID id,String access,UUID collection) {}
    User user() throws Exception {
        var token=auth.register(new AuthDtos.Register(UUID.randomUUID()+"@example.com","a-long-test-password","Document Test"));
        var result=mvc.perform(post("/api/collections").with(csrf()).header("Authorization","Bearer "+token.response().accessToken())
                .contentType("application/json").content("{\"name\":\"Test collection\"}")).andExpect(status().isCreated()).andReturn();
        return new User(token.response().user().id(),token.response().accessToken(),UUID.fromString(json.readTree(result.getResponse().getContentAsString()).get("id").asText()));
    }
    UUID upload(User user,String name,String mime,byte[] bytes) throws Exception {
        var result=mvc.perform(multipart("/api/collections/"+user.collection()+"/documents").file(new MockMultipartFile("file",name,mime,bytes))
                .with(csrf()).header("Authorization","Bearer "+user.access())).andExpect(status().isAccepted()).andReturn();
        assertThat(json.readTree(result.getResponse().getContentAsString()).get("status").asText()).isEqualTo("QUEUED");
        return UUID.fromString(json.readTree(result.getResponse().getContentAsString()).get("id").asText());
    }
    JsonNode view(User user,UUID document) throws Exception {
        return json.readTree(mvc.perform(get("/api/documents/"+document).header("Authorization","Bearer "+user.access()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }
    byte[] pdf(String... pages) throws IOException {
        try(var document=new PDDocument()) {
            for(String text:pages) {
                var page=new PDPage();document.addPage(page);
                try(var content=new PDPageContentStream(document,page)) {
                    content.beginText();content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA),12);content.newLineAtOffset(50,700);content.showText(text);content.endText();
                }
            }
            var output=new ByteArrayOutputStream();document.save(output);return output.toByteArray();
        }
    }
    @AfterEach void cleanup() throws Exception {
        reset(embeddings,storage);
        for(UUID id:jdbc.queryForList("SELECT id FROM documents",UUID.class)) storage.delete(id);
        jdbc.update("DELETE FROM document_chunks");jdbc.update("DELETE FROM documents");jdbc.update("DELETE FROM knowledge_collections");jdbc.update("DELETE FROM app_users");
    }
    @AfterAll static void removeTemporaryRoot() throws IOException {
        try(var paths=Files.walk(STORAGE)){for(Path path:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}
    }
    @Test void pdfPreservesPagesOwnershipChecksumsAndSearchableVectors() throws Exception {
        User user=user();String evidence="Mars Observatory red planet temperature research";
        byte[] source=pdf("Ocean whales and water.",evidence);
        UUID id=upload(user,"research.pdf","application/pdf",source);
        assertThat(worker.runOne()).isTrue();JsonNode document=view(user,id);
        assertThat(document.get("status").asText()).isEqualTo("READY");assertThat(document.get("pageCount").asInt()).isEqualTo(2);
        assertThat(document.get("pageKind").asText()).isEqualTo("ORIGINAL_PDF");
        assertThat(jdbc.queryForObject("SELECT checksum FROM documents WHERE id=?",String.class,id))
                .isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(source)));
        assertThat(storage.readSource(id)).isEqualTo(source);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM document_chunks WHERE document_id=? AND page_start=2 AND page_end=2 AND owner_user_id=? AND collection_id=?",Integer.class,id,user.id(),user.collection())).isEqualTo(1);
        JsonNode metadata=json.readTree(jdbc.queryForObject("SELECT metadata::text FROM document_chunks WHERE document_id=? AND page_start=2",String.class,id));
        assertThat(metadata.get("userId").asText()).isEqualTo(user.id().toString());assertThat(metadata.get("documentId").asText()).isEqualTo(id.toString());
        assertThat(metadata.get("pageStart").asInt()).isEqualTo(2);assertThat(metadata.get("pageKind").asText()).isEqualTo("ORIGINAL_PDF");
        String vector=SpringAiEmbeddingGateway.vectorLiteral(embeddings.embed(List.of(evidence)).getFirst());
        assertThat(jdbc.queryForObject("SELECT page_start FROM document_chunks WHERE owner_user_id=? AND collection_id=? ORDER BY embedding <=> ?::vector LIMIT 1",Integer.class,user.id(),user.collection(),vector)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM document_chunks WHERE document_id=? AND vector_dims(embedding)=64 AND embedding_model='documind-dev-hash-v1'",Integer.class,id)).isEqualTo(document.get("chunkCount").asInt());
        mvc.perform(get("/api/documents/"+id+"/chunks").header("Authorization","Bearer "+user.access())).andExpect(status().isOk()).andExpect(jsonPath("$.items[1].pageStart").value(2));
    }
    @Test void txtPreviewPagesMatchStoredTextAndDownloadIsAuthorizedAttachment() throws Exception {
        User user=user();UUID id=upload(user,"notes.txt","text/plain",("Greek alpha β notes with evidence.\n".repeat(120)).getBytes(StandardCharsets.UTF_8));
        worker.runOne();JsonNode document=view(user,id);assertThat(document.get("status").asText()).isEqualTo("READY");
        assertThat(document.get("pageKind").asText()).isEqualTo("TEXT_PREVIEW");assertThat(document.get("pageCount").asInt()).isGreaterThan(1);
        byte[] preview=storage.readPreview(id);
        try(var parsed=Loader.loadPDF(preview)) {
            assertThat(parsed.getNumberOfPages()).isEqualTo(document.get("pageCount").asInt());
            for(var chunk:jdbc.queryForList("SELECT text,page_start,page_end FROM document_chunks WHERE document_id=?",id)) {
                int page=(Integer)chunk.get("page_start");assertThat(chunk.get("page_end")).isEqualTo(page);
                var stripper=new PDFTextStripper();stripper.setStartPage(page);stripper.setEndPage(page);
                assertThat(stripper.getText(parsed).replaceAll("\\s+"," ")).contains(chunk.get("text").toString().replaceAll("\\s+"," "));
            }
        }
        mvc.perform(get("/api/documents/"+id+"/file?preview=true").header("Authorization","Bearer "+user.access()))
                .andExpect(status().isOk()).andExpect(content().contentType("application/pdf"))
                .andExpect(header().string("Content-Disposition",org.hamcrest.Matchers.startsWith("attachment")));
    }
    @Test void docxExtractsIntoLabeledPreviewPages() throws Exception {
        byte[] source;
        try(var docx=new XWPFDocument();var output=new ByteArrayOutputStream()) {
            docx.createParagraph().createRun().setText("Company policy: annual leave is twenty days.");docx.write(output);source=output.toByteArray();
        }
        User user=user();UUID id=upload(user,"policy.docx","application/vnd.openxmlformats-officedocument.wordprocessingml.document",source);
        worker.runOne();assertThat(view(user,id).get("status").asText()).isEqualTo("READY");
        assertThat(view(user,id).get("pageKind").asText()).isEqualTo("TEXT_PREVIEW");
        assertThat(jdbc.queryForObject("SELECT text FROM document_chunks WHERE document_id=? LIMIT 1",String.class,id)).contains("twenty days");
        assertThat(storage.readPreview(id)).startsWith("%PDF-".getBytes(StandardCharsets.US_ASCII));
    }
    @Test void acceptsAndIndexesPdfAtThirtyMiBLimit() throws Exception {
        assertThat(multipartLimits.getMaxFileSize().toBytes()).isEqualTo(30L*1024*1024);
        assertThat(multipartLimits.getMaxRequestSize().toBytes()).isEqualTo(31L*1024*1024);
        assertThat(com.documind.common.UploadLimits.MAX_FILE_BYTES).isEqualTo(multipartLimits.getMaxFileSize().toBytes());
        byte[] original=pdf("Java inheritance lets a subclass extend a superclass.");
        int marker=new String(original,StandardCharsets.ISO_8859_1).lastIndexOf("\nstartxref");
        assertThat(marker).isPositive();
        byte[] source=new byte[30*1024*1024];
        Arrays.fill(source,(byte)' ');
        int padding=source.length-original.length;
        System.arraycopy(original,0,source,0,marker);
        // A legal PDF comment changes file size without inventing pages or extracted text.
        source[marker]='\n';source[marker+1]='%';source[marker+padding-1]='\n';
        System.arraycopy(original,marker,source,marker+padding,original.length-marker);
        User user=user();UUID id=upload(user,"java-book-boundary.pdf","application/pdf",source);
        assertThat(view(user,id).get("size").asLong()).isEqualTo(source.length);
        assertThat(storage.readSource(id)).isEqualTo(source);
        worker.runOne();
        assertThat(view(user,id).get("status").asText()).isEqualTo("READY");
        assertThat(view(user,id).get("pageCount").asInt()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT string_agg(text,' ') FROM document_chunks WHERE document_id=?",String.class,id))
                .contains("Java inheritance");
    }
    @Test void rejectsEmptyUnsupportedMismatchedTraversalAndOversizedUploads() throws Exception {
        User user=user();
        for(var item:List.of(new Object[]{"empty.txt","text/plain",new byte[0],400},new Object[]{"evil.exe","application/octet-stream",new byte[]{1},415},
                new Object[]{"fake.pdf","text/plain",new byte[]{1},415},new Object[]{"../escape.txt","text/plain",new byte[]{1},400},
                new Object[]{"large.txt","text/plain",new byte[30*1024*1024+1],413})) {
            mvc.perform(multipart("/api/collections/"+user.collection()+"/documents").file(new MockMultipartFile("file",(String)item[0],(String)item[1],(byte[])item[2]))
                    .with(csrf()).header("Authorization","Bearer "+user.access())).andExpect(status().is((Integer)item[3]));
            if((Integer)item[3]==413)assertThat(jdbc.queryForObject("SELECT count(*) FROM document_upload_events WHERE owner_user_id=?",Integer.class,user.id())).isZero();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM documents",Integer.class)).isZero();
    }
    @Test void malformedAndTextlessFilesFailWithoutPartialChunks() throws Exception {
        User user=user();
        for(var sample:List.of(new String[]{"bad.pdf","application/pdf","not a PDF"},new String[]{"bad.docx","application/vnd.openxmlformats-officedocument.wordprocessingml.document","bad zip"},
                new String[]{"blank.txt","text/plain","   \n"})) {
            UUID id=upload(user,sample[0],sample[1],sample[2].getBytes(StandardCharsets.UTF_8));worker.runOne();
            assertThat(view(user,id).get("status").asText()).isEqualTo("FAILED");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM document_chunks WHERE document_id=?",Integer.class,id)).isZero();
        }
        UUID blank=upload(user,"blank.pdf","application/pdf",pdf(""));worker.runOne();assertThat(view(user,blank).get("status").asText()).isEqualTo("FAILED");
    }
    @Test void unreadableScannedPdfReportsOcrRequiredAndEncryptedPdfFails() throws Exception {
        User user=user();byte[] scanned;
        try(var pdf=new PDDocument();var output=new ByteArrayOutputStream()) {
            var page=new PDPage();pdf.addPage(page);
            var image=LosslessFactory.createFromImage(pdf,new java.awt.image.BufferedImage(20,20,java.awt.image.BufferedImage.TYPE_INT_RGB));
            try(var content=new PDPageContentStream(pdf,page)){content.drawImage(image,20,20);}
            pdf.save(output);scanned=output.toByteArray();
        }
        UUID scan=upload(user,"scan.pdf","application/pdf",scanned);worker.runOne();assertThat(view(user,scan).get("status").asText()).isEqualTo("OCR_REQUIRED");
        byte[] locked;
        try(var pdf=Loader.loadPDF(pdf("Private PDF"));var output=new ByteArrayOutputStream()) {
            pdf.protect(new StandardProtectionPolicy("owner-password","reader-password",new AccessPermission()));pdf.save(output);locked=output.toByteArray();
        }
        UUID encrypted=upload(user,"locked.pdf","application/pdf",locked);worker.runOne();assertThat(view(user,encrypted).get("status").asText()).isEqualTo("FAILED");
    }
    @Test void ocrPageTextSupportsOwnedCitationsAndIsClearedWhenDeletionIsPending() throws Exception {
        User owner=user(),other=user();
        UUID id=upload(owner,"scanned-policy.pdf","application/pdf",OcrFixtures.pdf("",OcrFixtures.FACT));
        worker.runOne();
        assertThat(view(owner,id).get("status").asText()).isEqualTo("READY");
        assertThat(view(owner,id).get("ocrPageCount").asInt()).isEqualTo(1);
        assertThat(view(owner,id).get("pageCount").asInt()).isEqualTo(2);
        var stored=jdbc.queryForMap("SELECT * FROM document_ocr_pages WHERE document_id=?",id);
        assertThat(stored.get("page_number")).isEqualTo(2);assertThat(stored.get("owner_user_id")).isEqualTo(owner.id());
        assertThat(stored.get("collection_id")).isEqualTo(owner.collection());assertThat(stored.get("text").toString()).contains(OcrFixtures.FACT);
        JsonNode metadata=json.readTree(jdbc.queryForObject("SELECT metadata::text FROM document_chunks WHERE document_id=? LIMIT 1",String.class,id));
        assertThat(metadata.get("textSource").asText()).isEqualTo("OCR");assertThat(metadata.get("ocrEngine").asText()).isEqualTo("tesseract");
        assertThat(metadata.get("ocrLanguages").asText()).isEqualTo("eng");assertThat(metadata.get("ocrConfidence").asDouble()).isBetween(50.0,100.0);
        mvc.perform(get("/api/documents/"+id+"/pages/2").header("Authorization","Bearer "+owner.access()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.textSource").value("OCR"))
                .andExpect(jsonPath("$.text").value(org.hamcrest.Matchers.containsString(OcrFixtures.FACT)));
        mvc.perform(get("/api/documents/"+id+"/pages/2/image").header("Authorization","Bearer "+owner.access()))
                .andExpect(status().isOk()).andExpect(content().contentType("image/png"));
        for(String suffix:List.of("/pages/2","/pages/2/image","/chunks"))
            mvc.perform(get("/api/documents/"+id+suffix).header("Authorization","Bearer "+other.access())).andExpect(status().isNotFound());
        var response=mvc.perform(post("/api/collections/"+owner.collection()+"/questions").header("Authorization","Bearer "+owner.access())
                .contentType("application/json").content("{\"question\":\"How many days of annual leave?\"}"))
                .andExpect(status().isOk()).andReturn();
        var answer=json.readTree(response.getResponse().getContentAsString());
        assertThat(answer.get("status").asText()).isEqualTo("ANSWERED");
        var citation=answer.get("citations").get(0);
        assertThat(citation.get("documentId").asText()).isEqualTo(id.toString());assertThat(citation.get("pageStart").asInt()).isEqualTo(2);
        assertThat(stored.get("text").toString()).contains(citation.get("excerpt").asText());
        doThrow(new IOException("fixture cleanup failure")).when(storage).delete(id);
        mvc.perform(delete("/api/documents/"+id).header("Authorization","Bearer "+owner.access())).andExpect(status().isServiceUnavailable());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM document_ocr_pages WHERE document_id=?",Integer.class,id)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM document_chunks WHERE document_id=?",Integer.class,id)).isZero();
        reset(storage);deletion.cleanupPending();
        mvc.perform(get("/api/documents/"+id+"/pages/2").header("Authorization","Bearer "+owner.access())).andExpect(status().isNotFound());
    }
    @Test void ocrRequiredCanBeRetriedAndProviderFailureDoesNotPublishRecognizedPages() throws Exception {
        User owner=user(),other=user();UUID id=upload(owner,"retry-scan.pdf","application/pdf",OcrFixtures.pdf(null,OcrFixtures.FACT));
        jdbc.update("UPDATE documents SET status='OCR_REQUIRED',error_message='OCR was previously disabled' WHERE id=?",id);
        mvc.perform(post("/api/documents/"+id+"/retry").header("Authorization","Bearer "+other.access())).andExpect(status().isNotFound());
        mvc.perform(post("/api/documents/"+id+"/retry").header("Authorization","Bearer "+owner.access())).andExpect(status().isAccepted());
        doThrow(new RuntimeException("private-provider-key")).when(embeddings).embed(anyList());
        worker.runOne();assertThat(view(owner,id).get("status").asText()).isEqualTo("FAILED");
        assertThat(view(owner,id).get("errorMessage").asText()).doesNotContain("private-provider-key");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM document_ocr_pages WHERE document_id=?",Integer.class,id)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM document_chunks WHERE document_id=?",Integer.class,id)).isZero();
        reset(embeddings);
        mvc.perform(post("/api/documents/"+id+"/retry").header("Authorization","Bearer "+owner.access())).andExpect(status().isAccepted());
        worker.runOne();assertThat(view(owner,id).get("status").asText()).isEqualTo("READY");
        assertThat(view(owner,id).get("ocrPageCount").asInt()).isEqualTo(1);
    }
    @Test void providerFailureIsSafeAtomicAndRetryable() throws Exception {
        User user=user();UUID id=upload(user,"notes.txt","text/plain","provider failure fixture ".repeat(800).getBytes(StandardCharsets.UTF_8));
        var calls=new java.util.concurrent.atomic.AtomicInteger();
        doAnswer(invocation->{if(calls.incrementAndGet()==2)throw new RuntimeException("secret-api-key");return invocation.callRealMethod();}).when(embeddings).embed(anyList());
        worker.runOne();assertThat(calls.get()).isEqualTo(2);
        var failed=view(user,id);assertThat(failed.get("status").asText()).isEqualTo("FAILED");assertThat(failed.get("errorMessage").asText()).doesNotContain("secret");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM document_chunks WHERE document_id=?",Integer.class,id)).isZero();
        reset(embeddings);mvc.perform(post("/api/documents/"+id+"/retry").with(csrf()).header("Authorization","Bearer "+user.access())).andExpect(status().isAccepted());
        worker.runOne();assertThat(view(user,id).get("status").asText()).isEqualTo("READY");
    }
    @Test void everyDocumentOperationAndUploadEnforceOwnership() throws Exception {
        User owner=user(),other=user();UUID id=upload(owner,"private.txt","text/plain","Private evidence belongs only to its owner.".getBytes(StandardCharsets.UTF_8));worker.runOne();
        for(String path:List.of("/api/documents/"+id,"/api/documents/"+id+"/chunks","/api/documents/"+id+"/file","/api/documents/"+id+"/file?preview=true","/api/collections/"+owner.collection()+"/documents")) {
            mvc.perform(get(path).header("Authorization","Bearer "+other.access())).andExpect(status().isNotFound());
        }
        mvc.perform(delete("/api/documents/"+id).with(csrf()).header("Authorization","Bearer "+other.access())).andExpect(status().isNotFound());
        mvc.perform(post("/api/documents/"+id+"/retry").with(csrf()).header("Authorization","Bearer "+other.access())).andExpect(status().isNotFound());
        mvc.perform(multipart("/api/collections/"+owner.collection()+"/documents").file(new MockMultipartFile("file","bad.exe","text/plain",new byte[]{1}))
                .with(csrf()).header("Authorization","Bearer "+other.access())).andExpect(status().isNotFound());
        mvc.perform(multipart("/api/collections/"+owner.collection()+"/documents").file(new MockMultipartFile("file","notes.txt","text/plain",new byte[]{1})).with(csrf())).andExpect(status().isUnauthorized());
        mvc.perform(multipart("/api/collections/"+owner.collection()+"/documents").file(new MockMultipartFile("file","notes.txt","text/plain",new byte[]{1}))
                .header("Authorization","Bearer "+owner.access())).andExpect(status().isAccepted());
        // Spring Security exempts explicit bearer-token requests from CSRF; cookie auth endpoints still require it.
    }
    @Test void deletionRemovesSourcePreviewRowsAndVectors() throws Exception {
        User user=user();UUID id=upload(user,"delete.txt","text/plain","Delete this source and all its derived data.".getBytes(StandardCharsets.UTF_8));worker.runOne();
        assertThat(view(user,id).get("status").asText()).isEqualTo("READY");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM document_chunks WHERE document_id=?",Integer.class,id)).isGreaterThan(0);
        assertThat(Files.exists(STORAGE.resolve(id.toString()).resolve("preview.pdf"))).isTrue();
        mvc.perform(delete("/api/documents/"+id).with(csrf()).header("Authorization","Bearer "+user.access())).andExpect(status().isNoContent());
        assertThat(Files.exists(STORAGE.resolve(id.toString()))).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM document_chunks WHERE document_id=?",Integer.class,id)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM documents WHERE id=?",Integer.class,id)).isZero();
        mvc.perform(get("/api/documents/"+id).header("Authorization","Bearer "+user.access())).andExpect(status().isNotFound());
    }
    @Test void deletionDuringEmbeddingCannotResurrectData() throws Exception {
        User user=user();UUID id=upload(user,"race.txt","text/plain","Deletion race evidence.".getBytes(StandardCharsets.UTF_8));
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
        doAnswer(invocation->{entered.countDown();if(!release.await(10,TimeUnit.SECONDS))throw new IllegalStateException("Test timed out");return invocation.callRealMethod();}).when(embeddings).embed(anyList());
        try(var executor=Executors.newSingleThreadExecutor()) {
            var future=executor.submit(worker::runOne);
            try {
                assertThat(entered.await(5,TimeUnit.SECONDS)).isTrue();
                mvc.perform(delete("/api/documents/"+id).with(csrf()).header("Authorization","Bearer "+user.access())).andExpect(status().isNoContent());
            } finally {release.countDown();}
            assertThat(future.get(10,TimeUnit.SECONDS)).isTrue();
        }
        assertThat(Files.exists(STORAGE.resolve(id.toString()))).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM documents WHERE id=?",Integer.class,id)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM document_chunks WHERE document_id=?",Integer.class,id)).isZero();
    }
    @Test void failedPhysicalDeletionIsHiddenFromSearchAndRetried() throws Exception {
        User user=user();UUID id=upload(user,"pending.txt","text/plain","Pending deletion evidence.".getBytes(StandardCharsets.UTF_8));worker.runOne();
        assertThat(view(user,id).get("status").asText()).isEqualTo("READY");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM document_chunks WHERE document_id=?",Integer.class,id)).isGreaterThan(0);
        doThrow(new IOException("temporary storage failure")).when(storage).delete(id);
        mvc.perform(delete("/api/documents/"+id).with(csrf()).header("Authorization","Bearer "+user.access())).andExpect(status().isServiceUnavailable());
        assertThat(view(user,id).get("status").asText()).isEqualTo("DELETING");assertThat(Files.exists(STORAGE.resolve(id.toString()))).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM document_chunks WHERE document_id=?",Integer.class,id)).isZero();
        mvc.perform(get("/api/documents/"+id+"/file").header("Authorization","Bearer "+user.access())).andExpect(status().isNotFound());
        reset(storage);deletion.cleanupPending();assertThat(Files.exists(STORAGE.resolve(id.toString()))).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM documents WHERE id=?",Integer.class,id)).isZero();
    }
    @Test void collectionDeletionCleansReadyAndQueuedDocuments() throws Exception {
        User user=user();UUID ready=upload(user,"ready.txt","text/plain","A ready document".getBytes(StandardCharsets.UTF_8));worker.runOne();
        UUID queued=upload(user,"queued.txt","text/plain","A queued document".getBytes(StandardCharsets.UTF_8));
        mvc.perform(delete("/api/collections/"+user.collection()).with(csrf()).header("Authorization","Bearer "+user.access())).andExpect(status().isNoContent());
        assertThat(worker.runOne()).isFalse();
        assertThat(Files.exists(STORAGE.resolve(ready.toString()))).isFalse();assertThat(Files.exists(STORAGE.resolve(queued.toString()))).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM document_chunks WHERE collection_id=?",Integer.class,user.collection())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM documents WHERE collection_id=?",Integer.class,user.collection())).isZero();
    }
    @Test void expiredWorkerLeaseIsRecoveredAndClaimsAreExclusive() throws Exception {
        User user=user();UUID id=upload(user,"lease.txt","text/plain","Recover a persisted job.".getBytes(StandardCharsets.UTF_8));
        var claimed=transactions.execute(status->repository.claim()).orElseThrow();
        var nextClaim=transactions.execute(status->repository.claim());
        assertThat(nextClaim).isEmpty();
        jdbc.update("UPDATE documents SET lease_until=now()-interval '1 second' WHERE id=?",id);
        worker.runOne();assertThat(view(user,id).get("status").asText()).isEqualTo("READY");
        assertThat(jdbc.queryForObject("SELECT attempts FROM documents WHERE id=?",Integer.class,id)).isEqualTo(2);
        Boolean oldLease=transactions.execute(status->repository.lockJob(claimed));
        assertThat(oldLease).isFalse();
    }
    @Test void uploadRateLimitSurvivesDocumentDeletion() throws Exception {
        User user=user();UUID first=null;
        for(int i=0;i<10;i++) {
            UUID id=upload(user,"note"+i+".txt","text/plain",("Evidence "+i).getBytes(StandardCharsets.UTF_8));
            if(first==null)first=id;
        }
        mvc.perform(delete("/api/documents/"+first).with(csrf()).header("Authorization","Bearer "+user.access())).andExpect(status().isNoContent());
        mvc.perform(multipart("/api/collections/"+user.collection()+"/documents").file(new MockMultipartFile("file","limit.txt","text/plain","Evidence".getBytes(StandardCharsets.UTF_8)))
                .with(csrf()).header("Authorization","Bearer "+user.access())).andExpect(status().isTooManyRequests());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM document_upload_events WHERE owner_user_id=?",Integer.class,user.id())).isEqualTo(10);
    }
    @Test void orphanCleanupRemovesOnlyOldUnreferencedDirectories() throws Exception {
        User user=user();UUID saved=upload(user,"saved.txt","text/plain","Keep this document.".getBytes(StandardCharsets.UTF_8));
        UUID oldOrphan=UUID.randomUUID(),newOrphan=UUID.randomUUID();
        storage.writeSource(oldOrphan,new byte[]{1});storage.writeSource(newOrphan,new byte[]{1});
        var old=java.nio.file.attribute.FileTime.from(java.time.Instant.now().minusSeconds(7200));
        Files.setLastModifiedTime(STORAGE.resolve(saved.toString()),old);Files.setLastModifiedTime(STORAGE.resolve(oldOrphan.toString()),old);
        worker.cleanupOrphans();
        assertThat(Files.exists(STORAGE.resolve(oldOrphan.toString()))).isFalse();
        assertThat(Files.exists(STORAGE.resolve(newOrphan.toString()))).isTrue();
        assertThat(Files.exists(STORAGE.resolve(saved.toString()))).isTrue();
        storage.delete(newOrphan);
    }
    @Test void rejectsEmbeddingProfileChangesOnceChunksExist() throws Exception {
        User user=user();UUID id=upload(user,"profile.txt","text/plain","Indexed profile evidence.".getBytes(StandardCharsets.UTF_8));worker.runOne();
        assertThat(view(user,id).get("status").asText()).isEqualTo("READY");
        doReturn("different-model").when(embeddings).model();
        var guard=new EmbeddingProfileGuard(jdbc,embeddings,transactions);
        assertThatThrownBy(guard::ensureCompatible).isInstanceOf(IllegalStateException.class).hasMessageContaining("differs from indexed data");
        assertThat(jdbc.queryForObject("SELECT model FROM embedding_configuration",String.class)).isEqualTo("documind-dev-hash-v1");
    }
}
