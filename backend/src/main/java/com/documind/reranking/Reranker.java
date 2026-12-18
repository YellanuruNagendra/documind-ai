package com.documind.reranking;

import java.util.List;

public interface Reranker {
    record Result(int index,double score) {}
    String provider();
    String model();
    List<Result> rerank(String question,List<String> passages,int topN);
    final class InvalidResponse extends RuntimeException {public InvalidResponse(){super("Invalid rerank response");}}
}
