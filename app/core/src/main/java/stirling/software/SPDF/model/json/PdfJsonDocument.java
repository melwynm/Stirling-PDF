package stirling.software.SPDF.model.json;

import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_DEFAULT)
public class PdfJsonDocument {

    @Schema(description = "Document properties, such as the title and author")
    private PdfJsonMetadata metadata;

    @Schema(description = "Optional XMP metadata packet, Base64 encoded")
    private String xmpMetadata;

    @Schema(
            description =
                    "Whether images are loaded through the API instead of being embedded here")
    private boolean lazyImages;

    @Schema(description = "The fonts that the pages use")
    @Builder.Default
    private List<PdfJsonFont> fonts = new ArrayList<>();

    @Schema(description = "The pages to replace")
    @Builder.Default
    private List<PdfJsonPage> pages = new ArrayList<>();

    @Schema(description = "The form fields of the document")
    @Builder.Default
    private List<PdfJsonFormField> formFields = new ArrayList<>();
}
