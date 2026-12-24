package stirling.software.SPDF.controller.api.security;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;

import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;

import jakarta.servlet.http.HttpServletRequest;

import lombok.RequiredArgsConstructor;

import stirling.software.SPDF.config.swagger.FileResponse;
import stirling.software.SPDF.model.api.esign.ESignatureActionResponse;
import stirling.software.SPDF.model.api.esign.ESignatureAuditEventView;
import stirling.software.SPDF.model.api.esign.ESignatureBulkTemplateRequest;
import stirling.software.SPDF.model.api.esign.ESignatureBulkTemplateResponse;
import stirling.software.SPDF.model.api.esign.ESignatureCancelRequest;
import stirling.software.SPDF.model.api.esign.ESignatureCreateRequest;
import stirling.software.SPDF.model.api.esign.ESignatureDeclineRequest;
import stirling.software.SPDF.model.api.esign.ESignatureDueReminder;
import stirling.software.SPDF.model.api.esign.ESignatureEvidenceView;
import stirling.software.SPDF.model.api.esign.ESignatureNotification;
import stirling.software.SPDF.model.api.esign.ESignatureRecipientRequest;
import stirling.software.SPDF.model.api.esign.ESignatureReminderRequest;
import stirling.software.SPDF.model.api.esign.ESignatureRequestView;
import stirling.software.SPDF.model.api.esign.ESignatureSendRequest;
import stirling.software.SPDF.model.api.esign.ESignatureSignRequest;
import stirling.software.SPDF.model.api.esign.ESignatureTemplateCreateRequest;
import stirling.software.SPDF.model.api.esign.ESignatureTemplateInstantiateRequest;
import stirling.software.SPDF.model.api.esign.ESignatureTokenContext;
import stirling.software.SPDF.model.esign.ESignatureTemplate;
import stirling.software.SPDF.model.esign.ESignatureWorkflow.WebhookDelivery;
import stirling.software.SPDF.service.ESignatureTemplateService;
import stirling.software.SPDF.service.ESignatureWorkflowService;
import stirling.software.SPDF.service.ESignatureWorkflowService.ActorContext;
import stirling.software.SPDF.service.SigningClientAddressResolver;
import stirling.software.SPDF.service.SigningOtpService;
import stirling.software.common.annotations.api.SecurityApi;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@SecurityApi
@RequiredArgsConstructor
public class ESignatureWorkflowController {

    private static final TypeReference<List<ESignatureRecipientRequest>> RECIPIENT_LIST_TYPE =
            new TypeReference<>() {};
    private static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";

    private final ESignatureWorkflowService workflowService;
    private final ESignatureTemplateService templateService;
    private final ObjectMapper objectMapper;
    private final SigningClientAddressResolver clientAddressResolver;

