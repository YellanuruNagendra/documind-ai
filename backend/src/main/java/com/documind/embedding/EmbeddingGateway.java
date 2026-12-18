package com.documind.embedding;

import java.util.List;

public interface EmbeddingGateway {
    String provider();
    String model();
    int dimensions();
    List<float[]> embed(List<String> texts);
}
