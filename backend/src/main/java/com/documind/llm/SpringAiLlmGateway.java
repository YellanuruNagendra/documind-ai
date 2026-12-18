package com.documind.llm;

import java.util.List;
import com.documind.retrieval.EvidenceSource;
import com.documind.citation.CitationValidator.Decision;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.*;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;

public class SpringAiLlmGateway implements LlmGateway {
    private final ChatClient client;
    private final ObjectMapper json;
    private final String provider;
    private final String model;
    public SpringAiLlmGateway(ChatModel delegate,ObjectMapper json,String provider,String model) {
        this.client=ChatClient.create(delegate);this.json=json;this.provider=provider;this.model=model;
    }
    @Override public String provider() {return provider;}
    @Override public String model() {return model;}
    @Override public String generateAnswer(String question,List<EvidenceSource> sources) {
        // Message objects bypass template interpolation: document braces/delimiters stay literal JSON string data.
        var prompt=new Prompt(List.of(new SystemMessage(RagPrompt.SYSTEM),new UserMessage(RagPrompt.payload(json,question,sources))));
        return client.prompt(prompt).call().content();
    }
    @Override public String verifyGrounding(String question,List<EvidenceSource> sources,Decision answer) {
        var prompt=new Prompt(List.of(new SystemMessage(GroundingPrompt.SYSTEM),
                new UserMessage(GroundingPrompt.payload(json,question,sources,answer))));
        return client.prompt(prompt).call().content();
    }
    @Override public String rewriteQuestion(String question,List<QuestionRewriter.History> history) {
        try {
            var prompt=new Prompt(List.of(new SystemMessage(QuestionRewriter.SYSTEM),
                    new UserMessage(json.writeValueAsString(new QuestionRewriter.Input(question,history)))));
            return client.prompt(prompt).call().content();
        } catch(com.fasterxml.jackson.core.JsonProcessingException e){throw new IllegalStateException("Unable to serialize conversation context",e);}
    }
}
