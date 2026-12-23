package stirling.software.SPDF.model.api.esign;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class ESignatureDeclineRequest {
    @Schema(description = "Why the recipient declines, for the audit trail")
    private String reason;

    @Schema(
            description =
                    "The recipient's access code, when their authentication method is accessCode")
    private String accessCode;

    @Schema(
            description =
                    "Recipient's IP address for the audit trail, used only when the server cannot detect it")
    private String ipAddress;

    @Schema(
            description =
                    "Recipient's browser for the audit trail, used only when the call has no User-Agent header")
    private String userAgent;

    @Schema(
            description =
                    "Act only if the request still has this workflowRevision. Otherwise the answer is 409")
    private Long expectedWorkflowRevision;

    @Schema(
            description =
                    "Unique key for this action, as an alternative to the Idempotency-Key header")
    private String idempotencyKey;
}
