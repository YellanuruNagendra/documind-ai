package com.documind.storage;

import java.io.IOException;
import java.util.UUID;

public interface DocumentStorage {
    void writeSource(UUID id, byte[] bytes) throws IOException;
    byte[] readSource(UUID id) throws IOException;
    void writePreview(UUID id, byte[] bytes) throws IOException;
    byte[] readPreview(UUID id) throws IOException;
    /** Derived page-view cache (rendered PNG / extracted text). Cache misses throw IOException. */
    byte[] readPageCache(UUID id, String name) throws IOException;
    void writePageCache(UUID id, String name, byte[] bytes) throws IOException;
    java.util.List<UUID> staleDirectories(java.time.Instant olderThan) throws IOException;
    void delete(UUID id) throws IOException;
}
