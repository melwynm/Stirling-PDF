package stirling.software.SPDF.model.api.esign;

import java.util.LinkedHashMap;
import java.util.Map;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

@Data
@NoArgsConstructor
public class ESignatureSignRequest {
    @Schema(description = "Name to sign with. Defaults to the recipient's name")
    private String signerName;

    @Schema(description = "How the signature was made, for the record: typed or drawn")
    private String signatureType;

    @Schema(
            description =
                    "Signature image as a PNG or JPEG data URL. Leave empty to sign with the typed name")
    private String signatureDataUrl;

    @Schema(
            description =
                    "The recipient's access code, when their authentication method is accessCode")
    private String accessCode;

    @Schema(
            description =
                    "The one-use code sent by email, when the authentication method is emailOtp")
    @ToString.Exclude
    private String otp;

    @Schema(description = "Must be true: the recipient agrees to sign electronically")
    private boolean consentAccepted;

    @Schema(
            description =
                    "The consent statement shown to the recipient. Required for the emailOtp method")
    private String consentText;

    @Schema(
            description =
                    "Recipient's IP address for the audit trail, used only when the server cannot detect it")
    private String ipAddress;

    @Schema(
            description =
                    "Recipient's browser for the audit trail, used only when the call has no User-Agent header")
    private String userAgent;

    @Schema(description = "Values for the recipient's fields, by field ID")
    private Map<String, String> fieldValues = new LinkedHashMap<>();

    @Schema(description = "Your own key and value pairs, stored with the recipient")
    private Map<String, String> metadata = new LinkedHashMap<>();

    @Schema(
            description =
                    "Act only if the request still has this workflowRevision. Otherwise the answer is 409")
    private Long expectedWorkflowRevision;

    @Schema(
            description =
                    "Unique key for this action, as an alternative to the Idempotency-Key header")
    private String idempotencyKey;
}
