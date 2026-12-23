package stirling.software.SPDF.controller.api.misc;

import java.io.IOException;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ModelAttribute;

import io.swagger.v3.oas.annotations.Operation;

import lombok.RequiredArgsConstructor;

import stirling.software.SPDF.config.swagger.JsonDataResponse;
import stirling.software.SPDF.config.swagger.StandardPdfResponse;
import stirling.software.SPDF.model.api.misc.AccessibilityReport;
import stirling.software.SPDF.model.api.misc.FixAccessibilityRequest;
import stirling.software.SPDF.service.AccessibilityService;
import stirling.software.common.annotations.AutoJobPostMapping;
import stirling.software.common.annotations.api.MiscApi;
import stirling.software.common.model.api.PDFFile;
import stirling.software.common.service.CustomPDFDocumentFactory;
import stirling.software.common.util.GeneralUtils;
import stirling.software.common.util.TempFile;
import stirling.software.common.util.TempFileManager;
import stirling.software.common.util.WebResponseUtils;

@MiscApi
@RequiredArgsConstructor
public class AccessibilityController {

    private final CustomPDFDocumentFactory pdfDocumentFactory;
    private final AccessibilityService accessibilityService;
    private final TempFileManager tempFileManager;

    @AutoJobPostMapping(
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE,
            value = "/check-accessibility",
            queueable = true)
    @JsonDataResponse
    @Operation(
            summary = "Check a PDF for accessibility problems",
            description =
                    "Reports missing tags, title, language, image and form field descriptions,"
                            + " headings, table headers, tab order, bookmarks and text layer, plus the"
                            + " PDF/UA-1 rules that fail. The check is automatic, so a clean report"
                            + " does not prove that a document is accessible. Input:PDF Output:JSON"
                            + " Type:SISO")
    public ResponseEntity<AccessibilityReport> checkAccessibility(@ModelAttribute PDFFile request)
            throws IOException {
        try (TempFile pdf = tempFileManager.createManagedTempFile(".pdf")) {
            request.getFileInput().transferTo(pdf.getFile().toPath());
            try (PDDocument document = pdfDocumentFactory.load(pdf.getFile(), true)) {
                return ResponseEntity.ok(accessibilityService.check(document, pdf.getFile()));
            }
        }
    }

    @AutoJobPostMapping(
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE,
            value = "/fix-accessibility",
            queueable = true)
    @StandardPdfResponse
    @Operation(
            summary = "Fix the accessibility settings of a PDF",
            description =
                    "Sets the document title and language, makes viewers show the title, and makes"
                            + " the Tab key follow the structure of tagged pages. It does not add"
                            + " tags or descriptions, and does not make a document PDF/UA compliant"
                            + " by itself. Input:PDF Output:PDF Type:SISO")
    public ResponseEntity<byte[]> fixAccessibility(@ModelAttribute FixAccessibilityRequest request)
            throws IOException {
        try (PDDocument document = pdfDocumentFactory.load(request)) {
            accessibilityService.fix(document, request.getTitle(), request.getLanguage());
            return WebResponseUtils.pdfDocToWebResponse(
                    document,
                    GeneralUtils.generateFilename(
                            request.getFileInput().getOriginalFilename(),
                            "_accessibility_fixed.pdf"));
        }
    }
}
