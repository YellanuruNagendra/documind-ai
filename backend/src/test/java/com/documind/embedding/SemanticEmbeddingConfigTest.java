package com.documind.embedding;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class SemanticEmbeddingConfigTest {
    final String key="test-only-private-service-token-with-32-characters";
    final String model="all-MiniLM-L6-v2-1110a243-windowed-v1";
    @Test void disabledNeedsNoCredentialAndLocalUsesItsOwnModelAndProfile() {
        var config=new SemanticEmbeddings.Config();assertThat(config.semanticEmbeddings("disabled","","","",0).configured()).isFalse();
        var local=config.semanticEmbeddings("local","http://semantic:8081",key,model,384);
        assertThat(local.configured()).isTrue();assertThat(local.gateway().provider()).startsWith("local-semantic@");assertThat(local.gateway().model()).isEqualTo(model);assertThat(local.gateway().dimensions()).isEqualTo(384);
    }
    @Test void localRejectsWrongModelDimensionsShortTokenAndUntrustedEndpoints() {
        var config=new SemanticEmbeddings.Config();
        assertThatThrownBy(()->config.semanticEmbeddings("local","http://semantic:8081",key,"other",384)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->config.semanticEmbeddings("local","http://semantic:8081",key,model,64)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->config.semanticEmbeddings("local","http://semantic:8081","short",model,384)).isInstanceOf(IllegalStateException.class);
        for(String url:new String[]{"http://other:8081","http://secret@semantic:8081","http://semantic:8081/path","http://localhost:8081?secret=x"})
            assertThatThrownBy(()->config.semanticEmbeddings("local",url,key,model,384)).isInstanceOf(IllegalStateException.class);
        // Operator-configured HTTPS endpoints are accepted for separately deployed semantic services (for example Render).
        var deployed=config.semanticEmbeddings("local","https://documind-semantic.example.com",key,model,384);
        assertThat(deployed.configured()).isTrue();assertThat(deployed.gateway().provider()).startsWith("local-semantic@");
    }
    @Test void remoteEmbeddingConfigurationIsIndependentAndRequiresHttpsAndKey() {
        var config=new SemanticEmbeddings.Config();
        assertThatThrownBy(()->config.semanticEmbeddings("openai-compatible","https://api.example.com","","semantic-model",384)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->config.semanticEmbeddings("openai-compatible","http://external.example.com",key,"semantic-model",384)).isInstanceOf(IllegalStateException.class);
        var gateway=config.semanticEmbeddings("openai-compatible","https://api.example.com",key,"semantic-model",384).gateway();
        assertThat(gateway.provider()).startsWith("openai-compatible@");assertThat(gateway.model()).isEqualTo("semantic-model");
    }
}
