package stirling.software.SPDF.model.api.esign;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class ESignatureTemplateInstantiateRequest {
    @Schema(description = "Values that replace the defaults of the template")
    private ESignatureCreateRequest overrides;

    @Schema(
            description =
                    "Ask recipients one after another, by their signingOrder number, instead of all at once. Defaults to the template setting")
    private Boolean signingOrder;

    @Schema(description = "Whether reminders may be sent. Defaults to the template setting")
    private Boolean remindersEnabled;
}
