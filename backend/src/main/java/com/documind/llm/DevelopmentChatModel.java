package com.documind.llm;

import java.text.BreakIterator;
import java.util.*;
import java.util.regex.Pattern;
import com.documind.citation.CitationValidator.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.chat.messages.*;
import org.springframework.ai.chat.model.*;
import org.springframework.ai.chat.prompt.Prompt;

/** Deterministic development fixture, with no real language-model inference or external calls. */
public class DevelopmentChatModel implements ChatModel {
    private static final Set<String> STOP=Set.of("a","an","the","what","which","who","how","many","much","is","are","was","were","be","of","in","on","for","to","do","does","did","can","could","would","should","please","tell","me","about","my","our","your","their","this","that","and","or","with","from","under","provided","provide","offered","according","document","documents","say");
    private static final Pattern WORDS=Pattern.compile("[\\p{L}\\p{N}]+");
    private final ObjectMapper json;
    public DevelopmentChatModel(ObjectMapper json) {this.json=json;}
    private Set<String> terms(String text) {
        Set<String> words=new HashSet<>();var matcher=WORDS.matcher(text.toLowerCase(Locale.ROOT));
        while(matcher.find()) {String word=matcher.group();if(!STOP.contains(word))words.add(word);}
        return words;
    }
    private ChatResponse verify(String raw) {
        try {
            var input=json.readValue(raw,GroundingPrompt.Input.class);
            boolean supported=!input.claims().isEmpty() && input.claims().stream().allMatch(claim->
                    claim.text().equals("According to the documents, "+claim.quote())
                    && terms(claim.quote()).containsAll(terms(input.question()))
                    && input.sources().stream().anyMatch(source->source.sourceId().equals(claim.sourceId())
                        && source.text().contains(claim.quote())));
            return new ChatResponse(List.of(new Generation(new AssistantMessage(json.writeValueAsString(new Grounding(supported))))));
        } catch(java.io.IOException exception) {throw new IllegalStateException("Invalid development grounding fixture",exception);}
    }
    @Override public ChatResponse call(Prompt prompt) {
        String raw=prompt.getInstructions().stream().filter(message->message.getMessageType()==MessageType.USER)
                .map(Message::getText).reduce((first,last)->last).orElse("");
        if(prompt.getInstructions().getFirst().getText().equals(GroundingPrompt.SYSTEM))return verify(raw);
        if(prompt.getInstructions().getFirst().getText().equals(QuestionRewriter.SYSTEM)) {
            try {
                var input=json.readValue(raw,QuestionRewriter.Input.class);String question=input.question();
                // One labeled fixture for browser tests; this is not general conversational inference.
                if(question.equalsIgnoreCase("How many days is that?") && input.history().stream().anyMatch(item->item.role().equals("USER") && item.content().toLowerCase(Locale.ROOT).contains("annual leave")))question="How many days is annual leave?";
                return new ChatResponse(List.of(new Generation(new AssistantMessage(json.writeValueAsString(new QuestionRewriter.Result(question))))));
            }catch(java.io.IOException e){throw new IllegalStateException("Invalid development follow-up fixture",e);}
        }
        Decision decision=new Decision(false,List.of());
        try {
            RagPrompt.Input input=json.readValue(raw,RagPrompt.Input.class);var wanted=terms(input.question());
            if(!wanted.isEmpty()) {
                outer:for(var source:input.sources()) {
                    var sentences=BreakIterator.getSentenceInstance(Locale.ROOT);sentences.setText(source.text());
                    int start=sentences.first();
                    for(int end=sentences.next();end!=BreakIterator.DONE;start=end,end=sentences.next()) {
                        String quote=source.text().substring(start,end).strip();
                        if(!quote.isBlank() && quote.length()<=800 && terms(quote).containsAll(wanted)) {
                            decision=new Decision(true,List.of(new Claim("According to the documents, "+quote,source.sourceId(),quote)));break outer;
                        }
                    }
                }
            }
            return new ChatResponse(List.of(new Generation(new AssistantMessage(json.writeValueAsString(decision)))));
        } catch(java.io.IOException exception) {throw new IllegalStateException("Invalid development RAG fixture",exception);}
    }
}
