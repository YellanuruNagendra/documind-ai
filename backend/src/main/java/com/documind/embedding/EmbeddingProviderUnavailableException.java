package com.documind.embedding;

import org.springframework.ai.retry.TransientAiException;

/** Safe provider status without response bodies, keys, or document text. */
public final class EmbeddingProviderUnavailableException extends TransientAiException {
    private final int status;
    public EmbeddingProviderUnavailableException(int status) {
        super("Embedding provider temporarily unavailable ("+status+")");
        this.status=status;
    }
    public int status() {return status;}
}
