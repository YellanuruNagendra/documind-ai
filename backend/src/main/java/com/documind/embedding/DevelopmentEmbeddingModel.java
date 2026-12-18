package com.documind.embedding;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.*;

/** Deterministic lexical hashing for development, not a semantic embedding model. */
public class DevelopmentEmbeddingModel implements EmbeddingModel {
    private static final Pattern WORDS = Pattern.compile("[\\p{L}\\p{N}]+");
    @Override public float[] embed(Document document) { return embed(document.getText()); }
    @Override public EmbeddingResponse call(EmbeddingRequest request) {
        List<Embedding> embeddings = new ArrayList<>();
        for (String text : request.getInstructions()) {
            float[] vector = new float[64];
            var words = WORDS.matcher(text.toLowerCase(Locale.ROOT));
            while (words.find()) {
                try {
                    byte[] hash = MessageDigest.getInstance("SHA-256").digest(words.group().getBytes(StandardCharsets.UTF_8));
                    vector[Byte.toUnsignedInt(hash[0]) % vector.length] += (hash[1] & 1) == 0 ? 1 : -1;
                } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
            }
            double norm = 0;
            for (float value : vector) norm += value * value;
            if (norm == 0) vector[0] = 1;
            else for (int i=0;i<vector.length;i++) vector[i] /= (float)Math.sqrt(norm);
            embeddings.add(new Embedding(vector, embeddings.size()));
        }
        return new EmbeddingResponse(embeddings);
    }
}
