package com.documind.ingestion;

import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.*;

class TesseractOcrEngineTest {
    @TempDir Path directory;
    final BufferedImage tiny=new BufferedImage(100,100,BufferedImage.TYPE_BYTE_GRAY);
    Path executable(String script) throws Exception {
        Path file=directory.resolve("ocr-fixture");Files.writeString(file,"#!/bin/sh\n"+script);
        Files.setPosixFilePermissions(file,PosixFilePermissions.fromString("rwx------"));return file;
    }
    TesseractOcrEngine engine(String command) {return new TesseractOcrEngine(OcrFixtures.settings(true,command));}
    @Test void recognizesRealEnglishTextLocally() throws Exception {
        var image=OcrFixtures.image("Java inheritance uses extends.\n"+OcrFixtures.FACT);
        try {
            var result=engine("tesseract").recognize(image,2000,Duration.ofSeconds(20),()->true);
            assertThat(result.text()).contains("Java inheritance uses extends.",OcrFixtures.FACT);
            assertThat(result.engine()).isEqualTo("tesseract");assertThat(result.languages()).isEqualTo("eng");
            assertThat(result.confidence()).isBetween(50.0,100.0);
        } finally {image.flush();}
    }
    @Test void disabledAndMissingEngineFailClearly() {
        assertThatThrownBy(()->new TesseractOcrEngine(OcrFixtures.settings(false,"tesseract"))
                .recognize(tiny,2000,Duration.ofSeconds(1),()->true)).isInstanceOfSatisfying(IngestionFailure.class,e->assertThat(e.status()).isEqualTo("OCR_REQUIRED"));
        assertThatThrownBy(()->engine(directory.resolve("not-installed").toString()).recognize(tiny,2000,Duration.ofSeconds(1),()->true))
                .hasMessageContaining("installation").hasMessageNotContaining(directory.toString());
    }
    @Test void nonzeroExitIsSanitized() throws Exception {
        Path command=executable("echo private-page-text >&2\nexit 1\n");
        assertThatThrownBy(()->engine(command.toString()).recognize(tiny,2000,Duration.ofSeconds(1),()->true))
                .hasMessageContaining("OCR failed").hasMessageNotContaining("private-page-text");
    }
    @Test void timedOutChildIsStoppedAndDoesNotBlockNextCall() throws Exception {
        Path command=executable("sleep 5\n");var engine=engine(command.toString());long start=System.nanoTime();
        assertThatThrownBy(()->engine.recognize(tiny,2000,Duration.ofMillis(250),()->true)).hasMessageContaining("time limit");
        assertThat(Duration.ofNanos(System.nanoTime()-start)).isLessThan(Duration.ofSeconds(3));
        executable("exit 1\n");
        assertThatThrownBy(()->engine.recognize(tiny,2000,Duration.ofSeconds(1),()->true)).hasMessageContaining("OCR failed");
    }
    @Test void oversizedAndLowConfidenceOutputAreRejected() throws Exception {
        Path command=executable("printf 'abcdefghijklmnopqrstuvwxyzabcdefghijklmnopqrstuvwxyz' > \"$2.txt\"\nprintf 'header\\n' > \"$2.tsv\"\n");
        assertThatThrownBy(()->engine(command.toString()).recognize(tiny,5,Duration.ofSeconds(1),()->true)).hasMessageContaining("limit");
        executable("printf 'Unreliable scan' > \"$2.txt\"\nprintf '5\\t1\\t1\\t1\\t1\\t1\\t0\\t0\\t50\\t20\\t5\\tUnreliable\\n' > \"$2.tsv\"\n");
        assertThatThrownBy(()->engine(command.toString()).recognize(tiny,2000,Duration.ofSeconds(1),()->true))
                .isInstanceOfSatisfying(IngestionFailure.class,e->assertThat(e.status()).isEqualTo("OCR_REQUIRED"));
    }
}
