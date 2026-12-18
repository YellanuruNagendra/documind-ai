package com.documind.llm;

import java.util.*;
import com.documind.common.ApiException;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class QuestionRewriterTest {
    final LlmGateway llm=mock(LlmGateway.class);
    final QuestionRewriter rewriter=new QuestionRewriter(llm);
    final List<QuestionRewriter.History> history=List.of(new QuestionRewriter.History("USER","Annual leave?"));
    @Test void standaloneFirstQuestionDoesNotInvokeProvider(){assertThat(rewriter.rewrite("Question?",List.of())).isEqualTo("Question?");verifyNoInteractions(llm);}
    @Test void historyIsBoundedAndProviderQuestionIsParsedStrictly(){
        when(llm.rewriteQuestion(anyString(),anyList())).thenReturn("{\"question\":\"How many days is annual leave?\"}");
        var items=new ArrayList<QuestionRewriter.History>();for(int i=0;i<10;i++)items.add(new QuestionRewriter.History("USER",String.valueOf(i)+"x".repeat(1198)+"😀tail"));
        assertThat(rewriter.rewrite("How many?",items)).isEqualTo("How many days is annual leave?");
        verify(llm).rewriteQuestion(eq("How many?"),argThat(context->context.size()==8 && context.getFirst().content().startsWith("2")
                && context.stream().allMatch(message->message.content().length()==1199 && !Character.isSurrogate(message.content().charAt(message.content().length()-1)))));
    }
    @Test void malformedDuplicateExtraAndOverlongQuestionsFailSafely(){
        for(String output:List.of("{}","null","{\"question\":\"\"}","{\"question\":12}","{\"question\":\"A\",\"question\":\"B\"}",
                "{\"question\":\"A\"} {}","{\"question\":\"A\",\"answer\":\"Invented\"}","{\"question\":\""+"x".repeat(2001)+"\"}")){
            when(llm.rewriteQuestion(anyString(),anyList())).thenReturn(output);
            assertThatThrownBy(()->rewriter.rewrite("Question?",history)).isInstanceOf(ApiException.class).hasMessageContaining("could not interpret");
        }
    }
    @Test void malformedPrimaryRewriteFailsOverToSecondaryProvider(){
        var primary=mock(LlmGateway.class);var fallback=mock(LlmGateway.class);
        when(primary.rewriteQuestion(anyString(),anyList())).thenReturn("not-json");
        when(fallback.rewriteQuestion(anyString(),anyList())).thenReturn("{\"question\":\"How many days is annual leave?\"}");
        var gateway=new FallbackLlmGateway(primary,fallback,60);
        assertThat(new QuestionRewriter(gateway).rewrite("How many days is that?",history)).isEqualTo("How many days is annual leave?");
        verify(primary).rewriteQuestion(eq("How many days is that?"),anyList());
        verify(fallback).rewriteQuestion(eq("How many days is that?"),anyList());
    }
    @Test void providerFailureDoesNotExposeSensitiveResponse(){
        when(llm.rewriteQuestion(anyString(),anyList())).thenThrow(new RuntimeException("secret-provider-body"));
        assertThatThrownBy(()->rewriter.rewrite("Question?",history)).isInstanceOf(ApiException.class).hasMessage("An AI provider is unavailable. Please try again later.");
    }
    @Test void developmentFollowupIsExplicitlyADeterministicFixture(){
        var gateway=new LlmConfig().llmGateway(new com.fasterxml.jackson.databind.ObjectMapper(),"mock","","","","","",20,1500);
        assertThat(new QuestionRewriter(gateway).rewrite("How many days is that?",history)).isEqualTo("How many days is annual leave?");
        assertThat(new QuestionRewriter(gateway).rewrite("What is the capital of France?",history)).isEqualTo("What is the capital of France?");
    }
}
