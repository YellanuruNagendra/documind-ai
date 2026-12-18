package com.documind.embedding;

import java.util.*;
import org.springframework.ai.embedding.*;

public class SpringAiEmbeddingGateway implements EmbeddingGateway {
    private final EmbeddingModel delegate;
    private final String provider;
    private final String model;
    private final int dimensions;
    public SpringAiEmbeddingGateway(EmbeddingModel delegate,String provider,String model,int dimensions) {
        this.delegate=delegate; this.provider=provider; this.model=model; this.dimensions=dimensions;
    }
    @Override public String provider() { return provider; }
    @Override public String model() { return model; }
    @Override public int dimensions() { return dimensions; }
    @Override public List<float[]> embed(List<String> texts) {
        if (texts.isEmpty()) return List.of();
        var results=delegate.embedForResponse(texts).getResults();
        if (results.size()!=texts.size()) throw new IllegalStateException("Embedding provider returned an invalid result count");
        List<float[]> vectors=new ArrayList<>();
        Set<Integer> indices=new HashSet<>();
        for (int i=0;i<texts.size();i++) vectors.add(null);
        for (Embedding result : results) {
            int index=result.getIndex();
            float[] vector=result.getOutput();
            if(index<0 || index>=texts.size() || !indices.add(index) || vector==null || vector.length!=dimensions) {
                throw new IllegalStateException("Embedding provider returned incompatible vectors");
            }
            double norm=0;
            for(float value:vector) {
                if(!Float.isFinite(value)) throw new IllegalStateException("Embedding provider returned non-finite vectors");
                norm+=value*value;
            }
            if(norm==0) throw new IllegalStateException("Embedding provider returned a zero vector");
            vectors.set(index,vector);
        }
        return vectors;
    }
    public static String vectorLiteral(float[] vector) {
        StringJoiner values=new StringJoiner(",","[","]");
        for(float value:vector) values.add(Float.toString(value));
        return values.toString();
    }
}
