package stirling.software.SPDF.controller.api.misc;

import java.util.List;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.multipart.MultipartFile;

import io.github.pixee.security.Filenames;
import io.swagger.v3.oas.annotations.Operation;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import stirling.software.SPDF.config.swagger.StandardPdfResponse;
import stirling.software.SPDF.model.api.misc.CreatePortfolioRequest;
import stirling.software.SPDF.model.api.misc.FlattenPortfolioRequest;
import stirling.software.SPDF.service.PortfolioServiceInterface;
import stirling.software.common.annotations.AutoJobPostMapping;
import stirling.software.common.annotations.api.MiscApi;
import stirling.software.common.service.CustomPDFDocumentFactory;
import stirling.software.common.util.ExceptionUtils;
import stirling.software.common.util.GeneralUtils;
import stirling.software.common.util.WebResponseUtils;

@MiscApi
@Slf4j
@RequiredArgsConstructor
public class PortfolioController {

    private final CustomPDFDocumentFactory pdfDocumentFactory;

    private final PortfolioServiceInterface portfolioService;

    @AutoJobPostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE, value = "/create-portfolio")
    @StandardPdfResponse
    @Operation(
            summary = "Create a PDF Portfolio",
            description =
                    "This endpoint bundles one or more files into an Adobe PDF Portfolio"
                            + " (a PDF with a /Collection dictionary) behind a cover page. Input:ANY Output:PDF Type:MISO")
    public ResponseEntity<byte[]> createPortfolio(@ModelAttribute CreatePortfolioRequest request)
            throws Exception {
        List<MultipartFile> files = request.getFiles();
        validatePortfolioFiles(files);

        try (PDDocument document =
                portfolioService.createPortfolio(files, request.getCoverTitle())) {
            return WebResponseUtils.pdfDocToWebResponse(document, "portfolio.pdf");
        }
    }

    private void validatePortfolioFiles(List<MultipartFile> files) {
        if (files == null || files.isEmpty()) {
            throw ExceptionUtils.createIllegalArgumentException(
                    "error.portfolioFilesRequired", "At least one file is required");
        }

        final long maxFileSize = 50L * 1024 * 1024; // 50 MB per file
        final long maxTotalSize = 200L * 1024 * 1024; // 200 MB total

        long totalSize = 0;
        for (MultipartFile file : files) {
            if (file == null || file.isEmpty()) {
                throw ExceptionUtils.createIllegalArgumentException(
                        "error.attachmentEmpty", "Portfolio files cannot be null or empty");
            }
            if (file.getSize() > maxFileSize) {
                throw ExceptionUtils.createIllegalArgumentException(
                        "error.attachmentTooLarge",
                        "File ''{0}'' exceeds maximum size of {1} bytes",
                        file.getOriginalFilename(),
                        maxFileSize);
            }
            totalSize += file.getSize();
        }

        if (totalSize > maxTotalSize) {
            throw ExceptionUtils.createIllegalArgumentException(
                    "error.totalAttachmentsTooLarge",
                    "Total size {0} exceeds maximum of {1} bytes",
                    totalSize,
                    maxTotalSize);
        }
    }

    @AutoJobPostMapping(
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE,
            value = "/flatten-portfolio")
    @StandardPdfResponse
    @Operation(
            summary = "Flatten a PDF Portfolio",
            description =
                    "This endpoint removes the /Collection wrapper from a PDF Portfolio so it opens"
                            + " as a standard PDF, keeping the bundled files as attachments. Input:PDF Output:PDF Type:SISO")
    public ResponseEntity<byte[]> flattenPortfolio(@ModelAttribute FlattenPortfolioRequest request)
            throws Exception {
        try (PDDocument document = pdfDocumentFactory.load(request, false)) {
            if (!portfolioService.isPortfolio(document)) {
                throw ExceptionUtils.createIllegalArgumentException(
                        "error.notAPortfolio",
                        "The provided PDF is not a portfolio and cannot be flattened");
            }
            portfolioService.flattenPortfolio(document);

            return WebResponseUtils.pdfDocToWebResponse(
                    document,
                    GeneralUtils.generateFilename(
                            Filenames.toSimpleFileName(
                                    request.getFileInput().getOriginalFilename()),
                            "_flattened.pdf"));
        }
    }
}
