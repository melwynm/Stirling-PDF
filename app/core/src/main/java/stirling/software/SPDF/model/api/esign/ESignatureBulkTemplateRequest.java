package stirling.software.SPDF.model.api.esign;

import java.util.ArrayList;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class ESignatureBulkTemplateRequest {
    @Schema(description = "Send each request at once instead of leaving it as a draft")
    private boolean sendImmediately;

    @Schema(
            description =
                    "Public address of this server, used to build the signing links. Defaults to the address of this call")
    private String publicBaseUrl;

    @Schema(description = "One entry per request to create, at most 500")
    private List<ESignatureTemplateInstantiateRequest> items = new ArrayList<>();
}
