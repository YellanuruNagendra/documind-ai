package com.documind.llm;

import java.util.List;
import com.documind.retrieval.EvidenceSource;
import com.documind.citation.CitationValidator.Decision;

public interface LlmGateway {
    /** Clears per-request provider tracking before a new answer request. */
    default void beginRequest() {}
    /** Clears per-request provider tracking after an answer request completes. */
    default void endRequest() {}
    String provider();
    String model();
    String generateAnswer(String question,List<EvidenceSource> sources);
    String verifyGrounding(String question,List<EvidenceSource> sources,Decision answer);
    String rewriteQuestion(String question,List<QuestionRewriter.History> history);
}
