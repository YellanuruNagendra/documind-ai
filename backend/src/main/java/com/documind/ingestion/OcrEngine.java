package com.documind.ingestion;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.time.Duration;
import java.util.function.BooleanSupplier;

public interface OcrEngine {
    record Result(String text, String engine, String languages, double confidence) {}
    Result recognize(BufferedImage image, int maxCharacters, Duration budget, BooleanSupplier heartbeat) throws IOException;
}
