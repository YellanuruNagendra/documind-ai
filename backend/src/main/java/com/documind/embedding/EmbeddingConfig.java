package com.documind.embedding;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.ai.document.MetadataMode;
import org.springframework.ai.openai.*;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.web.client.RestClient;

@Configuration
public class EmbeddingConfig {
    @Bean EmbeddingGateway embeddingGateway(
            @Value("${documind.embedding.provider}") String provider,
            @Value("${documind.embedding.model}") String model,
            @Value("${documind.embedding.dimensions}") int dimensions,
            @Value("${documind.embedding.api-key}") String key,
            @Value("${documind.embedding.base-url}") String baseUrl) {
        if(provider.equals("mock")) {
            if(dimensions!=64 || (!model.isBlank() && !model.equals("documind-dev-hash-v1"))) {
                throw new IllegalStateException("Mock embeddings require model documind-dev-hash-v1 and dimensions 64");
            }
            return new SpringAiEmbeddingGateway(new DevelopmentEmbeddingModel(),"mock","documind-dev-hash-v1",64);
        }
        if(!provider.equals("openai-compatible") || model.isBlank() || key.isBlank() || dimensions<1 || dimensions>2000) {
            throw new IllegalStateException("Configure EMBEDDING_PROVIDER, MODEL, API_KEY and DIMENSIONS explicitly");
        }
        com.documind.config.ProviderEndpoint.require(baseUrl);
        return compatible(provider,model,dimensions,key,baseUrl);
    }
    EmbeddingGateway localGateway(String model,int dimensions,String key,String baseUrl) {
        if(!baseUrl.equals("http://semantic:8081") && !baseUrl.equals("http://semantic:8081/")) {
            // Operator-configured endpoints only: ProviderEndpoint requires credential-free HTTPS or loopback HTTP.
            // This permits a separately deployed semantic service (for example on Render) while rejecting
            // credential-bearing, query/fragment or non-HTTP URLs and any non-root path.
            var uri=com.documind.config.ProviderEndpoint.require(baseUrl);
            if(!uri.getPath().isEmpty() && !uri.getPath().equals("/"))
                throw new IllegalStateException("Local semantic inference requires a root service endpoint");
        }
        if(key.length()<32)throw new IllegalStateException("Configure a private local semantic service token");
        return compatible("local-semantic",model,dimensions,key,baseUrl);
    }
    private EmbeddingGateway compatible(String provider,String model,int dimensions,String key,String baseUrl) {
        var factory=new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        factory.setReadTimeout(Duration.ofSeconds(10));
        var errors=new org.springframework.web.client.ResponseErrorHandler() {
            @Override public boolean hasError(org.springframework.http.client.ClientHttpResponse response) throws java.io.IOException {
                return response.getStatusCode().isError();
            }
            @Override public void handleError(URI url,org.springframework.http.HttpMethod method,
                    org.springframework.http.client.ClientHttpResponse response) throws java.io.IOException {
                int status=response.getStatusCode().value();
                // Do not propagate provider bodies: they may contain document text or sensitive details.
                if(status==429 || status>=500)throw new TransientAiException("Embedding provider temporarily unavailable ("+status+")");
                throw new NonTransientAiException("Embedding provider rejected the request ("+status+")");
            }
        };
        var api=OpenAiApi.builder().baseUrl(baseUrl).apiKey(key).responseErrorHandler(errors)
                .restClientBuilder(RestClient.builder().requestFactory(factory)).build();
        var retries=RetryTemplate.builder().maxAttempts(3).fixedBackoff(250)
                .retryOn(TransientAiException.class).retryOn(org.springframework.web.client.ResourceAccessException.class).build();
        var options=OpenAiEmbeddingOptions.builder().model(model).dimensions(dimensions).build();
        String identity;
        try {
            String canonical=baseUrl.replaceAll("/+$", "");
            identity=provider+"@"+java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8))).substring(0,24);
        } catch(java.security.NoSuchAlgorithmException exception) {throw new IllegalStateException(exception);}
        return new SpringAiEmbeddingGateway(new OpenAiEmbeddingModel(api,MetadataMode.NONE,options,retries),identity,model,dimensions);
    }
}
