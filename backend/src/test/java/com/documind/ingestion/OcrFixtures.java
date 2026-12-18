package com.documind.ingestion;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.font.*;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;

public final class OcrFixtures {
    public static final String FACT="Annual leave is twenty days.";
    private OcrFixtures() {}
    public static BufferedImage image(String text) {
        var image=new BufferedImage(1600,2200,BufferedImage.TYPE_BYTE_GRAY);
        var graphics=image.createGraphics();
        try {
            graphics.setColor(Color.WHITE);graphics.fillRect(0,0,image.getWidth(),image.getHeight());
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.setColor(Color.BLACK);graphics.setFont(new Font("SansSerif",Font.PLAIN,48));
            int y=220;for(String line:text.split("\n")){graphics.drawString(line,130,y);y+=100;}
        } finally {graphics.dispose();}
        return image;
    }
    public static byte[] pdf(String nativeText,String... scanned) throws IOException {
        try(var document=new PDDocument();var output=new ByteArrayOutputStream()) {
            if(nativeText!=null) {
                var page=new PDPage();document.addPage(page);
                try(var content=new PDPageContentStream(document,page)) {
                    content.beginText();content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA),12);
                    content.newLineAtOffset(50,700);content.showText(nativeText);content.endText();
                }
            }
            for(String text:scanned) {
                var page=new PDPage();document.addPage(page);var image=image(text);
                try(var content=new PDPageContentStream(document,page)) {
                    content.drawImage(LosslessFactory.createFromImage(document,image),0,0,page.getMediaBox().getWidth(),page.getMediaBox().getHeight());
                } finally {image.flush();}
            }
            document.save(output);return output.toByteArray();
        }
    }
    public static OcrProperties settings(boolean enabled,String command) {
        return new OcrProperties(enabled,command,"eng",300,8000000,20,180,100,50);
    }
}
