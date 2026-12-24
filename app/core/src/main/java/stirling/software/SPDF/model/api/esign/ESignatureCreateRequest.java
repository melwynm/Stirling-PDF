package stirling.software.SPDF.model.api.esign;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.NoArgsConstructor;

import stirling.software.SPDF.model.signing.SigningAnchor;
import stirling.software.SPDF.model.signing.SigningField;

@Data
@NoArgsConstructor
public class ESignatureCreateRequest {
    @Schema(description = "Title of the request, shown to recipients")
    private String title;

    @Schema(description = "Message to the recipients")
    private String message;

    @Schema(description = "Name of the person asking for signatures")
    private String requesterName;

    @Schema(description = "Email address of the person asking for signatures")
    private String requesterEmail;

    @Schema(
            description =
                    "Public address of this server, used to build the signing links. Defaults to the address of this call")
    private String publicBaseUrl;

    @Schema(description = "Address that receives an HTTP callback for each event of the request")
    private String callbackUrl;

    @Schema(
            description =
                    "When the request expires, in ISO-8601 UTC, such as 2026-07-04T12:00:00Z. Must be in the future")
    private Instant expiresAt;

    @Schema(
            description =
                    "Ask recipients one after another, by their signingOrder number, instead of all at once")
    private boolean signingOrder;

    @Schema(description = "Whether reminders may be sent")
    private boolean remindersEnabled = true;

    @Schema(description = "Hours between reminders, at least 1")
    private Integer reminderIntervalHours;

    @Schema(description = "The people who sign, approve or get a copy. At least one is required")
    private List<ESignatureRecipientRequest> recipients = new ArrayList<>();

    @Schema(description = "Fields for the recipients to fill in, placed by page and position")
    private List<SigningField> fields = new ArrayList<>();

    @Schema(description = "Fields to place next to a text found in the PDF, instead of by position")
    private List<SigningAnchor> anchors = new ArrayList<>();
}
