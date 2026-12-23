package stirling.software.SPDF.controller.api.security;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.examples.signature.ValidationTimeStamp;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.digitalsignature.PDSignature;
import org.apache.pdfbox.pdmodel.interactive.digitalsignature.SignatureOptions;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import io.swagger.v3.oas.annotations.Operation;

import lombok.RequiredArgsConstructor;

import stirling.software.SPDF.config.swagger.StandardPdfResponse;
import stirling.software.SPDF.model.api.security.TimestampPdfRequest;
import stirling.software.common.annotations.AutoJobPostMapping;
import stirling.software.common.annotations.api.SecurityApi;
import stirling.software.common.model.ApplicationProperties;
import stirling.software.common.service.CustomPDFDocumentFactory;
import stirling.software.common.util.ExceptionUtils;
import stirling.software.common.util.GeneralUtils;
import stirling.software.common.util.TempFile;
import stirling.software.common.util.TempFileManager;
import stirling.software.common.util.WebResponseUtils;

@SecurityApi
@RequiredArgsConstructor
public class TimestampController {

    /** Built-in TSA presets, also served to the frontend through app-config. */
    public static final List<Map<String, String>> TSA_PRESETS =
            List.of(
                    Map.of("label", "DigiCert", "url", "http://timestamp.digicert.com"),
                    Map.of("label", "Sectigo", "url", "http://timestamp.sectigo.com"),
                    Map.of("label", "SSL.com", "url", "http://ts.ssl.com"),
                    Map.of("label", "FreeTSA", "url", "https://freetsa.org/tsr"),
                    Map.of("label", "MeSign", "url", "http://tsa.mesign.com"));

    /** PDFBox reserves about 9 KB by default, which some TSA certificate chains exceed. */
    private static final int TIMESTAMP_SIZE = 32 * 1024;

    private final CustomPDFDocumentFactory pdfDocumentFactory;
    private final ApplicationProperties applicationProperties;
    private final TempFileManager tempFileManager;

    @AutoJobPostMapping(
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE,
            value = "/timestamp-pdf",
            queueable = true)
    @StandardPdfResponse
    @Operation(
            summary = "Add an RFC 3161 document timestamp to a PDF",
            description =
                    "Asks a Time Stamp Authority (TSA) for a timestamp token and embeds it in the"
                            + " PDF as proof that the document existed at that time. Only a SHA-256"
                            + " hash of the document is sent to the TSA. Existing signatures stay"
                            + " valid. Run this last, because any later edit invalidates the"
                            + " timestamp. Input:PDF Output:PDF Type:SISO")
    public ResponseEntity<StreamingResponseBody> timestampPdf(
            @ModelAttribute TimestampPdfRequest request) throws Exception {
        MultipartFile inputFile = request.getFileInput();
        String tsaUrl = resolveTsaUrl(request.getTsaUrl());

        TempFile output = tempFileManager.createManagedTempFile(".pdf");
        // Loaded read-only so the original bytes, and any signature over them, stay untouched
        try (PDDocument document = pdfDocumentFactory.load(inputFile, true);
                SignatureOptions options = new SignatureOptions();
                OutputStream outputStream = Files.newOutputStream(output.getFile().toPath())) {
            PDSignature timestamp = new PDSignature();
            timestamp.setType(COSName.DOC_TIME_STAMP);
            timestamp.setFilter(PDSignature.FILTER_ADOBE_PPKLITE);
            timestamp.setSubFilter(COSName.getPDFName("ETSI.RFC3161"));
            timestamp.setSignDate(Calendar.getInstance());
            options.setPreferredSignatureSize(TIMESTAMP_SIZE);

            ValidationTimeStamp tsaClient = new ValidationTimeStamp(tsaUrl);
            document.addSignature(
                    timestamp,
                    content -> {
                        try {
                            return tsaClient.getTimeStampToken(content);
                        } catch (IOException e) {
                            throw new TimestampServerException(tsaUrl, e);
                        }
                    },
                    options);
            document.saveIncremental(outputStream);
        } catch (Exception e) {
            output.close();
            throw e;
        }

        return WebResponseUtils.pdfFileToWebResponse(
                output,
                GeneralUtils.generateFilename(inputFile.getOriginalFilename(), "_timestamped.pdf"));
    }

    /** Typed, so that the job runner passes its message on to the caller. */
    static class TimestampServerException extends ExceptionUtils.BaseAppException {
        TimestampServerException(String tsaUrl, IOException cause) {
            super(
                    "No timestamp was received from "
                            + tsaUrl
                            + ". Check that this server can reach it, or choose another timestamp"
                            + " server.",
                    cause,
                    "TIMESTAMP_SERVER");
        }
    }

    /**
     * Returns the allowed URL that matches the requested one. The configured value is returned, not
     * the caller's, so the server never contacts an address that an administrator did not approve.
     */
    private String resolveTsaUrl(String requested) {
        ApplicationProperties.Security.Timestamp config =
                applicationProperties.getSecurity().getTimestamp();
        List<String> allowed = new ArrayList<>();
        TSA_PRESETS.forEach(preset -> allowed.add(preset.get("url")));
        allowed.add(config.getDefaultTsaUrl());
        if (config.getCustomTsaUrls() != null) {
            allowed.addAll(config.getCustomTsaUrls());
        }

        String wanted =
                normalizeHttpUrl(
                        requested == null || requested.isBlank()
                                ? config.getDefaultTsaUrl()
                                : requested);
        return allowed.stream()
                .filter(url -> wanted != null && wanted.equals(normalizeHttpUrl(url)))
                .map(String::trim)
                .findFirst()
                .orElseThrow(
                        () ->
                                new IllegalArgumentException(
                                        "TSA URL is not in the allowed list. An administrator can"
                                                + " add it to security.timestamp.customTsaUrls in"
                                                + " settings.yml."));
    }

    /** Lower-cases the scheme and host. Returns null for anything that is not an HTTP(S) URL. */
    private static String normalizeHttpUrl(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        try {
            URI uri = URI.create(url.trim());
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (uri.getHost() == null || !("http".equals(scheme) || "https".equals(scheme))) {
                return null;
            }
            String path = uri.getRawPath() == null ? "" : uri.getRawPath();
            String query = uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery();
            return scheme
                    + "://"
                    + uri.getHost().toLowerCase(Locale.ROOT)
                    + (uri.getPort() == -1 ? "" : ":" + uri.getPort())
                    + ("/".equals(path) ? "" : path)
                    + query;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
