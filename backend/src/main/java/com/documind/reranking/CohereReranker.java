package com.documind.reranking;

import java.util.*;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.springframework.http.MediaType;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.web.client.*;

public class CohereReranker implements Reranker {
    private final RestClient client;
    private final String model;
    private final int maxTokens;
    private final RetryTemplate retries=RetryTemplate.builder().maxAttempts(2).fixedBackoff(250)
            .retryOn(TransientFailure.class).retryOn(ResourceAccessException.class).build();
    private final ObjectMapper json=JsonMapper.builder().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    public CohereReranker(RestClient client,String model,int maxTokens) {this.client=client;this.model=model;this.maxTokens=maxTokens;}
    @Override public String provider(){return "cohere";}
    @Override public String model(){return model;}
    @Override public List<Result> rerank(String question,List<String> passages,int topN) {
        if(passages.isEmpty())return List.of();
        if(passages.size()>100 || topN<1 || topN>passages.size() || passages.stream().anyMatch(text->text==null || text.isBlank() || text.length()>4000)) {
            throw new IllegalArgumentException("Invalid bounded rerank input");
        }
        return retries.execute(context->client.post().uri("/v2/rerank").contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("model",model,"query",question,"documents",passages,"top_n",topN,"max_tokens_per_doc",maxTokens))
                .exchange((request,response)->{
                    int status=response.getStatusCode().value();
                    if(status==429 || status>=500)throw new TransientFailure();
                    if(status!=200)throw new IllegalStateException("Rerank provider rejected the request");
                    byte[] body=response.getBody().readNBytes(65537);
                    if(body.length>65536)throw new InvalidResponse();
                    try {
                        JsonNode root=json.readTree(body),results=root==null?null:root.get("results");
                        if(results==null || !results.isArray() || results.size()!=topN)throw new InvalidResponse();
                        List<Result> ranked=new ArrayList<>();Set<Integer> seen=new HashSet<>();
                        for(JsonNode item:results) {
                            var index=item.get("index");var score=item.get("relevance_score");
                            if(index==null || !index.isIntegralNumber() || !index.canConvertToInt() || score==null || !score.isNumber())throw new InvalidResponse();
                            int id=index.intValue();double relevance=score.doubleValue();
                            if(id<0 || id>=passages.size() || !seen.add(id) || !Double.isFinite(relevance) || relevance<0 || relevance>1)throw new InvalidResponse();
                            ranked.add(new Result(id,relevance));
                        }
                        ranked.sort(Comparator.comparingDouble(Result::score).reversed().thenComparingInt(Result::index));
                        return List.copyOf(ranked);
                    } catch(java.io.IOException exception) {throw new InvalidResponse();}
                }));
    }
    private static final class TransientFailure extends RuntimeException {TransientFailure(){super("Rerank provider temporarily unavailable");}}
}
