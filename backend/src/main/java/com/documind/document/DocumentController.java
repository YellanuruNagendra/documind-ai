package com.documind.document;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import com.documind.document.DocumentDtos.*;
import jakarta.validation.constraints.*;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
public class DocumentController {
    private final DocumentService documents;
    private final DocumentDeletionService deletion;
    public DocumentController(DocumentService documents,DocumentDeletionService deletion) {this.documents=documents;this.deletion=deletion;}
    private UUID owner(Jwt jwt) {return UUID.fromString(jwt.getSubject());}
    @PostMapping(value="/api/collections/{collection}/documents",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public View upload(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID collection,@RequestPart("file") MultipartFile file) throws IOException {
        return documents.upload(owner(jwt),collection,file);
    }
    @GetMapping("/api/collections/{collection}/documents")
    public Page list(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID collection,@RequestParam(defaultValue="0") @Min(0) int page,
                     @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {return documents.list(owner(jwt),collection,page,size);}
    @GetMapping("/api/documents/{id}") public View get(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id) {return documents.get(owner(jwt),id);}
    @GetMapping("/api/collections/{collection}/questions/examples")
    public QuestionExamples examples(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID collection) {
        return documents.examples(owner(jwt),collection);
    }
    @GetMapping("/api/documents")
    public LibraryPage library(@AuthenticationPrincipal Jwt jwt,@RequestParam(defaultValue="") @Size(max=255) String q,
            @RequestParam(defaultValue="ALL") StatusFilter status,@RequestParam(defaultValue="0") @Min(0) int page,
            @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
        return documents.library(owner(jwt),q.strip(),status,page,size);
    }
    @DeleteMapping("/api/documents/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id) {deletion.deleteDocument(owner(jwt),id);}
    @PostMapping("/api/documents/{id}/retry") @ResponseStatus(HttpStatus.ACCEPTED)
    public View retry(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id) {return documents.retry(owner(jwt),id);}
    @GetMapping("/api/documents/{id}/chunks") public ChunkPage chunks(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id,
            @RequestParam(defaultValue="0") @Min(0) int page,@RequestParam(defaultValue="20") @Min(1) @Max(100) int size) {
        return documents.chunks(owner(jwt),id,page,size);
    }
    @GetMapping("/api/documents/{id}/file") public ResponseEntity<byte[]> file(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID id,
            @RequestParam(defaultValue="false") boolean preview) throws IOException {
        var view=documents.get(owner(jwt),id);
        byte[] content=documents.file(owner(jwt),id,preview);
        String filename=preview?"source-preview.pdf":view.name();
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(preview?"application/pdf":view.mimeType()))
                .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(filename,StandardCharsets.UTF_8).build().toString())
                .header("Content-Security-Policy","sandbox").body(content);
    }
}
