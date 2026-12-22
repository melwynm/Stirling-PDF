package stirling.software.SPDF.model.api.security;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.EqualsAndHashCode;

import stirling.software.common.model.api.PDFFile;

@Data
@EqualsAndHashCode(callSuper = true)
public class AddSignatureRequest extends PDFFile {

    @Schema(
            description =
                    "How the signature is given: text writes signerName, image and canvas draw"
                            + " signatureData",
            allowableValues = {"text", "image", "canvas"},
            requiredMode = Schema.RequiredMode.REQUIRED)
    private String signatureType;

    @Schema(
            description =
                    "PNG or JPEG image as a data URL or plain base64. Required for image and canvas"
                            + " signatures.")
    private String signatureData;

    @Schema(description = "Name to write. Required for text signatures.")
    private String signerName;

    @Schema(description = "Reason for signing, shown in small text under the signature")
    private String reason;

    @Schema(description = "Place of signing, shown in small text under the signature")
    private String location;

    @Schema(
            description =
                    "Distance in points from the left edge of the page to the signature box. Give"
                            + " x, y, width and height together, or leave them all out to sign at the"
                            + " bottom right.")
    private Float x;

    @Schema(
            description =
                    "Distance in points from the bottom edge of the page to the signature box")
    private Float y;

    @Schema(description = "Width of the signature box in points")
    private Float width;

    @Schema(description = "Height of the signature box in points")
    private Float height;

    @Schema(description = "Zero-based index of the page to sign. Defaults to the last page.")
    private Integer page;
}
