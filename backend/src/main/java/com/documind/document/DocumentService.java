package com.documind.document;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import com.documind.common.ApiException;
import com.documind.common.UploadLimits;
import com.documind.document.DocumentDtos.*;
import com.documind.storage.DocumentStorage;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

@Service
public class DocumentService {
    private static final Map<String,String> TYPES=Map.of("pdf","application/pdf","txt","text/plain","docx","application/vnd.openxmlformats-officedocument.wordprocessingml.document");
    private final DocumentRepository repository;
    private final DocumentStorage storage;
    private final TransactionTemplate transactions;
    public DocumentService(DocumentRepository repository,DocumentStorage storage,TransactionTemplate transactions) {
        this.repository=repository;this.storage=storage;this.transactions=transactions;
    }
    public View upload(UUID owner,UUID collection,MultipartFile file) throws IOException {
        // Check authorization before reading or validating another collection's upload.
        assertCollection(owner,collection);
        String name=file.getOriginalFilename();
        if(name==null || name.isBlank() || name.length()>255 || name.indexOf('/')>=0 || name.indexOf('\\')>=0 || name.codePoints().anyMatch(Character::isISOControl)) {
            throw new ApiException(HttpStatus.BAD_REQUEST,"INVALID_FILENAME","Use a plain filename without path components or control characters.");
        }
        int dot=name.lastIndexOf('.');String mime=TYPES.get(dot<0?"":name.substring(dot+1).toLowerCase(Locale.ROOT));
        if(mime==null || (file.getContentType()!=null && !file.getContentType().isBlank() &&
                !file.getContentType().equals("application/octet-stream") && !file.getContentType().split(";")[0].equalsIgnoreCase(mime))) {
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,"UNSUPPORTED_TYPE","Upload a PDF, DOCX or UTF-8 TXT file with a matching MIME type.");
        }
        if(file.isEmpty())throw new ApiException(HttpStatus.BAD_REQUEST,"EMPTY_FILE","The uploaded file is empty.");
        if(file.getSize()>UploadLimits.MAX_FILE_BYTES)throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE,"FILE_TOO_LARGE",UploadLimits.TOO_LARGE_MESSAGE);
        byte[] bytes=file.getBytes();UUID id=UUID.randomUUID();
        String checksum;
        try {checksum=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
        catch(NoSuchAlgorithmException exception) {throw new IllegalStateException(exception);}
        try {
            return transactions.execute(status->{
                repository.lockOwner(owner);
                if(!repository.lockCollection(owner,collection))throw ApiException.notFound();
                if(repository.recentUploads(owner)>=10)throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,"UPLOAD_LIMIT","Upload limit reached. Try again in a minute.");
                if(repository.count(owner,collection)>=200)throw new ApiException(HttpStatus.CONFLICT,"DOCUMENT_LIMIT","A collection is limited to 200 documents.");
                try {storage.writeSource(id,bytes);} catch(IOException exception) {throw new java.io.UncheckedIOException(exception);}
                repository.insert(id,owner,collection,name,mime,bytes.length,checksum);
                return get(owner,id);
            });
        } catch(RuntimeException exception) {
            try {storage.delete(id);} catch(IOException cleanup) {exception.addSuppressed(cleanup);}
            if(exception instanceof java.io.UncheckedIOException)throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,"STORAGE_UNAVAILABLE","Document storage is unavailable.");
            throw exception;
        }
    }
    private void assertCollection(UUID owner,UUID collection) {
        Boolean allowed=transactions.execute(status->repository.lockCollection(owner,collection));
        if(!Boolean.TRUE.equals(allowed))throw ApiException.notFound();
    }
    public View get(UUID owner,UUID id) {return repository.owned(owner,id).orElseThrow(ApiException::notFound).view();}
    public QuestionExamples examples(UUID owner,UUID collection) {
        return transactions.execute(status->{
            if(!repository.lockCollection(owner,collection))throw ApiException.notFound();
            return new QuestionExamples(QuestionSuggestions.from(repository.examplePassages(owner,collection)));
        });
    }
    public LibraryPage library(UUID owner,String query,StatusFilter filter,int page,int size) {
        return transactions.execute(status->new LibraryPage(repository.library(owner,query,filter,size,(long)page*size),
                page,size,repository.libraryCount(owner,query,filter)));
    }
    public Page list(UUID owner,UUID collection,int page,int size) {
        return transactions.execute(status->{
            if(!repository.lockCollection(owner,collection))throw ApiException.notFound();
            return new Page(repository.list(owner,collection,size,(long)page*size),page,size,repository.count(owner,collection));
        });
    }
    public ChunkPage chunks(UUID owner,UUID id,int page,int size) {
        var document=get(owner,id);
        if(!document.status().equals("READY"))throw new ApiException(HttpStatus.CONFLICT,"NOT_READY","The document is not ready for text inspection.");
        return new ChunkPage(repository.chunks(owner,id,size,(long)page*size),page,size,document.chunkCount());
    }
    public byte[] file(UUID owner,UUID id,boolean preview) throws IOException {
        var document=get(owner,id);
        if(document.status().equals("DELETING"))throw ApiException.notFound();
        if(preview && !document.status().equals("READY"))throw new ApiException(HttpStatus.CONFLICT,"NOT_READY","The preview is not ready.");
        return preview && document.pageKind().equals("TEXT_PREVIEW")?storage.readPreview(id):storage.readSource(id);
    }
    public View retry(UUID owner,UUID id) {
        get(owner,id);
        if(repository.retry(owner,id)==0)throw new ApiException(HttpStatus.CONFLICT,"NOT_RETRYABLE","Only failed or OCR-required documents can be retried.");
        return get(owner,id);
    }
}
