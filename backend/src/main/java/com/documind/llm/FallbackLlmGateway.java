package com.documind.llm;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.LongSupplier;
import com.documind.citation.CitationValidator.Decision;
import com.documind.retrieval.EvidenceSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Tries the configured primary provider first and switches to the fallback provider only when a
 * gateway call fails (rate limit, quota, transport or other provider error). Citation validation
 * and grounding decisions happen outside the gateway and are never bypassed by this wrapper.
 */
public final class FallbackLlmGateway implements FailoverLlmGateway {
    private static final Logger LOG=LoggerFactory.getLogger(FallbackLlmGateway.class);
    private final LlmGateway primary;
    private final LlmGateway fallback;
    private final long cooldownNanos;
    private final LongSupplier clock;
    private final AtomicLong primaryCooldownUntil=new AtomicLong(Long.MIN_VALUE);
    private final ThreadLocal<LlmGateway> lastUsed=new ThreadLocal<>();

    public FallbackLlmGateway(LlmGateway primary,LlmGateway fallback,int cooldownSeconds) {
        this(primary,fallback,TimeUnit.SECONDS.toNanos(cooldownSeconds),System::nanoTime);
    }

    FallbackLlmGateway(LlmGateway primary,LlmGateway fallback,long cooldownNanos,LongSupplier clock) {
        if(primary==null || fallback==null)throw new IllegalArgumentException("Primary and fallback gateways are required");
        if(cooldownNanos<=0)throw new IllegalArgumentException("Fallback cooldown must be positive");
        this.primary=primary;this.fallback=fallback;this.cooldownNanos=cooldownNanos;this.clock=clock;
    }

    @Override public void beginRequest() {lastUsed.remove();}
    @Override public void endRequest() {lastUsed.remove();}
    @Override public <T> T executeWithFailover(Function<LlmGateway,T> operation) {return execute(operation);}
    @Override public String provider() {LlmGateway used=lastUsed.get();return (used==null?primary:used).provider();}
    @Override public String model() {LlmGateway used=lastUsed.get();return (used==null?primary:used).model();}

    @Override public String generateAnswer(String question,List<EvidenceSource> sources) {
        return execute(gateway->gateway.generateAnswer(question,sources));
    }

    @Override public String verifyGrounding(String question,List<EvidenceSource> sources,Decision answer) {
        return execute(gateway->gateway.verifyGrounding(question,sources,answer));
    }

    @Override public String rewriteQuestion(String question,List<QuestionRewriter.History> history) {
        return execute(gateway->gateway.rewriteQuestion(question,history));
    }

    private <T> T execute(Function<LlmGateway,T> call) {
        if(clock.getAsLong()>=primaryCooldownUntil.get()) {
            try {
                T result=call.apply(primary);
                lastUsed.set(primary);
                return result;
            } catch(RuntimeException failure) {
                primaryCooldownUntil.set(clock.getAsLong()+cooldownNanos);
                LOG.warn("Primary LLM provider {} failed ({}); using fallback provider {}",
                        primary.provider(),failure.getClass().getSimpleName(),fallback.provider());
            }
        }
        try {
            T result=call.apply(fallback);
            lastUsed.set(fallback);
            return result;
        } catch(RuntimeException failure) {
            LOG.warn("Fallback LLM provider {} failed ({})",fallback.provider(),failure.getClass().getSimpleName());
            throw failure;
        }
    }
}
