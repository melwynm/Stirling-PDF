package stirling.software.SPDF.model.api.misc;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.EqualsAndHashCode;

import stirling.software.common.model.api.PDFFile;

@Data
@EqualsAndHashCode(callSuper = true)
public class FixAccessibilityRequest extends PDFFile {

    @Schema(
            description = "Document title. Leave empty to keep the current one",
            example = "Annual report 2026",
            requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    private String title;

    @Schema(
            description =
                    "Main language of the document as a BCP 47 tag. Leave empty to keep the current"
                            + " one",
            example = "en-GB",
            requiredMode = Schema.RequiredMode.NOT_REQUIRED)
    private String language;
}
