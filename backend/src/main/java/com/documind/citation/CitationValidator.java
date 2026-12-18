package com.documind.citation;

import java.util.*;
import java.util.regex.*;
import com.documind.rag.RagDtos.Citation;
import com.documind.retrieval.*;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.springframework.stereotype.Component;

@Component
public class CitationValidator {
    public record Claim(String text,String sourceId,String quote) {}
    public record Decision(Boolean answerable,List<Claim> claims) {}
    public record Grounding(Boolean supported) {}
    private final ObjectMapper json=JsonMapper.builder().disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).build();
    public Decision parse(String raw) {
        if(raw==null || raw.length()>12000)throw new InvalidModelOutput();
        try {
            Decision decision=json.readValue(raw,Decision.class);
            if(decision==null || decision.answerable()==null || decision.claims()==null || decision.claims().size()>10)throw new InvalidModelOutput();
            if(!decision.answerable() && !decision.claims().isEmpty())throw new InvalidModelOutput();
            return decision;
        } catch(java.io.IOException exception) {throw new InvalidModelOutput();}
    }
    public Optional<List<Citation>> validate(Decision decision,List<EvidenceSource> sources,
                                            Map<UUID,RetrievedChunk> current,UUID owner,UUID collection,int minEvidence) {
        if(!Boolean.TRUE.equals(decision.answerable()) || decision.claims().isEmpty() || decision.claims().size()>5)return Optional.empty();
        Map<String,EvidenceSource> allowed=new HashMap<>();for(var source:sources)allowed.put(source.id(),source);
        Set<String> uniqueClaims=new HashSet<>();Set<String> usedSources=new HashSet<>();List<Citation> citations=new ArrayList<>();
        for(var claim:decision.claims()) {
            if(claim==null || claim.sourceId()==null || claim.quote()==null || claim.text()==null
                    || claim.text().isBlank() || claim.text().length()>1200 || claim.text().contains("[") || claim.text().contains("]")
                    || claim.text().codePoints().anyMatch(cp->(Character.isISOControl(cp) && cp!='\n' && cp!='\t')
                    || (cp>=Character.MIN_SURROGATE && cp<=Character.MAX_SURROGATE)))return Optional.empty();
            var source=allowed.get(claim.sourceId());String requestedQuote=claim.quote().strip();
            if(source==null || requestedQuote.isBlank() || requestedQuote.length()>800
                    || requestedQuote.codePoints().anyMatch(cp->cp>=Character.MIN_SURROGATE && cp<=Character.MAX_SURROGATE))return Optional.empty();
            // Word-for-word quotes tolerate line-wrap whitespace differences, but expose only the exact source substring.
            String quote=locateQuote(source.text(),requestedQuote);
            if(quote==null || !source.chunk().text().contains(quote)
                    || !uniqueClaims.add(claim.text().strip().replaceAll("\\s+"," ")+"\u0000"+claim.sourceId()+"\u0000"+quote))return Optional.empty();
            var chunk=source.chunk();var canonical=current.get(chunk.id());
            if(!chunk.sameSource(canonical) || !owner.equals(canonical.ownerId()) || !collection.equals(canonical.collectionId())
                    || !canonical.validFor(owner,collection,chunk.embeddingProvider(),chunk.embeddingModel(),chunk.dimensions()))return Optional.empty();
            usedSources.add(source.id());
            citations.add(new Citation(citations.size()+1,source.id(),canonical.documentId(),canonical.documentName(),canonical.id(),
                    canonical.pageStart(),canonical.pageEnd(),canonical.pageKind(),quote,chunk.similarity(),source.scores().bm25(),source.scores().fusion(),source.scores().rerank()));
        }
        return usedSources.size()<minEvidence?Optional.empty():Optional.of(List.copyOf(citations));
    }
    private static String locateQuote(String sourceText,String quote) {
        if(sourceText.contains(quote))return quote;
        String[] words=quote.split("(?U)\\s+");int total=0;StringBuilder pattern=new StringBuilder();
        for(String word:words) {
            if(total++>0)pattern.append("\\s+");
            pattern.append(Pattern.quote(word));
        }
        Matcher matcher=Pattern.compile(pattern.toString(),Pattern.UNICODE_CHARACTER_CLASS).matcher(sourceText);
        return matcher.find()?matcher.group():null;
    }
    public boolean parseGrounding(String raw) {
        if(raw==null || raw.length()>200)throw new InvalidModelOutput();
        try {
            Grounding result=json.readValue(raw,Grounding.class);
            if(result==null || result.supported()==null)throw new InvalidModelOutput();
            return result.supported();
        } catch(java.io.IOException exception) {throw new InvalidModelOutput();}
    }
    public static final class InvalidModelOutput extends RuntimeException {
        public InvalidModelOutput() {super("Invalid answer provider response");}
    }
}
