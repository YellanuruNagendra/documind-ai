package com.documind.storage;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Comparator;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

@Component
@ConditionalOnProperty(name="documind.documents.storage-provider",havingValue="file",matchIfMissing=true)
public class LocalDocumentStorage implements DocumentStorage {
    private final Path root;
    public LocalDocumentStorage(@Value("${documind.documents.storage-path}") String path) throws IOException {
        root = Path.of(path).toAbsolutePath().normalize();
        Files.createDirectories(root);
        if (Files.isSymbolicLink(root)) throw new IOException("Storage root must not be a symbolic link");
    }
    private Path directory(UUID id) throws IOException {
        Path directory = root.resolve(id.toString());
        if (Files.isSymbolicLink(directory)) throw new IOException("Invalid storage directory");
        return directory;
    }
    private void prepare(UUID id) throws IOException {
        Path directory = directory(id);
        Files.createDirectories(directory);
        if (Files.getFileStore(directory).supportsFileAttributeView("posix")) {
            Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"));
        }
    }
    @Override public void writeSource(UUID id, byte[] bytes) throws IOException {
        prepare(id);
        Files.write(directory(id).resolve("source"), bytes, StandardOpenOption.CREATE_NEW,LinkOption.NOFOLLOW_LINKS);
    }
    @Override public byte[] readSource(UUID id) throws IOException { return read(directory(id).resolve("source")); }
    @Override public void writePreview(UUID id, byte[] bytes) throws IOException {
        prepare(id);
        Files.write(directory(id).resolve("preview.pdf"), bytes, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,LinkOption.NOFOLLOW_LINKS);
    }
    @Override public byte[] readPreview(UUID id) throws IOException { return read(directory(id).resolve("preview.pdf")); }
    private byte[] read(Path file) throws IOException {
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))throw new IOException("Invalid document storage file");
        try(var stream=Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)){return stream.readAllBytes();}
    }
    @Override public java.util.List<UUID> staleDirectories(java.time.Instant olderThan) throws IOException {
        java.util.List<UUID> ids=new java.util.ArrayList<>();
        try(var children=Files.list(root)) {
            for(Path path:children.toList()) {
                if(!Files.isDirectory(path,LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(path))continue;
                if(Files.getLastModifiedTime(path,LinkOption.NOFOLLOW_LINKS).toInstant().isAfter(olderThan))continue;
                try {ids.add(UUID.fromString(path.getFileName().toString()));}catch(IllegalArgumentException ignored) { }
            }
        }
        return ids;
    }
    @Override public void delete(UUID id) throws IOException {
        Path directory = directory(id);
        if (!Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) return;
        try (var paths = Files.walk(directory)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }
}
