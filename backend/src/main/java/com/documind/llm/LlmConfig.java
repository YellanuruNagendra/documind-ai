package com.documind.llm;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import com.documind.rag.RagSettings;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.openai.*;
import org.springframework.ai.openai.api.*;
import org.springframework.ai.retry.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.web.client.RestClient;

@Configuration
public class LlmConfig {
    private static final Set<String> REAL_PROVIDERS=Set.of("openrouter","gemini","groq");
    private static final Set<String> FALLBACK_PROVIDERS=Set.of("none","openrouter","gemini","groq");

    @Bean RagSettings ragSettings(@Value("${documind.rag.vector-top-k}") int vectors,
            @Value("${documind.rag.context-top-k}") int context,@Value("${documind.rag.min-evidence}") int evidence,
            @Value("${documind.rag.min-similarity}") double threshold,@Value("${documind.rag.max-context-chars}") int chars,
            @Value("${documind.rag.requests-per-minute}") int quota,@Value("${documind.rag.concurrent-requests}") int concurrency) {
        return new RagSettings(vectors,context,evidence,threshold,chars,quota,concurrency);
    }

    @Bean public LlmGateway llmGateway(ObjectMapper json,@Value("${documind.llm.provider}") String provider,
            @Value("${documind.llm.openrouter-key}") String routerKey,@Value("${documind.llm.openrouter-model}") String routerModel,
            @Value("${documind.llm.gemini-key}") String geminiKey,@Value("${documind.llm.gemini-model}") String geminiModel,
            @Value("${documind.llm.groq-key}") String groqKey,@Value("${documind.llm.groq-model}") String groqModel,
            @Value("${documind.llm.groq-base-url}") String groqBaseUrl,
            @Value("${documind.llm.base-url}") String override,@Value("${documind.llm.timeout-seconds}") int timeout,
            @Value("${documind.llm.output-tokens}") int outputTokens,
            @Value("${documind.llm.fallback-provider}") String fallbackProvider,
            @Value("${documind.llm.fallback-cooldown-seconds}") int fallbackCooldownSeconds) {
        return buildGateway(json,provider,routerKey,routerModel,geminiKey,geminiModel,groqKey,groqModel,groqBaseUrl,override,
                timeout,outputTokens,fallbackProvider,fallbackCooldownSeconds);
    }

    /** Preserves the original single-provider factory signature used by existing tests. */
    public LlmGateway llmGateway(ObjectMapper json,String provider,String routerKey,String routerModel,
            String geminiKey,String geminiModel,String override,int timeout,int outputTokens) {
        return buildGateway(json,provider,routerKey,routerModel,geminiKey,geminiModel,"","","https://api.groq.com/openai",override,
                timeout,outputTokens,"none",60);
    }

    private LlmGateway buildGateway(ObjectMapper json,String provider,String routerKey,String routerModel,
            String geminiKey,String geminiModel,String groqKey,String groqModel,String groqBaseUrl,String override,
            int timeout,int outputTokens,String fallbackProvider,int fallbackCooldownSeconds) {
        provider=normalize(provider);
        fallbackProvider=normalize(fallbackProvider);
        if(fallbackProvider.isBlank())fallbackProvider="none";
        if(provider.equals("mock")) {
            if(!fallbackProvider.equals("none"))throw new IllegalStateException("LLM_FALLBACK_PROVIDER must be none when LLM_PROVIDER is mock");
            return new SpringAiLlmGateway(new DevelopmentChatModel(json),json,"mock","documind-answer-mock-v2");
        }
        if(!REAL_PROVIDERS.contains(provider))throw new IllegalStateException("LLM_PROVIDER must be mock, openrouter, gemini or groq");
        if(timeout<1 || timeout>30 || outputTokens<128 || outputTokens>3000) {
            throw new IllegalStateException("Configure the selected LLM API key/model and bounded timeout/output tokens");
        }
        if(!FALLBACK_PROVIDERS.contains(fallbackProvider)) {
            throw new IllegalStateException("LLM_FALLBACK_PROVIDER must be none, openrouter, gemini or groq");
        }
        if(!fallbackProvider.equals("none") && fallbackProvider.equals(provider)) {
            throw new IllegalStateException("LLM_FALLBACK_PROVIDER must differ from LLM_PROVIDER");
        }
        if(!fallbackProvider.equals("none") && (fallbackCooldownSeconds<1 || fallbackCooldownSeconds>3600)) {
            throw new IllegalStateException("LLM_FALLBACK_COOLDOWN_SECONDS must be between 1 and 3600");
        }
        var primary=buildProvider(json,provider,routerKey,routerModel,geminiKey,geminiModel,groqKey,groqModel,
                groqBaseUrl,override,timeout,outputTokens);
        if(fallbackProvider.equals("none"))return primary;
        var fallback=buildProvider(json,fallbackProvider,routerKey,routerModel,geminiKey,geminiModel,groqKey,groqModel,
                groqBaseUrl,override,timeout,outputTokens);
        return new FallbackLlmGateway(primary,fallback,fallbackCooldownSeconds);
    }

