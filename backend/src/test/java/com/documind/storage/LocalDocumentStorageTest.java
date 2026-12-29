package com.documind.storage;

import java.nio.file.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.*;

class LocalDocumentStorageTest {
    @TempDir Path root;
    @Test void refusesLinkedSourceFiles() throws Exception {
        var storage=new LocalDocumentStorage(root.toString());UUID id=UUID.randomUUID();storage.writeSource(id,new byte[]{1});
        Path outside=Files.write(root.resolve("outside"),new byte[]{9});Path source=root.resolve(id.toString()).resolve("source");Files.delete(source);Files.createSymbolicLink(source,outside);
        assertThatThrownBy(()->storage.readSource(id)).isInstanceOf(java.io.IOException.class);assertThat(Files.readAllBytes(outside)).containsExactly((byte)9);
    }
    @Test void refusesWritingThroughPreviewLinks() throws Exception {
        var storage=new LocalDocumentStorage(root.toString());UUID id=UUID.randomUUID();storage.writeSource(id,new byte[]{1});
        Path outside=Files.write(root.resolve("outside"),new byte[]{9});Files.createSymbolicLink(root.resolve(id.toString()).resolve("preview.pdf"),outside);
        assertThatThrownBy(()->storage.writePreview(id,new byte[]{2})).isInstanceOf(java.io.IOException.class);assertThat(Files.readAllBytes(outside)).containsExactly((byte)9);
    }
    @Test void refusesLinkedDocumentDirectoriesAndRoundTripsPrivateOwnedFiles() throws Exception {
        var storage=new LocalDocumentStorage(root.toString());UUID id=UUID.randomUUID();Path outside=Files.createDirectory(root.resolve("outside"));Files.createSymbolicLink(root.resolve(id.toString()),outside);
        assertThatThrownBy(()->storage.writeSource(id,new byte[]{1})).isInstanceOf(java.io.IOException.class);
        UUID valid=UUID.randomUUID();storage.writeSource(valid,new byte[]{1});storage.writePreview(valid,new byte[]{2});assertThat(storage.readSource(valid)).containsExactly((byte)1);assertThat(storage.readPreview(valid)).containsExactly((byte)2);storage.delete(valid);assertThat(root.resolve(valid.toString())).doesNotExist();
    }
    @Test void pageCacheRoundTripsAndRefusesLinksAndTraversal() throws Exception {
        var storage=new LocalDocumentStorage(root.toString());UUID id=UUID.randomUUID();storage.writeSource(id,new byte[]{1});
        assertThatThrownBy(()->storage.readPageCache(id,"p1-deadbeefdeadbeef.png")).isInstanceOf(java.io.IOException.class);
        storage.writePageCache(id,"p1-deadbeefdeadbeef.png",new byte[]{7,8});
        assertThat(storage.readPageCache(id,"p1-deadbeefdeadbeef.png")).containsExactly((byte)7,(byte)8);
        assertThatThrownBy(()->storage.writePageCache(id,"../outside",new byte[]{1})).isInstanceOf(java.io.IOException.class);
        Path cacheDir=root.resolve(id.toString()).resolve("cache");Path outside=Files.write(root.resolve("outside2"),new byte[]{9});
        Files.createSymbolicLink(cacheDir.resolve("p2-deadbeefdeadbeef.png"),outside);
        assertThatThrownBy(()->storage.writePageCache(id,"p2-deadbeefdeadbeef.png",new byte[]{3})).isInstanceOf(java.io.IOException.class);
        assertThat(Files.readAllBytes(outside)).containsExactly((byte)9);
        storage.delete(id);assertThat(root.resolve(id.toString())).doesNotExist();
    }
}
