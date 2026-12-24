package stirling.software.SPDF.model.api.esign;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class ESignatureTemplateCreateRequest {
    @Schema(description = "Name of the template")
    private String name;

    @Schema(description = "What the template is for")
    private String description;

    @Schema(description = "Recipients, fields and settings that new requests start with")
    private ESignatureCreateRequest defaults = new ESignatureCreateRequest();
}
