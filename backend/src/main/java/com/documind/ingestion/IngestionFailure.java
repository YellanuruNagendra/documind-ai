package com.documind.ingestion;

public class IngestionFailure extends RuntimeException {
    private final String status;
    public IngestionFailure(String message) { this("FAILED",message); }
    public IngestionFailure(String status,String message) { super(message); this.status=status; }
    public String status() { return status; }
}
