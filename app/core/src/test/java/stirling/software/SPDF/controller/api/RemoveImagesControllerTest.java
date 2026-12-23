package stirling.software.SPDF.controller.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.awt.image.BufferedImage;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDPageContentStream.AppendMode;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import stirling.software.common.model.api.PDFFile;
import stirling.software.common.service.CustomPDFDocumentFactory;

class RemoveImagesControllerTest {

    @Test
    void removesPageInlineAndFormImagesButKeepsText() throws Exception {
        PDFFile request = new PDFFile();
        request.setFileInput(
                new MockMultipartFile("fileInput", "in.pdf", "application/pdf", new byte[] {1}));
        CustomPDFDocumentFactory factory = mock(CustomPDFDocumentFactory.class);
        when(factory.load(request)).thenReturn(documentWithImages());

        byte[] result = new RemoveImagesController(factory).removeImages(request).getBody();

        try (PDDocument document = Loader.loadPDF(result)) {
            PDPage page = document.getPage(0);
            assertEquals("Kept text", new PDFTextStripper().getText(document).trim());
            assertNoImages(page.getResources());
            String content = new String(page.getContents().readAllBytes());
            assertFalse(content.contains("BI"), content);
            for (COSName name : page.getResources().getXObjectNames()) {
                PDFormXObject form = (PDFormXObject) page.getResources().getXObject(name);
                assertNoImages(form.getResources());
                assertFalse(new String(form.getContents().readAllBytes()).contains("Do"));
            }
        }
    }

    private void assertNoImages(PDResources resources) {
        for (COSName name : resources.getXObjectNames()) {
            assertFalse(resources.isImageXObject(name), "Image left in resources: " + name);
        }
    }

    private PDDocument documentWithImages() throws Exception {
        PDDocument document = new PDDocument();
        PDPage page = new PDPage(PDRectangle.A4);
        document.addPage(page);
        PDImageXObject image =
                LosslessFactory.createFromImage(
                        document, new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB));

        PDFormXObject form = new PDFormXObject(document);
        form.setBBox(new PDRectangle(50, 50));
        form.setResources(new PDResources());
        COSName formImage = form.getResources().add(image);
        try (var output = form.getContentStream().createOutputStream()) {
            output.write(("q 10 0 0 10 0 0 cm /" + formImage.getName() + " Do Q").getBytes());
        }

        try (PDPageContentStream content =
                new PDPageContentStream(document, page, AppendMode.OVERWRITE, false)) {
            content.drawImage(image, 10, 10, 50, 50);
            content.appendRawCommands(
                    "q 9 0 0 9 0 0 cm BI /W 1 /H 1 /CS /G /BPC 8 ID \u0041 EI Q\n");
            content.drawForm(form);
            content.beginText();
            content.setFont(new PDType1Font(FontName.HELVETICA), 12);
            content.newLineAtOffset(100, 700);
            content.showText("Kept text");
            content.endText();
        }
        return document;
    }
}
