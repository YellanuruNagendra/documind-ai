package com.documind.document;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.concurrent.Semaphore;
import javax.imageio.ImageIO;
import com.documind.common.ApiException;
import com.documind.storage.DocumentStorage;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.*;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SourcePageService {
    public record Page(UUID documentId,String name,int page,int pageCount,String pageKind,String text,boolean textTruncated,String textSource,Double ocrConfidence) {}
    private record OcrText(String text,Double confidence) {}
    private static final int MAX_CACHED_TEXT_BYTES=1_000_000;
    private final DocumentService documents;
    private final DocumentStorage storage;
    private final JdbcTemplate jdbc;
    private final Semaphore active=new Semaphore(2);
    public SourcePageService(DocumentService documents,DocumentStorage storage,JdbcTemplate jdbc){this.documents=documents;this.storage=storage;this.jdbc=jdbc;}
    @Transactional(timeout=10)
    public Page text(UUID owner,UUID id,int page) {
        return read(owner,id,page,new Read<Page>() {
            @Override public Page cached(byte[] bytes,DocumentDtos.View view) {
                var recognized=ocrText(owner,id,view.collectionId(),page);
                if (recognized!=null) return pageResult(id,view,page,recognized.text(),"OCR",recognized.confidence());
                try {
                    String full=new String(storage.readPageCache(id,cacheName(page,bytes,"txt")),StandardCharsets.UTF_8);
                    return pageResult(id,view,page,full,view.pageKind().equals("TEXT_PREVIEW")?"TEXT_PREVIEW":"PDF_TEXT",null);
                } catch (IOException exception) { return null; }
            }
            @Override public Page render(PDDocument document,DocumentDtos.View view,byte[] bytes) throws IOException {
                var stripper=new PDFTextStripper();stripper.setStartPage(page);stripper.setEndPage(page);
                String full=stripper.getText(document);
                byte[] encoded=full.getBytes(StandardCharsets.UTF_8);
                if (encoded.length<=MAX_CACHED_TEXT_BYTES) {
                    try { storage.writePageCache(id,cacheName(page,bytes,"txt"),encoded); } catch (IOException ignored) { }
                }
                return pageResult(id,view,page,full,view.pageKind().equals("TEXT_PREVIEW")?"TEXT_PREVIEW":"PDF_TEXT",null);
            }
        });
    }
    @Transactional(timeout=10)
    public byte[] image(UUID owner,UUID id,int page) {
        return read(owner,id,page,new Read<byte[]>() {
            @Override public byte[] cached(byte[] bytes,DocumentDtos.View view) {
                try { return storage.readPageCache(id,cacheName(page,bytes,"png")); }
                catch (IOException exception) { return null; }
            }
            @Override public byte[] render(PDDocument document,DocumentDtos.View view,byte[] bytes) throws IOException {
                var box=document.getPage(page-1).getCropBox();double width=box.getWidth(),height=box.getHeight();
                if(!Double.isFinite(width) || !Double.isFinite(height) || width<=0 || height<=0)throw unavailable();
                float scale=(float)Math.min(1.5,Math.min(Math.sqrt(1800000/(width*height)),Math.min(1600/width,2200/height)));
                var renderer=new PDFRenderer(document);renderer.setSubsamplingAllowed(true);
                var image=renderer.renderImage(page-1,scale,ImageType.RGB);
                try(var output=new ByteArrayOutputStream()){
                    if(!ImageIO.write(image,"PNG",output))throw unavailable();
                    byte[] png=output.toByteArray();
                    if(png.length>8*1024*1024)throw unavailable();
                    try { storage.writePageCache(id,cacheName(page,bytes,"png"),png); } catch (IOException ignored) { }
                    return png;
                }finally{image.flush();}
            }
        });
    }
    private interface Read<T>{
        T cached(byte[] bytes,DocumentDtos.View view);
        T render(PDDocument document,DocumentDtos.View view,byte[] bytes) throws IOException;
    }
    private <T> T read(UUID owner,UUID id,int page,Read<T> action) {
        // Authorization precedes parsing, and these shared locks keep source deletion from racing the file read.
        var initial=documents.get(owner,id);
        jdbc.queryForList("SELECT id FROM knowledge_collections WHERE id=? AND owner_user_id=? AND NOT deleting FOR SHARE",initial.collectionId(),owner);
        if(jdbc.queryForList("SELECT id FROM documents WHERE id=? AND owner_user_id=? FOR SHARE",id,owner).isEmpty())throw ApiException.notFound();
        var view=documents.get(owner,id);
        if(!view.status().equals("READY"))throw new ApiException(HttpStatus.CONFLICT,"NOT_READY","The source is not ready to view.");
        if(page<1 || page>view.pageCount())throw new ApiException(HttpStatus.BAD_REQUEST,"PAGE_OUT_OF_RANGE","Choose a page within this document.");
        if(!active.tryAcquire())throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,"VIEWER_BUSY","The source viewer is busy. Please retry shortly.");
        try {
            byte[] bytes=view.pageKind().equals("TEXT_PREVIEW")?storage.readPreview(id):storage.readSource(id);
            // Derived page views are cached per source-content hash; a changed source misses and re-renders.
            T cached=action.cached(bytes,view);
            if(cached!=null)return cached;
            try(var document=Loader.loadPDF(bytes)) {
                if(document.getNumberOfPages()!=view.pageCount())throw unavailable();
                return action.render(document,view,bytes);
            }
        }catch(IOException | IllegalArgumentException e){throw unavailable();}
        finally{active.release();}
    }
    private OcrText ocrText(UUID owner,UUID id,UUID collectionId,int page) {
        var recognized=jdbc.queryForList("SELECT text,confidence FROM document_ocr_pages WHERE document_id=? AND owner_user_id=? AND collection_id=? AND page_number=?",id,owner,collectionId,page);
        if(recognized.isEmpty())return null;
        Object confidence=recognized.getFirst().get("confidence");
        return new OcrText((String)recognized.getFirst().get("text"),confidence instanceof Number number?number.doubleValue():null);
    }
    private Page pageResult(UUID id,DocumentDtos.View view,int page,String full,String textSource,Double ocrConfidence) {
        int end=Math.min(20000,full.length());
        if(end<full.length() && end>0 && Character.isHighSurrogate(full.charAt(end-1)))end--;
        return new Page(id,view.name(),page,view.pageCount(),view.pageKind(),full.substring(0,end),end<full.length(),textSource,ocrConfidence);
    }
    private static String cacheName(int page,byte[] bytes,String extension) {
        try { return "p"+page+"-"+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)).substring(0,16)+"."+extension; }
        catch (NoSuchAlgorithmException exception) { throw new IllegalStateException("SHA-256 unavailable",exception); }
    }
    private ApiException unavailable(){return new ApiException(HttpStatus.SERVICE_UNAVAILABLE,"SOURCE_UNAVAILABLE","The source page is unavailable. Please try again later.");}
}
