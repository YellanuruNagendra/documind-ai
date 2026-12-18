package com.documind.document;

import java.io.*;
import java.util.*;
import java.util.concurrent.Semaphore;
import javax.imageio.ImageIO;
import com.documind.common.ApiException;
import com.documind.storage.DocumentStorage;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.rendering.*;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SourcePageService {
    public record Page(UUID documentId,String name,int page,int pageCount,String pageKind,String text,boolean textTruncated,String textSource,Double ocrConfidence) {}
    private final DocumentService documents;
    private final DocumentStorage storage;
    private final JdbcTemplate jdbc;
    private final Semaphore active=new Semaphore(2);
    public SourcePageService(DocumentService documents,DocumentStorage storage,JdbcTemplate jdbc){this.documents=documents;this.storage=storage;this.jdbc=jdbc;}
    @Transactional(timeout=10)
    public Page text(UUID owner,UUID id,int page) {
        return read(owner,id,page,(document,view)->{
            var stripper=new PDFTextStripper();stripper.setStartPage(page);stripper.setEndPage(page);
            var recognized=jdbc.queryForList("SELECT text,confidence FROM document_ocr_pages WHERE document_id=? AND owner_user_id=? AND collection_id=? AND page_number=?",id,owner,view.collectionId(),page);
            String text=recognized.isEmpty()?stripper.getText(document):(String)recognized.getFirst().get("text");
            int end=Math.min(20000,text.length());
            if(end<text.length() && end>0 && Character.isHighSurrogate(text.charAt(end-1)))end--;
            return new Page(id,view.name(),page,view.pageCount(),view.pageKind(),text.substring(0,end),end<text.length(),
                    recognized.isEmpty()?view.pageKind().equals("TEXT_PREVIEW")?"TEXT_PREVIEW":"PDF_TEXT":"OCR",
                    recognized.isEmpty()?null:((Number)recognized.getFirst().get("confidence")).doubleValue());
        });
    }
    @Transactional(timeout=10)
    public byte[] image(UUID owner,UUID id,int page) {
        return read(owner,id,page,(document,view)->{
            var box=document.getPage(page-1).getCropBox();double width=box.getWidth(),height=box.getHeight();
            if(!Double.isFinite(width) || !Double.isFinite(height) || width<=0 || height<=0)throw unavailable();
            float scale=(float)Math.min(1.5,Math.min(Math.sqrt(1800000/(width*height)),Math.min(1600/width,2200/height)));
            var renderer=new PDFRenderer(document);renderer.setSubsamplingAllowed(true);
            var image=renderer.renderImage(page-1,scale,ImageType.RGB);
            try(var output=new ByteArrayOutputStream()){
                if(!ImageIO.write(image,"PNG",output) || output.size()>8*1024*1024)throw unavailable();
                return output.toByteArray();
            }finally{image.flush();}
        });
    }
    private interface Read<T>{T apply(org.apache.pdfbox.pdmodel.PDDocument document,DocumentDtos.View view) throws IOException;}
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
            try(var document=Loader.loadPDF(bytes)) {
                if(document.getNumberOfPages()!=view.pageCount())throw unavailable();
                return action.apply(document,view);
            }
        }catch(IOException | IllegalArgumentException e){throw unavailable();}
        finally{active.release();}
    }
    private ApiException unavailable(){return new ApiException(HttpStatus.SERVICE_UNAVAILABLE,"SOURCE_UNAVAILABLE","The source page is unavailable. Please try again later.");}
}
