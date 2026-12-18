package com.documind.reranking;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.*;
import com.documind.retrieval.RetrievalSettings;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class RetrievalConfig {
    @Bean RetrievalSettings retrievalSettings(@Value("${documind.rag.hybrid-enabled}") boolean hybrid,
            @Value("${documind.rag.bm25-top-k}") int keywords,@Value("${documind.rag.hybrid-top-k}") int merged,
            @Value("${documind.rag.bm25-k1}") double k1,@Value("${documind.rag.bm25-b}") double b,
            @Value("${documind.rag.bm25-min-score}") double keywordCutoff,@Value("${documind.rag.rrf-k}") int rrf,
            @Value("${documind.rag.rerank-enabled}") boolean rerank,@Value("${documind.rag.rerank-top-k}") int top,
            @Value("${documind.rag.rerank-min-score}") double cutoff) {
        return new RetrievalSettings(hybrid,keywords,merged,k1,b,keywordCutoff,rrf,rerank,top,cutoff);
    }
    @Bean public Reranker reranker(RetrievalSettings settings,@Value("${documind.rerank.provider}") String provider,
            @Value("${documind.rerank.cohere-key}") String key,@Value("${documind.rerank.model}") String model,
            @Value("${documind.rerank.base-url}") String base,@Value("${documind.rerank.timeout-seconds}") int timeout,
            @Value("${documind.rerank.max-tokens-per-doc}") int maxTokens) {
        if(!settings.rerankEnabled())return new Reranker() {
            public String provider(){return "disabled";}public String model(){return "";}
            public List<Result> rerank(String question,List<String> passages,int topN){throw new IllegalStateException("Reranking is disabled");}
        };
        if(!"cohere".equals(provider) || key.isBlank() || model.isBlank() || timeout<1 || timeout>15 || maxTokens<128 || maxTokens>4096) {
            throw new IllegalStateException("Enabled reranking requires Cohere key/model and bounded timeout/token settings");
        }
        com.documind.config.ProviderEndpoint.require(base);
        var factory=new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER).build());
        factory.setReadTimeout(Duration.ofSeconds(timeout));
        var client=RestClient.builder().baseUrl(base).requestFactory(factory).defaultHeader("Authorization","Bearer "+key).build();
        return new CohereReranker(client,model,maxTokens);
    }
}
