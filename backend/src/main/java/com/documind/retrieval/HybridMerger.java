package com.documind.retrieval;

import java.util.*;

public final class HybridMerger {
    private HybridMerger() {}
    /** Rank fusion adds one vote per list, never directly adds incomparable cosine/BM25 scores. */
    public static List<RankedCandidate> merge(List<RetrievedChunk> vectors,List<Bm25RetrievalRepository.Hit> keywords,int k,int limit) {
        Map<UUID,RankedCandidate> merged=new HashMap<>();Set<UUID> seen=new HashSet<>();int rank=0;
        for(var chunk:vectors) {
            if(!seen.add(chunk.id()))continue;
            merged.put(chunk.id(),new RankedCandidate(chunk,new RetrievalScores(null,1.0/(k+(++rank)),null)));
        }
        seen.clear();rank=0;
        for(var hit:keywords) {
            var chunk=hit.chunk();if(!seen.add(chunk.id()))continue;
            var previous=merged.get(chunk.id());
            if(previous!=null && !chunk.sameSource(previous.chunk()))throw new IllegalStateException("Inconsistent retrieval snapshots");
            double score=1.0/(k+(++rank))+(previous==null?0:previous.scores().fusion());
            merged.put(chunk.id(),new RankedCandidate(chunk,new RetrievalScores(hit.score(),score,null)));
        }
        return merged.values().stream().sorted(Comparator.<RankedCandidate>comparingDouble(value->value.scores().fusion()).reversed()
                .thenComparing(value->value.chunk().id().toString())).limit(limit).toList();
    }
}
