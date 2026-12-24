package stirling.software.SPDF.model.api.esign;

import java.util.LinkedHashMap;
import java.util.Map;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.NoArgsConstructor;

import stirling.software.SPDF.model.signing.SigningRecipient.DeliveryChannel;
import stirling.software.SPDF.model.signing.SigningRecipient.Method;
import stirling.software.SPDF.model.signing.SigningRecipient.Role;

@Data
@NoArgsConstructor
public class ESignatureRecipientRequest {
    @Schema(
            description =
                    "Your own ID for the recipient, to refer to from fields. Generated when empty")
    private String id;

    @Schema(description = "Full name")
    private String name;

    @Schema(description = "Email address")
    private String email;

    @Schema(
            description =
                    "Phone number in E.164 format, such as +23051234567. Required for SMS delivery")
    private String phoneNumber;

    @Schema(description = "How the signing link is sent")
    private DeliveryChannel deliveryChannel = DeliveryChannel.EMAIL;

    @Schema(description = "A signer signs, an approver approves, and cc only gets a copy")
    private Role role = Role.SIGNER;

    @Schema(
            description =
                    "Position when signingOrder is on for the request. Defaults to the place in the list")
    private Integer signingOrder;

    @Schema(
            description =
                    "How the recipient proves who they are: the link alone, a one-use code by email, or an access code")
    private Method authenticationMethod = Method.EMAIL_LINK;

    @Schema(
            description =
                    "The access code, from 6 to 128 characters. Required for the accessCode method")
    private String accessCode;

    @Schema(description = "Your own key and value pairs, stored with the recipient")
    private Map<String, String> metadata = new LinkedHashMap<>();
}
