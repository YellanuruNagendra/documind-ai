package com.documind.embedding;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class EmbeddingProviderTest {
    @Test void geminiPreservesBatchOrderWhenIndicesAreMissing() throws Exception {
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/v1beta/openai/embeddings",exchange->{
            byte[] body="{\"object\":\"list\",\"data\":[{\"embedding\":[1,0]},{\"embedding\":[0,1]}]}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type","application/json");exchange.sendResponseHeaders(200,body.length);
            exchange.getResponseBody().write(body);exchange.close();
        });server.start();
        try {
            var gateway=new EmbeddingConfig().embeddingGateway("gemini","gemini-embedding-001",2,"test-fixture-key","http://127.0.0.1:"+server.getAddress().getPort());
            var results=gateway.embed(List.of("first","second"));
            assertThat(results.get(0)).containsExactly(1,0);assertThat(results.get(1)).containsExactly(0,1);
        } finally {server.stop(0);}
    }
    @Test void geminiUsesItsCompatibleEmbeddingEndpointAndRequestedDimensions() throws Exception {
        var calls=new AtomicInteger();var json=new ObjectMapper();
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/v1beta/openai/embeddings",exchange->{
            var input=json.readTree(exchange.getRequestBody());
            if(!input.get("model").asText().equals("gemini-embedding-001") || input.get("dimensions").asInt()!=2)
                throw new AssertionError("Wrong Gemini embedding configuration");
            calls.incrementAndGet();
            // Gemini can omit both index and usage in its compatible embedding response.
            byte[] body="{\"object\":\"list\",\"data\":[{\"object\":\"embedding\",\"embedding\":[1,0]}]}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type","application/json");exchange.sendResponseHeaders(200,body.length);
            exchange.getResponseBody().write(body);exchange.close();
        });server.start();
        try {
            var gateway=new EmbeddingConfig().embeddingGateway("gemini","gemini-embedding-001",2,"test-fixture-key","http://127.0.0.1:"+server.getAddress().getPort());
            assertThat(gateway.embed(List.of("fixture text")).getFirst()).containsExactly(1,0);
            assertThat(calls.get()).isEqualTo(1);
        } finally {server.stop(0);}
    }
    @Test void retriesRateLimitsAndUsesSeparateEmbeddingConfiguration() throws Exception {
        var calls=new AtomicInteger();var json=new ObjectMapper();
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/v1/embeddings",exchange->{
            var input=json.readTree(exchange.getRequestBody());
            if(!input.get("model").asText().equals("fixture-embedding-model") || input.get("dimensions").asInt()!=2)throw new AssertionError("Wrong embedding configuration");
            int attempt=calls.incrementAndGet();
            byte[] body=(attempt<3?"{\"error\":{\"message\":\"Rate limited\"}}":"{\"object\":\"list\",\"model\":\"fixture-embedding-model\",\"data\":[{\"object\":\"embedding\",\"index\":0,\"embedding\":[1,0]}],\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type","application/json");exchange.sendResponseHeaders(attempt<3?429:200,body.length);
            exchange.getResponseBody().write(body);exchange.close();
        });server.start();
        try {
            var gateway=new EmbeddingConfig().embeddingGateway("openai-compatible","fixture-embedding-model",2,"test-fixture-key","http://127.0.0.1:"+server.getAddress().getPort());
            assertThat(gateway.embed(List.of("fixture text")).getFirst()).containsExactly(1,0);assertThat(calls.get()).isEqualTo(3);
        } finally {server.stop(0);}
    }
    @Test void permanentProviderErrorsDoNotRetry() throws Exception {
        var calls=new AtomicInteger();var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/v1/embeddings",exchange->{calls.incrementAndGet();byte[] body="{\"error\":{\"message\":\"Invalid fixture credentials\"}}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type","application/json");exchange.sendResponseHeaders(401,body.length);exchange.getResponseBody().write(body);exchange.close();});server.start();
        try {
            var gateway=new EmbeddingConfig().embeddingGateway("openai-compatible","fixture-model",2,"test-fixture-key","http://127.0.0.1:"+server.getAddress().getPort());
            assertThatThrownBy(()->gateway.embed(List.of("text"))).isInstanceOf(RuntimeException.class);assertThat(calls.get()).isEqualTo(1);
        } finally {server.stop(0);}
    }
}
