package stirling.software.SPDF.model.signing;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class SigningAnchor {
    @Schema(description = "The text to find in the PDF")
    private String text;

    @Schema(
            description =
                    "ID of the recipient who fills in the field. May be empty when only one recipient has to act")
    private String recipientId;

    @Schema(description = "Name of the field")
    private String name;

    @Schema(description = "Label shown to the recipient")
    private String label;

    @Schema(description = "Kind of field")
    private SigningField.Type type = SigningField.Type.SIGNATURE;

    @Schema(description = "Whether the recipient must fill it in")
    private boolean required = true;

    @Schema(description = "Whether upper and lower case must match")
    private boolean matchCase;

    @Schema(description = "Place a field at every match instead of the first one only")
    private boolean allOccurrences;

    @Schema(description = "Shift to the right of the text, as a fraction of the page width")
    private double offsetX;

    @Schema(description = "Shift down from the text, as a fraction of the page height")
    private double offsetY;

    @Schema(description = "Field width, as a fraction of the page width")
    private double width = 0.25;

    @Schema(description = "Field height, as a fraction of the page height")
    private double height = 0.08;
}
