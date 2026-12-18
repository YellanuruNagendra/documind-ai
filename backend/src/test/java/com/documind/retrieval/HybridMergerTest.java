package com.documind.retrieval;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.*;

class HybridMergerTest {
    RetrievedChunk chunk(int id,String text) {
        return new RetrievedChunk(new UUID(0,id),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),"source.pdf","checksum",text,
                2,3,5,"ORIGINAL_PDF","mock","fixture",64,0.8);
    }
    @Test void mergesByReciprocalRankAndDeduplicatesEachListWithoutInventingScores() {
        var a=chunk(1,"First passage.");var b=chunk(2,"Second passage.");var c=chunk(3,"Third passage.");
        var ranked=HybridMerger.merge(List.of(a,a,b),List.of(new Bm25RetrievalRepository.Hit(b,9),new Bm25RetrievalRepository.Hit(b,9),new Bm25RetrievalRepository.Hit(c,3)),60,40);
        assertThat(ranked).extracting(value->value.chunk().id()).containsExactly(b.id(),a.id(),c.id());
        assertThat(ranked.getFirst().scores().fusion()).isCloseTo(1.0/62+1.0/61,within(1e-12));
        assertThat(ranked.getFirst().scores().bm25()).isEqualTo(9);assertThat(ranked.getFirst().chunk()).isSameAs(b);
        assertThat(ranked.get(1).scores().bm25()).isNull();assertThat(ranked.getFirst().scores().rerank()).isNull();
    }
    @Test void tiesAreStableAndDistinctSourceChunksWithIdenticalTextArePreserved() {
        var a=chunk(1,"Same words.");var b=chunk(2,"Same words.");
        var ranked=HybridMerger.merge(List.of(b),List.of(new Bm25RetrievalRepository.Hit(a,1)),60,2);
        assertThat(ranked).extracting(value->value.chunk().id()).containsExactly(a.id(),b.id());
        assertThat(HybridMerger.merge(List.of(b),List.of(new Bm25RetrievalRepository.Hit(a,1)),60,1)).hasSize(1);
        assertThat(HybridMerger.merge(List.of(),List.of(),60,40)).isEmpty();
    }
    @Test void inconsistentCanonicalSnapshotsFailClosed() {
        var a=chunk(1,"Original text.");
        var changed=new RetrievedChunk(a.id(),a.documentId(),a.collectionId(),a.ownerId(),a.documentName(),a.checksum(),"Changed text.",2,3,5,"ORIGINAL_PDF","mock","fixture",64,0.8);
        assertThatThrownBy(()->HybridMerger.merge(List.of(a),List.of(new Bm25RetrievalRepository.Hit(changed,1)),60,40)).isInstanceOf(IllegalStateException.class);
    }
    @ParameterizedTest @ValueSource(ints={1,10,60,1000})
    void knownRankingsProduceExactOneBasedScoresForTheSelectedConstant(int k) {
        var a=chunk(1,"A.");var b=chunk(2,"B.");var c=chunk(3,"C.");var d=chunk(4,"D.");
        var ranked=HybridMerger.merge(List.of(a,b,c),List.of(new Bm25RetrievalRepository.Hit(b,8),
                new Bm25RetrievalRepository.Hit(d,5),new Bm25RetrievalRepository.Hit(c,1)),k,40);
        var expectedOrder=k==1?List.of(b.id(),a.id(),c.id(),d.id()):List.of(b.id(),c.id(),a.id(),d.id());
        assertThat(ranked).extracting(value->value.chunk().id()).containsExactlyElementsOf(expectedOrder);
        Map<UUID,Double> expectedScores=Map.of(a.id(),1.0/(k+1),b.id(),1.0/(k+2)+1.0/(k+1),
                c.id(),2.0/(k+3),d.id(),1.0/(k+2));
        for(var candidate:ranked)assertThat(candidate.scores().fusion()).isCloseTo(expectedScores.get(candidate.chunk().id()),within(1e-12));
    }
}
