package com.documind.ingestion;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.util.*;
import java.util.zip.*;
import java.time.Duration;
import java.util.function.BooleanSupplier;
import java.util.concurrent.TimeUnit;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.rendering.*;
import org.apache.tika.extractor.EmbeddedDocumentExtractor;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.parser.microsoft.ooxml.OOXMLParser;
import org.apache.tika.sax.BodyContentHandler;
import org.springframework.stereotype.Component;
import org.xml.sax.ContentHandler;

@Component
public class DocumentParser {
    public static final int MAX_CHARACTERS=1_000_000;
    public record Parsed(List<String> pages,String pageKind,byte[] preview,Map<Integer,OcrEngine.Result> ocrPages) {}
    private final TextPreviewRenderer renderer;
    private final OcrEngine ocr;
    private final OcrProperties ocrSettings;
    public DocumentParser(TextPreviewRenderer renderer,OcrEngine ocr,OcrProperties ocrSettings) {
        this.renderer=renderer;this.ocr=ocr;this.ocrSettings=ocrSettings;
    }
    public Parsed parse(byte[] source,String mime) throws IOException {
        return parse(source,mime,()->true);
    }
    public Parsed parse(byte[] source,String mime,BooleanSupplier heartbeat) throws IOException {
        String detected=new org.apache.tika.Tika().detect(source);
        if(mime.equals("application/pdf")) {
            if(!detected.equals("application/pdf"))throw new IngestionFailure("The file content does not match a PDF document.");
            return pdf(source,heartbeat);
        }
        if(mime.equals("text/plain") && (detected.equals("application/pdf") || detected.equals("application/zip") ||
                detected.equals("application/octet-stream") || detected.startsWith("image/") || detected.startsWith("audio/") || detected.startsWith("video/"))) {
            throw new IngestionFailure("The file content is not plain UTF-8 text.");
        }
        String text;
        if(mime.equals("text/plain")) {
            try {text=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(source)).toString();}
            catch(CharacterCodingException exception) {throw new IngestionFailure("TXT files must contain valid UTF-8 text.");}
            if(text.startsWith("\uFEFF"))text=text.substring(1);
        } else text=docx(source);
        text=text.replace("\r\n","\n").replace('\r','\n').replace("\t","    ");
        if(text.codePoints().anyMatch(c->Character.isISOControl(c) && c!='\n')) throw new IngestionFailure("The file contains unsupported binary or control characters.");
        if(text.length()>MAX_CHARACTERS) throw new IngestionFailure("The document exceeds the extracted text limit.");
        if(text.isBlank()) throw new IngestionFailure("The document contains no extractable text.");
        var preview=renderer.render(text);
        return new Parsed(preview.pages(),"TEXT_PREVIEW",preview.pdf(),Map.of());
    }
    private Parsed pdf(byte[] source,BooleanSupplier heartbeat) throws IOException {
        try(var pdf=Loader.loadPDF(source)) {
            if(pdf.isEncrypted() || !pdf.getCurrentAccessPermission().canExtractContent()) {
                throw new IngestionFailure("Encrypted or extraction-restricted PDFs are unsupported.");
            }
            if(pdf.getNumberOfPages()>500)throw new IngestionFailure("PDFs are limited to 500 pages.");
            var catalog=pdf.getDocumentCatalog();
            if(catalog.getCOSObject().containsKey(org.apache.pdfbox.cos.COSName.OPEN_ACTION) || catalog.getCOSObject().containsKey(org.apache.pdfbox.cos.COSName.AA) || (catalog.getNames()!=null &&
                    (catalog.getNames().getJavaScript()!=null || catalog.getNames().getEmbeddedFiles()!=null))) {
                throw new IngestionFailure("PDF actions and embedded attachments are unsupported.");
            }
            List<String> pages=new ArrayList<>();
            Map<Integer,OcrEngine.Result> recognized=new LinkedHashMap<>();
            long ocrStarted=0;
            int remaining=MAX_CHARACTERS;
            var stripper=new PDFTextStripper();stripper.setSortByPosition(true);
            for(int page=1;page<=pdf.getNumberOfPages();page++) {
                if(!heartbeat.getAsBoolean())throw new IngestionFailure("Ingestion was cancelled because the document changed or was deleted.");
                stripper.setStartPage(page);stripper.setEndPage(page);
                var writer=new LimitedWriter(remaining);stripper.writeText(pdf,writer);
                String text=writer.toString().strip();
                if(text.isBlank() && hasImage(pdf.getPage(page-1).getResources(),0)) {
                    if(!ocrSettings.enabled())throw new IngestionFailure("OCR_REQUIRED","This PDF needs OCR. Enable OCR and retry ingestion.");
                    if(recognized.size()>=ocrSettings.maxPages())throw new IngestionFailure("The PDF exceeds the OCR page limit. Split it into smaller parts and retry.");
                    if(ocrStarted==0)ocrStarted=System.nanoTime();
                    long budget=TimeUnit.SECONDS.toNanos(ocrSettings.documentTimeoutSeconds())-(System.nanoTime()-ocrStarted);
                    if(budget<=0)throw new IngestionFailure("OCR time limit exceeded. Split the PDF into smaller parts and retry.");
                    var box=pdf.getPage(page-1).getCropBox();double width=box.getWidth(),height=box.getHeight();
                    if(!Double.isFinite(width) || !Double.isFinite(height) || width<=0 || height<=0)
                        throw new IngestionFailure("The PDF page dimensions cannot be rendered for OCR.");
                    float scale=(float)Math.min(ocrSettings.dpi()/72.0,Math.min(Math.sqrt((ocrSettings.maxPixels()-10000.0)/(width*height)),6000.0/Math.max(width,height)));
                    var rasterizer=new PDFRenderer(pdf);rasterizer.setSubsamplingAllowed(true);
                    var image=rasterizer.renderImage(page-1,scale,ImageType.GRAY);
                    try {
                        if((long)image.getWidth()*image.getHeight()>ocrSettings.maxPixels())throw new IngestionFailure("The rendered OCR page exceeds the image limit.");
                        budget=TimeUnit.SECONDS.toNanos(ocrSettings.documentTimeoutSeconds())-(System.nanoTime()-ocrStarted);
                        if(budget<=0)throw new IngestionFailure("OCR time limit exceeded. Split the PDF into smaller parts and retry.");
                        var result=ocr.recognize(image,remaining,Duration.ofNanos(Math.min(budget,TimeUnit.SECONDS.toNanos(ocrSettings.pageTimeoutSeconds()))),heartbeat);
                        if(System.nanoTime()-ocrStarted>TimeUnit.SECONDS.toNanos(ocrSettings.documentTimeoutSeconds()))
                            throw new IngestionFailure("OCR time limit exceeded. Split the PDF into smaller parts and retry.");
                        if(result==null || result.text()==null || result.text().isBlank() || !Double.isFinite(result.confidence()) || result.confidence()<ocrSettings.minConfidence() || result.confidence()>100)
                            throw new IngestionFailure("OCR_REQUIRED","OCR could not read this page reliably. Use a clearer scan and retry ingestion.");
                        text=result.text();
                        if(text.length()>remaining)throw new IngestionFailure("The document exceeds the extracted text limit.");
                        recognized.put(page,result);
                    } finally {image.flush();}
                }
                remaining-=text.length();
                pages.add(text);
            }
            if(pages.stream().allMatch(String::isBlank))throw new IngestionFailure("The PDF contains no extractable text.");
            return new Parsed(List.copyOf(pages),"ORIGINAL_PDF",null,Map.copyOf(recognized));
        } catch(org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException exception) {
            throw new IngestionFailure("Password-protected PDFs are unsupported.");
        }
    }
    private boolean hasImage(PDResources resources,int depth) throws IOException {
        if(resources==null || depth>8)return false;
        for(var name:resources.getXObjectNames()) {
            PDXObject object=resources.getXObject(name);
            if(object instanceof PDImageXObject)return true;
            if(object instanceof PDFormXObject form && hasImage(form.getResources(),depth+1))return true;
        }
        return false;
    }
    private String docx(byte[] source) throws IOException {
        int count=0;long expanded=0;Set<String> names=new HashSet<>();
        try(var zip=new ZipInputStream(new ByteArrayInputStream(source))) {
            ZipEntry entry;byte[] buffer=new byte[8192];
            while((entry=zip.getNextEntry())!=null) {
                String name=entry.getName();
                if(++count>2000 || name.contains("..") || name.startsWith("/") || !names.add(name)
                        || name.toLowerCase(Locale.ROOT).contains("vbaproject") || name.startsWith("word/embeddings/")) {
                    throw new IngestionFailure("DOCX archive structure or embedded content is unsupported.");
                }
                int read;
                while((read=zip.read(buffer))!=-1) {
                    expanded+=read;
                    if(expanded>50_000_000)throw new IngestionFailure("DOCX decompression limit exceeded.");
                }
            }
        }
        if(!names.contains("word/document.xml") || !names.contains("[Content_Types].xml")) throw new IngestionFailure("The file is not a valid DOCX document.");
        var context=new ParseContext();
        context.set(EmbeddedDocumentExtractor.class,new EmbeddedDocumentExtractor() {
            @Override public boolean shouldParseEmbedded(Metadata metadata) {return false;}
            @Override public void parseEmbedded(InputStream stream,ContentHandler handler,Metadata metadata,boolean outputHtml) {}
        });
        var handler=new BodyContentHandler(MAX_CHARACTERS);
        try {
            new OOXMLParser().parse(new ByteArrayInputStream(source),handler,new Metadata(),context);
            return handler.toString();
        } catch(Exception exception) {throw new IngestionFailure("DOCX extraction failed or exceeded the text limit.");}
    }
    private static final class LimitedWriter extends Writer {
        private final int limit;
        private final StringBuilder text=new StringBuilder();
        LimitedWriter(int limit) {this.limit=limit;}
        @Override public void write(char[] chars,int offset,int length) {
            if(text.length()+length>limit)throw new IngestionFailure("The document exceeds the extracted text limit.");
            text.append(chars,offset,length);
        }
        @Override public void flush() {}
        @Override public void close() {}
        @Override public String toString() {return text.toString();}
    }
}
