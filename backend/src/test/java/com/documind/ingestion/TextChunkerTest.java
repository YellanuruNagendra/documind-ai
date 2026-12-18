package com.documind.ingestion;

import java.util.*;
import com.knuddels.jtokkit.Encodings;
import com.knuddels.jtokkit.api.EncodingType;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class TextChunkerTest {
    @Test void tokenWindowsOverlapWithoutLosingUnicodeOrPageIdentity() {
        var chunker=new TextChunker(32,6);UUID document=UUID.randomUUID();
        String page=java.util.stream.IntStream.range(0,100).mapToObj(i->"βeta"+i+" evidence"+i).collect(java.util.stream.Collectors.joining(" "));
        var chunks=chunker.split(document,List.of("",page,"Final separate page."));
        var encoding=Encodings.newDefaultEncodingRegistry().getEncoding(EncodingType.CL100K_BASE);
        for(var chunk:chunks) {
            assertThat(chunk.pageStart()).isIn(2,3);assertThat(chunk.pageEnd()).isEqualTo(chunk.pageStart());
            assertThat(chunk.text()).doesNotContain("\uFFFD");assertThat(chunk.tokens()).isEqualTo(encoding.countTokens(chunk.text())).isLessThanOrEqualTo(32);
            assertThat(chunk.pageStart()==2?page: "Final separate page.").contains(chunk.text());
        }
        var first=chunks.getFirst();var second=chunks.get(1);
        assertThat(page.indexOf(second.text())).isLessThan(page.indexOf(first.text())+first.text().length());
        assertThat(chunker.split(document,List.of("",page,"Final separate page."))).isEqualTo(chunks);
        assertThat(chunker.split(UUID.randomUUID(),List.of(page)).getFirst().id()).isNotEqualTo(first.id());
    }
    @Test void rejectsEmptyTextAndInvalidSettings() {
        assertThatThrownBy(()->new TextChunker(16,16)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(()->new TextChunker(32,4).split(UUID.randomUUID(),List.of("  ",""))).isInstanceOf(IngestionFailure.class);
    }
}
