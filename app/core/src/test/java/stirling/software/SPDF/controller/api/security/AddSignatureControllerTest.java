package stirling.software.SPDF.controller.api.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Base64;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;

import stirling.software.SPDF.model.api.security.AddSignatureRequest;
import stirling.software.SPDF.service.ESignaturePdfService;
import stirling.software.common.service.CustomPDFDocumentFactory;

class AddSignatureControllerTest {

    private final CustomPDFDocumentFactory factory = mock(CustomPDFDocumentFactory.class);
    private final AddSignatureController controller =
            new AddSignatureController(factory, new ESignaturePdfService());
    private AddSignatureRequest request;
    private PDDocument document;

    @BeforeEach
    void setUp() throws Exception {
        request = new AddSignatureRequest();
        request.setFileInput(
                new MockMultipartFile("fileInput", "in.pdf", "application/pdf", new byte[] {1}));
        useDocument();
    }

    @Test
    void writesNameAndCaptionOnLastPageByDefault() throws Exception {
        request.setSignatureType("text");
        request.setSignerName("Ada Lovelace");
        request.setReason("Approved");
        request.setLocation("Port Louis");

        try (PDDocument signed = sign()) {
            PDFTextStripper lastPage = new PDFTextStripper();
            lastPage.setStartPage(2);
            String text = lastPage.getText(signed);
            assertTrue(text.contains("Ada Lovelace"), text);
            assertTrue(text.contains("Approved, Port Louis"), text);
            PDFTextStripper firstPage = new PDFTextStripper();
            firstPage.setEndPage(1);
            assertEquals("", firstPage.getText(signed).trim());
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 90, 180, 270})
    void showsWholeNameAtBottomRightOfRotatedPage(int rotation) throws Exception {
        request.setSignatureType("text");
        request.setSignerName("Augusta Ada King, Countess of Lovelace");
        document.getPage(1).setRotation(rotation);

        try (PDDocument signed = sign()) {
            assertTrue(new PDFTextStripper().getText(signed).contains(request.getSignerName()));
            BufferedImage page = new PDFRenderer(signed).renderImage(1);
            int inkInBox = 0;
            int ink = 0;
            for (int x = 0; x < page.getWidth(); x++) {
                for (int y = 0; y < page.getHeight(); y++) {
                    if ((page.getRGB(x, y) & 0xFF) < 128) {
                        ink++;
                        if (x >= page.getWidth() - 236 && y >= page.getHeight() - 96) {
                            inkInBox++;
                        }
                    }
                }
            }
            assertTrue(ink > 0);
            assertEquals(ink, inkInBox);
        }
    }

    @Test
    void rejectsBoxTooNarrowForTheName() {
        request.setSignatureType("text");
        request.setSignerName("Augusta Ada King, Countess of Lovelace");
        place(10, 10, 30, 30, 0);
        assertThrows(ResponseStatusException.class, () -> controller.addSignature(request));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void drawsImageInsideTheBox(boolean dataUrl) throws Exception {
        request.setSignatureType("image");
        request.setSignatureData((dataUrl ? "data:image/png;base64," : "") + redSquare());
        place(100, 200, 50, 50, 0);

        try (PDDocument signed = sign()) {
            BufferedImage page = new PDFRenderer(signed).renderImage(0);
            assertEquals(Color.RED.getRGB(), page.getRGB(125, page.getHeight() - 225));
            assertEquals(Color.WHITE.getRGB(), page.getRGB(125, page.getHeight() - 180));
        }
    }

    @Test
    void rejectsIncompleteOrMisplacedSignatures() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> controller.addSignature(request));
        request.setSignatureType("canvas");
        assertThrows(IllegalArgumentException.class, () -> controller.addSignature(request));
        request.setSignatureType("text");
        assertThrows(IllegalArgumentException.class, () -> controller.addSignature(request));
        request.setSignerName("Ada");
        request.setX(10f);
        assertThrows(IllegalArgumentException.class, () -> controller.addSignature(request));

        useDocument();
        place(500, 10, 200, 50, 0);
        assertThrows(ResponseStatusException.class, () -> controller.addSignature(request));
        useDocument();
        place(10, 10, 200, 50, 5);
        assertThrows(ResponseStatusException.class, () -> controller.addSignature(request));
    }

    private void place(float x, float y, float width, float height, int page) {
        request.setX(x);
        request.setY(y);
        request.setWidth(width);
        request.setHeight(height);
        request.setPage(page);
    }

    private void useDocument() throws Exception {
        document = new PDDocument();
        for (int i = 0; i < 2; i++) {
            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);
        }
        when(factory.load(request)).thenReturn(document);
    }

    private PDDocument sign() throws Exception {
        return Loader.loadPDF(controller.addSignature(request).getBody());
    }

    private String redSquare() throws Exception {
        BufferedImage image = new BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.RED);
        graphics.fillRect(0, 0, 20, 20);
        graphics.dispose();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, "png", output);
        return Base64.getEncoder().encodeToString(output.toByteArray());
    }
}
