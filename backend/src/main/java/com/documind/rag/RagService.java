package com.documind.rag;

import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.function.Function;
import com.documind.citation.CitationValidator;
import com.documind.common.ApiException;
import com.documind.embedding.*;
import com.documind.llm.FailoverLlmGateway;
import com.documind.llm.LlmGateway;
import com.documind.llm.QuestionRewriter;
import com.documind.rag.RagDtos.*;
import com.documind.retrieval.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class RagService {
    private static final Logger LOG=LoggerFactory.getLogger(RagService.class);
    private final VectorRetrievalRepository retrieval;
    private final HybridRetriever hybrid;
    private final EmbeddingGateway embeddings;
    private final SemanticSearchService search;
    private final LlmGateway llm;
    private final CitationValidator citations;
    private final QuestionLimiter limiter;
    private final RagSettings settings;
    private final TransactionTemplate validation;
    private final Semaphore active;
    public RagService(VectorRetrievalRepository retrieval,EmbeddingGateway embeddings,LlmGateway llm,CitationValidator citations,
                      QuestionLimiter limiter,RagSettings settings,TransactionTemplate transactions,HybridRetriever hybrid,SemanticSearchService search) {
        this.search=search;this.retrieval=retrieval;this.hybrid=hybrid;this.embeddings=embeddings;this.llm=llm;this.citations=citations;this.limiter=limiter;this.settings=settings;
        this.validation=new TransactionTemplate(transactions.getTransactionManager());this.validation.setTimeout(5);
        this.active=new Semaphore(settings.concurrentRequests());
    }
    public Answer ask(UUID owner,UUID collection,String question) {
        return ask(owner,collection,question,List.of());
    }
    public Answer ask(UUID owner,UUID collection,String question,List<QuestionRewriter.History> history) {
        return answer(owner,collection,question,history,sources->{});
    }
    public record CapturedAnswer(Answer answer,List<EvidenceSource> contexts) {}
    /** Opt-in evaluation exports the actual generation input, not just sources selected for citations. */
    public CapturedAnswer capture(UUID owner,UUID collection,String question) {
        List<EvidenceSource> contexts=new ArrayList<>();
        Answer answer=answer(owner,collection,question,List.of(),contexts::addAll);
        return validation.execute(status->{
            var current=retrieval.currentSources(owner,collection,contexts);
            if(contexts.stream().anyMatch(source->!source.chunk().sameSource(current.get(source.chunk().id())))) {
                throw new ApiException(HttpStatus.CONFLICT,"EVALUATION_SOURCE_CHANGED","Source evidence changed during evaluation. Repeat the case with stable documents.");
            }
            return new CapturedAnswer(answer,List.copyOf(contexts));
        });
    }
    private Answer answer(UUID owner,UUID collection,String question,List<QuestionRewriter.History> history,
                          java.util.function.Consumer<List<EvidenceSource>> contextObserver) {
        llm.beginRequest();
        if(question.codePoints().anyMatch(value->Character.isISOControl(value) && value!='\n' && value!='\t')) {
            llm.endRequest();
            throw new ApiException(HttpStatus.BAD_REQUEST,"VALIDATION_ERROR","The question contains unsupported control characters.");
        }
        if(!retrieval.ownsCollection(owner,collection)) {
            llm.endRequest();
            throw ApiException.notFound();
        }
        EmbeddingGateway embeddings=search.resolve(owner,collection);
        if(!active.tryAcquire()) {
            llm.endRequest();
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,"ANSWER_BUSY","The answer service is busy. Please try again shortly.");
        }
        try {
            UUID request=limiter.reserve(owner,collection);
            if(!retrieval.hasEvidence(owner,collection,embeddings.provider(),embeddings.model(),embeddings.dimensions())) {
                return abstain(embeddings,request,collection,"NO_INDEXED_EVIDENCE",HybridRetriever.Batch.empty(hybrid.strategy(),hybrid.initialRerankStatus()),0);
            }
            question=new QuestionRewriter(llm).rewrite(question,history);
            float[] vector;
            try {
                var embedded=embeddings.embed(List.of(question));
                if(embedded.size()!=1)throw new IllegalStateException("Invalid query embedding count");
                vector=embedded.getFirst();double norm=0;
                if(vector==null || vector.length!=embeddings.dimensions())throw new IllegalStateException("Invalid query embedding dimensions");
                for(float value:vector) {if(!Float.isFinite(value))throw new IllegalStateException("Invalid query embedding");norm+=(double)value*value;}
                if(norm==0)throw new IllegalStateException("Invalid query embedding norm");
            } catch(RuntimeException exception) {throw providerUnavailable(exception);}
            var batch=hybrid.retrieve(owner,collection,question,SpringAiEmbeddingGateway.vectorLiteral(vector),embeddings.provider(),
                    embeddings.model(),embeddings.dimensions());
            var candidates=batch.candidates();
            List<EvidenceSource> sources=new ArrayList<>();int remaining=settings.maxContextChars();Set<UUID> seen=new HashSet<>();
            for(var candidate:candidates) {
                var chunk=candidate.chunk();
                if(!chunk.validFor(owner,collection,embeddings.provider(),embeddings.model(),embeddings.dimensions())) {
                    throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,"EVIDENCE_UNAVAILABLE","Retrieved evidence could not be validated. Please retry.");
                }
                if(!seen.add(chunk.id()))continue;
                int end=Math.min(chunk.text().length(),Math.min(4000,remaining));
                if(end>0 && end<chunk.text().length() && Character.isHighSurrogate(chunk.text().charAt(end-1)))end--;
                if(end<=0)break;
                String text=chunk.text().substring(0,end);remaining-=text.length();
                sources.add(new EvidenceSource("S"+(sources.size()+1),chunk,text,candidate.scores()));
                if(sources.size()==settings.contextTopK())break;
            }
            if(sources.size()<settings.minEvidence())return abstain(embeddings,request,collection,"INSUFFICIENT_EVIDENCE",batch,sources.size());
            contextObserver.accept(List.copyOf(sources));
            final String effectiveQuestion=question;
            List<EvidenceSource> provided=List.copyOf(sources);
            Map<UUID,RetrievedChunk> original=new HashMap<>();provided.forEach(source->original.put(source.chunk().id(),source.chunk()));
            CitationValidator.Decision decision;
            try {
                decision=withProviderFailover(gateway->{
                    var draft=citations.parse(gateway.generateAnswer(effectiveQuestion,provided));
                    if(!draft.answerable())return draft;
                    if(citations.validate(draft,provided,original,owner,collection,settings.minEvidence()).isEmpty())throw new InvalidCitations();
                    return draft;
                });
            } catch(CitationValidator.InvalidModelOutput exception) {
                throw invalidAnswerResponse();
            } catch(InvalidCitations exception) {
                return abstain(embeddings,request,collection,"UNVALIDATED_EVIDENCE",batch,sources.size());
            } catch(RuntimeException exception) {
                throw providerUnavailable(exception);
            }
            if(!decision.answerable())return abstain(embeddings,request,collection,"MODEL_ABSTAINED",batch,sources.size());
            boolean supported;
            try {
                supported=withProviderFailover(gateway->citations.parseGrounding(gateway.verifyGrounding(effectiveQuestion,provided,decision)));
            } catch(CitationValidator.InvalidModelOutput exception) {
                throw invalidAnswerResponse();
            } catch(RuntimeException exception) {
                throw providerUnavailable(exception);
            }
            if(!supported)return abstain(embeddings,request,collection,"UNSUPPORTED_ANSWER",batch,sources.size());
            return validation.execute(status->{
                var current=retrieval.currentSources(owner,collection,sources);
                var validated=citations.validate(decision,sources,current,owner,collection,settings.minEvidence());
                if(validated.isEmpty())return abstain(embeddings,request,collection,"UNVALIDATED_EVIDENCE",batch,sources.size());
                List<Citation> evidence=validated.get();
                List<String> statements=new ArrayList<>();
                for(int index=0;index<evidence.size();index++) {
                    statements.add(decision.claims().get(index).text().strip()+" ["+evidence.get(index).number()+"]");
                }
                return response(embeddings,request,collection,"ANSWERED",String.join("\n\n",statements),evidence,"GROUNDED_ANSWER",batch,sources.size());
            });
        } finally {active.release();llm.endRequest();}
    }
    private <T> T withProviderFailover(Function<LlmGateway,T> operation) {
        return llm instanceof FailoverLlmGateway failover?failover.executeWithFailover(operation):operation.apply(llm);
    }
    private static ApiException invalidAnswerResponse() {
        return new ApiException(HttpStatus.BAD_GATEWAY,"INVALID_ANSWER_RESPONSE","The answer provider returned an unusable response. Please retry.");
    }
    private ApiException providerUnavailable(RuntimeException exception) {
        LOG.warn("RAG provider call failed ({})",exception.getClass().getSimpleName());
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE,"ANSWER_PROVIDER_UNAVAILABLE","An AI provider is unavailable. Please try again later.");
    }
    private static final class InvalidCitations extends RuntimeException {
        InvalidCitations(){super(null,null,false,false);}
    }
    private Answer abstain(EmbeddingGateway embeddings,UUID request,UUID collection,String reason,HybridRetriever.Batch batch,int context) {
        return response(embeddings,request,collection,"ABSTAINED",RagDtos.ABSTENTION,List.of(),reason,batch,context);
    }
    private Answer response(EmbeddingGateway embeddings,UUID request,UUID collection,String status,String answer,List<Citation> evidence,String reason,HybridRetriever.Batch batch,int context) {
        LOG.info("rag_completed outcome={} reason={} strategy={} contexts={} citations={}",status,reason,batch.strategy(),context,evidence.size());
        return new Answer(request,collection,status,answer,evidence,reason,new Retrieval(batch.mergedCount(),context,settings.minSimilarity(),batch.strategy(),batch.vectorCount(),batch.bm25Count(),
                        batch.mergedCount(),batch.rerankStatus(),hybrid.rerankProvider(),hybrid.rerankModel()),
                llm.provider(),llm.model(),embeddings.provider(),embeddings.model(),llm.provider().equals("mock") || embeddings.provider().equals("mock"));
    }
}
