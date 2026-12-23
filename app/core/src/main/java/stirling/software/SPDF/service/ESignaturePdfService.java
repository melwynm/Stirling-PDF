package stirling.software.SPDF.service;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDPageContentStream.AppendMode;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.util.Matrix;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.server.ResponseStatusException;

import stirling.software.SPDF.model.api.esign.ESignatureSignRequest;
import stirling.software.SPDF.model.signing.SigningField;
import stirling.software.SPDF.model.signing.SigningRecipient;

@Service
public class ESignaturePdfService {

    private final ESignatureKmsSealService sealService;

    public ESignaturePdfService() {
        this(null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ESignaturePdfService(ESignatureKmsSealService sealService) {
        this.sealService = sealService;
    }

    public AppliedRevision sealVerifiedRevision(Path path, AppliedRevision revision)
            throws IOException {
        if (sealService != null) sealService.seal(path);
        return new AppliedRevision(revision.fieldCount(), revision.beforeSha256(), sha256(path));
    }

    private static final Pattern IMAGE_DATA_URL =
            Pattern.compile("^data:image/(png|jpe?g);base64,(.+)$", Pattern.DOTALL);
    private static final float CAPTION_HEIGHT = 10;
    private static final float TEXT_PADDING = 3;
    private static final float MIN_NAME_FONT_SIZE = 4;
    private static final int MAX_SIGNATURE_IMAGE_BYTES = 5 * 1024 * 1024;
    private static final DateTimeFormatter SIGNING_DATE_FORMAT =
            DateTimeFormatter.ISO_LOCAL_DATE.withZone(ZoneOffset.UTC);

    public AppliedRevision applyRecipientFields(
            Path documentPath,
            List<SigningField> fields,
            SigningRecipient recipient,
            ESignatureSignRequest request,
            Instant signedAt)
            throws IOException {
        List<SigningField> recipientFields =
                fields.stream()
                        .filter(Objects::nonNull)
                        .filter(field -> Objects.equals(field.getRecipientId(), recipient.getId()))
                        .toList();
        if (recipientFields.isEmpty()) {
            return new AppliedRevision(0, sha256(documentPath), sha256(documentPath));
        }

        String beforeHash = sha256(documentPath);
        Path parent = documentPath.toAbsolutePath().normalize().getParent();
        Path outputPath = Files.createTempFile(parent, "document-revision-", ".pdf");
        boolean completed = false;
        try {
            try (PDDocument document = Loader.loadPDF(documentPath.toFile());
                    InputStream fontStream =
                            ESignaturePdfService.class.getResourceAsStream(
                                    "/static/fonts/NotoSans-Regular.ttf")) {
                if (fontStream == null) {
                    throw new IOException("Signing font is unavailable");
                }
                PDFont font = PDType0Font.load(document, fontStream, true);
                for (SigningField field : recipientFields) {
                    if (field.getPageIndex() < 0
                            || field.getPageIndex() >= document.getNumberOfPages()) {
                        throw badRequest("Signing field references a page that does not exist");
                    }
                    applyField(document, field, recipient, request, signedAt, font);
                }
                try (OutputStream output = Files.newOutputStream(outputPath)) {
                    document.saveIncremental(output);
                }
            }
            replaceAtomically(outputPath, documentPath);
            completed = true;
        } finally {
            if (!completed) {
                Files.deleteIfExists(outputPath);
            }
        }
        return new AppliedRevision(recipientFields.size(), beforeHash, sha256(documentPath));
    }

    private void applyField(
            PDDocument document,
            SigningField field,
            SigningRecipient recipient,
            ESignatureSignRequest request,
            Instant signedAt,
            PDFont font)
            throws IOException {
        if (field.getBounds() == null || !field.getBounds().isWithinPage()) {
            throw badRequest("Signing field bounds are invalid");
        }
        PDPage page = document.getPage(field.getPageIndex());
        PDRectangle cropBox = page.getCropBox();
        float x = cropBox.getLowerLeftX() + (float) (field.getBounds().getX() * cropBox.getWidth());
        float width = (float) (field.getBounds().getWidth() * cropBox.getWidth());
        float height = (float) (field.getBounds().getHeight() * cropBox.getHeight());
        float y =
                cropBox.getLowerLeftY()
                        + cropBox.getHeight()
                        - (float)
                                ((field.getBounds().getY() + field.getBounds().getHeight())
                                        * cropBox.getHeight());
        // Bounds ignore the page's rotation, but the mark must read upright once it is applied.
        boolean sideways = page.getRotation() % 180 != 0;
        float shownWidth = sideways ? height : width;
        float shownHeight = sideways ? width : height;

        String value = resolveValue(field, recipient, request, signedAt);
        try (PDPageContentStream content =
                new PDPageContentStream(document, page, AppendMode.APPEND, true, true)) {
            content.transform(uprightInBox(page.getRotation(), x, y, width, height));
            if ((field.getType() == SigningField.Type.SIGNATURE
                            || field.getType() == SigningField.Type.INITIALS)
                    && StringUtils.hasText(request.getSignatureDataUrl())) {
                drawSignatureImage(
                        document,
                        content,
                        request.getSignatureDataUrl(),
                        0,
                        0,
                        shownWidth,
                        shownHeight);
                field.setValue("signed");
            } else {
                drawText(content, font, value, 0, 0, shownWidth, shownHeight);
                field.setValue(value);
            }
        }
        field.setCompletedAt(signedAt);
    }

    /**
     * Draws a visible signature that is not tied to a signing workflow.
     *
     * @param document the document to draw on
     * @param pageIndex the zero-based page index
     * @param box the signature box in points from the bottom left of the page's crop box, ignoring
     *     the page's rotation
     * @param signature the signature image, or the signer's name when there is no image
     * @param caption small text shown under the signature, or blank for none
     */
    public void drawVisibleSignature(
            PDDocument document,
            int pageIndex,
            PDRectangle box,
            VisibleSignature signature,
            String caption)
            throws IOException {
        if (pageIndex < 0 || pageIndex >= document.getNumberOfPages()) {
            throw badRequest("Signature page does not exist: " + pageIndex);
        }
        PDPage page = document.getPage(pageIndex);
        PDRectangle cropBox = page.getCropBox();
        if (box.getLowerLeftX() < 0
                || box.getLowerLeftY() < 0
                || box.getWidth() <= 0
                || box.getHeight() <= 0
                || box.getUpperRightX() > cropBox.getWidth()
                || box.getUpperRightY() > cropBox.getHeight()) {
            throw badRequest("Signature box must lie within the page");
        }
        float x = cropBox.getLowerLeftX() + box.getLowerLeftX();
        float y = cropBox.getLowerLeftY() + box.getLowerLeftY();
        boolean sideways = page.getRotation() % 180 != 0;
        float shownWidth = sideways ? box.getHeight() : box.getWidth();
        float shownHeight = sideways ? box.getWidth() : box.getHeight();
        float captionHeight =
                StringUtils.hasText(caption) ? Math.min(CAPTION_HEIGHT, shownHeight / 3) : 0;

        try (InputStream fontStream =
                        ESignaturePdfService.class.getResourceAsStream(
                                "/static/fonts/NotoSans-Regular.ttf");
                PDPageContentStream content =
                        new PDPageContentStream(document, page, AppendMode.APPEND, true, true)) {
            if (fontStream == null) {
                throw new IOException("Signing font is unavailable");
            }
            PDFont font = PDType0Font.load(document, fontStream, true);
            content.transform(
                    uprightInBox(page.getRotation(), x, y, box.getWidth(), box.getHeight()));
            float signatureHeight = shownHeight - captionHeight;
            if (StringUtils.hasText(signature.imageDataUrl())) {
                drawSignatureImage(
                        document,
                        content,
                        signature.imageDataUrl(),
                        0,
                        captionHeight,
                        shownWidth,
                        signatureHeight);
            } else {
                String name = signature.signerName();
                drawText(
                        content,
                        font,
                        name,
                        0,
                        captionHeight,
                        shownWidth,
                        signatureHeight,
                        nameFontSize(font, name, shownWidth, signatureHeight));
            }
            if (captionHeight > 0) {
                drawText(content, font, caption, 0, 0, shownWidth, captionHeight);
            }
        }
    }

    /** Shrinks the text so that the whole name shows, because a cut-off name is no signature. */
    private float nameFontSize(PDFont font, String name, float width, float height)
            throws IOException {
        float fullWidth = font.getStringWidth(normalizeText(name)) / 1000;
        float fontSize =
                Math.min(defaultFontSize(height), (width - 2 * TEXT_PADDING - 0.01f) / fullWidth);
        if (fontSize < MIN_NAME_FONT_SIZE) {
            throw badRequest("Signature box is too narrow for the signer's name");
        }
        return fontSize;
    }

    /** Places the origin at the corner of the box that is shown bottom left on a rotated page. */
    private Matrix uprightInBox(int rotation, float x, float y, float width, float height) {
        return switch (rotation) {
            case 90 -> new Matrix(0, 1, -1, 0, x + width, y);
            case 180 -> new Matrix(-1, 0, 0, -1, x + width, y + height);
            case 270 -> new Matrix(0, -1, 1, 0, x, y + height);
            default -> new Matrix(1, 0, 0, 1, x, y);
        };
    }

    private String resolveValue(
            SigningField field,
            SigningRecipient recipient,
            ESignatureSignRequest request,
            Instant signedAt) {
        Map<String, String> fieldValues =
                request.getFieldValues() == null ? Map.of() : request.getFieldValues();
        String value = fieldValues.get(field.getId());
        if (!StringUtils.hasText(value)) {
            value = field.getDefaultValue();
        }
        if (!StringUtils.hasText(value)) {
            value =
                    switch (field.getType()) {
                        case SIGNATURE, INITIALS, NAME ->
                                defaultIfBlank(request.getSignerName(), recipient.getName());
                        case EMAIL -> recipient.getEmail();
                        case DATE_SIGNED -> SIGNING_DATE_FORMAT.format(signedAt);
                        case CHECKBOX -> "false";
                        case TEXT, RADIO, DROPDOWN -> null;
                    };
        }
        if (field.getType() == SigningField.Type.CHECKBOX) {
            boolean checked = Boolean.parseBoolean(value);
            if (field.isRequired() && !checked) {
                throw badRequest("Required checkbox field was not accepted: " + field.getName());
            }
            return checked ? "X" : "";
        }
        if (field.isRequired() && !StringUtils.hasText(value)) {
            throw badRequest("Required signing field is missing: " + field.getName());
        }
        return value == null ? "" : value;
    }

    private void drawSignatureImage(
            PDDocument document,
            PDPageContentStream content,
            String dataUrl,
            float x,
            float y,
            float width,
            float height)
            throws IOException {
        Matcher matcher = IMAGE_DATA_URL.matcher(dataUrl);
        if (!matcher.matches()) {
            throw badRequest("Signature image must be a PNG or JPEG data URL");
        }
        byte[] imageBytes;
        try {
            imageBytes = Base64.getDecoder().decode(matcher.group(2));
        } catch (IllegalArgumentException e) {
            throw badRequest("Signature image data is invalid");
        }
        if (imageBytes.length == 0 || imageBytes.length > MAX_SIGNATURE_IMAGE_BYTES) {
            throw badRequest("Signature image exceeds the allowed size");
        }
        PDImageXObject image =
                PDImageXObject.createFromByteArray(document, imageBytes, "signer-signature");
        float scale = Math.min(width / image.getWidth(), height / image.getHeight());
        float drawWidth = image.getWidth() * scale;
        float drawHeight = image.getHeight() * scale;
        content.drawImage(
                image,
                x + (width - drawWidth) / 2,
                y + (height - drawHeight) / 2,
                drawWidth,
                drawHeight);
    }

    private void drawText(
            PDPageContentStream content,
            PDFont font,
            String value,
            float x,
            float y,
            float width,
            float height)
            throws IOException {
        drawText(content, font, value, x, y, width, height, defaultFontSize(height));
    }

    private float defaultFontSize(float height) {
        return Math.max(6, Math.min(18, height * 0.55f));
    }

    private void drawText(
            PDPageContentStream content,
            PDFont font,
            String value,
            float x,
            float y,
            float width,
            float height,
            float fontSize)
            throws IOException {
        if (!StringUtils.hasText(value)) {
            return;
        }
        String fitted = fitText(font, value, fontSize, Math.max(1, width - 2 * TEXT_PADDING));
        content.saveGraphicsState();
        content.addRect(x, y, width, height);
        content.clip();
        content.beginText();
        content.setFont(font, fontSize);
        content.newLineAtOffset(x + TEXT_PADDING, y + Math.max(2, (height - fontSize) / 2));
        content.showText(fitted);
        content.endText();
        content.restoreGraphicsState();
    }

    private String normalizeText(String value) {
        return value.replaceAll("[\\r\\n\\t]+", " ").trim();
    }

    private String fitText(PDFont font, String value, float fontSize, float availableWidth)
            throws IOException {
        String normalized = normalizeText(value);
        if (font.getStringWidth(normalized) / 1000 * fontSize <= availableWidth) {
            return normalized;
        }
        String ellipsis = "...";
        String candidate = normalized;
        while (!candidate.isEmpty()
                && font.getStringWidth(candidate + ellipsis) / 1000 * fontSize > availableWidth) {
            candidate =
                    candidate.substring(
                            0,
                            candidate.offsetByCodePoints(
                                    0, candidate.codePointCount(0, candidate.length()) - 1));
        }
        return candidate + ellipsis;
    }

    private String sha256(Path path) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream input = Files.newInputStream(path)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) >= 0) {
                    digest.update(buffer, 0, read);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private void replaceAtomically(Path source, Path destination) throws IOException {
        try {
            Files.move(
                    source,
                    destination,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, destination, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private String defaultIfBlank(String value, String fallback) {
        return StringUtils.hasText(value) ? value.trim() : fallback;
    }

    private ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    /** Either a PNG or JPEG data URL, or the name to write. */
    public record VisibleSignature(String imageDataUrl, String signerName) {}

    public record AppliedRevision(int fieldCount, String beforeSha256, String afterSha256) {}
}
