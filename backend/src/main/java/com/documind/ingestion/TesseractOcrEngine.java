package com.documind.ingestion;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;
import javax.imageio.ImageIO;
import org.springframework.stereotype.Component;

/** Only the raster page enters the local OCR process; no shell or user-supplied command. */
@Component
public class TesseractOcrEngine implements OcrEngine {
    private static final long MAX_TSV_BYTES=16*1024*1024;
    private final OcrProperties settings;
    private final Semaphore active=new Semaphore(1);
    public TesseractOcrEngine(OcrProperties settings) {this.settings=settings;}

    @Override public Result recognize(BufferedImage image,int maxCharacters,Duration budget,BooleanSupplier heartbeat) throws IOException {
        if(!settings.enabled())throw new IngestionFailure("OCR_REQUIRED","This page requires OCR. Enable OCR and retry ingestion.");
        if(!active.tryAcquire())throw new IngestionFailure("The OCR worker is busy. Retry ingestion shortly.");
        Path directory=null;Process process=null;
        try {
            directory=Files.createTempDirectory("documind-ocr-");
            Path input=directory.resolve("page.png"),output=directory.resolve("recognized");
            if(!ImageIO.write(image,"PNG",input.toFile()))throw new IOException("PNG writer unavailable");
            if(!heartbeat.getAsBoolean())throw new IngestionFailure("Ingestion was cancelled because the document changed or was deleted.");
            var command=new ProcessBuilder(settings.command(),input.toString(),output.toString(),
                    "-l",settings.languages(),"--oem","1","--psm","3","txt","tsv");
            command.environment().put("OMP_THREAD_LIMIT","1");command.environment().put("OMP_NUM_THREADS","1");
            command.redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD);
            try {process=command.start();}
            catch(IOException exception) {throw new IngestionFailure("OCR could not start. Check the Tesseract installation and retry ingestion.");}
            Path text=directory.resolve("recognized.txt"),tsv=directory.resolve("recognized.tsv");
            long start=System.nanoTime(),lastTouch=start;
            while(!process.waitFor(200,TimeUnit.MILLISECONDS)) {
                checkOutput(text,tsv,maxCharacters);
                long now=System.nanoTime();
                if(now-start>=budget.toNanos())throw new IngestionFailure("OCR time limit exceeded. Split the PDF into smaller parts and retry.");
                if(now-lastTouch>=TimeUnit.SECONDS.toNanos(5)) {
                    if(!heartbeat.getAsBoolean())throw new IngestionFailure("Ingestion was cancelled because the document changed or was deleted.");
                    lastTouch=now;
                }
            }
            checkOutput(text,tsv,maxCharacters);
            if(System.nanoTime()-start>budget.toNanos())throw new IngestionFailure("OCR time limit exceeded. Split the PDF into smaller parts and retry.");
            if(process.exitValue()!=0 || !Files.isRegularFile(text) || !Files.isRegularFile(tsv))
                throw new IngestionFailure("OCR failed. Check installed language data and retry with a readable scanned PDF.");
            String recognized=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(Files.readAllBytes(text))).toString()
                    .replace("\r\n","\n").replace('\r','\n').replace('\f','\n').replace('\t',' ').strip();
            if(recognized.length()>maxCharacters)throw new IngestionFailure("The document exceeds the extracted text limit.");
            if(recognized.codePoints().anyMatch(c->Character.isISOControl(c) && c!='\n'))throw new IngestionFailure("OCR returned unsupported control characters.");
            double confidence=confidence(tsv);
            if(recognized.codePoints().filter(Character::isLetterOrDigit).count()<3 || confidence<settings.minConfidence())
                throw new IngestionFailure("OCR_REQUIRED","OCR could not read this page reliably. Use a clearer scan and retry ingestion.");
            return new Result(recognized,"tesseract",settings.languages(),confidence);
        } catch(InterruptedException exception) {
            Thread.currentThread().interrupt();throw new IngestionFailure("OCR was interrupted. Retry ingestion.");
        } finally {
            if(process!=null && process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);process.destroyForcibly();
                try {process.waitFor(2,TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}
            }
            try {
                if(directory!=null)try(var paths=Files.walk(directory)){for(Path path:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}
            } finally {active.release();}
        }
    }
    private void checkOutput(Path text,Path tsv,int maxCharacters) throws IOException {
        if((Files.exists(text) && Files.size(text)>Math.min(4_000_000L,maxCharacters*4L+4)) ||
                (Files.exists(tsv) && Files.size(tsv)>MAX_TSV_BYTES))throw new IngestionFailure("OCR output exceeds the document processing limit.");
    }
    private double confidence(Path tsv) throws IOException {
        double weighted=0;long characters=0;
        try(var lines=Files.newBufferedReader(tsv,StandardCharsets.UTF_8)) {
            for(String line;(line=lines.readLine())!=null;) {
                String[] fields=line.split("\t",12);
                if(fields.length!=12 || !fields[0].equals("5") || fields[11].isBlank())continue;
                try {
                    double value=Double.parseDouble(fields[10]);
                    if(!Double.isFinite(value) || value<0 || value>100)continue;
                    int weight=fields[11].length();weighted+=value*weight;characters+=weight;
                }catch(NumberFormatException ignored) { }
            }
        }
        return characters==0?0:weighted/characters;
    }
}
