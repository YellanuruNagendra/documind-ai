package com.documind.ingestion;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.zip.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class DocumentParserTest {
    final DocumentParser parser=new DocumentParser(new TextPreviewRenderer("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"),org.mockito.Mockito.mock(OcrEngine.class),new OcrProperties(false,"tesseract","eng",300,8000000,20,180,100,50));
    @Test void rejectsInvalidUtf8AndControlCharacters() {
        assertThatThrownBy(()->parser.parse(new byte[]{(byte)0xc3,0x28},"text/plain")).isInstanceOf(IngestionFailure.class).hasMessageContaining("UTF-8");
        assertThatThrownBy(()->parser.parse(new byte[]{0,1,2},"text/plain")).isInstanceOf(IngestionFailure.class).hasMessageContaining("text");
    }
    @Test void rejectsPdfContentDisguisedAsTxt() {
        assertThatThrownBy(()->parser.parse("%PDF-1.4\nNot a text upload".getBytes(StandardCharsets.UTF_8),"text/plain"))
                .isInstanceOf(IngestionFailure.class).hasMessageContaining("not plain");
    }
    @Test void rejectsUnsupportedPreviewGlyphsInsteadOfInventingText() {
        assertThatThrownBy(()->parser.parse("Unsupported glyph 🦄".getBytes(StandardCharsets.UTF_8),"text/plain"))
                .isInstanceOf(IngestionFailure.class).hasMessageContaining("glyphs");
    }
    @Test void rejectsZipTraversalAndEmbeddedObjects() throws IOException {
        for(String entry:new String[]{"../escape","word/embeddings/object.bin","word/vbaProject.bin"}) {
            var output=new ByteArrayOutputStream();
            try(var zip=new ZipOutputStream(output)) {zip.putNextEntry(new ZipEntry(entry));zip.write(new byte[]{1});zip.closeEntry();}
            assertThatThrownBy(()->parser.parse(output.toByteArray(),"application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
                    .isInstanceOf(IngestionFailure.class).hasMessageContaining("archive structure");
        }
    }
    @Test void rejectsCompressedArchiveBombBeforeParsing() throws IOException {
        var output=new ByteArrayOutputStream();
        try(var zip=new ZipOutputStream(output)) {
            zip.putNextEntry(new ZipEntry("word/document.xml"));byte[] repeated=new byte[8192];
            for(int i=0;i<6105;i++)zip.write(repeated);
            zip.closeEntry();
        }
        assertThat(output.size()).isLessThan(100_000);
        assertThatThrownBy(()->parser.parse(output.toByteArray(),"application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
                .isInstanceOf(IngestionFailure.class).hasMessageContaining("decompression limit");
    }
}
