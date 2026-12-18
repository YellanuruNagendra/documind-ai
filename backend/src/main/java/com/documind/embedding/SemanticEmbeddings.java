package com.documind.embedding;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Optional second index; changing it never changes the original ingestion embedding profile. */
public record SemanticEmbeddings(EmbeddingGateway gateway) {
    public boolean configured() {return gateway!=null;}
    @Configuration
    static class Config {
        @Bean SemanticEmbeddings semanticEmbeddings(@Value("${documind.semantic.provider:disabled}") String provider,
                @Value("${documind.semantic.base-url:http://semantic:8081}") String base,
                @Value("${documind.semantic.api-key:}") String key,
                @Value("${documind.semantic.model:all-MiniLM-L6-v2-1110a243-windowed-v1}") String model,
                @Value("${documind.semantic.dimensions:384}") int dimensions) {
            if(provider.equals("disabled"))return new SemanticEmbeddings(null);
            if(!List.of("local","openai-compatible").contains(provider))throw new IllegalStateException("Unsupported semantic provider");
            if(model.isBlank() || model.length()>200 || dimensions<1 || dimensions>2000 || key.isBlank())
                throw new IllegalStateException("Configure the semantic embedding model, dimensions and credentials");
            if(provider.equals("local") && (!model.equals("all-MiniLM-L6-v2-1110a243-windowed-v1") || dimensions!=384))
                throw new IllegalStateException("Local semantic embeddings require the pinned model and 384 dimensions");
            // Reuse the Spring AI adapter, including bounded retries and vector validation.
            var config=new EmbeddingConfig();
            var delegate=provider.equals("local")?config.localGateway(model,dimensions,key,base):config.embeddingGateway("openai-compatible",model,dimensions,key,base);
            return new SemanticEmbeddings(delegate);
        }
    }
}
