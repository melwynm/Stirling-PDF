package stirling.software.SPDF.model.api.esign;

import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnore;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class ESignatureSendRequest {
    @Schema(
            description =
                    "Public address of this server, used to build the signing links. Defaults to the address given when the request was created, then to the address of this call")
    private String publicBaseUrl;

    /** Address of this call, set by the server. Used only when no other address is known. */
    @JsonIgnore private String callBaseUrl;

    @Schema(description = "Message to the recipients. Defaults to the message of the request")
    private String message;

    @Schema(description = "Issue new links and make earlier ones stop working")
    private boolean rotateTokens;

    @Schema(
            description =
                    "Only notify these recipient IDs. Leave empty for everyone who can act now")
    private List<String> recipientIds = new ArrayList<>();

    @Schema(
            description =
                    "Act only if the request still has this workflowRevision. Otherwise the answer is 409")
    private Long expectedWorkflowRevision;

    @Schema(
            description =
                    "Unique key for this action, as an alternative to the Idempotency-Key header")
    private String idempotencyKey;
}
