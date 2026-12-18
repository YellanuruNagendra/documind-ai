package com.documind.retrieval;

/** Request-local ID and the exact text disclosed to the model; ownership stays in the canonical chunk. */
public record EvidenceSource(String id,RetrievedChunk chunk,String text,RetrievalScores scores) {
    public EvidenceSource(String id,RetrievedChunk chunk,String text) {this(id,chunk,text,RetrievalScores.NONE);}
}
