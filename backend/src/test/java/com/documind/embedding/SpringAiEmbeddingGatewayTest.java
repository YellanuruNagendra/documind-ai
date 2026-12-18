package com.documind.embedding;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.*;
import static org.assertj.core.api.Assertions.*;

class SpringAiEmbeddingGatewayTest {
    SpringAiEmbeddingGateway gateway(Embedding... embeddings) {
        EmbeddingModel model=new EmbeddingModel() {
            @Override public float[] embed(Document document) {return new float[]{1,0};}
            @Override public EmbeddingResponse call(EmbeddingRequest request) {return new EmbeddingResponse(List.of(embeddings));}
        };
        return new SpringAiEmbeddingGateway(model,"fixture","test-v1",2);
    }
    @Test void restoresProviderIndexOrder() {
        var vectors=gateway(new Embedding(new float[]{0,1},1),new Embedding(new float[]{1,0},0)).embed(List.of("first","second"));
        assertThat(vectors.getFirst()).containsExactly(1,0);assertThat(vectors.get(1)).containsExactly(0,1);
    }
    @Test void rejectsMissingWrongDimensionDuplicateNonFiniteAndZeroResults() {
        for(var adapter:List.of(gateway(),gateway(new Embedding(new float[]{1,2,3},0)),gateway(new Embedding(new float[]{Float.NaN,1},0)),
                gateway(new Embedding(new float[]{0,0},0)),gateway(new Embedding(new float[]{1,0},2)))) {
            assertThatThrownBy(()->adapter.embed(List.of("text"))).isInstanceOf(IllegalStateException.class);
        }
        assertThatThrownBy(()->gateway(new Embedding(new float[]{1,0},0),new Embedding(new float[]{0,1},0)).embed(List.of("a","b")))
                .isInstanceOf(IllegalStateException.class);
    }
    @Test void developmentEmbeddingsAreStableAndExplicitlyIdentified() {
        var config=new EmbeddingConfig();var gateway=config.embeddingGateway("mock","",64,"","");
        assertThat(gateway.provider()).isEqualTo("mock");assertThat(gateway.model()).isEqualTo("documind-dev-hash-v1");
        assertThat(gateway.embed(List.of("alpha beta")).getFirst()).containsExactly(gateway.embed(List.of("alpha beta")).getFirst());
        assertThat(gateway.embed(List.of("gamma delta")).getFirst()).isNotEqualTo(gateway.embed(List.of("alpha beta")).getFirst());
        assertThatThrownBy(()->config.embeddingGateway("mock","",32,"","")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->config.embeddingGateway("openai-compatible","",64,"","")).isInstanceOf(IllegalStateException.class);
    }
}
