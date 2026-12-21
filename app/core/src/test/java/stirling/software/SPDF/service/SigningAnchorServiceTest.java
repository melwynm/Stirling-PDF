package stirling.software.SPDF.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.util.List;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.util.Matrix;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import stirling.software.SPDF.model.signing.SigningAnchor;
import stirling.software.SPDF.model.signing.SigningField;
import stirling.software.SPDF.model.signing.SigningField.NormalizedBounds;

class SigningAnchorServiceTest {

    private final SigningAnchorService service = new SigningAnchorService();

    @Test
    void resolvesAnchorToNormalizedFieldOnMatchingPage() throws Exception {
        SigningAnchor anchor = anchor("SIGN HERE");
        anchor.setRecipientId("recipient-1");
        anchor.setName("signature");
        anchor.setOffsetX(0.02);

        List<SigningField> fields = service.resolve(pdfWithText(), List.of(anchor));

        assertEquals(1, fields.size());
        SigningField field = fields.getFirst();
        assertEquals(1, field.getPageIndex());
        assertEquals("recipient-1", field.getRecipientId());
        assertEquals("SIGN HERE", field.getMetadata().get("anchorText"));
        assertTrue(field.getBounds().isWithinPage());
    }

    @Test
    void requiredMissingAnchorFailsClearly() throws Exception {
        ResponseStatusException error =
                assertThrows(
                        ResponseStatusException.class,
                        () -> service.resolve(pdfWithText(), List.of(anchor("NOT PRESENT"))));

        assertEquals(HttpStatus.BAD_REQUEST, error.getStatusCode());
        assertTrue(error.getReason().contains("NOT PRESENT"));
    }

    @Test
    void optionalMissingAnchorCreatesNoField() throws Exception {
        SigningAnchor anchor = anchor("NOT PRESENT");
        anchor.setRequired(false);

        assertTrue(service.resolve(pdfWithText(), List.of(anchor)).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 90, 180, 270})
    void placesAnchoredFieldsAtTheTextShownOnRotatedPages(int rotation) throws Exception {
        byte[] pdf = pdfWithUprightText(rotation);

        NormalizedBounds bounds =
                service.resolve(pdf, List.of(anchor("SIGN HERE")))
                        .getFirst()
                        .getBounds()
                        .rotated(rotation);

        // The text baseline is shown 20% from the left and 30% from the top of the turned page.
        assertEquals(0.2, bounds.getX(), 0.01);
        assertEquals(0.3, bounds.getY(), 0.02);
    }

    private SigningAnchor anchor(String text) {
        SigningAnchor anchor = new SigningAnchor();
        anchor.setText(text);
        return anchor;
    }

    private byte[] pdfWithText() throws Exception {
        try (PDDocument document = new PDDocument()) {
            document.addPage(new PDPage());
            PDPage target = new PDPage();
            document.addPage(target);
            try (PDPageContentStream content = new PDPageContentStream(document, target)) {
                content.beginText();
                content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                content.newLineAtOffset(120, 180);
                content.showText("Please SIGN HERE to accept");
                content.endText();
            }
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            document.save(output);
            return output.toByteArray();
        }
    }

    private byte[] pdfWithUprightText(int rotation) throws Exception {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle(600, 800));
            page.setRotation(rotation);
            document.addPage(page);
            // Move to the shown position in page space and turn the text with the page.
            float[] origin =
                    switch (rotation) {
                        case 90 -> new float[] {0.3f * 600, 0.2f * 800};
                        case 180 -> new float[] {0.8f * 600, 0.3f * 800};
                        case 270 -> new float[] {0.7f * 600, 0.8f * 800};
                        default -> new float[] {0.2f * 600, 0.7f * 800};
                    };
            try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                content.beginText();
                content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                content.setTextMatrix(
                        Matrix.getRotateInstance(Math.toRadians(rotation), origin[0], origin[1]));
                content.showText("SIGN HERE");
                content.endText();
            }
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            document.save(output);
            return output.toByteArray();
        }
    }
}
