package com.documind.llm;

import java.util.function.Function;

/**
 * Optional capability for gateways that can rerun a whole provider-dependent operation on a
 * fallback when either the provider call or its response validation fails.
 */
public interface FailoverLlmGateway extends LlmGateway {
    <T> T executeWithFailover(Function<LlmGateway,T> operation);
}
