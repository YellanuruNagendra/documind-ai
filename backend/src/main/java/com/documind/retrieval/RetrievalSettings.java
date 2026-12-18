package com.documind.retrieval;

public record RetrievalSettings(boolean hybridEnabled,int bm25TopK,int hybridTopK,double k1,double b,
                                double minBm25Score,int rrfK,boolean rerankEnabled,int rerankTopK,double minRerankScore) {
    public RetrievalSettings {
        if(bm25TopK<1 || bm25TopK>100 || hybridTopK<1 || hybridTopK>100 || !Double.isFinite(k1) || k1<=0 || k1>3
                || !Double.isFinite(b) || b<0 || b>1 || !Double.isFinite(minBm25Score) || minBm25Score<0
                || rrfK<1 || rrfK>1000 || rerankTopK<1 || rerankTopK>10 || !Double.isFinite(minRerankScore)
                || minRerankScore<0 || minRerankScore>1)throw new IllegalStateException("Invalid hybrid retrieval/reranking configuration");
    }
}
