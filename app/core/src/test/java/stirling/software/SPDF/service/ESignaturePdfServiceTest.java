package stirling.software.SPDF.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import stirling.software.SPDF.model.api.esign.ESignatureSignRequest;
import stirling.software.SPDF.model.signing.SigningField;
import stirling.software.SPDF.model.signing.SigningField.NormalizedBounds;
import stirling.software.SPDF.model.signing.SigningRecipient;

class ESignaturePdfServiceTest {

    @TempDir Path tempDir;

    @Test
    void appliesRecipientFieldsAsAnIncrementalPdfRevision() throws Exception {
        Path pdfPath = tempDir.resolve("document.pdf");
        try (PDDocument document = new PDDocument()) {
            document.addPage(new PDPage(PDRectangle.LETTER));
            document.save(pdfPath.toFile());
        }
        byte[] original = Files.readAllBytes(pdfPath);

        SigningRecipient recipient = new SigningRecipient();
        recipient.setId("recipient-1");
        recipient.setName("Ada Lovelace");
        recipient.setEmail("ada@example.com");

        SigningField signature = field("signature-1", SigningField.Type.SIGNATURE, 0.1, 0.7);
        SigningField text = field("text-1", SigningField.Type.TEXT, 0.1, 0.82);
        ESignatureSignRequest request = new ESignatureSignRequest();
        request.setSignerName("Ada Lovelace");
        request.setFieldValues(Map.of("text-1", "Approved for release"));
        Instant signedAt = Instant.parse("2026-07-11T12:00:00Z");

        ESignaturePdfService.AppliedRevision result =
                new ESignaturePdfService()
                        .applyRecipientFields(
                                pdfPath, List.of(signature, text), recipient, request, signedAt);

        byte[] revised = Files.readAllBytes(pdfPath);
        assertEquals(2, result.fieldCount());
        assertNotEquals(result.beforeSha256(), result.afterSha256());
        assertTrue(revised.length > original.length);
        assertArrayEquals(original, Arrays.copyOf(revised, original.length));
        assertEquals("Ada Lovelace", signature.getValue());
        assertEquals(signedAt, signature.getCompletedAt());

        try (PDDocument revisedDocument = Loader.loadPDF(pdfPath.toFile())) {
            String textContent = new PDFTextStripper().getText(revisedDocument);
            assertTrue(textContent.contains("Ada Lovelace"));
            assertTrue(textContent.contains("Approved for release"));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 90, 180, 270})
    void placesUprightFieldsWhereTheRotatedAndCroppedPageShowsThem(int rotation) throws Exception {
        Path pdfPath = tempDir.resolve("rotated-" + rotation + ".pdf");
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            page.setCropBox(new PDRectangle(30, 50, 500, 700));
            page.setRotation(rotation);
            document.addPage(page);
            document.save(pdfPath.toFile());
        }
        SigningRecipient recipient = new SigningRecipient();
        recipient.setId("recipient-1");
        recipient.setName("Ada Lovelace");
        SigningField signature = field("signature-1", SigningField.Type.SIGNATURE, 0.1, 0.7);
        // The box above is where the reader sees the field; stored bounds ignore the rotation.
        signature.setBounds(signature.getBounds().rotated(-rotation));

        new ESignaturePdfService()
                .applyRecipientFields(
                        pdfPath,
                        List.of(signature),
                        recipient,
                        new ESignatureSignRequest(),
                        Instant.parse("2026-07-11T12:00:00Z"));

        try (PDDocument document = Loader.loadPDF(pdfPath.toFile())) {
            BufferedImage shown = new PDFRenderer(document).renderImage(0);
            int left = shown.getWidth();
            int top = shown.getHeight();
            int right = -1;
            int bottom = -1;
            for (int y = 0; y < shown.getHeight(); y++) {
                for (int x = 0; x < shown.getWidth(); x++) {
                    if ((shown.getRGB(x, y) & 0xFF) < 128) {
                        left = Math.min(left, x);
                        right = Math.max(right, x);
                        top = Math.min(top, y);
                        bottom = Math.max(bottom, y);
                    }
                }
            }
            assertTrue(right >= 0, "the signature is visible");
            String drawn = left + "," + top + " to " + right + "," + bottom;
            assertTrue(left >= 0.1 * shown.getWidth() - 1, drawn);
            assertTrue(right <= 0.45 * shown.getWidth() + 1, drawn);
            assertTrue(top >= 0.7 * shown.getHeight() - 1, drawn);
            assertTrue(bottom <= 0.78 * shown.getHeight() + 1, drawn);
            assertTrue(right - left > bottom - top, "text reads left to right: " + drawn);
        }
    }

    private SigningField field(
            String id, SigningField.Type type, double normalizedX, double normalizedY) {
        NormalizedBounds bounds = new NormalizedBounds();
        bounds.setX(normalizedX);
        bounds.setY(normalizedY);
        bounds.setWidth(0.35);
        bounds.setHeight(0.08);

        SigningField field = new SigningField();
        field.setId(id);
        field.setRecipientId("recipient-1");
        field.setName(id);
        field.setLabel(id);
        field.setType(type);
        field.setPageIndex(0);
        field.setBounds(bounds);
        return field;
    }
}
