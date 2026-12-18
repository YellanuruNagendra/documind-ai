package com.documind.retrieval;

/** Independent score scales; absent stages have null scores, never invented zero confidence. */
public record RetrievalScores(Double bm25,Double fusion,Double rerank) {
    public static final RetrievalScores NONE=new RetrievalScores(null,null,null);
}
