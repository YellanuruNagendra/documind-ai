package com.documind.retrieval;

import java.util.*;
import com.documind.common.ApiException;
import com.documind.rag.RagSettings;
import com.documind.reranking.Reranker;
import org.junit.jupiter.api.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class HybridRetrieverTest {
    UUID owner=UUID.randomUUID(),collection=UUID.randomUUID();
    VectorRetrievalRepository vectors=mock(VectorRetrievalRepository.class);
    Bm25RetrievalRepository keywords=mock(Bm25RetrievalRepository.class);
    Reranker reranker=mock(Reranker.class);
    RagSettings rag=new RagSettings(20,5,1,0.45,20000,10,2);
    RetrievedChunk chunk(double similarity) {return new RetrievedChunk(UUID.randomUUID(),UUID.randomUUID(),collection,owner,"file.pdf","hash","Evidence.",2,2,2,"ORIGINAL_PDF","mock","fixture",64,similarity);}
    HybridRetriever retriever(boolean hybrid,boolean rerank,double cutoff) {
        return new HybridRetriever(vectors,keywords,new RetrievalSettings(hybrid,20,40,1.2,0.75,0.1,60,rerank,5,cutoff),rag,reranker);
    }
    HybridRetriever.Batch retrieve(HybridRetriever retriever) {return retriever.retrieve(owner,collection,"Question?","[1,0]","mock","fixture",64);}
    @BeforeEach void setup() {
        when(vectors.nearest(any(),any(),anyString(),anyString(),anyString(),anyInt(),anyInt())).thenReturn(List.of());
        when(keywords.search(any(),any(),anyString(),anyString(),anyString(),anyString(),anyInt(),anyInt(),anyDouble(),anyDouble())).thenReturn(List.of());
    }
    @Test void keywordEvidenceSurvivesLowCosineAndScoresStayDistinct() {
        var low=chunk(0.01);when(vectors.nearest(any(),any(),anyString(),anyString(),anyString(),anyInt(),anyInt())).thenReturn(List.of(low));
        when(keywords.search(any(),any(),anyString(),anyString(),anyString(),anyString(),anyInt(),anyInt(),anyDouble(),anyDouble())).thenReturn(List.of(new Bm25RetrievalRepository.Hit(low,2)));
        var batch=retrieve(retriever(true,false,0.1));
        assertThat(batch.candidates()).hasSize(1);assertThat(batch.candidates().getFirst().chunk().similarity()).isEqualTo(0.01);
        assertThat(batch.candidates().getFirst().scores().bm25()).isEqualTo(2);assertThat(batch.candidates().getFirst().scores().fusion()).isEqualTo(1.0/61);
        assertThat(batch.strategy()).isEqualTo("HYBRID_RRF");assertThat(batch.rerankStatus()).isEqualTo("DISABLED");verifyNoInteractions(reranker);
    }
    @Test void vectorOnlyModeDoesNotUseBm25AndEmptyEvidenceSkipsReranking() {
        assertThat(retrieve(retriever(false,true,0.1)).candidates()).isEmpty();verifyNoInteractions(keywords,reranker);
        var good=chunk(0.8);when(vectors.nearest(any(),any(),anyString(),anyString(),anyString(),anyInt(),anyInt())).thenReturn(List.of(good));
        var result=retrieve(retriever(false,false,0.1));assertThat(result.strategy()).isEqualTo("VECTOR_COSINE");
        assertThat(result.candidates().getFirst().scores()).isEqualTo(RetrievalScores.NONE);
    }
    @Test void rerankingChangesOrderAndCanRemoveAllEvidenceBelowThreshold() {
        var a=chunk(0.9);var b=chunk(0.8);
        when(vectors.nearest(any(),any(),anyString(),anyString(),anyString(),anyInt(),anyInt())).thenReturn(List.of(a,b));
        when(reranker.rerank(anyString(),anyList(),eq(2))).thenReturn(List.of(new Reranker.Result(1,0.9),new Reranker.Result(0,0.2)));
        var ranked=retrieve(retriever(true,true,0.1));assertThat(ranked.candidates()).extracting(value->value.chunk().id()).containsExactly(b.id(),a.id());
        assertThat(ranked.candidates().getFirst().scores().rerank()).isEqualTo(0.9);assertThat(ranked.rerankStatus()).isEqualTo("APPLIED");
        assertThat(retrieve(retriever(true,true,0.99)).candidates()).isEmpty();
    }
    @Test void rejectsForeignEvidenceBeforeAnyRemoteRerankCall() {
        var valid=chunk(0.8);var foreign=new RetrievedChunk(valid.id(),valid.documentId(),collection,UUID.randomUUID(),"foreign.pdf","hash",valid.text(),2,2,2,"ORIGINAL_PDF","mock","fixture",64,0.8);
        when(keywords.search(any(),any(),anyString(),anyString(),anyString(),anyString(),anyInt(),anyInt(),anyDouble(),anyDouble())).thenReturn(List.of(new Bm25RetrievalRepository.Hit(foreign,1)));
        assertThatThrownBy(()->retrieve(retriever(true,true,0.1))).isInstanceOf(ApiException.class).hasMessageContaining("could not be validated");
        verifyNoInteractions(reranker);
    }
    @Test void malformedIndexesScoresAndProviderFailuresNeverFallBackSilently() {
        var a=chunk(0.8);when(vectors.nearest(any(),any(),anyString(),anyString(),anyString(),anyInt(),anyInt())).thenReturn(List.of(a));
        for(var scores:List.of(List.<Reranker.Result>of(),List.of(new Reranker.Result(999,0.9)),List.of(new Reranker.Result(0,Double.NaN)))) {
            when(reranker.rerank(anyString(),anyList(),eq(1))).thenReturn(scores);
            assertThatThrownBy(()->retrieve(retriever(true,true,0.1))).isInstanceOf(ApiException.class).hasMessageContaining("unusable");
        }
        when(reranker.rerank(anyString(),anyList(),eq(1))).thenThrow(new RuntimeException("secret-provider-body"));
        assertThatThrownBy(()->retrieve(retriever(true,true,0.1))).isInstanceOf(ApiException.class).hasMessage("The reranking provider is unavailable. Please try again later.");
    }
    @Test void passageBoundPreservesUnicodeCharacterBoundaries() {
        var original=chunk(0.8);String text="a".repeat(3999)+"😀";
        var row=new RetrievedChunk(original.id(),original.documentId(),collection,owner,"unicode.pdf","hash",text,2,2,2,"ORIGINAL_PDF","mock","fixture",64,0.8);
        assertThat(new RankedCandidate(row,RetrievalScores.NONE).passage()).hasSize(3999).doesNotContain("😀");
    }
    @Test void passesConfiguredRrfConstantIntoFusion() {
        var good=chunk(0.8);when(vectors.nearest(any(),any(),anyString(),anyString(),anyString(),anyInt(),anyInt())).thenReturn(List.of(good));
        var configured=new HybridRetriever(vectors,keywords,new RetrievalSettings(true,20,40,1.2,0.75,0.1,7,false,5,0.1),rag,reranker);
        var batch=retrieve(configured);
        assertThat(batch.candidates()).hasSize(1);assertThat(batch.candidates().getFirst().scores().fusion()).isEqualTo(1.0/8);
        verifyNoInteractions(reranker);
    }
}
