package stirling.software.SPDF.controller.api.security;

import java.io.IOException;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.ModelAttribute;

import io.swagger.v3.oas.annotations.Operation;

import lombok.RequiredArgsConstructor;

import stirling.software.SPDF.config.swagger.StandardPdfResponse;
import stirling.software.SPDF.model.api.security.AddSignatureRequest;
import stirling.software.SPDF.service.ESignaturePdfService;
import stirling.software.SPDF.service.ESignaturePdfService.VisibleSignature;
import stirling.software.common.annotations.AutoJobPostMapping;
import stirling.software.common.annotations.api.SecurityApi;
import stirling.software.common.service.CustomPDFDocumentFactory;
import stirling.software.common.util.GeneralUtils;
import stirling.software.common.util.WebResponseUtils;

@SecurityApi
@RequiredArgsConstructor
public class AddSignatureController {

    private static final float DEFAULT_WIDTH = 200;
    private static final float DEFAULT_HEIGHT = 60;
    private static final float DEFAULT_MARGIN = 36;

    private final CustomPDFDocumentFactory pdfDocumentFactory;
    private final ESignaturePdfService signaturePdfService;

    @AutoJobPostMapping(
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE,
            value = "/add-signature",
            queueable = true,
            resourceWeight = 25)
    @StandardPdfResponse
    @Operation(
            summary = "Add a visible signature to a PDF",
            description =
                    "Draws a typed name or a signature image on one page. This is a visible mark"
                            + " only: it adds no digital certificate, for which use cert-sign."
                            + " Input:PDF Output:PDF Type:SISO")
    public ResponseEntity<byte[]> addSignature(@ModelAttribute AddSignatureRequest request)
            throws IOException {
        VisibleSignature signature = resolveSignature(request);
        try (PDDocument document = pdfDocumentFactory.load(request)) {
            int page =
                    request.getPage() == null ? document.getNumberOfPages() - 1 : request.getPage();
            signaturePdfService.drawVisibleSignature(
                    document,
                    page,
                    resolveBox(request, document, page),
                    signature,
                    caption(request));
            return WebResponseUtils.pdfDocToWebResponse(
                    document,
                    GeneralUtils.generateFilename(
                            request.getFileInput().getOriginalFilename(), "_signed.pdf"));
        }
    }

    private VisibleSignature resolveSignature(AddSignatureRequest request) {
        String type = request.getSignatureType() == null ? "" : request.getSignatureType();
        return switch (type) {
            case "text" -> {
                if (!StringUtils.hasText(request.getSignerName())) {
                    throw new IllegalArgumentException(
                            "signerName is required for text signatures");
                }
                yield new VisibleSignature(null, request.getSignerName());
            }
            case "image", "canvas" -> {
                if (!StringUtils.hasText(request.getSignatureData())) {
                    throw new IllegalArgumentException(
                            "signatureData is required for image and canvas signatures");
                }
                String data = request.getSignatureData().trim();
                // The image type is read from the bytes, so the prefix only has to be a valid one
                yield new VisibleSignature(
                        data.startsWith("data:") ? data : "data:image/png;base64," + data, null);
            }
            default ->
                    throw new IllegalArgumentException(
                            "signatureType must be text, image or canvas");
        };
    }

    private PDRectangle resolveBox(AddSignatureRequest request, PDDocument document, int page) {
        long given =
                Stream.of(request.getX(), request.getY(), request.getWidth(), request.getHeight())
                        .filter(value -> value != null)
                        .count();
        if (given == 4) {
            return new PDRectangle(
                    request.getX(), request.getY(), request.getWidth(), request.getHeight());
        }
        if (given > 0) {
            throw new IllegalArgumentException("x, y, width and height must be given together");
        }
        if (page < 0 || page >= document.getNumberOfPages()) {
            throw new IllegalArgumentException("Signature page does not exist: " + page);
        }
        return defaultBox(document.getPage(page));
    }

    /** Returns a box at the bottom right of the page as it is shown, whatever its rotation. */
    private PDRectangle defaultBox(PDPage page) {
        int rotation = page.getRotation();
        boolean sideways = rotation % 180 != 0;
        PDRectangle cropBox = page.getCropBox();
        float width = Math.min(sideways ? DEFAULT_HEIGHT : DEFAULT_WIDTH, cropBox.getWidth());
        float height = Math.min(sideways ? DEFAULT_WIDTH : DEFAULT_HEIGHT, cropBox.getHeight());
        float roomX = cropBox.getWidth() - width;
        float roomY = cropBox.getHeight() - height;
        float marginX = Math.min(DEFAULT_MARGIN, roomX);
        float marginY = Math.min(DEFAULT_MARGIN, roomY);
        boolean right = rotation == 0 || rotation == 90;
        boolean top = rotation == 90 || rotation == 180;
        return new PDRectangle(
                right ? roomX - marginX : marginX, top ? roomY - marginY : marginY, width, height);
    }

    private String caption(AddSignatureRequest request) {
        return Stream.of(request.getReason(), request.getLocation())
                .filter(StringUtils::hasText)
                .map(String::trim)
                .collect(Collectors.joining(", "));
    }
}
