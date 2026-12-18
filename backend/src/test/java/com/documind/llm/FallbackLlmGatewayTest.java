package com.documind.llm;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.*;
import com.documind.citation.CitationValidator;
import com.documind.retrieval.*;
import com.fasterxml.jackson.databind.*;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class FallbackLlmGatewayTest {
    final ObjectMapper json=new ObjectMapper();
    final String quote="Annual leave is twenty days.";

    List<EvidenceSource> sources() {
        var row=new RetrievedChunk(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),"private.pdf","checksum",quote,2,2,2,"ORIGINAL_PDF","mock","dev",64,0.8);
        return List.of(new EvidenceSource("S1",row,quote));
    }

    byte[] completion(String text) throws Exception {
        return json.writeValueAsBytes(Map.of("id","fixture-completion","object","chat.completion","created",1,"model","fixture-model",
                "choices",List.of(Map.of("index",0,"message",Map.of("role","assistant","content",text),"finish_reason","stop")),
                "usage",Map.of("prompt_tokens",10,"completion_tokens",10,"total_tokens",20)));
    }

    LlmGateway gateway(HttpServer server,String provider,String routerKey,String routerModel,String geminiKey,String geminiModel,
                       String groqKey,String groqModel,String groqBaseUrl,String override,String fallback,int cooldown) {
        return new LlmConfig().llmGateway(json,provider,routerKey,routerModel,geminiKey,geminiModel,groqKey,groqModel,groqBaseUrl,
                override,2,1500,fallback,cooldown);
    }

    @Test void geminiPrimarySucceedsWithoutCallingGroq() throws Exception {
        var geminiCalls=new AtomicInteger();var groqCalls=new AtomicInteger();
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        byte[] response=completion("{\"answerable\":false,\"claims\":[]}");
        server.createContext("/v1beta/openai/chat/completions",exchange->{geminiCalls.incrementAndGet();
            exchange.getResponseHeaders().set("Content-Type","application/json");exchange.sendResponseHeaders(200,response.length);
            exchange.getResponseBody().write(response);exchange.close();});
        server.createContext("/v1/chat/completions",exchange->{groqCalls.incrementAndGet();
            exchange.sendResponseHeaders(500,0);exchange.close();});
        server.start();
        try {
            var gateway=gateway(server,"gemini","","","gem-key","gemini-model","groq-key","groq-model",
                    "https://api.groq.com","http://127.0.0.1:"+server.getAddress().getPort(),"groq",60);
            gateway.beginRequest();
            assertThat(new CitationValidator().parse(gateway.generateAnswer("Question?",sources())).answerable()).isFalse();
            assertThat(geminiCalls.get()).isEqualTo(1);assertThat(groqCalls.get()).isZero();
            assertThat(gateway.provider()).isEqualTo("gemini");assertThat(gateway.model()).isEqualTo("gemini-model");
        } finally {server.stop(0);}
    }

    @Test void geminiRateLimitRetriesOnceThenFallsBackToGroqAndCoolsDownPrimary() throws Exception {
        var geminiCalls=new AtomicInteger();var groqCalls=new AtomicInteger();
        var groqAuth=new AtomicReference<String>();var groqModel=new AtomicReference<String>();
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        byte[] rateLimited="rate-limited".getBytes(StandardCharsets.UTF_8);
        byte[] response=completion("{\"answerable\":false,\"claims\":[]}");
        server.createContext("/v1beta/openai/chat/completions",exchange->{geminiCalls.incrementAndGet();
            exchange.sendResponseHeaders(429,rateLimited.length);exchange.getResponseBody().write(rateLimited);exchange.close();});
        server.createContext("/v1/chat/completions",exchange->{groqCalls.incrementAndGet();
            var request=json.readTree(exchange.getRequestBody());
            groqAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));groqModel.set(request.get("model").asText());
            exchange.getResponseHeaders().set("Content-Type","application/json");exchange.sendResponseHeaders(200,response.length);
            exchange.getResponseBody().write(response);exchange.close();});
        server.start();
        try {
            var gateway=gateway(server,"gemini","","","gem-key","gemini-model","groq-key","groq-model",
                    "https://api.groq.com","http://127.0.0.1:"+server.getAddress().getPort(),"groq",60);
            gateway.beginRequest();
            assertThat(new CitationValidator().parse(gateway.generateAnswer("Question?",sources())).answerable()).isFalse();
            assertThat(geminiCalls.get()).isEqualTo(2);assertThat(groqCalls.get()).isEqualTo(1);
            assertThat(groqAuth.get()).isEqualTo("Bearer groq-key");assertThat(groqModel.get()).isEqualTo("groq-model");
            assertThat(gateway.provider()).isEqualTo("groq");assertThat(gateway.model()).isEqualTo("groq-model");
            assertThat(gateway.verifyGrounding("Question?",sources(),new CitationValidator.Decision(false,List.of()))).contains("false");
            gateway.rewriteQuestion("Follow-up?",List.of(new QuestionRewriter.History("USER","prior")));
            assertThat(geminiCalls.get()).isEqualTo(2);
            gateway.beginRequest();
            gateway.generateAnswer("Question?",sources());
            assertThat(geminiCalls.get()).isEqualTo(2);assertThat(groqCalls.get()).isEqualTo(4);
            gateway.endRequest();
            assertThat(gateway.provider()).isEqualTo("gemini");assertThat(gateway.model()).isEqualTo("gemini-model");
        } finally {server.stop(0);}
    }

    @Test void bothProvidersFailingReturnsRuntimeFailureWithoutMockFallback() throws Exception {
        var geminiCalls=new AtomicInteger();var groqCalls=new AtomicInteger();
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        byte[] body="private-provider-body".getBytes(StandardCharsets.UTF_8);
        server.createContext("/v1beta/openai/chat/completions",exchange->{geminiCalls.incrementAndGet();
            exchange.sendResponseHeaders(429,body.length);exchange.getResponseBody().write(body);exchange.close();});
        server.createContext("/v1/chat/completions",exchange->{groqCalls.incrementAndGet();
            exchange.sendResponseHeaders(503,body.length);exchange.getResponseBody().write(body);exchange.close();});
        server.start();
        try {
            var gateway=gateway(server,"gemini","","","gem-key","gemini-model","groq-key","groq-model",
                    "https://api.groq.com","http://127.0.0.1:"+server.getAddress().getPort(),"groq",60);
            gateway.beginRequest();
            assertThatThrownBy(()->gateway.generateAnswer("Question?",sources())).isInstanceOf(RuntimeException.class)
                    .hasMessageNotContaining("private-provider-body");
            assertThat(geminiCalls.get()).isEqualTo(2);assertThat(groqCalls.get()).isEqualTo(2);
        } finally {server.stop(0);}
    }

    @Test void cooldownSkipsPrimaryThenRetriesItAfterExpiry() {
        var now=new AtomicLong(1000);
        var primaryCalls=new AtomicInteger();var fallbackCalls=new AtomicInteger();
        var primaryFails=new AtomicBoolean(true);
        LlmGateway primary=new StubGateway("gemini","gemini-model",primaryCalls,primaryFails);
        LlmGateway fallback=new StubGateway("groq","groq-model",fallbackCalls,new AtomicBoolean(false));
        var gateway=new FallbackLlmGateway(primary,fallback,TimeUnit.SECONDS.toNanos(60),now::get);
        gateway.beginRequest();
        assertThat(gateway.generateAnswer("Question?",sources())).isEqualTo("groq answer");
        assertThat(primaryCalls.get()).isEqualTo(1);assertThat(fallbackCalls.get()).isEqualTo(1);
        assertThat(gateway.provider()).isEqualTo("groq");assertThat(gateway.model()).isEqualTo("groq-model");
        now.addAndGet(TimeUnit.SECONDS.toNanos(59));
        gateway.beginRequest();
        assertThat(gateway.generateAnswer("Question?",sources())).isEqualTo("groq answer");
        assertThat(primaryCalls.get()).isEqualTo(1);assertThat(fallbackCalls.get()).isEqualTo(2);
        primaryFails.set(false);now.addAndGet(TimeUnit.SECONDS.toNanos(1));
        gateway.beginRequest();
        assertThat(gateway.generateAnswer("Question?",sources())).isEqualTo("gemini answer");
        assertThat(primaryCalls.get()).isEqualTo(2);assertThat(fallbackCalls.get()).isEqualTo(2);
        assertThat(gateway.provider()).isEqualTo("gemini");assertThat(gateway.model()).isEqualTo("gemini-model");
        gateway.endRequest();
        assertThat(gateway.provider()).isEqualTo("gemini");
    }

    @Test void groqPrimaryUsesGroqBaseUrlAndPath() throws Exception {
        var auth=new AtomicReference<String>();var captured=new AtomicReference<JsonNode>();
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        byte[] response=completion("{\"answerable\":false,\"claims\":[]}");
        server.createContext("/openai/v1/chat/completions",exchange->{auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            captured.set(json.readTree(exchange.getRequestBody()));
            exchange.getResponseHeaders().set("Content-Type","application/json");exchange.sendResponseHeaders(200,response.length);
            exchange.getResponseBody().write(response);exchange.close();});
        server.start();
        try {
            var gateway=gateway(server,"groq","","","","","groq-key","groq-model",
                    "http://127.0.0.1:"+server.getAddress().getPort()+"/openai","","none",60);
            assertThat(new CitationValidator().parse(gateway.generateAnswer("Question?",sources())).answerable()).isFalse();
            assertThat(auth.get()).isEqualTo("Bearer groq-key");assertThat(captured.get().get("model").asText()).isEqualTo("groq-model");
            assertThat(gateway.provider()).isEqualTo("groq");assertThat(gateway.model()).isEqualTo("groq-model");
        } finally {server.stop(0);}
    }

    @Test void fallbackConfigurationIsValidated() {
        var config=new LlmConfig();
        assertThatThrownBy(()->gatewayWith(config,"mock","","","","","groq-key","groq-model","","","groq",60))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->gatewayWith(config,"gemini","","","gem-key","gemini-model","","", "", "", "groq",60))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->gatewayWith(config,"gemini","","","gem-key","gemini-model","groq-key","groq-model","","","gemini",60))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->gatewayWith(config,"gemini","","","gem-key","gemini-model","groq-key","groq-model","","","unknown",60))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->gatewayWith(config,"gemini","","","gem-key","gemini-model","groq-key","groq-model","","","groq",0))
                .isInstanceOf(IllegalStateException.class);
        assertThat(gatewayWith(config,"mock","","","","","","","","","",60).provider()).isEqualTo("mock");
        assertThat(gatewayWith(config,"mock","","","","","","","","","none",60).provider()).isEqualTo("mock");
    }

    LlmGateway gatewayWith(LlmConfig config,String provider,String routerKey,String routerModel,String geminiKey,String geminiModel,
                           String groqKey,String groqModel,String groqBaseUrl,String override,String fallback,int cooldown) {
        return config.llmGateway(json,provider,routerKey,routerModel,geminiKey,geminiModel,groqKey,groqModel,groqBaseUrl,
                override,20,1500,fallback,cooldown);
    }

    private static final class StubGateway implements LlmGateway {
        private final String provider;
        private final String model;
        private final AtomicInteger calls;
        private final AtomicBoolean fails;
        StubGateway(String provider,String model,AtomicInteger calls,AtomicBoolean fails) {
            this.provider=provider;this.model=model;this.calls=calls;this.fails=fails;
        }
        @Override public String provider() {return provider;}
        @Override public String model() {return model;}
        @Override public String generateAnswer(String question,List<EvidenceSource> sources) {
            calls.incrementAndGet();
            if(fails.get())throw new IllegalStateException("fixture outage");
            return provider+" answer";
        }
        @Override public String verifyGrounding(String question,List<EvidenceSource> sources,CitationValidator.Decision answer) {
            calls.incrementAndGet();
            if(fails.get())throw new IllegalStateException("fixture outage");
            return "{\"supported\":true}";
        }
        @Override public String rewriteQuestion(String question,List<QuestionRewriter.History> history) {
            calls.incrementAndGet();
            if(fails.get())throw new IllegalStateException("fixture outage");
            return "{\"question\":\"rewritten\"}";
        }
    }
}
