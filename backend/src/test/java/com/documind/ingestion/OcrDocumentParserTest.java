package com.documind.ingestion;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class OcrDocumentParserTest {
    DocumentParser parser(OcrEngine engine,OcrProperties settings) {
        return new DocumentParser(new TextPreviewRenderer("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"),engine,settings);
    }
    @Test void mixedPdfKeepsNativeTextAndOriginalScannedPageNumber() throws Exception {
        var settings=OcrFixtures.settings(true,"tesseract");
        var parsed=parser(new TesseractOcrEngine(settings),settings).parse(OcrFixtures.pdf("Native Java notes.",OcrFixtures.FACT),"application/pdf");
        assertThat(parsed.pageKind()).isEqualTo("ORIGINAL_PDF");assertThat(parsed.preview()).isNull();
        assertThat(parsed.pages()).hasSize(2);assertThat(parsed.pages().get(0)).isEqualTo("Native Java notes.");
        assertThat(parsed.pages().get(1)).contains(OcrFixtures.FACT);assertThat(parsed.ocrPages()).containsOnlyKeys(2);
    }
    @Test void disabledOcrFailsClosedButNativePdfsStillWork() throws Exception {
        var engine=mock(OcrEngine.class);var parser=parser(engine,OcrFixtures.settings(false,"tesseract"));
        assertThat(parser.parse(OcrFixtures.pdf("Native text."),"application/pdf").pages()).containsExactly("Native text.");
        assertThatThrownBy(()->parser.parse(OcrFixtures.pdf(null,OcrFixtures.FACT),"application/pdf"))
                .isInstanceOfSatisfying(IngestionFailure.class,e->assertThat(e.status()).isEqualTo("OCR_REQUIRED"));
        verifyNoInteractions(engine);
    }
    @Test void blankPagesKeepTheirPositionAndImageNoiseDoesNotBecomeEvidence() throws Exception {
        var settings=OcrFixtures.settings(true,"tesseract");var parser=parser(new TesseractOcrEngine(settings),settings);
        var parsed=parser.parse(OcrFixtures.pdf("",OcrFixtures.FACT),"application/pdf");
        assertThat(parsed.pages().get(0)).isEmpty();assertThat(parsed.ocrPages()).containsOnlyKeys(2);
        assertThatThrownBy(()->parser.parse(OcrFixtures.pdf(null,""),"application/pdf"))
                .isInstanceOfSatisfying(IngestionFailure.class,e->assertThat(e.status()).isEqualTo("OCR_REQUIRED"));
    }
    @Test void pageBudgetTextLimitAndLostLeasePreventPartialSuccess() throws Exception {
        var calls=new AtomicInteger();
        OcrEngine engine=(image,max,budget,heartbeat)->{calls.incrementAndGet();return new OcrEngine.Result(OcrFixtures.FACT,"fixture","eng",95);};
        var settings=new OcrProperties(true,"tesseract","eng",100,1000000,20,180,1,50);
        var parser=parser(engine,settings);
        assertThatThrownBy(()->parser.parse(OcrFixtures.pdf(null,"first","second"),"application/pdf")).hasMessageContaining("OCR page limit");
        assertThat(calls).hasValue(1);
        OcrEngine excessive=(image,max,budget,heartbeat)->new OcrEngine.Result("x".repeat(DocumentParser.MAX_CHARACTERS+1),"fixture","eng",95);
        assertThatThrownBy(()->parser(excessive,settings).parse(OcrFixtures.pdf(null,"text"),"application/pdf")).hasMessageContaining("text limit");
        assertThatThrownBy(()->parser.parse(OcrFixtures.pdf("native"),"application/pdf",()->false)).hasMessageContaining("cancelled");
    }
}
