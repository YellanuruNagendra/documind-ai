package com.documind.ingestion;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class TextPreviewRenderer {
    public record Preview(List<String> pages,byte[] pdf) {}
    private final Path fontPath;
    public TextPreviewRenderer(@Value("${documind.documents.preview-font}") String fontPath) { this.fontPath=Path.of(fontPath); }
    public Preview render(String text) throws IOException {
        try(var pdf=new PDDocument(); var fontStream=Files.newInputStream(fontPath)) {
            var font=PDType0Font.load(pdf,fontStream);
            List<String> lines=new ArrayList<>();
            try {
                for(String paragraph:text.split("\n",-1)) {
                    String line="";
                    for(String word:paragraph.strip().split("\s+")) {
                        if(word.isEmpty()) continue;
                        String candidate=line.isEmpty()?word:line+" "+word;
                        if(font.getStringWidth(candidate)*11/1000>495 && !line.isEmpty()) { lines.add(line); line=""; }
                        for(int offset=0;offset<word.length();) {
                            int codepoint=word.codePointAt(offset);
                            String next=new String(Character.toChars(codepoint));
                            // Long words are wrapped by code point, never by UTF-16 surrogate halves.
                            if(offset==0 && !line.isEmpty()) line+=" ";
                            if(font.getStringWidth(line+next)*11/1000>495) { lines.add(line);line=""; }
                            line+=next; offset+=Character.charCount(codepoint);
                        }
                    }
                    lines.add(line);
                }
            } catch(IllegalArgumentException exception) {
                throw new IngestionFailure("Text contains glyphs unsupported by the preview font. Supply a supported PDF instead.");
            }
            List<String> pages=new ArrayList<>();
            for(int offset=0;offset<lines.size();offset+=48) {
                if(pages.size()>=500) throw new IngestionFailure("The extracted text exceeds the 500-page preview limit.");
                var page=new PDPage(PDRectangle.A4);pdf.addPage(page);
                List<String> pageLines=lines.subList(offset,Math.min(offset+48,lines.size()));
                pages.add(String.join("\n",pageLines));
                try(var content=new PDPageContentStream(pdf,page)) {
                    content.beginText();content.setFont(font,9);content.newLineAtOffset(50,810);
                    content.showText("DocuMind AI - extracted text preview - page "+pages.size());content.endText();
                    content.beginText();content.setFont(font,11);content.setLeading(14);content.newLineAtOffset(50,775);
                    for(String line:pageLines) {content.showText(line);content.newLine();}
                    content.endText();
                }
            }
            var output=new ByteArrayOutputStream();pdf.save(output);
            return new Preview(List.copyOf(pages),output.toByteArray());
        }
    }
}
