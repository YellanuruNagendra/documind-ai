package com.documind.ingestion;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name="documind.ingestion.enabled",havingValue="true",matchIfMissing=true)
public class IngestionScheduler {
    private final IngestionWorker worker;
    public IngestionScheduler(IngestionWorker worker) {this.worker=worker;}
    @Scheduled(fixedDelayString="${documind.ingestion.poll-ms:1000}")
    public void tick() {worker.tick();}
}
