package com.documind.reranking;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import com.documind.retrieval.RetrievalSettings;
import com.fasterxml.jackson.databind.*;
import com.sun.net.httpserver.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.*;

class CohereRerankerTest {
    final ObjectMapper json=new ObjectMapper();
    RetrievalSettings settings(boolean enabled){return new RetrievalSettings(true,20,40,1.2,0.75,0.1,60,enabled,5,0.1);}
    Reranker adapter(HttpServer server,int timeout){return new RetrievalConfig().reranker(settings(true),"cohere","fixture-key","fixture-model","http://127.0.0.1:"+server.getAddress().getPort(),timeout,2048);}
    HttpServer server(HttpHandler handler) throws Exception {
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);server.createContext("/v2/rerank",handler);server.start();return server;
    }
    void send(HttpExchange exchange,int status,String text) throws java.io.IOException {
        byte[] body=text.getBytes(StandardCharsets.UTF_8);exchange.getResponseHeaders().set("Content-Type","application/json");
        exchange.sendResponseHeaders(status,body.length);exchange.getResponseBody().write(body);exchange.close();
    }
    @Test void sendsBoundedPlainPassagesAndMapsCohereIndexesWithoutTrustingEchoedDocuments() throws Exception {
        var captured=new AtomicReference<JsonNode>();var auth=new AtomicReference<String>();
        var server=server(exchange->{captured.set(json.readTree(exchange.getRequestBody()));auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            send(exchange,200,"{\"results\":[{\"index\":1,\"relevance_score\":0.91,\"document\":{\"text\":\"fabricated text\"}},{\"index\":0,\"relevance_score\":0.2}],\"meta\":{}}");});
        try {
            var reranker=adapter(server,2);var result=reranker.rerank("Vacation?",List.of("Office lunch.","Annual leave is twenty days."),2);
            assertThat(result).containsExactly(new Reranker.Result(1,0.91),new Reranker.Result(0,0.2));
            assertThat(auth.get()).isEqualTo("Bearer fixture-key");var request=captured.get();
            assertThat(request.get("model").asText()).isEqualTo("fixture-model");assertThat(request.get("query").asText()).isEqualTo("Vacation?");
            assertThat(request.get("documents")).hasSize(2);assertThat(request.get("top_n").asInt()).isEqualTo(2);assertThat(request.get("max_tokens_per_doc").asInt()).isEqualTo(2048);
            assertThat(request.toString()).doesNotContain("fixture-key","documentId","ownerId","pageStart");
            assertThat(reranker.provider()).isEqualTo("cohere");assertThat(reranker.model()).isEqualTo("fixture-model");
        } finally {server.stop(0);}
    }
    @ParameterizedTest @ValueSource(ints={429,503})
    void retriesTransientFailureAtMostTwice(int status) throws Exception {
        var calls=new AtomicInteger();var server=server(exchange->send(exchange,calls.incrementAndGet()==1?status:200,
                calls.get()==1?"private-error-body":"{\"results\":[{\"index\":0,\"relevance_score\":0.8}]}"));
        try {assertThat(adapter(server,2).rerank("Question?",List.of("Evidence."),1)).hasSize(1);assertThat(calls.get()).isEqualTo(2);}
        finally {server.stop(0);}
    }
    @Test void permanentFailureDoesNotRetryOrLeakResponseBody() throws Exception {
        var calls=new AtomicInteger();var server=server(exchange->{calls.incrementAndGet();send(exchange,401,"secret-provider-body");});
        try {
            assertThatThrownBy(()->adapter(server,2).rerank("Question?",List.of("Evidence."),1)).isInstanceOf(IllegalStateException.class)
                    .hasMessage("Rerank provider rejected the request");assertThat(calls.get()).isEqualTo(1);
        } finally {server.stop(0);}
    }
    @ParameterizedTest @ValueSource(strings={"not-json","null","{}","{\"results\":[]}",
            "{\"results\":[{\"index\":99,\"relevance_score\":0.9}]}","{\"results\":[{\"index\":\"0\",\"relevance_score\":0.9}]}",
            "{\"results\":[{\"index\":0,\"relevance_score\":\"0.9\"}]}","{\"results\":[{\"index\":0,\"relevance_score\":2}]}",
            "{\"results\":[{\"index\":0,\"relevance_score\":0.9}]} {}", "{\"results\":[],\"results\":[]}"})
    void malformedResponsesAreRejected(String response) throws Exception {
        var server=server(exchange->send(exchange,200,response));
        try {assertThatThrownBy(()->adapter(server,2).rerank("Question?",List.of("Evidence."),1)).isInstanceOf(Reranker.InvalidResponse.class);}
        finally {server.stop(0);}
    }
    @Test void duplicateIndexesAndOversizedBodiesAreRejected() throws Exception {
        var output=new AtomicReference<>("{\"results\":[{\"index\":0,\"relevance_score\":0.9},{\"index\":0,\"relevance_score\":0.8}]}");
        var server=server(exchange->send(exchange,200,output.get()));
        try {
            assertThatThrownBy(()->adapter(server,2).rerank("Question?",List.of("First.","Second."),2)).isInstanceOf(Reranker.InvalidResponse.class);
            output.set(" ".repeat(65537));assertThatThrownBy(()->adapter(server,2).rerank("Question?",List.of("Evidence."),1)).isInstanceOf(Reranker.InvalidResponse.class);
        } finally {server.stop(0);}
    }
    @Test void timeoutExhaustsTwoAttemptsAndCannotReturnFakeResults() throws Exception {
        var calls=new AtomicInteger();var release=new CountDownLatch(1);var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        try(var executor=Executors.newCachedThreadPool()) {
            server.setExecutor(executor);server.createContext("/v2/rerank",exchange->{calls.incrementAndGet();try{release.await(10,TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}finally{exchange.close();}});server.start();
            try {assertThatThrownBy(()->adapter(server,1).rerank("Question?",List.of("Evidence."),1)).isInstanceOf(RuntimeException.class);assertThat(calls.get()).isEqualTo(2);}
            finally {release.countDown();server.stop(0);}
        }
    }
    @Test void disabledStartupNeedsNoKeyWhileEnabledConfigurationFailsFast() {
        var config=new RetrievalConfig();var disabled=config.reranker(settings(false),"cohere","","","",10,2048);
        assertThat(disabled.provider()).isEqualTo("disabled");
        assertThatThrownBy(()->disabled.rerank("Q",List.of("Evidence"),1)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->config.reranker(settings(true),"cohere","","model","https://api.cohere.com",10,2048)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->config.reranker(settings(true),"other","key","model","https://api.cohere.com",10,2048)).isInstanceOf(IllegalStateException.class);
        for(String url:List.of("http://remote.example","https://user:password@example.com","https://example.com?key=secret")) {
            assertThatThrownBy(()->config.reranker(settings(true),"cohere","key","model",url,10,2048)).isInstanceOf(IllegalStateException.class);
        }
    }
}
