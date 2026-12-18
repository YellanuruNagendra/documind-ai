package com.documind.rag;

import java.util.*;
import java.util.concurrent.*;
import com.documind.citation.CitationValidator;
import com.documind.common.ApiException;
import com.documind.embedding.EmbeddingGateway;
import com.documind.llm.FallbackLlmGateway;
import com.documind.llm.LlmGateway;
import com.documind.retrieval.*;
import org.junit.jupiter.api.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RagServiceTest {
    final UUID owner=UUID.randomUUID(),collection=UUID.randomUUID();
    final VectorRetrievalRepository repository=mock(VectorRetrievalRepository.class);
    final EmbeddingGateway embeddings=mock(EmbeddingGateway.class);
    final LlmGateway llm=mock(LlmGateway.class);
    final QuestionLimiter limiter=mock(QuestionLimiter.class);
    final PlatformTransactionManager manager=mock(PlatformTransactionManager.class);
    final RagSettings settings=new RagSettings(20,5,1,0.45,20000,10,2);
    RagService service;RetrievedChunk chunk;
    final String quote="Annual leave is twenty days.";
    @BeforeEach void setup() {
        when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service=serviceWith(llm);
        when(repository.ownsCollection(owner,collection)).thenReturn(true);when(repository.hasEvidence(any(),any(),anyString(),anyString(),anyInt())).thenReturn(true);
        when(limiter.reserve(owner,collection)).thenReturn(UUID.randomUUID());
        when(embeddings.provider()).thenReturn("mock");when(embeddings.model()).thenReturn("dev-v1");when(embeddings.dimensions()).thenReturn(64);
        float[] vector=new float[64];vector[0]=1;when(embeddings.embed(anyList())).thenReturn(List.of(vector));
        when(llm.verifyGrounding(anyString(),anyList(),any())).thenReturn("{\"supported\":true}");
        when(llm.provider()).thenReturn("mock");when(llm.model()).thenReturn("fixture-selector");
        chunk=new RetrievedChunk(UUID.randomUUID(),UUID.randomUUID(),collection,owner,"policy.pdf","checksum",quote,2,2,2,"ORIGINAL_PDF","mock","dev-v1",64,0.8);
        when(repository.nearest(any(),any(),anyString(),anyString(),anyString(),anyInt(),anyInt())).thenReturn(List.of(chunk));
        when(repository.currentSources(any(),any(),anyList())).thenReturn(Map.of(chunk.id(),chunk));
        when(llm.generateAnswer(anyString(),anyList())).thenReturn("{\"answerable\":true,\"claims\":[{\"text\":\"The policy provides 20 days of annual leave.\",\"sourceId\":\"S1\",\"quote\":\""+quote+"\"}]}");
    }
    RagService serviceWith(LlmGateway gateway) {
        var profiles=mock(com.documind.embedding.SemanticSearchService.class);when(profiles.resolve(any(),any())).thenReturn(embeddings);
        return new RagService(repository,embeddings,gateway,new CitationValidator(),limiter,settings,new TransactionTemplate(manager),new HybridRetriever(repository,mock(Bm25RetrievalRepository.class),
                new RetrievalSettings(false,20,40,1.2,0.75,0.1,60,false,5,0.1),settings,mock(com.documind.reranking.Reranker.class)),profiles);
    }
    LlmGateway provider(String name,String model) {
        var gateway=mock(LlmGateway.class);when(gateway.provider()).thenReturn(name);when(gateway.model()).thenReturn(model);return gateway;
    }
    String validAnswer() {
        return "{\"answerable\":true,\"claims\":[{\"text\":\"The policy provides 20 days of annual leave.\",\"sourceId\":\"S1\",\"quote\":\""+quote+"\"}]}";
    }
    @Test void malformedPrimaryAnswerFailsOverToSecondaryProvider() {
        var primary=provider("gemini","gemini-model");var fallback=provider("groq","groq-model");
        when(primary.generateAnswer(anyString(),anyList())).thenReturn("{\"unexpected\":true}");
        when(fallback.generateAnswer(anyString(),anyList())).thenReturn(validAnswer());
        when(fallback.verifyGrounding(anyString(),anyList(),any())).thenReturn("{\"supported\":true}");
        var response=serviceWith(new FallbackLlmGateway(primary,fallback,60)).ask(owner,collection,"Question?");
        assertThat(response.status()).isEqualTo("ANSWERED");assertThat(response.llmProvider()).isEqualTo("groq");assertThat(response.llmModel()).isEqualTo("groq-model");
        verify(primary).generateAnswer(anyString(),anyList());verify(fallback).generateAnswer(anyString(),anyList());
        verify(primary,never()).verifyGrounding(anyString(),anyList(),any());verify(fallback).verifyGrounding(anyString(),anyList(),any());
    }
    @Test void invalidPrimaryCitationsFailOverInsteadOfStoppingTheAnswer() {
        var primary=provider("gemini","gemini-model");var fallback=provider("groq","groq-model");
        when(primary.generateAnswer(anyString(),anyList())).thenReturn("{\"answerable\":true,\"claims\":[{\"text\":\"Invented answer.\",\"sourceId\":\"S1\",\"quote\":\"Unrelated invented fact.\"}]}");
        when(fallback.generateAnswer(anyString(),anyList())).thenReturn(validAnswer());
        when(fallback.verifyGrounding(anyString(),anyList(),any())).thenReturn("{\"supported\":true}");
        var response=serviceWith(new FallbackLlmGateway(primary,fallback,60)).ask(owner,collection,"Question?");
        assertThat(response.status()).isEqualTo("ANSWERED");assertThat(response.llmProvider()).isEqualTo("groq");
        verify(primary).generateAnswer(anyString(),anyList());verify(primary,never()).verifyGrounding(anyString(),anyList(),any());
        verify(fallback).generateAnswer(anyString(),anyList());verify(fallback).verifyGrounding(anyString(),anyList(),any());
    }
    @Test void malformedPrimaryGroundingFailsOverToSecondaryProvider() {
        var primary=provider("gemini","gemini-model");var fallback=provider("groq","groq-model");
        when(primary.generateAnswer(anyString(),anyList())).thenReturn(validAnswer());
        when(primary.verifyGrounding(anyString(),anyList(),any())).thenReturn("not-json");
        when(fallback.verifyGrounding(anyString(),anyList(),any())).thenReturn("{\"supported\":true}");
        var response=serviceWith(new FallbackLlmGateway(primary,fallback,60)).ask(owner,collection,"Question?");
        assertThat(response.status()).isEqualTo("ANSWERED");assertThat(response.llmProvider()).isEqualTo("groq");
        verify(primary).generateAnswer(anyString(),anyList());verify(fallback,never()).generateAnswer(anyString(),anyList());
        verify(primary).verifyGrounding(anyString(),anyList(),any());verify(fallback).verifyGrounding(anyString(),anyList(),any());
    }
    @Test void validPrimaryAbstentionAndUnsupportedVerdictDoNotSeekAnotherProvider() {
        var primary=provider("gemini","gemini-model");var fallback=provider("groq","groq-model");
        when(primary.generateAnswer(anyString(),anyList())).thenReturn("{\"answerable\":false,\"claims\":[]}");
        var abstained=serviceWith(new FallbackLlmGateway(primary,fallback,60)).ask(owner,collection,"Unknown?");
        assertThat(abstained.reason()).isEqualTo("MODEL_ABSTAINED");assertThat(abstained.llmProvider()).isEqualTo("gemini");
        verify(fallback,never()).generateAnswer(anyString(),anyList());verify(fallback,never()).verifyGrounding(anyString(),anyList(),any());

        var secondPrimary=provider("gemini","gemini-model");var secondFallback=provider("groq","groq-model");
        when(secondPrimary.generateAnswer(anyString(),anyList())).thenReturn(validAnswer());
        when(secondPrimary.verifyGrounding(anyString(),anyList(),any())).thenReturn("{\"supported\":false}");
        var unsupported=serviceWith(new FallbackLlmGateway(secondPrimary,secondFallback,60)).ask(owner,collection,"Question?");
        assertThat(unsupported.reason()).isEqualTo("UNSUPPORTED_ANSWER");assertThat(unsupported.llmProvider()).isEqualTo("gemini");
        verify(secondFallback,never()).generateAnswer(anyString(),anyList());verify(secondFallback,never()).verifyGrounding(anyString(),anyList(),any());
    }
    @Test void malformedOutputFromBothProvidersReturnsSafeBadGateway() {
        var primary=provider("gemini","gemini-model");var fallback=provider("groq","groq-model");
        when(primary.generateAnswer(anyString(),anyList())).thenReturn("not-json");
        when(fallback.generateAnswer(anyString(),anyList())).thenReturn("{\"answer\":\"secret provider body\"}");
        assertThatThrownBy(()->serviceWith(new FallbackLlmGateway(primary,fallback,60)).ask(owner,collection,"Question?"))
                .isInstanceOf(ApiException.class).hasMessage("The answer provider returned an unusable response. Please retry.");
    }
    @Test void invalidCitationsFromBothProvidersReturnUnvalidatedAbstention() {
        var primary=provider("gemini","gemini-model");var fallback=provider("groq","groq-model");
        var invalid="{\"answerable\":true,\"claims\":[{\"text\":\"Invented answer.\",\"sourceId\":\"S1\",\"quote\":\"Unrelated invented fact.\"}]}";
        when(primary.generateAnswer(anyString(),anyList())).thenReturn(invalid);
        when(fallback.generateAnswer(anyString(),anyList())).thenReturn(invalid);
        var response=serviceWith(new FallbackLlmGateway(primary,fallback,60)).ask(owner,collection,"Question?");
        assertThat(response.status()).isEqualTo("ABSTAINED");assertThat(response.reason()).isEqualTo("UNVALIDATED_EVIDENCE");
        assertThat(response.answer()).isEqualTo(RagDtos.ABSTENTION);assertThat(response.citations()).isEmpty();
        verify(primary).generateAnswer(anyString(),anyList());verify(fallback).generateAnswer(anyString(),anyList());
        verify(primary,never()).verifyGrounding(anyString(),anyList(),any());verify(fallback,never()).verifyGrounding(anyString(),anyList(),any());
    }
    @Test void returnsGeneratedParaphraseWithRealMetadataAndPassesRetrievedEvidenceToChat() {
        var response=service.ask(owner,collection,"How many days of annual leave?");
        verify(llm).generateAnswer(eq("How many days of annual leave?"),argThat(sources->sources.size()==1 && sources.getFirst().text().equals(quote)));
        verify(llm).verifyGrounding(anyString(),anyList(),argThat(draft->draft.claims().getFirst().text().equals("The policy provides 20 days of annual leave.")));
        assertThat(response.answer()).doesNotContain(quote);
        assertThat(response.status()).isEqualTo("ANSWERED");assertThat(response.answer()).isEqualTo("The policy provides 20 days of annual leave. [1]");
        assertThat(response.citations().getFirst().documentName()).isEqualTo("policy.pdf");assertThat(response.citations().getFirst().pageStart()).isEqualTo(2);
        assertThat(response.retrieval().strategy()).isEqualTo("VECTOR_COSINE");assertThat(response.developmentMode()).isTrue();
    }
    @Test void emptyEvidenceDoesNotCallEmbeddingOrLlm() {
        when(repository.hasEvidence(any(),any(),anyString(),anyString(),anyInt())).thenReturn(false);
        var response=service.ask(owner,collection,"Unknown?");assertThat(response.answer()).isEqualTo(RagDtos.ABSTENTION);assertThat(response.citations()).isEmpty();
        verify(embeddings,never()).embed(anyList());verify(llm,never()).generateAnswer(anyString(),anyList());
    }
    @Test void belowThresholdEvidenceDoesNotCallLlm() {
        var weak=new RetrievedChunk(chunk.id(),chunk.documentId(),collection,owner,"policy.pdf","checksum",quote,2,2,2,"ORIGINAL_PDF","mock","dev-v1",64,0.1);
        when(repository.nearest(any(),any(),anyString(),anyString(),anyString(),anyInt(),anyInt())).thenReturn(List.of(weak));
        var response=service.ask(owner,collection,"Unknown?");assertThat(response.answer()).isEqualTo(RagDtos.ABSTENTION);
        verify(llm,never()).generateAnswer(anyString(),anyList());
    }
    @Test void providerAbstentionAndForgedQuotesReturnExactAbstentionWithNoCitations() {
        for(String output:List.of("{\"answerable\":false,\"claims\":[]}","{\"answerable\":true,\"claims\":[{\"text\":\"The policy provides 20 days of annual leave.\",\"sourceId\":\"S1\",\"quote\":\"Unrelated invented fact.\"}]}")) {
            when(llm.generateAnswer(anyString(),anyList())).thenReturn(output);var response=service.ask(owner,collection,"Unknown?");
            assertThat(response.status()).isEqualTo("ABSTAINED");assertThat(response.answer()).isEqualTo(RagDtos.ABSTENTION);assertThat(response.citations()).isEmpty();
        }
    }
    @Test void changedOrDeletedEvidenceNeverEscapesFinalValidation() {
        when(repository.currentSources(any(),any(),anyList())).thenReturn(Map.of());var response=service.ask(owner,collection,"Question?");
        assertThat(response.answer()).isEqualTo(RagDtos.ABSTENTION);assertThat(response.citations()).isEmpty();assertThat(response.answer()).doesNotContain(quote);
    }
    @Test void rejectsUnsupportedGeneratedClaimEvenWithAnAuthenticQuote() {
        when(llm.generateAnswer(anyString(),anyList())).thenReturn("{\"answerable\":true,\"claims\":[{\"text\":\"Employees receive ninety days of annual leave.\",\"sourceId\":\"S1\",\"quote\":\""+quote+"\"}]}");
        when(llm.verifyGrounding(anyString(),anyList(),any())).thenReturn("{\"supported\":false}");
        var answer=service.ask(owner,collection,"How many days of annual leave?");
        assertThat(answer.answer()).isEqualTo(RagDtos.ABSTENTION);assertThat(answer.citations()).isEmpty();
        assertThat(answer.reason()).isEqualTo("UNSUPPORTED_ANSWER");
        verify(llm).verifyGrounding(anyString(),argThat(sources->sources.getFirst().text().equals(quote)),
                argThat(draft->draft.claims().getFirst().text().contains("ninety")));
        verify(repository,never()).currentSources(any(),any(),anyList());
    }
    @Test void fabricatedCitationFailsBeforeSemanticVerifier() {
        when(llm.generateAnswer(anyString(),anyList())).thenReturn("{\"answerable\":true,\"claims\":[{\"text\":\"An invented answer.\",\"sourceId\":\"S999\",\"quote\":\""+quote+"\"}]}");
        assertThat(service.ask(owner,collection,"Question?").answer()).isEqualTo(RagDtos.ABSTENTION);
        verify(llm,never()).verifyGrounding(anyString(),anyList(),any());
    }
    @Test void verificationFailureAndMalformedVerdictFailSafely() {
        when(llm.verifyGrounding(anyString(),anyList(),any())).thenThrow(new RuntimeException("private-key-and-provider-body"));
        assertThatThrownBy(()->service.ask(owner,collection,"Question?")).isInstanceOf(ApiException.class)
                .hasMessage("An AI provider is unavailable. Please try again later.");
        reset(llm);when(llm.generateAnswer(anyString(),anyList())).thenReturn("{\"answerable\":true,\"claims\":[{\"text\":\"Twenty days.\",\"sourceId\":\"S1\",\"quote\":\""+quote+"\"}]}");
        when(llm.verifyGrounding(anyString(),anyList(),any())).thenReturn("{\"supported\":\"true\"}");
        assertThatThrownBy(()->service.ask(owner,collection,"Question?")).isInstanceOf(ApiException.class)
                .hasMessage("The answer provider returned an unusable response. Please retry.");
    }
    @Test void unauthorizedScopeFailsBeforeAnyProviderCall() {
        when(repository.ownsCollection(owner,collection)).thenReturn(false);
        assertThatThrownBy(()->service.ask(owner,collection,"Question?")).isInstanceOf(ApiException.class).hasMessage("Resource not found.");
        verify(embeddings,never()).embed(anyList());verify(llm,never()).generateAnswer(anyString(),anyList());verifyNoInteractions(limiter);
    }
    @Test void invalidModelResponseAndProviderErrorAreSafeErrorsInsteadOfFakeAnswers() {
        when(llm.generateAnswer(anyString(),anyList())).thenReturn("{\"answer\":\"secret provider body\"}");
        assertThatThrownBy(()->service.ask(owner,collection,"Question?")).isInstanceOf(ApiException.class)
                .hasMessage("The answer provider returned an unusable response. Please retry.");
        when(llm.generateAnswer(anyString(),anyList())).thenThrow(new RuntimeException("secret provider key"));
        assertThatThrownBy(()->service.ask(owner,collection,"Question?")).isInstanceOf(ApiException.class)
                .hasMessage("An AI provider is unavailable. Please try again later.");
    }
    @Test void rejectsInvalidQueryEmbeddingBeforeDatabaseDistance() {
        when(embeddings.embed(anyList())).thenReturn(List.of(new float[]{1,2}));
        assertThatThrownBy(()->service.ask(owner,collection,"Question?")).isInstanceOf(ApiException.class);
        verify(repository,never()).nearest(any(),any(),anyString(),anyString(),anyString(),anyInt(),anyInt());
        verify(llm,never()).generateAnswer(anyString(),anyList());
    }
    @Test void concurrentQuestionLimitIsBoundedAndPermitsAreReleased() throws Exception {
        var entered=new CountDownLatch(2);var release=new CountDownLatch(1);
        doAnswer(invocation->{entered.countDown();if(!release.await(10,TimeUnit.SECONDS))throw new IllegalStateException("Test timeout");return "{\"answerable\":false,\"claims\":[]}";})
                .when(llm).generateAnswer(anyString(),anyList());
        try(var executor=Executors.newFixedThreadPool(2)) {
            var first=executor.submit(()->service.ask(owner,collection,"Question?"));var second=executor.submit(()->service.ask(owner,collection,"Question?"));
            try {assertThat(entered.await(5,TimeUnit.SECONDS)).isTrue();assertThatThrownBy(()->service.ask(owner,collection,"Question?")).isInstanceOf(ApiException.class).hasMessageContaining("busy");}
            finally {release.countDown();}
            first.get(5,TimeUnit.SECONDS);second.get(5,TimeUnit.SECONDS);
        }
        assertThat(service.ask(owner,collection,"Question?").status()).isEqualTo("ABSTAINED");
    }
}
