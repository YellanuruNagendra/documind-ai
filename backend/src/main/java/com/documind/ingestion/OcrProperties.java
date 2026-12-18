package com.documind.ingestion;

import jakarta.validation.constraints.*;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("documind.ocr")
public record OcrProperties(boolean enabled, @NotBlank String command,
        @NotBlank @Size(max=100) @Pattern(regexp="[a-zA-Z0-9_]+(?:\\+[a-zA-Z0-9_]+)*") String languages,
        @Min(100) @Max(400) int dpi, @Min(1_000_000) @Max(12_000_000) int maxPixels,
        @Min(1) @Max(60) int pageTimeoutSeconds, @Min(1) @Max(600) int documentTimeoutSeconds,
        @Min(1) @Max(500) int maxPages, @Min(0) @Max(100) double minConfidence) {}
