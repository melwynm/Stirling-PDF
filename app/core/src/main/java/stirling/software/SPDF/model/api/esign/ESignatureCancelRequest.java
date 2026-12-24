package stirling.software.SPDF.model.api.esign;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class ESignatureCancelRequest {
    @Schema(description = "Why the request is cancelled, for the audit trail")
    private String reason;

    @Schema(
            description =
                    "Act only if the request still has this workflowRevision. Otherwise the answer is 409")
    private Long expectedWorkflowRevision;

    @Schema(
            description =
                    "Unique key for this action, as an alternative to the Idempotency-Key header")
    private String idempotencyKey;
}