    @PostMapping(value = "/e-sign/templates", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ApiResponse(responseCode = "201", description = "The new template", useReturnTypeSchema = true)
    @Operation(
            summary = "Create a reusable e-signature template",
            description =
                    "Stores a validated source PDF together with recipient, field, routing, and"
                            + " reminder defaults. Suitable for API, n8n, and MCP clients.")
    public ResponseEntity<ESignatureTemplate> createTemplate(
            @Parameter(description = "The PDF to sign") @RequestParam("file") MultipartFile file,
            @Parameter(
                            description =
                                    "JSON object with name, description and defaults, where defaults takes the same properties as the request JSON of /e-sign/requests")
                    @RequestParam("template")
                    String templateJson,
            HttpServletRequest servletRequest)
            throws IOException {
        ESignatureTemplateCreateRequest request =
                objectMapper.readValue(templateJson, ESignatureTemplateCreateRequest.class);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(templateService.create(file, request, actor(servletRequest, null, null)));
    }

    @GetMapping("/e-sign/templates")
    @Operation(
            summary = "List reusable e-signature templates",
            description = "Lists the templates that the caller owns.")
    public ResponseEntity<List<ESignatureTemplate>> listTemplates(HttpServletRequest servletRequest)
            throws IOException {
        return ResponseEntity.ok(templateService.list(actor(servletRequest, null, null)));
    }

    @GetMapping("/e-sign/templates/{templateId}")
    @Operation(
            summary = "Get a reusable e-signature template",
            description = "Returns one template with its default recipients, fields and settings.")
    public ResponseEntity<ESignatureTemplate> getTemplate(
            @Parameter(description = "The template ID") @PathVariable String templateId,
            HttpServletRequest servletRequest)
            throws IOException {
        return ResponseEntity.ok(
                templateService.get(templateId, actor(servletRequest, null, null)));
    }

    @PostMapping("/e-sign/templates/{templateId}/requests")
    @ApiResponse(
            responseCode = "201",
            description = "The new draft request",
            useReturnTypeSchema = true)
    @Operation(
            summary = "Create an e-signature draft from a template",
            description =
                    "Creates a fresh draft using the stored PDF and defaults. Optional request"
                            + " overrides can replace recipients, fields, expiry, callback, and"
                            + " message values for bulk and automation workflows.")
    public ResponseEntity<ESignatureRequestView> instantiateTemplate(
            @Parameter(description = "The template ID") @PathVariable String templateId,
            @RequestBody(required = false) ESignatureTemplateInstantiateRequest request,
            HttpServletRequest servletRequest)
            throws IOException {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(
                        templateService.instantiate(
                                templateId, request, actor(servletRequest, null, null)));
    }

    @DeleteMapping("/e-sign/templates/{templateId}")
    @ApiResponse(responseCode = "204", description = "The template was deleted", content = @Content)
    @Operation(
            summary = "Delete an e-signature template",
            description =
                    "Permanently deletes a template. Requests already created from it are kept.")
    public ResponseEntity<Void> deleteTemplate(
            @Parameter(description = "The template ID") @PathVariable String templateId,
            HttpServletRequest servletRequest)
            throws IOException {
        templateService.delete(templateId, actor(servletRequest, null, null));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/e-sign/templates/{templateId}/bulk-requests")
    @ApiResponse(
            responseCode = "207",
            description = "The result of each row",
            useReturnTypeSchema = true)
    @Operation(
            summary = "Create or send many e-signature requests from a template",
            description =
                    "Processes up to 500 independent template rows and returns a result for each."
                            + " Successful rows are retained when another row fails, making the"
                            + " endpoint suitable for CSV imports, n8n item lists, and MCP tools.")
    public ResponseEntity<ESignatureBulkTemplateResponse> instantiateTemplateBulk(
            @Parameter(description = "The template ID") @PathVariable String templateId,
            @RequestBody ESignatureBulkTemplateRequest request,
            HttpServletRequest servletRequest)
            throws IOException {
        if (!StringUtils.hasText(request.getPublicBaseUrl())) {
            request.setPublicBaseUrl(baseUrl(servletRequest));
        }
        return ResponseEntity.status(HttpStatus.MULTI_STATUS)
                .body(
                        templateService.instantiateBulk(
                                templateId, request, actor(servletRequest, null, null)));
    }

    @PostMapping(value = "/e-sign/requests", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ApiResponse(
            responseCode = "201",
            description = "The new draft request",
            useReturnTypeSchema = true)
    @Operation(
            summary = "Create an e-signature workflow",
            description =
                    "Stores a PDF and creates a trackable e-signature request with recipients,"
                            + " reminders, signing order, and audit trail. n8n can send a"
                            + " multipart request with a PDF file and either a JSON request part or"
                            + " form fields. Input:PDF Output:JSON Type:SISO")
    public ResponseEntity<ESignatureRequestView> createRequest(
            @Parameter(description = "The PDF to sign") @RequestParam("file") MultipartFile file,
            @Parameter(
                            description =
                                    "The whole request as JSON, including recipients, fields and anchors. When given, the other parameters are ignored")
                    @RequestParam(value = "request", required = false)
                    String requestJson,
            @Parameter(description = "Title of the request, shown to recipients")
                    @RequestParam(value = "title", required = false)
                    String title,
            @Parameter(description = "Message to the recipients")
                    @RequestParam(value = "message", required = false)
                    String message,
            @Parameter(description = "Name of the person asking for signatures")
                    @RequestParam(value = "requesterName", required = false)
                    String requesterName,
            @Parameter(description = "Email address of the person asking for signatures")
                    @RequestParam(value = "requesterEmail", required = false)
                    String requesterEmail,
            @Parameter(
                            description =
                                    "JSON array of recipients, each with at least a name and an email. Required unless request is given")
                    @RequestParam(value = "recipients", required = false)
                    String recipientsJson,
            @Parameter(
                            description =
                                    "Public address of this server, used to build the signing links. Defaults to the address of this call")
                    @RequestParam(value = "publicBaseUrl", required = false)
                    String publicBaseUrl,
            @Parameter(
                            description =
                                    "Address that receives an HTTP callback for each event of the request")
                    @RequestParam(value = "callbackUrl", required = false)
                    String callbackUrl,
            @Parameter(
                            description =
                                    "When the request expires, in ISO-8601 UTC, such as 2026-07-04T12:00:00Z. Must be in the future")
                    @RequestParam(value = "expiresAt", required = false)
                    String expiresAt,
            @Parameter(
                            description =
                                    "Ask recipients one after another, by their signingOrder number, instead of all at once")
                    @RequestParam(value = "signingOrder", defaultValue = "false")
                    boolean signingOrder,
            @Parameter(description = "Whether reminders may be sent")
                    @RequestParam(value = "remindersEnabled", defaultValue = "true")
                    boolean remindersEnabled,
            @Parameter(description = "Hours between reminders, at least 1")
                    @RequestParam(value = "reminderIntervalHours", required = false)
                    Integer reminderIntervalHours,
            HttpServletRequest servletRequest)
            throws IOException {
        ESignatureCreateRequest request =
                parseCreateRequest(
                        requestJson,
                        title,
                        message,
                        requesterName,
                        requesterEmail,
                        recipientsJson,
                        publicBaseUrl,
                        callbackUrl,
                        expiresAt,
                        signingOrder,
                        remindersEnabled,
                        reminderIntervalHours);
        if (!StringUtils.hasText(request.getPublicBaseUrl())) {
            request.setPublicBaseUrl(baseUrl(servletRequest));
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(workflowService.createRequest(file, request, actor(servletRequest, request)));
    }

    @GetMapping("/e-sign/requests")
    @Operation(
            summary = "List e-signature workflows",
            description =
                    "Lists the caller's e-signature requests, newest first, optionally by status.")
    public ResponseEntity<List<ESignatureRequestView>> listRequests(
            @Parameter(
                            description =
                                    "Only list requests with this status: DRAFT, SENT, IN_PROGRESS, COMPLETED, DECLINED, CANCELLED, EXPIRED or ARCHIVED")
                    @RequestParam(value = "status", required = false)
                    String status,
            HttpServletRequest servletRequest)
            throws IOException {
        return ResponseEntity.ok(
                workflowService.listRequests(status, actor(servletRequest, null, null)));
    }

    @GetMapping("/e-sign/requests/{requestId}")
    @Operation(
            summary = "Get e-signature workflow status",
            description = "Returns the status of one request, with its recipients and fields.")
    public ResponseEntity<ESignatureRequestView> getRequest(
            @Parameter(description = "The e-signature request ID") @PathVariable String requestId,
            HttpServletRequest servletRequest)
            throws IOException {
        return ResponseEntity.ok(
                workflowService.getRequest(requestId, actor(servletRequest, null, null)));
    }

    @PostMapping("/e-sign/requests/{requestId}/send")
    @Operation(
            summary = "Issue signing links for recipients",
            description =
                    "Moves a workflow into sent state and returns per-recipient notification"
                            + " payloads. n8n can use the returned signingUrl/token values to send"
                            + " email, SMS, or Teams messages.")
    public ResponseEntity<ESignatureActionResponse> sendRequest(
            @Parameter(description = "The e-signature request ID") @PathVariable String requestId,
            @RequestBody(required = false) ESignatureSendRequest request,
            @Parameter(
                            description =
                                    "Unique key for this action. Repeating the call with the same key returns the stored result instead of acting twice")
                    @RequestHeader(value = IDEMPOTENCY_KEY_HEADER, required = false)
                    String idempotencyKey,
            HttpServletRequest servletRequest)
            throws IOException {
        if (request == null) {
            request = new ESignatureSendRequest();
        }
        if (!StringUtils.hasText(request.getIdempotencyKey())) {
            request.setIdempotencyKey(idempotencyKey);
        }
        if (!StringUtils.hasText(request.getPublicBaseUrl())) {
            request.setPublicBaseUrl(baseUrl(servletRequest));
        }
        return ResponseEntity.ok(
                workflowService.sendRequest(requestId, request, actor(servletRequest, null, null)));
    }

    @PostMapping("/e-sign/requests/{requestId}/reminders")
    @Operation(
            summary = "Issue reminders for one e-signature workflow",
            description =
                    "Creates a new signing notification for each recipient who was sent the request and has not signed or declined. Delivers it when a provider is configured.")
    public ResponseEntity<ESignatureActionResponse> sendReminders(
            @Parameter(description = "The e-signature request ID") @PathVariable String requestId,
            @RequestBody(required = false) ESignatureReminderRequest request,
            HttpServletRequest servletRequest)
            throws IOException {
        if (request == null) {
            request = new ESignatureReminderRequest();
        }
        if (!StringUtils.hasText(request.getPublicBaseUrl())) {
            request.setPublicBaseUrl(baseUrl(servletRequest));
        }
        return ResponseEntity.ok(
                workflowService.sendReminders(
                        requestId, request, actor(servletRequest, null, null)));
    }

    @GetMapping("/e-sign/reminders/due")
    @Operation(
            summary = "List due e-signature reminders",
            description = "Lists the recipients whose reminder time has passed. Sends nothing.")
    public ResponseEntity<List<ESignatureDueReminder>> getDueReminders() throws IOException {
        return ResponseEntity.ok(workflowService.getDueReminders());
    }

    @PostMapping("/e-sign/reminders/due")
    @Operation(
            summary = "Issue all due e-signature reminders",
            description =
                    "Returns notification payloads and records reminder audit events. Intended for"
                            + " n8n cron workflows.")
    public ResponseEntity<List<ESignatureNotification>> sendDueReminders(
            @RequestBody(required = false) ESignatureReminderRequest request,
            HttpServletRequest servletRequest)
            throws IOException {
        if (request == null) {
            request = new ESignatureReminderRequest();
        }
        request.setOnlyDue(true);
        if (!StringUtils.hasText(request.getPublicBaseUrl())) {
            request.setPublicBaseUrl(baseUrl(servletRequest));
        }
        return ResponseEntity.ok(
                workflowService.sendDueReminders(request, actor(servletRequest, null, null)));
    }

    @GetMapping("/e-sign/requests/{requestId}/audit")
    @Operation(
            summary = "Get e-signature audit trail",
            description = "Lists every recorded event of one request in order, each with its hash.")
    public ResponseEntity<List<ESignatureAuditEventView>> getAuditTrail(
            @Parameter(description = "The e-signature request ID") @PathVariable String requestId,
            HttpServletRequest servletRequest)
            throws IOException {
        return ResponseEntity.ok(
                workflowService.getAuditTrail(requestId, actor(servletRequest, null, null)));
    }

    @GetMapping("/e-sign/requests/{requestId}/evidence")
    @Operation(
            summary = "Get tamper-evident signature workflow evidence",
            description =
                    "Returns the document hash, the recipients, the audit trail and whether the audit trail is intact.")
    public ResponseEntity<ESignatureEvidenceView> getEvidence(
            @Parameter(description = "The e-signature request ID") @PathVariable String requestId,
            HttpServletRequest servletRequest)
            throws IOException {
        return ResponseEntity.ok(
                workflowService.getEvidence(requestId, actor(servletRequest, null, null)));
    }

    @GetMapping(
            value = "/e-sign/requests/{requestId}/evidence.pdf",
            produces = MediaType.APPLICATION_PDF_VALUE)
    @FileResponse(value = "application/pdf", description = "The evidence report")
    @Operation(
            summary = "Download the signature workflow evidence certificate",
            description = "Returns the evidence of one request as a PDF report.")
    public ResponseEntity<byte[]> downloadEvidencePdf(
            @Parameter(description = "The e-signature request ID") @PathVariable String requestId,
            HttpServletRequest servletRequest)
            throws IOException {
        byte[] report =
                workflowService.generateEvidencePdf(requestId, actor(servletRequest, null, null));
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .contentLength(report.length)
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename("signature-evidence-" + requestId + ".pdf")
                                .build()
                                .toString())
                .body(report);
    }

    @GetMapping("/e-sign/events")
    @Operation(
            summary = "List e-signature audit events for automation polling",
            description =
                    "Lists the audit events of all the caller's requests, oldest first. Poll with since to get only new events.")
    public ResponseEntity<List<ESignatureAuditEventView>> listEvents(
            @Parameter(
                            description =
                                    "Only list events after this time, in ISO-8601 UTC, such as 2026-07-04T12:00:00Z")
                    @RequestParam(value = "since", required = false)
                    String since,
            @Parameter(
                            description =
                                    "Only list events of this type, such as REQUEST_SENT, RECIPIENT_SIGNED or REQUEST_COMPLETED")
                    @RequestParam(value = "type", required = false)
                    String type,
            HttpServletRequest servletRequest)
            throws IOException {
        return ResponseEntity.ok(
                workflowService.listEvents(
                        parseInstant(since), type, actor(servletRequest, null, null)));
    }

    @PostMapping("/e-sign/webhooks/due")
    @Operation(
            summary = "Deliver pending e-signature webhooks",
            description =
                    "Processes persisted callback events with bounded retries. Intended for a"
                            + " scheduled automation worker.")
    public ResponseEntity<List<WebhookDelivery>> processDueWebhooks(
            @Parameter(description = "The most callbacks to process, from 1 to 500")
                    @RequestParam(value = "limit", defaultValue = "100")
                    int limit,
            HttpServletRequest servletRequest)
            throws IOException {
        return ResponseEntity.ok(
                workflowService.processDueWebhooks(limit, actor(servletRequest, null, null)));
    }

    @PostMapping("/e-sign/requests/{requestId}/webhooks/retry")
    @Operation(
            summary = "Retry failed webhooks for an e-signature workflow",
            description =
                    "Tries again to deliver every failed callback of one request, and returns those attempts.")
    public ResponseEntity<List<WebhookDelivery>> retryWebhooks(
            @Parameter(description = "The e-signature request ID") @PathVariable String requestId,
            HttpServletRequest servletRequest)
            throws IOException {
        return ResponseEntity.ok(
                workflowService.retryWebhooks(requestId, actor(servletRequest, null, null)));
    }

    @GetMapping("/e-sign/requests/{requestId}/download")
    @FileResponse(value = "application/pdf", description = "The current PDF")
    @Operation(
            summary = "Download the PDF attached to an e-signature workflow",
            description = "Returns the current PDF, with all signatures applied so far.")
    public ResponseEntity<InputStreamResource> downloadRequestDocument(
            @Parameter(description = "The e-signature request ID") @PathVariable String requestId,
            HttpServletRequest servletRequest)
            throws IOException {
        ActorContext actor = actor(servletRequest, null, null);
        Path documentPath = workflowService.getDocumentPath(requestId, actor);
        return streamPdf(documentPath, workflowService.getOriginalFilename(requestId, actor));
    }

    @PostMapping("/e-sign/requests/{requestId}/cancel")
    @Operation(
            summary = "Cancel an e-signature workflow",
            description = "Stops a request that is not finished. Its signing links no longer work.")
    public ResponseEntity<ESignatureRequestView> cancel(
            @Parameter(description = "The e-signature request ID") @PathVariable String requestId,
            @RequestBody(required = false) ESignatureCancelRequest request,
            @Parameter(
                            description =
                                    "Unique key for this action. Repeating the call with the same key returns the stored result instead of acting twice")
                    @RequestHeader(value = IDEMPOTENCY_KEY_HEADER, required = false)
                    String idempotencyKey,
            HttpServletRequest servletRequest)
            throws IOException {
        if (request == null) {
            request = new ESignatureCancelRequest();
        }
        if (!StringUtils.hasText(request.getIdempotencyKey())) {
            request.setIdempotencyKey(idempotencyKey);
        }
        return ResponseEntity.ok(
                workflowService.cancel(requestId, request, actor(servletRequest, null, null)));
    }

    @PostMapping("/e-sign/requests/{requestId}/archive")
    @Operation(
            summary = "Archive a terminal e-signature workflow",
            description =
                    "Archives a request that is completed, declined, cancelled or expired. Archive a request before you delete it.")
    public ResponseEntity<ESignatureRequestView> archive(
            @Parameter(description = "The e-signature request ID") @PathVariable String requestId,
            HttpServletRequest servletRequest)
            throws IOException {
        return ResponseEntity.ok(
                workflowService.archive(requestId, actor(servletRequest, null, null)));
    }

    @DeleteMapping("/e-sign/requests/{requestId}")
    @ApiResponse(responseCode = "204", description = "The request was deleted", content = @Content)
    @Operation(
            summary = "Permanently delete an archived e-signature workflow",
            description =
                    "Deletes the request, its PDF and its audit trail. This cannot be undone. Only an archived request can be deleted; otherwise the answer is 409.")
    public ResponseEntity<Void> delete(
            @Parameter(description = "The e-signature request ID") @PathVariable String requestId,
            HttpServletRequest servletRequest)
            throws IOException {
        workflowService.delete(requestId, actor(servletRequest, null, null));
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/e-sign/recipients/{token}")
    @Operation(
            summary = "Get public signing context for a recipient token",
            description =
                    "Returns what one recipient needs to sign: the request, their own details and their fields. The token is the only credential.")
    public ResponseEntity<ESignatureTokenContext> getTokenContext(
            @Parameter(
                            description =
                                    "The recipient's signing token, from the signingUrl or token of a notification")
                    @PathVariable
                    String token)
            throws IOException {
        return ResponseEntity.ok(workflowService.getTokenContext(token));
    }

    @GetMapping("/e-sign/recipients/{token}/download")
    @FileResponse(value = "application/pdf", description = "The PDF to sign")
    @Operation(
            summary = "Download the PDF for a recipient signing token",
            description = "Returns the PDF that this recipient is asked to sign.")
    public ResponseEntity<InputStreamResource> downloadTokenDocument(
            @Parameter(
                            description =
                                    "The recipient's signing token, from the signingUrl or token of a notification")
                    @PathVariable
                    String token,
            @Parameter(
                            description =
                                    "The recipient's access code, when their authentication method is accessCode")
                    @RequestHeader(value = "X-Signing-Access-Code", required = false)
                    String accessCode)
            throws IOException {
        ESignatureWorkflowService.DocumentDownload download =
                workflowService.getDocumentForToken(token, accessCode);
        return streamPdf(download.getPath(), download.getFilename());
    }

    @PostMapping("/e-sign/recipients/{token}/viewed")
    @Operation(
            summary = "Mark an e-signature recipient as viewed",
            description = "Records in the audit trail that the recipient opened the document.")
    public ResponseEntity<ESignatureActionResponse> markViewed(
            @Parameter(
                            description =
                                    "The recipient's signing token, from the signingUrl or token of a notification")
                    @PathVariable
                    String token,
            @Parameter(
                            description =
                                    "The recipient's access code, when their authentication method is accessCode")
                    @RequestHeader(value = "X-Signing-Access-Code", required = false)
                    String accessCode,
            HttpServletRequest servletRequest)
            throws IOException {
        return ResponseEntity.ok(
                workflowService.markViewed(token, accessCode, actor(servletRequest, null, null)));
    }

    @PostMapping("/e-sign/recipients/{token}/sign")
    @Operation(
            summary = "Complete a recipient signature step",
            description =
                    "Fills in the recipient's fields, applies their signature to the PDF and records it. Needs consentAccepted, and their access code or one-use code when their authentication method asks for one.")
    public ResponseEntity<ESignatureActionResponse> sign(
            @Parameter(
                            description =
                                    "The recipient's signing token, from the signingUrl or token of a notification")
                    @PathVariable
                    String token,
            @RequestBody ESignatureSignRequest request,
            @Parameter(
                            description =
                                    "Unique key for this action. Repeating the call with the same key returns the stored result instead of acting twice")
                    @RequestHeader(value = IDEMPOTENCY_KEY_HEADER, required = false)
                    String idempotencyKey,
            HttpServletRequest servletRequest)
            throws IOException {
        if (!StringUtils.hasText(request.getIdempotencyKey())) {
            request.setIdempotencyKey(idempotencyKey);
        }
        return ResponseEntity.ok(
                workflowService.sign(token, request, actor(servletRequest, null, null)));
    }

    @PostMapping("/e-sign/recipients/{token}/otp")
    @Operation(
            summary = "Send a one-use code bound to the reviewed document and consent",
            description =
                    "Emails a one-use code to a recipient whose authentication method is emailOtp. Send the same body as for sign: the code works only for that exact content, and expires in 5 minutes.")
    public ResponseEntity<SigningOtpService.Challenge> issueSigningOtp(
            @Parameter(
                            description =
                                    "The recipient's signing token, from the signingUrl or token of a notification")
                    @PathVariable
                    String token,
            @RequestBody ESignatureSignRequest request)
            throws IOException {
        return ResponseEntity.ok(workflowService.issueSigningOtp(token, request));
    }

    @PostMapping("/e-sign/recipients/{token}/decline")
    @Operation(
            summary = "Decline a recipient signature request",
            description = "Records that the recipient refuses to sign, which ends the request.")
    public ResponseEntity<ESignatureActionResponse> decline(
            @Parameter(
                            description =
                                    "The recipient's signing token, from the signingUrl or token of a notification")
                    @PathVariable
                    String token,
            @RequestBody(required = false) ESignatureDeclineRequest request,
            @Parameter(
                            description =
                                    "Unique key for this action. Repeating the call with the same key returns the stored result instead of acting twice")
                    @RequestHeader(value = IDEMPOTENCY_KEY_HEADER, required = false)
                    String idempotencyKey,
            HttpServletRequest servletRequest)
            throws IOException {
        if (request == null) {
            request = new ESignatureDeclineRequest();
        }
        if (!StringUtils.hasText(request.getIdempotencyKey())) {
            request.setIdempotencyKey(idempotencyKey);
        }
        return ResponseEntity.ok(
                workflowService.decline(token, request, actor(servletRequest, null, null)));
    }

    private ESignatureCreateRequest parseCreateRequest(
            String requestJson,
            String title,
            String message,
            String requesterName,
            String requesterEmail,
            String recipientsJson,
            String publicBaseUrl,
            String callbackUrl,
            String expiresAt,
            boolean signingOrder,
            boolean remindersEnabled,
            Integer reminderIntervalHours)
            throws IOException {
        if (StringUtils.hasText(requestJson)) {
            return objectMapper.readValue(requestJson, ESignatureCreateRequest.class);
        }
        ESignatureCreateRequest request = new ESignatureCreateRequest();
        request.setTitle(title);
        request.setMessage(message);
        request.setRequesterName(requesterName);
        request.setRequesterEmail(requesterEmail);
        request.setPublicBaseUrl(publicBaseUrl);
        request.setCallbackUrl(callbackUrl);
        request.setSigningOrder(signingOrder);
        request.setRemindersEnabled(remindersEnabled);
        request.setReminderIntervalHours(reminderIntervalHours);
        request.setExpiresAt(parseInstant(expiresAt));
        if (StringUtils.hasText(recipientsJson)) {
            request.setRecipients(objectMapper.readValue(recipientsJson, RECIPIENT_LIST_TYPE));
        }
        return request;
    }

    private Instant parseInstant(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException e) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Timestamp must be ISO-8601 UTC, for example 2026-07-04T12:00:00Z");
        }
    }

    private ResponseEntity<InputStreamResource> streamPdf(Path documentPath, String filename)
            throws IOException {
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .contentLength(Files.size(documentPath))
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(filename).build().toString())
                .body(new InputStreamResource(Files.newInputStream(documentPath)));
    }

    private ActorContext actor(HttpServletRequest request, ESignatureCreateRequest createRequest) {
        return actor(
                request,
                createRequest == null ? null : createRequest.getRequesterName(),
                createRequest == null ? null : createRequest.getRequesterEmail());
    }

    private ActorContext actor(HttpServletRequest request, String actorName, String actorEmail) {
        String principalId =
                request.getUserPrincipal() == null ? null : request.getUserPrincipal().getName();
        return new ActorContext(
                actorName,
                actorEmail,
                clientAddressResolver.resolve(request),
                request.getHeader("User-Agent"),
                principalId);
    }

    private String baseUrl(HttpServletRequest request) {
        String forwardedProto = request.getHeader("X-Forwarded-Proto");
        String scheme = StringUtils.hasText(forwardedProto) ? forwardedProto : request.getScheme();
        String forwardedHost = request.getHeader("X-Forwarded-Host");
        String host =
                StringUtils.hasText(forwardedHost) ? forwardedHost : request.getHeader("Host");
        if (StringUtils.hasText(host)) {
            return scheme + "://" + host;
        }
        int port = request.getServerPort();
        boolean defaultPort =
                ("http".equalsIgnoreCase(scheme) && port == 80)
                        || ("https".equalsIgnoreCase(scheme) && port == 443);
        return scheme + "://" + request.getServerName() + (defaultPort ? "" : ":" + port);
    }
}