    private LlmGateway buildProvider(ObjectMapper json,String provider,String routerKey,String routerModel,
            String geminiKey,String geminiModel,String groqKey,String groqModel,String groqBaseUrl,String override,
            int timeout,int outputTokens) {
        String key=switch(provider) {
            case "openrouter" -> routerKey;
            case "gemini" -> geminiKey;
            case "groq" -> groqKey;
            default -> throw new IllegalStateException("Unsupported LLM provider: "+provider);
        };
        String model=switch(provider) {
            case "openrouter" -> routerModel;
            case "gemini" -> geminiModel;
            case "groq" -> groqModel;
            default -> throw new IllegalStateException("Unsupported LLM provider: "+provider);
        };
        if(key==null || key.isBlank() || model==null || model.isBlank()) {
            throw new IllegalStateException("Configure the selected LLM API key/model and bounded timeout/output tokens");
        }
        String base=baseUrl(provider,groqBaseUrl,override);
        com.documind.config.ProviderEndpoint.require(base);
        var factory=new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        factory.setReadTimeout(Duration.ofSeconds(timeout));
        var errors=new org.springframework.web.client.ResponseErrorHandler() {
            @Override public boolean hasError(org.springframework.http.client.ClientHttpResponse response) throws java.io.IOException {return response.getStatusCode().isError();}
            @Override public void handleError(URI url,org.springframework.http.HttpMethod method,org.springframework.http.client.ClientHttpResponse response) throws java.io.IOException {
                int status=response.getStatusCode().value();
                if(status==429 || status>=500)throw new TransientAiException("Answer provider temporarily unavailable ("+status+")");
                throw new NonTransientAiException("Answer provider rejected the request ("+status+")");
            }
        };
        var api=OpenAiApi.builder().baseUrl(base).apiKey(key)
                .completionsPath(provider.equals("gemini")?"/v1beta/openai/chat/completions":"/v1/chat/completions")
                .responseErrorHandler(errors).restClientBuilder(RestClient.builder().requestFactory(factory)).build();
        var retries=RetryTemplate.builder().maxAttempts(2).fixedBackoff(250).retryOn(TransientAiException.class)
                .retryOn(org.springframework.web.client.ResourceAccessException.class).build();
        var options=OpenAiChatOptions.builder().model(model).temperature(0.0).maxTokens(outputTokens)
                .responseFormat(ResponseFormat.builder().type(ResponseFormat.Type.JSON_OBJECT).build()).internalToolExecutionEnabled(false).build();
        var chat=OpenAiChatModel.builder().openAiApi(api).defaultOptions(options).retryTemplate(retries).build();
        return new SpringAiLlmGateway(chat,json,provider,model);
    }

    private static String baseUrl(String provider,String groqBaseUrl,String override) {
        if(override!=null && !override.isBlank())return override;
        return switch(provider) {
            case "openrouter" -> "https://openrouter.ai/api";
            case "gemini" -> "https://generativelanguage.googleapis.com";
            case "groq" -> groqBaseUrl==null || groqBaseUrl.isBlank()?"https://api.groq.com/openai":groqBaseUrl;
            default -> throw new IllegalStateException("Unsupported LLM provider: "+provider);
        };
    }

    private static String normalize(String value) {
        return value==null?"":value.trim().toLowerCase(Locale.ROOT);
    }
}
