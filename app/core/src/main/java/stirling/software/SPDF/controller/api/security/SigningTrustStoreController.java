package stirling.software.SPDF.controller.api.security;

import java.io.IOException;
import java.util.List;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

import lombok.RequiredArgsConstructor;

import stirling.software.SPDF.config.swagger.FileResponse;
import stirling.software.SPDF.service.CertificateValidationService;
import stirling.software.SPDF.service.SigningTrustStoreService;
import stirling.software.SPDF.service.SigningTrustStoreService.TrustCertificate;

@RestController
@RequestMapping("/api/v1/admin/signing-trust")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Tag(name = "Admin - Signing Trust", description = "Manage PDF signature trust certificates")
public class SigningTrustStoreController {

    private final SigningTrustStoreService trustStoreService;
    private final CertificateValidationService validationService;

    @GetMapping
    @Operation(
            summary = "List managed PDF signature trust certificates",
            description =
                    "Lists the certificates that the server trusts when it validates PDF signatures. Administrators only.")
    public List<TrustCertificate> listCertificates() throws IOException {
        return trustStoreService.listCertificates();
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(
            summary = "Import an X.509 PDF signature trust certificate",
            description =
                    "Adds a certificate that the server trusts when it validates PDF signatures. Administrators only.")
    public TrustCertificate importCertificate(
            @Parameter(description = "The X.509 certificate file") @RequestParam("file")
                    MultipartFile file)
            throws Exception {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Certificate file is required");
        }
        TrustCertificate certificate = trustStoreService.importCertificate(file.getBytes());
        validationService.reloadManagedTrustCertificates();
        return certificate;
    }

    @GetMapping("/{fingerprint}")
    @FileResponse(value = "application/pkix-cert", description = "The X.509 certificate")
    @Operation(
            summary = "Export a managed trust certificate",
            description = "Downloads one trusted certificate. Administrators only.")
    public ResponseEntity<byte[]> exportCertificate(
            @Parameter(
                            description =
                                    "The certificate fingerprint, as listed by GET /api/v1/admin/signing-trust")
                    @PathVariable
                    String fingerprint)
            throws IOException {
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + fingerprint + ".cer\"")
                .contentType(MediaType.valueOf("application/pkix-cert"))
                .body(trustStoreService.exportCertificate(fingerprint));
    }

    @DeleteMapping("/{fingerprint}")
    @ApiResponse(
            responseCode = "204",
            description = "The certificate was deleted",
            content = @Content)
    @Operation(
            summary = "Delete a managed trust certificate",
            description =
                    "Stops trusting a certificate for PDF signature validation. Administrators only.")
    public ResponseEntity<Void> deleteCertificate(
            @Parameter(
                            description =
                                    "The certificate fingerprint, as listed by GET /api/v1/admin/signing-trust")
                    @PathVariable
                    String fingerprint)
            throws Exception {
        trustStoreService.deleteCertificate(fingerprint);
        validationService.reloadManagedTrustCertificates();
        return ResponseEntity.noContent().build();
    }
}
