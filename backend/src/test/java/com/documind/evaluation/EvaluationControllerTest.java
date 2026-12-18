package com.documind.evaluation;

import java.util.UUID;
import com.documind.config.SecurityConfig;
import com.documind.rag.*;
import com.documind.retrieval.RetrievalSettings;
import com.documind.embedding.EmbeddingGateway;
import com.documind.llm.LlmGateway;
import com.documind.reranking.Reranker;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(EvaluationController.class) @Import(SecurityConfig.class)
class EvaluationControllerTest {
    @MockitoBean com.documind.auth.AuthThrottle throttle;
    @Autowired MockMvc mvc;
    @MockitoBean org.springframework.security.oauth2.jwt.JwtDecoder decoder;
    @MockitoBean RagService rag;@MockitoBean RagSettings settings;@MockitoBean RetrievalSettings retrieval;
    @MockitoBean LlmGateway llm;@MockitoBean EmbeddingGateway embeddings;@MockitoBean Reranker reranker;
    @Test void configurationIsDisabledByDefault() throws Exception {
        mvc.perform(get("/api/evaluation/configuration").with(jwt())).andExpect(status().isNotFound());verifyNoInteractions(rag,llm,embeddings,reranker);
    }
    @Test void contextExportIsDisabledByDefaultBeforeAnyProvider() throws Exception {
        mvc.perform(post("/api/collections/"+UUID.randomUUID()+"/evaluation/questions").with(jwt()).with(csrf()).contentType("application/json").content("{\"question\":\"Private?\"}"))
                .andExpect(status().isNotFound());verifyNoInteractions(rag,llm,embeddings,reranker);
    }
    @Test void anonymousEvaluationIsNeverAvailable() throws Exception {
        mvc.perform(get("/api/evaluation/configuration")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/collections/"+UUID.randomUUID()+"/evaluation/questions").with(csrf()).contentType("application/json").content("{\"question\":\"Private?\"}"))
                .andExpect(status().isUnauthorized());verifyNoInteractions(rag,llm,embeddings,reranker);
    }
}
