package com.documind.ingestion;

import java.nio.charset.StandardCharsets;
import java.util.*;
import com.knuddels.jtokkit.Encodings;
import com.knuddels.jtokkit.api.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class TextChunker {
    public record Chunk(UUID id,int index,String text,int pageStart,int pageEnd,int tokens) {}
    private final Encoding encoding=Encodings.newDefaultEncodingRegistry().getEncoding(EncodingType.CL100K_BASE);
    private final int size;
    private final int overlap;
    public TextChunker(@Value("${documind.ingestion.chunk-size}") int size,@Value("${documind.ingestion.chunk-overlap}") int overlap) {
        if(size<16 || size>2000 || overlap<0 || overlap>=size)throw new IllegalStateException("Invalid chunk size/overlap configuration");
        this.size=size;this.overlap=overlap;
    }
    public List<Chunk> split(UUID documentId,List<String> pages) {
        List<Chunk> chunks=new ArrayList<>();
        for(int page=0;page<pages.size();page++) {
            String text=pages.get(page);int start=0;
            while(start<text.length()) {
                int count=text.codePointCount(start,text.length());
                int length=maxCharacters(text,start,count,size,false);
                int end=text.offsetByCodePoints(start,length);
                if(end<text.length()) {
                    int boundary=text.lastIndexOf(' ',end-1);
                    if(boundary>start+(end-start)/2)end=boundary;
                }
                String passage=text.substring(start,end).strip();
                if(!passage.isBlank()) {
                    int index=chunks.size();
                    UUID id=UUID.nameUUIDFromBytes((documentId+":"+index).getBytes(StandardCharsets.UTF_8));
                    chunks.add(new Chunk(id,index,passage,page+1,page+1,encoding.countTokens(passage)));
                    if(chunks.size()>5000)throw new IngestionFailure("Document exceeds the 5000-chunk limit.");
                }
                if(end==text.length())break;
                int overlapLength=overlap==0?0:maxCharacters(text,end,text.codePointCount(start,end),overlap,true);
                int next=text.offsetByCodePoints(end,-overlapLength);
                start=next>start?next:text.offsetByCodePoints(start,1);
            }
        }
        if(chunks.isEmpty())throw new IngestionFailure("The document contains no indexable text.");
        return List.copyOf(chunks);
    }
    private int maxCharacters(String text,int offset,int count,int tokens,boolean suffix) {
        int low=0,high=count;
        while(low<high) {
            int middle=(low+high+1)/2;
            String candidate=suffix?text.substring(text.offsetByCodePoints(offset,-middle),offset):text.substring(offset,text.offsetByCodePoints(offset,middle));
            if(encoding.countTokens(candidate)<=tokens)low=middle;else high=middle-1;
        }
        return low;
    }
}
