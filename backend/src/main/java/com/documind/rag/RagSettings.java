package com.documind.rag;

public record RagSettings(int vectorTopK,int contextTopK,int minEvidence,double minSimilarity,
                          int maxContextChars,int requestsPerMinute,int concurrentRequests) {
    public RagSettings {
        if(vectorTopK<1 || vectorTopK>100 || contextTopK<1 || contextTopK>10 || contextTopK>vectorTopK
                || minEvidence<1 || minEvidence>contextTopK || !Double.isFinite(minSimilarity)
                || minSimilarity<0 || minSimilarity>1 || maxContextChars<1000 || maxContextChars>40000
                || requestsPerMinute<1 || requestsPerMinute>100 || concurrentRequests<1 || concurrentRequests>8) {
            throw new IllegalStateException("Invalid RAG retrieval/evidence/limit configuration");
        }
    }
}
