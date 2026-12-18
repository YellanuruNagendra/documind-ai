package com.documind.retrieval;

public record RankedCandidate(RetrievedChunk chunk,RetrievalScores scores) {
    public String passage() {
        int end=Math.min(4000,chunk.text().length());
        if(end<chunk.text().length() && Character.isHighSurrogate(chunk.text().charAt(end-1)))end--;
        return chunk.text().substring(0,end);
    }
}
