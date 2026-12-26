package stirling.software.SPDF.model.api.misc;

import java.util.List;

import org.springframework.web.multipart.MultipartFile;

import io.swagger.v3.oas.annotations.media.Schema;

import lombok.Data;
import lombok.EqualsAndHashCode;

import stirling.software.common.model.api.PDFFile;

@Data
@EqualsAndHashCode(callSuper = true)
public class BatchAttachmentRequest extends PDFFile {
    @Schema(
            description =
                    "Renames and deletions to apply, as JSON. Names must match those returned by"
                            + " list-attachments. Deletions run before renames.",
            example =
                    "{\"renames\":[{\"oldName\":\"a.txt\",\"newName\":\"b.txt\"}],\"deletions\":[\"c.txt\"]}")
    private String opsJson;

    @Schema(description = "New files to attach, added after the renames and deletions")
    private List<MultipartFile> attachments;

    @Schema(description = "Convert the resulting PDF to PDF/A-3b", defaultValue = "false")
    private boolean convertToPdfA3b;
}
