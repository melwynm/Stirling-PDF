package stirling.software.SPDF.service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import io.github.pixee.security.Filenames;

import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

import stirling.software.SPDF.exception.CodedResponseStatusException;
import stirling.software.SPDF.model.api.esign.ESignatureActionResponse;
import stirling.software.SPDF.model.api.esign.ESignatureAuditEventView;
import stirling.software.SPDF.model.api.esign.ESignatureCancelRequest;
import stirling.software.SPDF.model.api.esign.ESignatureCreateRequest;
import stirling.software.SPDF.model.api.esign.ESignatureDeclineRequest;
import stirling.software.SPDF.model.api.esign.ESignatureDueReminder;
import stirling.software.SPDF.model.api.esign.ESignatureEvidenceView;
import stirling.software.SPDF.model.api.esign.ESignatureNotification;
import stirling.software.SPDF.model.api.esign.ESignatureRecipientRequest;
import stirling.software.SPDF.model.api.esign.ESignatureRecipientView;
import stirling.software.SPDF.model.api.esign.ESignatureReminderRequest;
import stirling.software.SPDF.model.api.esign.ESignatureRequestView;
import stirling.software.SPDF.model.api.esign.ESignatureSendRequest;
import stirling.software.SPDF.model.api.esign.ESignatureSignRequest;
import stirling.software.SPDF.model.api.esign.ESignatureTokenContext;
import stirling.software.SPDF.model.esign.ESignatureErrorCode;
import stirling.software.SPDF.model.esign.ESignatureWorkflow;
import stirling.software.SPDF.model.esign.ESignatureWorkflow.AuditEvent;
import stirling.software.SPDF.model.esign.ESignatureWorkflow.AuditEventType;
import stirling.software.SPDF.model.esign.ESignatureWorkflow.CompletedAction;
import stirling.software.SPDF.model.esign.ESignatureWorkflow.WebhookDelivery;
import stirling.software.SPDF.model.esign.ESignatureWorkflow.WebhookDeliveryStatus;
import stirling.software.SPDF.model.esign.ESignatureWorkflow.WorkflowStatus;
import stirling.software.SPDF.model.signing.SigningField;
import stirling.software.SPDF.model.signing.SigningModelValidator;
import stirling.software.SPDF.model.signing.SigningModelValidator.ValidationIssue;
import stirling.software.SPDF.model.signing.SigningRecipient;
import stirling.software.SPDF.model.signing.SigningRecipient.Authentication;
import stirling.software.SPDF.model.signing.SigningRecipient.DeliveryChannel;
import stirling.software.SPDF.model.signing.SigningRecipient.Method;
import stirling.software.SPDF.model.signing.SigningRecipient.Status;
import stirling.software.common.configuration.InstallationPathConfig;
import stirling.software.common.service.SigningNotificationProvider;
import stirling.software.common.service.SigningNotificationProvider.SigningNotificationMessage;
import stirling.software.common.util.RegexPatternUtils;

import tools.jackson.databind.ObjectMapper;

@Service
@Slf4j
public class ESignatureWorkflowService {

    private static final String METADATA_FILE = "metadata.json";
    private static final String DOCUMENT_FILE = "document.pdf";
    private static final int DEFAULT_REMINDER_INTERVAL_HOURS = 48;
    private static final int MAX_AUTHENTICATION_ATTEMPTS = 5;
    private static final long MAX_DOCUMENT_BYTES = 100L * 1024 * 1024 * 1024;
    private static final Duration DEFAULT_RETENTION_DURATION = Duration.ofDays(365);
    private static final Duration AUTHENTICATION_LOCK_DURATION = Duration.ofMinutes(15);
    private static final int MAX_WEBHOOK_ATTEMPTS = 8;
    // Longer than the connect and request timeouts of ESignatureWebhookService together
    private static final Duration WEBHOOK_CLAIM_DURATION = Duration.ofMinutes(1);
    private static final int MAX_NOTIFICATION_ATTEMPTS = 3;
    private static final int MAX_PREVIOUS_TOKENS = 10;
    private static final Pattern SAFE_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9-]+$");
    private static final Pattern PDF_EXTENSION_PATTERN = Pattern.compile("(?i).*\\.pdf$");
    private static final Pattern IDEMPOTENCY_KEY_PATTERN =
            Pattern.compile("^[A-Za-z0-9._:-]{1,128}$");
    private static final int MAX_COMPLETED_ACTIONS = 200;

    private final ObjectMapper objectMapper;
    private final ESignaturePdfService pdfService;
    private final SigningAnchorService anchorService;
    private final ESignatureWorkflowMigrationService migrationService;
    private final ESignatureWebhookService webhookService;
    private final Map<String, SigningNotificationProvider> notificationProviders;
    private final SecureRandom secureRandom = new SecureRandom();
    private final Path requestsPath;
    private final ESignatureRequestLocks locks;

    @Autowired
    public ESignatureWorkflowService(
            ObjectMapper objectMapper,
            ESignaturePdfService pdfService,
            ESignatureWebhookService webhookService,
            List<SigningNotificationProvider> notificationProviders) {
        this(
                objectMapper,
                Paths.get(
                        InstallationPathConfig.getCustomFilesPath(),
                        "e-signature-workflows",
                        "requests"),
                pdfService,
                new SigningAnchorService(),
                new ESignatureWorkflowMigrationService(),
                webhookService,
                notificationProviders);
    }

    ESignatureWorkflowService(ObjectMapper objectMapper, Path requestsPath) {
        this(
                objectMapper,
                requestsPath,
                new ESignaturePdfService(),
                new SigningAnchorService(),
                new ESignatureWorkflowMigrationService(),
                null,
                List.of());
    }

    ESignatureWorkflowService(
            ObjectMapper objectMapper, Path requestsPath, ESignaturePdfService pdfService) {
        this(
                objectMapper,
                requestsPath,
                pdfService,
                new SigningAnchorService(),
                new ESignatureWorkflowMigrationService(),
                null,
                List.of());
    }

    ESignatureWorkflowService(
            ObjectMapper objectMapper,
            Path requestsPath,
            ESignaturePdfService pdfService,
            ESignatureWebhookService webhookService) {
        this(
                objectMapper,
                requestsPath,
                pdfService,
                new SigningAnchorService(),
                new ESignatureWorkflowMigrationService(),
                webhookService,
                List.of());
    }

    ESignatureWorkflowService(
            ObjectMapper objectMapper,
            Path requestsPath,
            ESignaturePdfService pdfService,
            ESignatureWebhookService webhookService,
            List<SigningNotificationProvider> notificationProviders) {
        this(
                objectMapper,
                requestsPath,
                pdfService,
                new SigningAnchorService(),
                new ESignatureWorkflowMigrationService(),
                webhookService,
                notificationProviders);
    }

    ESignatureWorkflowService(
            ObjectMapper objectMapper,
            Path requestsPath,
            ESignaturePdfService pdfService,
            SigningAnchorService anchorService,
            ESignatureWorkflowMigrationService migrationService,
            ESignatureWebhookService webhookService,
            List<SigningNotificationProvider> notificationProviders) {
        this.objectMapper = objectMapper;
        this.requestsPath = requestsPath;
        this.locks = new ESignatureRequestLocks(requestsPath);
        this.pdfService = pdfService;
        this.anchorService = anchorService;
        this.migrationService = migrationService;
        this.webhookService = webhookService;
        this.notificationProviders =
                notificationProviders.stream()
                        .collect(
                                java.util.stream.Collectors.toUnmodifiableMap(
                                        provider -> provider.channel().toLowerCase(Locale.ROOT),
                                        provider -> provider,
                                        (first, ignored) -> first));
    }

    public ESignatureRequestView createRequest(
            MultipartFile file, ESignatureCreateRequest request, ActorContext actor)
            throws IOException {
        if (request == null) {
            request = new ESignatureCreateRequest();
        }
        ActorContext requestActor = actorOrSystem(actor);
        validatePdfFile(file);
        validateCreateRequest(request);

        Instant now = Instant.now();
        String requestId = UUID.randomUUID().toString();
        String originalFilename = sanitizeOriginalFilename(file.getOriginalFilename());

        ESignatureWorkflow workflow = new ESignatureWorkflow();
        workflow.setId(requestId);
        workflow.setOwnerId(requestActor.principalId());
        workflow.setTitle(defaultIfBlank(request.getTitle(), originalFilename));
        workflow.setMessage(request.getMessage());
        workflow.setRequesterName(request.getRequesterName());
        workflow.setRequesterEmail(request.getRequesterEmail());
        workflow.setOriginalFilename(originalFilename);
        workflow.setDocumentFileName(DOCUMENT_FILE);
        workflow.setCreatedAt(now);
        workflow.setUpdatedAt(now);
        workflow.setExpiresAt(request.getExpiresAt());
        workflow.setRetentionUntil(now.plus(DEFAULT_RETENTION_DURATION));
        workflow.setPublicBaseUrl(request.getPublicBaseUrl());
        workflow.setCallbackUrl(request.getCallbackUrl());
        workflow.setSigningOrder(request.isSigningOrder());
        workflow.setRemindersEnabled(request.isRemindersEnabled());
        workflow.setReminderIntervalHours(
                request.getReminderIntervalHours() == null
                        ? DEFAULT_REMINDER_INTERVAL_HOURS
                        : Math.max(1, request.getReminderIntervalHours()));

        int fallbackOrder = 1;
        for (ESignatureRecipientRequest recipientRequest : request.getRecipients()) {
            SigningRecipient recipient = new SigningRecipient();
            recipient.setId(requestedOrGeneratedId(recipientRequest.getId(), "recipient"));
            recipient.setName(recipientRequest.getName().trim());
            recipient.setEmail(recipientRequest.getEmail().trim().toLowerCase(Locale.ROOT));
            recipient.setPhoneNumber(recipientRequest.getPhoneNumber());
            recipient.setDeliveryChannel(
                    recipientRequest.getDeliveryChannel() == null
                            ? DeliveryChannel.EMAIL
                            : recipientRequest.getDeliveryChannel());
            recipient.setRole(recipientRequest.getRole());
            recipient.setSigningOrder(
                    recipientRequest.getSigningOrder() == null
                            ? fallbackOrder
                            : Math.max(1, recipientRequest.getSigningOrder()));
            recipient.setCreatedAt(now);
            Authentication authentication = new Authentication();
            Method authenticationMethod =
                    recipientRequest.getAuthenticationMethod() == null
                            ? Method.EMAIL_LINK
                            : recipientRequest.getAuthenticationMethod();
            authentication.setMethod(authenticationMethod);
            if (authenticationMethod == Method.ACCESS_CODE) {
                authentication.setAccessCodeHash(
                        SigningAccessCodeHasher.hash(recipientRequest.getAccessCode()));
            }
            recipient.setAuthentication(authentication);
            recipient.setMetadata(copyStringMap(recipientRequest.getMetadata()));
            workflow.getRecipients().add(recipient);
            fallbackOrder++;
        }
        List<SigningField> requestedFields = new ArrayList<>(request.getFields());
        if (request.getAnchors() != null && !request.getAnchors().isEmpty()) {
            requestedFields.addAll(anchorService.resolve(file.getBytes(), request.getAnchors()));
        }
        workflow.setFields(prepareSigningFields(requestedFields, workflow.getRecipients()));
        validateSigningModel(workflow.getRecipients(), workflow.getFields());

        Path requestPath = requestPath(requestId);
        Files.createDirectories(requestPath);
        Path documentPath = requestPath.resolve(DOCUMENT_FILE);
        verifyWithin(requestPath, documentPath);
        try (InputStream inputStream = file.getInputStream()) {
            Files.copy(inputStream, documentPath, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException e) {
            discardUnsavedRequest(requestPath, documentPath, e);
            throw e;
        }

        addAudit(
                workflow,
                AuditEventType.REQUEST_CREATED,
                null,
                requestActor.withFallback(request.getRequesterName(), request.getRequesterEmail()),
                "E-signature request created",
                Map.of("title", workflow.getTitle()));
        addAudit(
                workflow,
                AuditEventType.DOCUMENT_UPLOADED,
                null,
                requestActor,
                "Document uploaded for e-signature workflow",
                Map.of("filename", originalFilename, "storedFilename", DOCUMENT_FILE));
        for (SigningRecipient recipient : workflow.getRecipients()) {
            addAudit(
                    workflow,
                    AuditEventType.RECIPIENT_ADDED,
                    recipient.getId(),
                    requestActor,
                    "Recipient added",
                    Map.of("email", recipient.getEmail(), "name", recipient.getName()));
        }

        try {
            saveWorkflow(workflow);
        } catch (IOException | RuntimeException e) {
            discardUnsavedRequest(requestPath, documentPath, e);
            throw e;
        }
        return toView(workflow);
    }

    /** Without metadata nobody can see or delete the document, for example after a full disk. */
    private void discardUnsavedRequest(Path requestPath, Path documentPath, Exception cause) {
        try {
            Files.deleteIfExists(documentPath);
            Files.deleteIfExists(requestPath);
        } catch (IOException cleanupFailure) {
            cause.addSuppressed(cleanupFailure);
        }
    }

    void validateDraft(MultipartFile file, ESignatureCreateRequest request) throws IOException {
        validatePdfFile(file);
        validateCreateRequest(request);
        List<SigningRecipient> recipients = new ArrayList<>();
        int order = 1;
        for (ESignatureRecipientRequest source : request.getRecipients()) {
            SigningRecipient recipient = new SigningRecipient();
            recipient.setId(requestedOrGeneratedId(source.getId(), "recipient"));
            recipient.setName(source.getName());
            recipient.setEmail(source.getEmail());
            recipient.setRole(source.getRole());
            recipient.setSigningOrder(
                    source.getSigningOrder() == null ? order++ : source.getSigningOrder());
            recipients.add(recipient);
        }
        List<SigningField> requestedFields = new ArrayList<>(request.getFields());
        if (request.getAnchors() != null && !request.getAnchors().isEmpty()) {
            requestedFields.addAll(anchorService.resolve(file.getBytes(), request.getAnchors()));
        }
        validateSigningModel(recipients, prepareSigningFields(requestedFields, recipients));
    }

    String sanitizeWorkflowFilename(String filename) {
        return sanitizeOriginalFilename(filename);
    }

    public List<ESignatureRequestView> listRequests(String status) throws IOException {
        return listRequests(status, null);
    }

    public List<ESignatureRequestView> listRequests(String status, ActorContext actor)
            throws IOException {
        WorkflowStatus requestedStatus = parseWorkflowStatus(status);
        return listWorkflows().stream()
                .filter(workflow -> isOwnedBy(workflow, actor))
                .filter(
                        workflow ->
                                requestedStatus == null || workflow.getStatus() == requestedStatus)
                .sorted(Comparator.comparing(ESignatureWorkflow::getCreatedAt).reversed())
                .map(this::toView)
                .toList();
    }

    public ESignatureRequestView getRequest(String requestId) throws IOException {
        return toView(loadWorkflow(requestId));
    }

    public ESignatureRequestView getRequest(String requestId, ActorContext actor)
            throws IOException {
        ESignatureWorkflow workflow = loadWorkflow(requestId);
        ensureOwnedBy(workflow, actor);
        return toView(workflow);
    }

    public List<ESignatureAuditEventView> getAuditTrail(String requestId) throws IOException {
        ESignatureWorkflow workflow = loadWorkflow(requestId);
        return workflow.getAuditTrail().stream().map(this::toAuditView).toList();
    }

    public List<ESignatureAuditEventView> getAuditTrail(String requestId, ActorContext actor)
            throws IOException {
        ESignatureWorkflow workflow = loadWorkflow(requestId);
        ensureOwnedBy(workflow, actor);
        return workflow.getAuditTrail().stream().map(this::toAuditView).toList();
    }

    public ESignatureEvidenceView getEvidence(String requestId, ActorContext actor)
            throws IOException {
        ESignatureWorkflow workflow = loadWorkflow(requestId);
        ensureOwnedBy(workflow, actor);
        ESignatureEvidenceView evidence = new ESignatureEvidenceView();
        evidence.setRequestId(workflow.getId());
        evidence.setTitle(workflow.getTitle());
        evidence.setStatus(workflow.getStatus().name());
        evidence.setGeneratedAt(Instant.now());
        evidence.setAuditIntegrityValid(verifyAuditIntegrity(workflow));
        evidence.setAuditRootHash(
                workflow.getAuditTrail().isEmpty()
                        ? null
                        : workflow.getAuditTrail().getLast().getEventHash());
        evidence.setDocumentSha256(sha256(workflowDocumentPath(workflow)));
        evidence.setDocumentRevision(workflow.getDocumentRevision());
        evidence.setRecipients(
                workflow.getRecipients().stream().map(this::toRecipientView).toList());
        evidence.setAuditTrail(workflow.getAuditTrail().stream().map(this::toAuditView).toList());
        return evidence;
    }

    public byte[] generateEvidencePdf(String requestId, ActorContext actor) throws IOException {
        ESignatureEvidenceView evidence = getEvidence(requestId, actor);
        List<String> lines = new ArrayList<>();
        lines.add("SIGNATURE EVIDENCE REPORT");
        lines.add("Request: " + evidence.getTitle());
        lines.add("Request ID: " + evidence.getRequestId());
        lines.add("Status: " + evidence.getStatus());
        lines.add("Generated: " + evidence.getGeneratedAt());
        lines.add("Document SHA-256: " + evidence.getDocumentSha256());
        lines.add("Audit root SHA-256: " + evidence.getAuditRootHash());
        lines.add("Audit integrity: " + (evidence.isAuditIntegrityValid() ? "VALID" : "INVALID"));
        lines.add("");
        lines.add("RECIPIENTS");
        for (ESignatureRecipientView recipient : evidence.getRecipients()) {
            lines.add(
                    recipient.getName()
                            + " <"
                            + recipient.getEmail()
                            + "> - "
                            + recipient.getStatus());
        }
        lines.add("");
        lines.add("AUDIT EVENTS");
        for (ESignatureAuditEventView event : evidence.getAuditTrail()) {
            lines.add(event.getTimestamp() + "  " + event.getType() + "  " + event.getMessage());
            lines.add("  hash: " + event.getEventHash());
        }
        return createEvidencePdf(lines);
    }

    public List<ESignatureAuditEventView> listEvents(Instant since, String type)
            throws IOException {
        return listEvents(since, type, null);
    }

    public List<ESignatureAuditEventView> listEvents(Instant since, String type, ActorContext actor)
            throws IOException {
        AuditEventType eventType = parseAuditEventType(type);
        return listWorkflows().stream()
                .filter(workflow -> isOwnedBy(workflow, actor))
                .flatMap(workflow -> workflow.getAuditTrail().stream())
                .filter(event -> since == null || event.getTimestamp().isAfter(since))
                .filter(event -> eventType == null || event.getType() == eventType)
                .sorted(Comparator.comparing(AuditEvent::getTimestamp))
                .map(this::toAuditView)
                .toList();
    }

    /**
     * Delivers due webhooks. The receiver is called without the request lock, because a slow or
     * silent receiver would otherwise keep recipients from signing.
     */
    public List<WebhookDelivery> processDueWebhooks(int requestedLimit, ActorContext actor)
            throws IOException {
        if (webhookService == null) {
            return List.of();
        }
        int limit = Math.max(1, Math.min(requestedLimit, 500));
        List<WebhookDelivery> processed = new ArrayList<>();
        for (ESignatureWorkflow candidate : listWorkflows()) {
            if (!isOwnedBy(candidate, actor)) {
                continue;
            }
            if (candidate.getWebhookDeliveries().stream()
                    .noneMatch(delivery -> isWebhookDue(delivery, Instant.now()))) {
                continue;
            }
            deliverDueWebhooks(
                    candidate.getId(), delivery -> true, limit - processed.size(), processed);
            if (processed.size() >= limit) {
                break;
            }
        }
        return processed;
    }

    public List<WebhookDelivery> retryWebhooks(String requestId, ActorContext actor)
            throws IOException {
        if (webhookService == null) {
            return List.of();
        }
        Set<String> failed =
                withRequestLock(
                        requestId,
                        () -> {
                            ESignatureWorkflow workflow = loadWorkflow(requestId);
                            ensureOwnedBy(workflow, actor);
                            Instant now = Instant.now();
                            Set<String> ids = new HashSet<>();
                            for (WebhookDelivery delivery : workflow.getWebhookDeliveries()) {
                                if (delivery.getStatus() != WebhookDeliveryStatus.FAILED) {
                                    continue;
                                }
                                delivery.setStatus(WebhookDeliveryStatus.RETRYING);
                                delivery.setAttemptCount(0);
                                delivery.setNextAttemptAt(now);
                                delivery.setLastError(null);
                                ids.add(delivery.getId());
                            }
                            saveActivity(workflow);
                            return ids;
                        });
        List<WebhookDelivery> retried = new ArrayList<>();
        deliverDueWebhooks(
                requestId, delivery -> failed.contains(delivery.getId()), failed.size(), retried);
        return retried;
    }

    private void deliverDueWebhooks(
            String requestId,
            Predicate<WebhookDelivery> filter,
            int limit,
            List<WebhookDelivery> processed)
            throws IOException {
        for (int count = 0; count < limit; count++) {
            WebhookAttempt attempt = claimWebhook(requestId, filter);
            if (attempt == null) {
                return;
            }
            ESignatureWebhookService.DeliveryResult result =
                    webhookService.deliver(
                            attempt.callbackUrl(),
                            attempt.delivery().getEventId(),
                            attempt.delivery().getPayload());
            WebhookDelivery recorded = recordWebhookAttempt(requestId, attempt, result);
            if (recorded != null) {
                processed.add(recorded);
            }
            if (result.statusCode() == null && !result.delivered()) {
                // No answer at all: leave the other events of this request for the next run, so
                // that one silent receiver does not hold up everyone else's.
                return;
            }
        }
    }

    /**
     * Reserves the next due delivery by moving its next attempt past the longest possible call. No
     * other run sends it meanwhile, and it becomes due again if this process stops.
     */
    private WebhookAttempt claimWebhook(String requestId, Predicate<WebhookDelivery> filter)
            throws IOException {
        return withRequestLock(
                requestId,
                () -> {
                    if (!Files.exists(metadataPath(requestId))) {
                        return null;
                    }
                    ESignatureWorkflow workflow = loadWorkflow(requestId);
                    Instant now = Instant.now();
                    for (WebhookDelivery delivery : workflow.getWebhookDeliveries()) {
                        if (isWebhookDue(delivery, now) && filter.test(delivery)) {
                            delivery.setNextAttemptAt(now.plus(WEBHOOK_CLAIM_DURATION));
                            saveActivity(workflow);
                            return new WebhookAttempt(workflow.getCallbackUrl(), delivery, now);
                        }
                    }
                    return null;
                });
    }

    /** Returns the stored delivery, or null when the request was deleted during the call. */
    private WebhookDelivery recordWebhookAttempt(
            String requestId,
            WebhookAttempt attempt,
            ESignatureWebhookService.DeliveryResult result)
            throws IOException {
        return withRequestLock(
                requestId,
                () -> {
                    if (!Files.exists(metadataPath(requestId))) {
                        return null;
                    }
                    ESignatureWorkflow workflow = loadWorkflow(requestId);
                    for (WebhookDelivery delivery : workflow.getWebhookDeliveries()) {
                        if (delivery.getId().equals(attempt.delivery().getId())) {
                            applyWebhookResult(delivery, result, attempt.attemptedAt());
                            saveActivity(workflow);
                            return delivery;
                        }
                    }
                    return null;
                });
    }

    private record WebhookAttempt(
            String callbackUrl, WebhookDelivery delivery, Instant attemptedAt) {}

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void processWebhookOutbox() {
        try {
            processDueWebhooks(100, ActorContext.system());
        } catch (IOException | RuntimeException e) {
            log.warn("Unable to process the e-signature webhook outbox", e);
        }
    }

    public ESignatureActionResponse sendRequest(
            String requestId, ESignatureSendRequest request, ActorContext actor)
            throws IOException {
        ESignatureSendRequest sendRequest = request == null ? new ESignatureSendRequest() : request;
        ActorContext sender = actorOrSystem(actor);
        return withRequestLock(
                requestId,
                () -> {
                    ESignatureWorkflow workflow = loadWorkflow(requestId);
                    ensureOwnedBy(workflow, sender);
                    return completeAction(
                            workflow,
                            "send",
                            null,
                            sendRequest.getIdempotencyKey(),
                            sendRequest.getExpectedWorkflowRevision(),
                            sendFingerprint(sendRequest),
                            ESignatureActionResponse.class,
                            () -> applySend(workflow, sendRequest, sender));
                });
    }

    private ESignatureActionResponse applySend(
            ESignatureWorkflow workflow, ESignatureSendRequest request, ActorContext actor)
            throws IOException {
        ensureWorkflowCanContinue(workflow);
        ensureSignerFieldsAssigned(workflow);

        Instant now = Instant.now();
        if (StringUtils.hasText(request.getPublicBaseUrl())) {
            workflow.setPublicBaseUrl(request.getPublicBaseUrl());
        } else if (!StringUtils.hasText(workflow.getPublicBaseUrl())) {
            workflow.setPublicBaseUrl(request.getCallBaseUrl());
        }
        if (StringUtils.hasText(request.getMessage())) {
            workflow.setMessage(request.getMessage());
        }

        List<SigningRecipient> recipients =
                recipientsToNotify(workflow, request.getRecipientIds(), false);
        if (recipients.isEmpty()) {
            throw new CodedResponseStatusException(
                    HttpStatus.CONFLICT,
                    ESignatureErrorCode.RECIPIENT_STATE_INVALID,
                    "No recipients are currently eligible to be sent");
        }

        if (workflow.getStatus() == WorkflowStatus.DRAFT) {
            ESignatureWorkflowTransitions.transition(workflow, WorkflowStatus.SENT);
        }
        workflow.setSentAt(workflow.getSentAt() == null ? now : workflow.getSentAt());
        workflow.setUpdatedAt(now);
        addAudit(
                workflow,
                AuditEventType.REQUEST_SENT,
                null,
                actor,
                "E-signature request sent",
                Map.of("recipientCount", String.valueOf(recipients.size())));

        List<ESignatureNotification> notifications = new ArrayList<>();
        for (SigningRecipient recipient : recipients) {
            if (recipient.getStatus() == Status.PENDING) {
                ESignatureWorkflowTransitions.transition(recipient, Status.SENT);
            }
            recipient.setSentAt(recipient.getSentAt() == null ? now : recipient.getSentAt());
            ESignatureNotification notification =
                    createNotification(
                            workflow,
                            recipient,
                            request.getPublicBaseUrl(),
                            request.getMessage(),
                            request.isRotateTokens(),
                            "signature-request");
            notifications.add(notification);
            addAudit(
                    workflow,
                    AuditEventType.RECIPIENT_SENT,
                    recipient.getId(),
                    actor,
                    "Recipient signing link issued",
                    Map.of("email", recipient.getEmail()));
        }
        return actionResponse(workflow, notifications);
    }

    public List<ESignatureDueReminder> getDueReminders(ActorContext actor) throws IOException {
        Instant now = Instant.now();
        List<ESignatureDueReminder> dueReminders = new ArrayList<>();
        for (ESignatureWorkflow workflow : listWorkflows()) {
            if (!isOwnedBy(workflow, actor) || !isActiveWorkflow(workflow)) {
                continue;
            }
            for (SigningRecipient recipient : recipientsToNotify(workflow, List.of(), true)) {
                Optional<Instant> dueAt = reminderDueAt(workflow, recipient);
                if (dueAt.isPresent() && !dueAt.get().isAfter(now)) {
                    ESignatureDueReminder reminder = new ESignatureDueReminder();
                    reminder.setRequestId(workflow.getId());
                    reminder.setRecipientId(recipient.getId());
                    reminder.setRecipientName(recipient.getName());
                    reminder.setRecipientEmail(recipient.getEmail());
                    reminder.setDueAt(dueAt.get());
                    reminder.setReminderCount(recipient.getReminderCount());
                    dueReminders.add(reminder);
                }
            }
        }
        return dueReminders;
    }

    public List<ESignatureNotification> sendDueReminders(
            ESignatureReminderRequest request, ActorContext actor) throws IOException {
        ESignatureReminderRequest reminderRequest =
                request == null ? new ESignatureReminderRequest() : request;
        ActorContext sender = actorOrSystem(actor);
        List<ESignatureNotification> notifications = new ArrayList<>();
        for (ESignatureWorkflow candidate : listWorkflows()) {
            // The notifications carry signing links, so only the owner may have them.
            if (!isOwnedBy(candidate, sender)
                    || !isActiveWorkflow(candidate)
                    || !candidate.isRemindersEnabled()) {
                continue;
            }
            withRequestLock(
                    candidate.getId(),
                    () -> {
                        ESignatureWorkflow workflow = loadWorkflow(candidate.getId());
                        if (!isActiveWorkflow(workflow) || !workflow.isRemindersEnabled()) {
                            return null;
                        }
                        List<ESignatureNotification> issued =
                                issueReminders(workflow, reminderRequest, sender);
                        if (!issued.isEmpty()) {
                            workflow.setUpdatedAt(Instant.now());
                            saveActivity(workflow);
                            notifications.addAll(issued);
                        }
                        return null;
                    });
        }
        return notifications;
    }

    public ESignatureActionResponse sendReminders(
            String requestId, ESignatureReminderRequest request, ActorContext actor)
            throws IOException {
        ESignatureReminderRequest reminderRequest =
                request == null ? new ESignatureReminderRequest() : request;
        ActorContext sender = actorOrSystem(actor);
        return withRequestLock(
                requestId,
                () -> {
                    ESignatureWorkflow workflow = loadWorkflow(requestId);
                    ensureOwnedBy(workflow, sender);
                    ensureWorkflowCanContinue(workflow);
                    if (!workflow.isRemindersEnabled()) {
                        throw new CodedResponseStatusException(
                                HttpStatus.CONFLICT,
                                ESignatureErrorCode.WORKFLOW_STATE_INVALID,
                                "Reminders are disabled for this request");
                    }
                    if (recipientsToNotify(workflow, reminderRequest.getRecipientIds(), true)
                            .isEmpty()) {
                        throw new CodedResponseStatusException(
                                HttpStatus.CONFLICT,
                                ESignatureErrorCode.RECIPIENT_STATE_INVALID,
                                "No recipients are currently eligible for reminders");
                    }
                    List<ESignatureNotification> notifications =
                            issueReminders(workflow, reminderRequest, sender);
                    if (notifications.isEmpty()) {
                        throw new CodedResponseStatusException(
                                HttpStatus.CONFLICT,
                                ESignatureErrorCode.RECIPIENT_STATE_INVALID,
                                "No reminders are due");
                    }
                    workflow.setUpdatedAt(Instant.now());
                    saveActivity(workflow);
                    return actionResponse(workflow, notifications);
                });
    }

    private List<ESignatureNotification> issueReminders(
            ESignatureWorkflow workflow, ESignatureReminderRequest request, ActorContext actor) {
        Instant now = Instant.now();
        String publicBaseUrl =
                StringUtils.hasText(request.getPublicBaseUrl())
                        ? request.getPublicBaseUrl()
                        : defaultIfBlank(workflow.getPublicBaseUrl(), request.getCallBaseUrl());
        List<ESignatureNotification> notifications = new ArrayList<>();
        for (SigningRecipient recipient :
                recipientsToNotify(workflow, request.getRecipientIds(), true)) {
            Optional<Instant> dueAt = reminderDueAt(workflow, recipient);
            if (request.isOnlyDue() && (dueAt.isEmpty() || dueAt.get().isAfter(now))) {
                continue;
            }
            recipient.setLastReminderAt(now);
            recipient.setReminderCount(recipient.getReminderCount() + 1);
            notifications.add(
                    createNotification(
                            workflow,
                            recipient,
                            publicBaseUrl,
                            request.getMessage(),
                            false,
                            "signature-reminder"));
            addAudit(
                    workflow,
                    AuditEventType.REMINDER_SENT,
                    recipient.getId(),
                    actor,
                    "Reminder notification issued",
                    Map.of(
                            "email",
                            recipient.getEmail(),
                            "reminderCount",
                            String.valueOf(recipient.getReminderCount())));
        }
        return notifications;
    }

    public ESignatureTokenContext getTokenContext(String token) throws IOException {
        TokenResolution resolution = resolveToken(token);
        ESignatureTokenContext context = new ESignatureTokenContext();
        ESignatureRequestView requestView = toView(resolution.workflow());
        requestView.setRecipients(List.of(toRecipientView(resolution.recipient())));
        requestView.setFields(
                requestView.getFields().stream()
                        .filter(
                                field ->
                                        Objects.equals(
                                                field.getRecipientId(),
                                                resolution.recipient().getId()))
                        .toList());
        context.setRequest(requestView);
        context.setRecipient(toRecipientView(resolution.recipient()));
        context.setDownloadUrl("/api/v1/security/e-sign/recipients/" + token + "/download");
        return context;
    }

    public ESignatureActionResponse markViewed(String token, String accessCode, ActorContext actor)
            throws IOException {
        ActorContext viewer = actorOrSystem(actor);
        TokenResolution located = resolveToken(token);
        return withRequestLock(
                located.workflow().getId(),
                () -> {
                    TokenResolution resolution = reloadToken(located.workflow().getId(), token);
                    ESignatureWorkflow workflow = resolution.workflow();
                    SigningRecipient recipient = resolution.recipient();
                    verifyRecipientAuthentication(workflow, recipient, accessCode);
                    ensureWorkflowCanContinue(workflow);
                    ensureRecipientCanAct(recipient);

                    Instant now = Instant.now();
                    if (recipient.getStatus() == Status.SENT) {
                        ESignatureWorkflowTransitions.transition(recipient, Status.VIEWED);
                    }
                    recipient.setViewedAt(
                            recipient.getViewedAt() == null ? now : recipient.getViewedAt());
                    ESignatureWorkflowTransitions.transition(workflow, WorkflowStatus.IN_PROGRESS);
                    workflow.setUpdatedAt(now);
                    addAudit(
                            workflow,
                            AuditEventType.RECIPIENT_VIEWED,
                            recipient.getId(),
                            viewer,
                            "Recipient viewed signing request",
                            Map.of("email", recipient.getEmail()));
                    saveActivity(workflow);
                    return actionResponse(workflow, List.of());
                });
    }

    public SigningOtpService.Challenge issueSigningOtp(String token, ESignatureSignRequest request)
            throws IOException {
        if (request == null
                || !request.isConsentAccepted()
                || !StringUtils.hasText(request.getConsentText())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Accept the consent statement before requesting a code");
        }
        TokenResolution located = resolveToken(token);
        return withRequestLock(
                located.workflow().getId(),
                () -> {
                    TokenResolution resolution = reloadToken(located.workflow().getId(), token);
                    ESignatureWorkflow workflow = resolution.workflow();
                    SigningRecipient recipient = resolution.recipient();
                    ensureWorkflowCanContinue(workflow);
                    ensureRecipientCanAct(recipient);
                    if (recipient.getAuthentication().getMethod() != Method.EMAIL_OTP) {
                        throw new ResponseStatusException(
                                HttpStatus.BAD_REQUEST,
                                "This recipient does not use signing codes");
                    }
                    ensureRecipientInActiveOrder(workflow, recipient);
                    SigningNotificationProvider provider = notificationProviders.get("email");
                    if (provider == null) {
                        throw new ResponseStatusException(
                                HttpStatus.SERVICE_UNAVAILABLE, "Email delivery is not configured");
                    }
                    return otpService(workflow)
                            .issue(
                                    stepUpKey(recipient),
                                    signingIntentBinding(workflow, recipient, request),
                                    code ->
                                            provider.send(
                                                    new SigningNotificationMessage(
                                                            recipient.getEmail(),
                                                            recipient.getName(),
                                                            "Your signing verification code",
                                                            "Your code is "
                                                                    + code
                                                                    + ". It expires in 5 minutes.")));
                });
    }

    private SigningOtpService otpService(ESignatureWorkflow workflow) {
        return new SigningOtpService(
                objectMapper, requestPath(workflow.getId()).resolve(".step-up"), Clock.systemUTC());
    }

    /** One challenge and attempt budget per recipient, however many of their links are valid. */
    private String stepUpKey(SigningRecipient recipient) {
        return sha256(recipient.getId().getBytes(StandardCharsets.UTF_8));
    }

    private String signingIntentBinding(
            ESignatureWorkflow workflow, SigningRecipient recipient, ESignatureSignRequest request)
            throws IOException {
        Map<String, Object> intent = new TreeMap<>();
        intent.put("request", workflow.getId());
        intent.put("recipient", recipient.getId());
        intent.put("document", sha256(workflowDocumentPath(workflow)));
        intent.put("revision", workflow.getDocumentRevision());
        intent.put("fieldSchema", workflow.getFields());
        intent.put("consent", request.getConsentText());
        intent.put("name", request.getSignerName());
        intent.put("type", request.getSignatureType());
        intent.put("image", request.getSignatureDataUrl());
        intent.put(
                "fields",
                request.getFieldValues() == null
                        ? Map.of()
                        : new TreeMap<>(request.getFieldValues()));
        return sha256(objectMapper.writeValueAsBytes(intent));
    }

    public ESignatureActionResponse sign(
            String token, ESignatureSignRequest request, ActorContext actor) throws IOException {
        if (request == null || !request.isConsentAccepted()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "The signer must accept the consent statement");
        }
        ActorContext signer = actorOrSystem(actor);
        TokenResolution located = resolveToken(token);
        return withRequestLock(
                located.workflow().getId(),
                () -> {
                    TokenResolution resolution = reloadToken(located.workflow().getId(), token);
                    ESignatureWorkflow workflow = resolution.workflow();
                    SigningRecipient recipient = resolution.recipient();
                    verifyRecipientAuthentication(workflow, recipient, request.getAccessCode());
                    return completeAction(
                            workflow,
                            "sign",
                            recipient.getId(),
                            request.getIdempotencyKey(),
                            request.getExpectedWorkflowRevision(),
                            signFingerprint(request),
                            ESignatureActionResponse.class,
                            () -> applySignature(workflow, recipient, request, signer));
                });
    }

    /**
     * Applies one recipient's signature while the request lock is held. The step-up challenge is
     * consumed under the same lock immediately before the PDF revision is written, so a code can
     * only be burnt by this thread; if the write then fails, the reason is recorded on the audit
     * trail before the error is returned.
     */
    private ESignatureActionResponse applySignature(
            ESignatureWorkflow workflow,
            SigningRecipient recipient,
            ESignatureSignRequest request,
            ActorContext actor)
            throws IOException {
        ensureWorkflowCanContinue(workflow);
        ensureRecipientCanAct(recipient);
        ensureRecipientInActiveOrder(workflow, recipient);

        Instant now = Instant.now();
        Path documentPath = requestPath(workflow.getId()).resolve(workflow.getDocumentFileName());
        boolean stepUpConsumed = false;
        if (recipient.getAuthentication().getMethod() == Method.EMAIL_OTP) {
            if (!StringUtils.hasText(request.getConsentText())) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "Consent statement is required");
            }
            otpService(workflow)
                    .consume(
                            stepUpKey(recipient),
                            signingIntentBinding(workflow, recipient, request),
                            request.getOtp());
            stepUpConsumed = true;
        }
        ESignaturePdfService.AppliedRevision appliedRevision;
        byte[] originalFields = objectMapper.writeValueAsBytes(workflow.getFields());
        Path stagedDocument = null;
        try {
            stagedDocument =
                    Files.createTempFile(requestPath(workflow.getId()), "signed-revision-", ".pdf");
            Files.copy(documentPath, stagedDocument, StandardCopyOption.REPLACE_EXISTING);
            appliedRevision =
                    pdfService.applyRecipientFields(
                            stagedDocument, workflow.getFields(), recipient, request, now);
            if (completesVerifiedRequest(workflow, recipient)) {
                appliedRevision = pdfService.sealVerifiedRevision(stagedDocument, appliedRevision);
            }
        } catch (IOException | RuntimeException e) {
            if (stagedDocument != null) {
                try {
                    Files.deleteIfExists(stagedDocument);
                } catch (IOException cleanupFailure) {
                    e.addSuppressed(cleanupFailure);
                }
            }
            workflow.setFields(
                    new ArrayList<>(
                            Arrays.asList(
                                    objectMapper.readValue(originalFields, SigningField[].class))));
            if (!stepUpConsumed) {
                throw e;
            }
            recordSignatureFailure(workflow, recipient, e);
            throw signatureFailure(e);
        }
        // Metadata is the commit pointer. Never overwrite bytes referenced by a committed revision.
        workflow.setDocumentFileName(stagedDocument.getFileName().toString());
        if (appliedRevision.fieldCount() > 0
                || !appliedRevision.beforeSha256().equals(appliedRevision.afterSha256())) {
            workflow.setDocumentRevision(workflow.getDocumentRevision() + 1);
            addAudit(
                    workflow,
                    AuditEventType.DOCUMENT_UPDATED,
                    recipient.getId(),
                    actor,
                    "Recipient fields applied to PDF revision",
                    Map.of(
                            "revision",
                            String.valueOf(workflow.getDocumentRevision()),
                            "fieldCount",
                            String.valueOf(appliedRevision.fieldCount()),
                            "beforeSha256",
                            appliedRevision.beforeSha256(),
                            "afterSha256",
                            appliedRevision.afterSha256()));
        }
        ESignatureWorkflowTransitions.transition(recipient, Status.SIGNED);
        recipient.setSignedAt(now);
        recipient.setSignerName(defaultIfBlank(request.getSignerName(), recipient.getName()));
        recipient.setSignatureType(defaultIfBlank(request.getSignatureType(), "typed"));
        recipient.setSignatureDataUrl(request.getSignatureDataUrl());
        recipient.setConsentText(
                defaultIfBlank(request.getConsentText(), "Signer consent accepted"));
        recipient.setMetadata(mergeStringMaps(recipient.getMetadata(), request.getMetadata()));
        workflow.setUpdatedAt(now);

        ActorContext signerActor =
                actor.withFallback(recipient.getName(), recipient.getEmail())
                        .withNetworkFallback(request.getIpAddress(), request.getUserAgent());
        addAudit(
                workflow,
                AuditEventType.RECIPIENT_SIGNED,
                recipient.getId(),
                signerActor,
                "Recipient completed signature step",
                Map.of(
                        "email",
                        recipient.getEmail(),
                        "signatureType",
                        recipient.getSignatureType(),
                        "consentAccepted",
                        "true"));

        List<ESignatureNotification> notifications = new ArrayList<>();
        if (allRecipientsSigned(workflow)) {
            ESignatureWorkflowTransitions.transition(workflow, WorkflowStatus.COMPLETED);
            workflow.setCompletedAt(now);
            addAudit(
                    workflow,
                    AuditEventType.REQUEST_COMPLETED,
                    null,
                    signerActor,
                    "All recipients signed the request",
                    Map.of("recipientCount", String.valueOf(workflow.getRecipients().size())));
            notifications.addAll(createCompletionNotifications(workflow));
        } else {
            ESignatureWorkflowTransitions.transition(workflow, WorkflowStatus.IN_PROGRESS);
            notifications.addAll(activateNextOrderedRecipients(workflow, signerActor));
        }
        return actionResponse(workflow, notifications);
    }

    /**
     * The organizational seal covers the finished document. Sealing earlier would let the next
     * recipient's marks alter a page that is already sealed, which PDF readers report as an
     * unauthorized change. Called before the recipient is marked as signed.
     */
    private boolean completesVerifiedRequest(ESignatureWorkflow workflow, SigningRecipient signer) {
        List<SigningRecipient> signers =
                workflow.getRecipients().stream()
                        .filter(recipient -> recipient.getRole() != SigningRecipient.Role.CC)
                        .toList();
        return signers.stream()
                        .allMatch(
                                recipient ->
                                        recipient == signer
                                                || recipient.getStatus() == Status.SIGNED)
                && signers.stream()
                        .anyMatch(
                                recipient ->
                                        recipient.getAuthentication().getMethod()
                                                == Method.EMAIL_OTP);
    }

    private void recordSignatureFailure(
            ESignatureWorkflow workflow, SigningRecipient recipient, Exception cause) {
        String reason =
                cause instanceof ResponseStatusException statusException
                                && StringUtils.hasText(statusException.getReason())
                        ? statusException.getReason()
                        : defaultIfBlank(cause.getMessage(), cause.getClass().getSimpleName());
        addAudit(
                workflow,
                AuditEventType.RECIPIENT_SIGNATURE_FAILED,
                recipient.getId(),
                ActorContext.system(),
                "Signature could not be applied after step-up verification",
                Map.of("reason", truncate(reason, 500), "stepUpConsumed", "true"));
        workflow.setUpdatedAt(Instant.now());
        // The signature did not commit: give back the revision completeAction advanced for it, so
        // the signer can retry with the revision they already hold.
        workflow.setWorkflowRevision(workflow.getWorkflowRevision() - 1);
        try {
            saveActivity(workflow);
        } catch (IOException e) {
            log.error(
                    "Unable to record the failed signature for request {} recipient {}",
                    workflow.getId(),
                    recipient.getId(),
                    e);
        }
    }

    private CodedResponseStatusException signatureFailure(Exception cause) {
        HttpStatus status = HttpStatus.INTERNAL_SERVER_ERROR;
        String reason = "The signature could not be applied";
        if (cause instanceof ResponseStatusException statusException) {
            HttpStatus resolved = HttpStatus.resolve(statusException.getStatusCode().value());
            status = resolved == null ? status : resolved;
            reason = defaultIfBlank(statusException.getReason(), reason);
        }
        return new CodedResponseStatusException(
                status,
                ESignatureErrorCode.SIGNATURE_APPLY_FAILED,
                reason + ". The signing code was used; request a new code before trying again.",
                Map.of("stepUpConsumed", true));
    }

    public ESignatureActionResponse decline(
            String token, ESignatureDeclineRequest request, ActorContext actor) throws IOException {
        ESignatureDeclineRequest declineRequest =
                request == null ? new ESignatureDeclineRequest() : request;
        ActorContext decliner = actorOrSystem(actor);
        TokenResolution located = resolveToken(token);
        return withRequestLock(
                located.workflow().getId(),
                () -> {
                    TokenResolution resolution = reloadToken(located.workflow().getId(), token);
                    ESignatureWorkflow workflow = resolution.workflow();
                    SigningRecipient recipient = resolution.recipient();
                    verifyRecipientAuthentication(
                            workflow, recipient, declineRequest.getAccessCode());
                    return completeAction(
                            workflow,
                            "decline",
                            recipient.getId(),
                            declineRequest.getIdempotencyKey(),
                            declineRequest.getExpectedWorkflowRevision(),
                            declineFingerprint(declineRequest),
                            ESignatureActionResponse.class,
                            () -> applyDecline(workflow, recipient, declineRequest, decliner));
                });
    }

    private ESignatureActionResponse applyDecline(
            ESignatureWorkflow workflow,
            SigningRecipient recipient,
            ESignatureDeclineRequest request,
            ActorContext actor) {
        ensureWorkflowCanContinue(workflow);
        ensureRecipientCanAct(recipient);

        Instant now = Instant.now();
        ESignatureWorkflowTransitions.transition(recipient, Status.DECLINED);
        recipient.setDeclinedAt(now);
        recipient.setDeclineReason(request.getReason());
        ESignatureWorkflowTransitions.transition(workflow, WorkflowStatus.DECLINED);
        workflow.setDeclinedAt(now);
        workflow.setUpdatedAt(now);

        ActorContext signerActor =
                actor.withFallback(recipient.getName(), recipient.getEmail())
                        .withNetworkFallback(request.getIpAddress(), request.getUserAgent());
        addAudit(
                workflow,
                AuditEventType.RECIPIENT_DECLINED,
                recipient.getId(),
                signerActor,
                "Recipient declined signing request",
                Map.of(
                        "email",
                        recipient.getEmail(),
                        "reason",
                        defaultIfBlank(request.getReason(), "")));
        return actionResponse(workflow, List.of());
    }

    public ESignatureRequestView cancel(
            String requestId, ESignatureCancelRequest request, ActorContext actor)
            throws IOException {
        ESignatureCancelRequest cancelRequest =
                request == null ? new ESignatureCancelRequest() : request;
        ActorContext canceller = actorOrSystem(actor);
        return withRequestLock(
                requestId,
                () -> {
                    ESignatureWorkflow workflow = loadWorkflow(requestId);
                    ensureOwnedBy(workflow, canceller);
                    if (workflow.getStatus() == WorkflowStatus.CANCELLED) {
                        return toView(workflow);
                    }
                    return completeAction(
                            workflow,
                            "cancel",
                            null,
                            cancelRequest.getIdempotencyKey(),
                            cancelRequest.getExpectedWorkflowRevision(),
                            cancelFingerprint(cancelRequest),
                            ESignatureRequestView.class,
                            () -> {
                                Instant now = Instant.now();
                                ESignatureWorkflowTransitions.transition(
                                        workflow, WorkflowStatus.CANCELLED);
                                workflow.setCancelledAt(now);
                                workflow.setUpdatedAt(now);
                                addAudit(
                                        workflow,
                                        AuditEventType.REQUEST_CANCELLED,
                                        null,
                                        canceller,
                                        "E-signature request cancelled",
                                        Map.of(
                                                "reason",
                                                defaultIfBlank(cancelRequest.getReason(), "")));
                                return toView(workflow);
                            });
                });
    }

    public ESignatureRequestView archive(String requestId, ActorContext actor) throws IOException {
        ActorContext archiver = actorOrSystem(actor);
        return withRequestLock(
                requestId,
                () -> {
                    ESignatureWorkflow workflow = loadWorkflow(requestId);
                    ensureOwnedBy(workflow, archiver);
                    if (workflow.getStatus() == WorkflowStatus.ARCHIVED) {
                        return toView(workflow);
                    }
                    ESignatureWorkflowTransitions.transition(workflow, WorkflowStatus.ARCHIVED);
                    workflow.setArchivedAt(Instant.now());
                    workflow.setUpdatedAt(Instant.now());
                    addAudit(
                            workflow,
                            AuditEventType.REQUEST_ARCHIVED,
                            null,
                            archiver,
                            "E-signature request archived",
                            Map.of());
                    saveWorkflow(workflow);
                    return toView(workflow);
                });
    }

    public void delete(String requestId, ActorContext actor) throws IOException {
        validateSafeId(requestId);
        locks.withLock(
                requestId,
                () -> {
                    ESignatureWorkflow workflow = loadWorkflow(requestId);
                    ensureOwnedBy(workflow, actor);
                    if (workflow.getStatus() != WorkflowStatus.ARCHIVED) {
                        throw new CodedResponseStatusException(
                                HttpStatus.CONFLICT,
                                ESignatureErrorCode.WORKFLOW_STATE_INVALID,
                                "Only archived signature requests can be deleted");
                    }
                    Path path = requestPath(requestId);
                    verifyWithin(requestsPath, path);
                    try (var files = Files.walk(path)) {
                        for (Path candidate : files.sorted(Comparator.reverseOrder()).toList()) {
                            if (candidate.equals(path)) {
                                continue;
                            }
                            if (candidate.getFileName() != null
                                    && ESignatureRequestLocks.LOCK_FILE.equals(
                                            candidate.getFileName().toString())) {
                                continue;
                            }
                            Files.deleteIfExists(candidate);
                        }
                    }
                    return null;
                },
                () -> removeEmptiedRequestDirectory(requestId));
    }

    /**
     * Removes the lock file and the directory of a deleted request. Runs once the file lock is
     * released and before any other thread of this process can take the request lock. Another
     * process blocked on the lock may still hold the file open, in which case the empty directory
     * remains.
     */
    private void removeEmptiedRequestDirectory(String requestId) {
        Path path = requestPath(requestId);
        try {
            Files.deleteIfExists(path.resolve(ESignatureRequestLocks.LOCK_FILE));
            Files.deleteIfExists(path);
        } catch (IOException e) {
            log.debug("Left the lock file of deleted request {} in place", requestId, e);
        }
    }

    public Path getDocumentPath(String requestId) throws IOException {
        ESignatureWorkflow workflow = loadWorkflow(requestId);
        return workflowDocumentPath(workflow);
    }

    public Path getDocumentPath(String requestId, ActorContext actor) throws IOException {
        ESignatureWorkflow workflow = loadWorkflow(requestId);
        ensureOwnedBy(workflow, actor);
        return workflowDocumentPath(workflow);
    }

    public DocumentDownload getDocumentForToken(String token, String accessCode)
            throws IOException {
        TokenResolution located = resolveToken(token);
        return withRequestLock(
                located.workflow().getId(),
                () -> {
                    TokenResolution resolution = reloadToken(located.workflow().getId(), token);
                    verifyRecipientAuthentication(
                            resolution.workflow(), resolution.recipient(), accessCode);
                    return new DocumentDownload(
                            workflowDocumentPath(resolution.workflow()),
                            resolution.workflow().getOriginalFilename());
                });
    }

    public String getOriginalFilename(String requestId) throws IOException {
        return loadWorkflow(requestId).getOriginalFilename();
    }

    public String getOriginalFilename(String requestId, ActorContext actor) throws IOException {
        ESignatureWorkflow workflow = loadWorkflow(requestId);
        ensureOwnedBy(workflow, actor);
        return workflow.getOriginalFilename();
    }

    private Path workflowDocumentPath(ESignatureWorkflow workflow) {
        Path documentPath = requestPath(workflow.getId()).resolve(workflow.getDocumentFileName());
        if (!Files.exists(documentPath)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Workflow document not found");
        }
        return documentPath;
    }

    private ESignatureWorkflow loadWorkflow(String requestId) throws IOException {
        validateSafeId(requestId);
        Path metadataPath = metadataPath(requestId);
        if (!Files.exists(metadataPath)) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "E-signature request not found");
        }
        return expireIfNeeded(readWorkflow(metadataPath));
    }

    private List<ESignatureWorkflow> listWorkflows() throws IOException {
        Files.createDirectories(requestsPath);
        List<ESignatureWorkflow> stored;
        try (var stream = Files.list(requestsPath)) {
            stored =
                    stream.filter(Files::isDirectory)
                            .map(path -> path.resolve(METADATA_FILE))
                            .filter(Files::exists)
                            .map(this::tryReadWorkflow)
                            .filter(Objects::nonNull)
                            .toList();
        }
        List<ESignatureWorkflow> workflows = new ArrayList<>(stored.size());
        for (ESignatureWorkflow workflow : stored) {
            try {
                workflows.add(expireIfNeeded(workflow));
            } catch (IOException | RuntimeException e) {
                log.warn("Failed to expire e-signature workflow {}", workflow.getId(), e);
                workflows.add(workflow);
            }
        }
        return workflows;
    }

    /** One damaged or newer request must not take the others down with it. */
    private ESignatureWorkflow tryReadWorkflow(Path metadataPath) {
        try {
            return readWorkflow(metadataPath);
        } catch (IOException | RuntimeException e) {
            log.warn("Failed to read e-signature workflow metadata at {}", metadataPath, e);
            return null;
        }
    }

    private ESignatureWorkflow readWorkflow(Path metadataPath) throws IOException {
        return migrationService.migrate(
                objectMapper.readValue(metadataPath.toFile(), ESignatureWorkflow.class));
    }

    /**
     * Persists the workflow as a new committed revision. Use it for changes a caller may act on:
     * creation, send, sign, decline, cancel, expiry, and archive.
     */
    private void saveWorkflow(ESignatureWorkflow workflow) throws IOException {
        workflow.setWorkflowRevision(workflow.getWorkflowRevision() + 1);
        persistWorkflow(workflow);
    }

    /**
     * Persists activity records (views, reminders, webhook delivery attempts, authentication
     * attempts, failed signature writes) without advancing the revision. None of them changes what
     * a signer or sender may do next, so they must not make the revision a caller last read stale.
     */
    private void saveActivity(ESignatureWorkflow workflow) throws IOException {
        persistWorkflow(workflow);
    }

    private void persistWorkflow(ESignatureWorkflow workflow) throws IOException {
        Files.createDirectories(requestPath(workflow.getId()));
        workflow.setUpdatedAt(
                workflow.getUpdatedAt() == null ? Instant.now() : workflow.getUpdatedAt());
        Path metadataPath = metadataPath(workflow.getId());
        Path tempFile = Files.createTempFile(requestPath(workflow.getId()), "metadata-", ".tmp");
        try {
            Files.write(tempFile, objectMapper.writeValueAsBytes(workflow));
            Files.move(
                    tempFile,
                    metadataPath,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(tempFile);
        }
    }

    private <T> T withRequestLock(String requestId, ESignatureRequestLocks.LockedAction<T> action)
            throws IOException {
        validateSafeId(requestId);
        return locks.withLock(requestId, action);
    }

    @FunctionalInterface
    private interface ActionBody<R> {
        R run() throws IOException;
    }

    /**
     * Runs a mutating action under the caller's request lock with idempotency and revision checks,
     * then commits the workflow. A repeated submission with the same idempotency key and payload
     * returns the stored result; a different payload or action under the same key, or a stale
     * expected revision, is rejected with 409 and a stable error code.
     */
    private <R> R completeAction(
            ESignatureWorkflow workflow,
            String action,
            String recipientId,
            String idempotencyKey,
            Long expectedWorkflowRevision,
            Map<String, Object> fingerprintSource,
            Class<R> responseType,
            ActionBody<R> body)
            throws IOException {
        String key = normalizeIdempotencyKey(idempotencyKey);
        String fingerprint = key == null ? null : fingerprint(fingerprintSource);
        if (key != null) {
            Optional<CompletedAction> stored =
                    workflow.getCompletedActions().stream()
                            .filter(completed -> key.equals(completed.getIdempotencyKey()))
                            .findFirst();
            if (stored.isPresent()) {
                CompletedAction completed = stored.get();
                if (action.equals(completed.getAction())
                        && Objects.equals(recipientId, completed.getRecipientId())
                        && fingerprint.equals(completed.getFingerprint())
                        && StringUtils.hasText(completed.getResponse())) {
                    return objectMapper.readValue(completed.getResponse(), responseType);
                }
                throw new CodedResponseStatusException(
                        HttpStatus.CONFLICT,
                        ESignatureErrorCode.IDEMPOTENCY_KEY_REUSED,
                        "The idempotency key was already used for a different action or payload",
                        Map.of(
                                "idempotencyKey",
                                key,
                                "completedAction",
                                defaultIfBlank(completed.getAction(), ""),
                                "completedAtWorkflowRevision",
                                completed.getWorkflowRevision()));
            }
        }
        if (expectedWorkflowRevision != null
                && expectedWorkflowRevision != workflow.getWorkflowRevision()) {
            throw new CodedResponseStatusException(
                    HttpStatus.CONFLICT,
                    ESignatureErrorCode.WORKFLOW_REVISION_STALE,
                    "The e-signature request changed since it was last read",
                    Map.of(
                            "expectedWorkflowRevision",
                            expectedWorkflowRevision,
                            "currentWorkflowRevision",
                            workflow.getWorkflowRevision()));
        }
        workflow.setWorkflowRevision(workflow.getWorkflowRevision() + 1);
        R result = body.run();
        if (key != null) {
            CompletedAction completed = new CompletedAction();
            completed.setIdempotencyKey(key);
            completed.setAction(action);
            completed.setRecipientId(recipientId);
            completed.setFingerprint(fingerprint);
            completed.setWorkflowRevision(workflow.getWorkflowRevision());
            completed.setCompletedAt(Instant.now());
            completed.setResponseType(responseType.getSimpleName());
            completed.setResponse(objectMapper.writeValueAsString(replayableCopy(result)));
            workflow.getCompletedActions().add(completed);
            while (workflow.getCompletedActions().size() > MAX_COMPLETED_ACTIONS) {
                workflow.getCompletedActions().remove(0);
            }
        }
        persistWorkflow(workflow);
        return result;
    }

    /** Signing tokens are delivered once; a replayed response never repeats them. */
    private Object replayableCopy(Object result) {
        if (!(result instanceof ESignatureActionResponse response)) {
            return result;
        }
        ESignatureActionResponse copy =
                objectMapper.readValue(
                        objectMapper.writeValueAsBytes(response), ESignatureActionResponse.class);
        for (ESignatureNotification notification : copy.getNotifications()) {
            if (StringUtils.hasText(notification.getToken())) {
                notification.setToken(null);
                notification.setSigningUrl(null);
                notification.setDocumentUrl(null);
            }
        }
        copy.setReplayed(true);
        return copy;
    }

    private String normalizeIdempotencyKey(String idempotencyKey) {
        if (!StringUtils.hasText(idempotencyKey)) {
            return null;
        }
        String normalized = idempotencyKey.trim();
        if (!IDEMPOTENCY_KEY_PATTERN.matcher(normalized).matches()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Idempotency key must be 1-128 characters of letters, digits, '.', '_', ':'"
                            + " or '-'");
        }
        return normalized;
    }

    private String fingerprint(Map<String, Object> source) {
        return sha256(objectMapper.writeValueAsBytes(new TreeMap<>(source)));
    }

    private Map<String, Object> signFingerprint(ESignatureSignRequest request) {
        Map<String, Object> source = new TreeMap<>();
        source.put("signerName", request.getSignerName());
        source.put("signatureType", request.getSignatureType());
        source.put("signatureDataUrl", request.getSignatureDataUrl());
        source.put("consentAccepted", request.isConsentAccepted());
        source.put("consentText", request.getConsentText());
        source.put("fieldValues", new TreeMap<>(copyStringMap(request.getFieldValues())));
        source.put("metadata", new TreeMap<>(copyStringMap(request.getMetadata())));
        return source;
    }

    private Map<String, Object> declineFingerprint(ESignatureDeclineRequest request) {
        Map<String, Object> source = new TreeMap<>();
        source.put("reason", request.getReason());
        return source;
    }

    private Map<String, Object> cancelFingerprint(ESignatureCancelRequest request) {
        Map<String, Object> source = new TreeMap<>();
        source.put("reason", request.getReason());
        return source;
    }

    private Map<String, Object> sendFingerprint(ESignatureSendRequest request) {
        Map<String, Object> source = new TreeMap<>();
        source.put("publicBaseUrl", request.getPublicBaseUrl());
        source.put("message", request.getMessage());
        source.put("rotateTokens", request.isRotateTokens());
        source.put(
                "recipientIds",
                request.getRecipientIds() == null
                        ? List.of()
                        : request.getRecipientIds().stream().sorted().toList());
        return source;
    }

    private boolean needsExpiry(ESignatureWorkflow workflow) {
        return workflow.getExpiresAt() != null
                && isActiveWorkflow(workflow)
                && Instant.now().isAfter(workflow.getExpiresAt());
    }

    /**
     * Expires an overdue workflow. Under the caller's lock the change is committed directly;
     * otherwise the workflow is re-read and expired under its own lock, and the fresh copy is
     * returned so callers never act on a stale in-memory state.
     */
    private ESignatureWorkflow expireIfNeeded(ESignatureWorkflow workflow) throws IOException {
        if (!needsExpiry(workflow)) {
            return workflow;
        }
        String requestId = workflow.getId();
        if (locks.isHeldByCurrentThread(requestId)) {
            expire(workflow);
            saveWorkflow(workflow);
            return workflow;
        }
        return withRequestLock(
                requestId,
                () -> {
                    Path metadataPath = metadataPath(requestId);
                    if (!Files.exists(metadataPath)) {
                        return workflow;
                    }
                    ESignatureWorkflow fresh = readWorkflow(metadataPath);
                    if (needsExpiry(fresh)) {
                        expire(fresh);
                        saveWorkflow(fresh);
                    }
                    return fresh;
                });
    }

    private void expire(ESignatureWorkflow workflow) {
        ESignatureWorkflowTransitions.transition(workflow, WorkflowStatus.EXPIRED);
        workflow.setUpdatedAt(Instant.now());
        for (SigningRecipient recipient : workflow.getRecipients()) {
            if (!isTerminalRecipient(recipient)) {
                ESignatureWorkflowTransitions.transition(recipient, Status.EXPIRED);
            }
        }
        addAudit(
                workflow,
                AuditEventType.REQUEST_EXPIRED,
                null,
                ActorContext.system(),
                "E-signature request expired",
                Map.of("expiresAt", workflow.getExpiresAt().toString()));
    }

    /** Locates the workflow that owns a token without holding its lock. */
    private TokenResolution resolveToken(String token) throws IOException {
        if (!StringUtils.hasText(token)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Missing signing token");
        }
        for (ESignatureWorkflow workflow : listWorkflows()) {
            for (SigningRecipient recipient : workflow.getRecipients()) {
                if (tokenMatches(recipient, token)) {
                    return resolveTokenIn(workflow, token);
                }
            }
        }
        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Signing token not found");
    }

    /** Re-reads the workflow under the caller's lock and resolves the token against it. */
    private TokenResolution reloadToken(String requestId, String token) throws IOException {
        return resolveTokenIn(loadWorkflow(requestId), token);
    }

    private TokenResolution resolveTokenIn(ESignatureWorkflow workflow, String token) {
        for (SigningRecipient recipient : workflow.getRecipients()) {
            if (!tokenMatches(recipient, token)) {
                continue;
            }
            if (workflow.getStatus() == WorkflowStatus.EXPIRED) {
                throw new ResponseStatusException(
                        HttpStatus.GONE, "This signing request has expired");
            }
            if (workflow.getStatus() == WorkflowStatus.CANCELLED) {
                throw new ResponseStatusException(
                        HttpStatus.GONE, "This signing request has been cancelled");
            }
            return new TokenResolution(workflow, recipient);
        }
        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Signing token not found");
    }

    private List<ESignatureNotification> activateNextOrderedRecipients(
            ESignatureWorkflow workflow, ActorContext actor) {
        if (!workflow.isSigningOrder()) {
            return List.of();
        }
        List<SigningRecipient> recipients = recipientsToNotify(workflow, List.of(), false);
        Instant now = Instant.now();
        List<ESignatureNotification> notifications = new ArrayList<>();
        for (SigningRecipient recipient : recipients) {
            if (recipient.getStatus() != Status.PENDING) {
                continue;
            }
            ESignatureWorkflowTransitions.transition(recipient, Status.SENT);
            recipient.setSentAt(now);
            notifications.add(
                    createNotification(
                            workflow,
                            recipient,
                            workflow.getPublicBaseUrl(),
                            null,
                            false,
                            "signature-request"));
            addAudit(
                    workflow,
                    AuditEventType.RECIPIENT_SENT,
                    recipient.getId(),
                    actor,
                    "Next signing-order recipient activated",
                    Map.of("email", recipient.getEmail()));
        }
        return notifications;
    }

    private List<SigningRecipient> recipientsToNotify(
            ESignatureWorkflow workflow, List<String> recipientIds, boolean reminder) {
        List<SigningRecipient> candidates =
                workflow.getRecipients().stream()
                        .filter(recipient -> recipient.getRole() != SigningRecipient.Role.CC)
                        .filter(recipient -> !isTerminalRecipient(recipient))
                        .filter(
                                recipient ->
                                        CollectionUtils.isEmpty(recipientIds)
                                                || recipientIds.contains(recipient.getId()))
                        .filter(
                                recipient ->
                                        !reminder
                                                || recipient.getStatus() == Status.SENT
                                                || recipient.getStatus() == Status.VIEWED)
                        .toList();
        if (candidates.isEmpty()) {
            return List.of();
        }
        if (!workflow.isSigningOrder()) {
            return candidates;
        }
        int activeOrder =
                workflow.getRecipients().stream()
                        .filter(recipient -> recipient.getRole() != SigningRecipient.Role.CC)
                        .filter(recipient -> !isTerminalRecipient(recipient))
                        .mapToInt(SigningRecipient::getSigningOrder)
                        .min()
                        .orElse(Integer.MAX_VALUE);
        return candidates.stream()
                .filter(recipient -> recipient.getSigningOrder() == activeOrder)
                .toList();
    }

    private Optional<Instant> reminderDueAt(
            ESignatureWorkflow workflow, SigningRecipient recipient) {
        if (!workflow.isRemindersEnabled()) {
            return Optional.empty();
        }
        Instant anchor =
                recipient.getLastReminderAt() != null
                        ? recipient.getLastReminderAt()
                        : recipient.getSentAt();
        if (anchor == null) {
            return Optional.empty();
        }
        int hours = Math.max(1, workflow.getReminderIntervalHours());
        return Optional.of(anchor.plus(Duration.ofHours(hours)));
    }

    private ESignatureNotification createNotification(
            ESignatureWorkflow workflow,
            SigningRecipient recipient,
            String publicBaseUrl,
            String message,
            boolean rotateToken,
            String eventType) {
        String signingToken = issueToken(recipient, rotateToken);

        String baseUrl = defaultIfBlank(publicBaseUrl, workflow.getPublicBaseUrl());
        String signingPath = "/sign-request/" + signingToken;
        String signingUrl =
                StringUtils.hasText(baseUrl)
                        ? baseUrl.replaceAll("/+$", "") + signingPath
                        : signingPath;

        ESignatureNotification notification = new ESignatureNotification();
        notification.setRequestId(workflow.getId());
        notification.setRecipientId(recipient.getId());
        notification.setRecipientName(recipient.getName());
        notification.setRecipientEmail(recipient.getEmail());
        notification.setRecipientPhone(recipient.getPhoneNumber());
        notification.setDeliveryChannel(recipient.getDeliveryChannel().value());
        notification.setSubject(
                ("signature-reminder".equals(eventType) ? "Reminder: " : "")
                        + "Signature requested: "
                        + workflow.getTitle());
        notification.setMessage(defaultIfBlank(message, workflow.getMessage()));
        notification.setSigningUrl(signingUrl);
        notification.setToken(signingToken);
        notification.setEventType(eventType);
        dispatchNotification(notification);
        auditNotificationDelivery(workflow, recipient.getId(), notification);
        return notification;
    }

    private List<ESignatureNotification> createCompletionNotifications(
            ESignatureWorkflow workflow) {
        List<ESignatureNotification> notifications = new ArrayList<>();
        if (StringUtils.hasText(workflow.getRequesterEmail())) {
            ESignatureNotification requesterCopy = new ESignatureNotification();
            requesterCopy.setRequestId(workflow.getId());
            requesterCopy.setRecipientName(workflow.getRequesterName());
            requesterCopy.setRecipientEmail(workflow.getRequesterEmail());
            requesterCopy.setSubject("Completed: " + workflow.getTitle());
            requesterCopy.setMessage("All required recipients completed the signature request.");
            requesterCopy.setDocumentUrl(
                    "/api/v1/security/e-sign/requests/" + workflow.getId() + "/download");
            requesterCopy.setEventType("signature-completed");
            dispatchNotification(requesterCopy);
            auditNotificationDelivery(workflow, null, requesterCopy);
            notifications.add(requesterCopy);
        }
        for (SigningRecipient recipient : workflow.getRecipients()) {
            if (recipient.getRole() != SigningRecipient.Role.CC) {
                continue;
            }
            String token = issueToken(recipient, false);
            String documentPath = "/api/v1/security/e-sign/recipients/" + token + "/download";
            String baseUrl = workflow.getPublicBaseUrl();
            ESignatureNotification copy = new ESignatureNotification();
            copy.setRequestId(workflow.getId());
            copy.setRecipientId(recipient.getId());
            copy.setRecipientName(recipient.getName());
            copy.setRecipientEmail(recipient.getEmail());
            copy.setRecipientPhone(recipient.getPhoneNumber());
            copy.setDeliveryChannel(recipient.getDeliveryChannel().value());
            copy.setSubject("Completed: " + workflow.getTitle());
            copy.setMessage("The completed document is ready.");
            copy.setDocumentUrl(
                    StringUtils.hasText(baseUrl)
                            ? baseUrl.replaceAll("/+$", "") + documentPath
                            : documentPath);
            copy.setToken(token);
            copy.setEventType("signature-completed");
            dispatchNotification(copy);
            auditNotificationDelivery(workflow, recipient.getId(), copy);
            notifications.add(copy);
        }
        return notifications;
    }

    private void dispatchNotification(ESignatureNotification notification) {
        String channel = defaultIfBlank(notification.getDeliveryChannel(), "email");
        SigningNotificationProvider provider =
                notificationProviders.get(channel.toLowerCase(Locale.ROOT));
        if (provider == null) {
            notification.setDeliveryStatus("UNAVAILABLE");
            notification.setDeliveryError("No " + channel + " notification provider is configured");
            return;
        }
        String destination =
                "sms".equalsIgnoreCase(channel)
                        ? notification.getRecipientPhone()
                        : notification.getRecipientEmail();
        String actionUrl =
                StringUtils.hasText(notification.getSigningUrl())
                        ? notification.getSigningUrl()
                        : notification.getDocumentUrl();
        String body = defaultIfBlank(notification.getMessage(), "");
        if (StringUtils.hasText(actionUrl)) {
            body = body + System.lineSeparator() + System.lineSeparator() + actionUrl;
        }
        SigningNotificationMessage message =
                new SigningNotificationMessage(
                        destination,
                        notification.getRecipientName(),
                        notification.getSubject(),
                        body);
        for (int attempt = 1; attempt <= MAX_NOTIFICATION_ATTEMPTS; attempt++) {
            notification.setDeliveryAttemptCount(attempt);
            try {
                provider.send(message);
                notification.setDeliveryStatus("DELIVERED");
                notification.setDeliveryError(null);
                return;
            } catch (Exception e) {
                notification.setDeliveryStatus("FAILED");
                notification.setDeliveryError(truncate(e.getMessage(), 500));
                if (attempt == MAX_NOTIFICATION_ATTEMPTS) {
                    log.warn(
                            "Unable to deliver {} notification for signing request {} after {} attempts",
                            channel,
                            notification.getRequestId(),
                            attempt,
                            e);
                }
            }
        }
    }

    private void auditNotificationDelivery(
            ESignatureWorkflow workflow, String recipientId, ESignatureNotification notification) {
        boolean delivered = "DELIVERED".equals(notification.getDeliveryStatus());
        Map<String, String> details = new LinkedHashMap<>();
        details.put("channel", defaultIfBlank(notification.getDeliveryChannel(), "email"));
        details.put("eventType", defaultIfBlank(notification.getEventType(), "notification"));
        details.put("status", defaultIfBlank(notification.getDeliveryStatus(), "UNKNOWN"));
        details.put("attemptCount", String.valueOf(notification.getDeliveryAttemptCount()));
        if (StringUtils.hasText(notification.getDeliveryError())) {
            details.put("error", notification.getDeliveryError());
        }
        addAudit(
                workflow,
                delivered
                        ? AuditEventType.NOTIFICATION_DELIVERED
                        : AuditEventType.NOTIFICATION_DELIVERY_FAILED,
                recipientId,
                ActorContext.system(),
                delivered ? "Signing notification delivered" : "Signing notification failed",
                details);
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void sendScheduledReminders() {
        try {
            ESignatureReminderRequest request = new ESignatureReminderRequest();
            request.setOnlyDue(true);
            sendDueReminders(request, ActorContext.system());
        } catch (IOException | RuntimeException e) {
            log.warn("Unable to process scheduled e-signature reminders", e);
        }
    }

    private String generateToken() {
        byte[] bytes = new byte[32];
        secureRandom.nextBytes(bytes);
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private boolean tokenMatches(SigningRecipient recipient, String candidate) {
        if (StringUtils.hasText(recipient.getSigningTokenHash())) {
            if (SigningTokenHasher.matches(recipient.getSigningTokenHash(), candidate)) {
                return true;
            }
            return recipient.getPreviousSigningTokenHashes() != null
                    && recipient.getPreviousSigningTokenHashes().stream()
                            .anyMatch(hash -> SigningTokenHasher.matches(hash, candidate));
        }
        if (!StringUtils.hasText(recipient.getSigningToken())) {
            return false;
        }
        return MessageDigest.isEqual(
                recipient.getSigningToken().getBytes(StandardCharsets.UTF_8),
                candidate.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Issues a new link token. Only hashes are stored, so a reminder cannot repeat the earlier
     * link; that link stays valid, because the recipient may have it open, unless the sender asked
     * to rotate the tokens.
     */
    private String issueToken(SigningRecipient recipient, boolean revokeEarlierLinks) {
        List<String> previous = new ArrayList<>();
        if (!revokeEarlierLinks) {
            if (recipient.getPreviousSigningTokenHashes() != null) {
                previous.addAll(recipient.getPreviousSigningTokenHashes());
            }
            if (StringUtils.hasText(recipient.getSigningTokenHash())) {
                previous.add(recipient.getSigningTokenHash());
            }
            if (previous.size() > MAX_PREVIOUS_TOKENS) {
                previous = previous.subList(previous.size() - MAX_PREVIOUS_TOKENS, previous.size());
            }
        }
        String token = generateToken();
        recipient.setPreviousSigningTokenHashes(new ArrayList<>(previous));
        recipient.setSigningTokenHash(SigningTokenHasher.hash(token));
        recipient.setSigningToken(null);
        return token;
    }

    private ESignatureActionResponse actionResponse(
            ESignatureWorkflow workflow, List<ESignatureNotification> notifications) {
        ESignatureActionResponse response = new ESignatureActionResponse();
        response.setRequest(toView(workflow));
        response.setNotifications(new ArrayList<>(notifications));
        return response;
    }

    private ESignatureRequestView toView(ESignatureWorkflow workflow) {
        ESignatureRequestView view = new ESignatureRequestView();
        view.setModelVersion(workflow.getModelVersion());
        view.setId(workflow.getId());
        view.setTitle(workflow.getTitle());
        view.setMessage(workflow.getMessage());
        view.setRequesterName(workflow.getRequesterName());
        view.setRequesterEmail(workflow.getRequesterEmail());
        view.setStatus(workflow.getStatus());
        view.setOriginalFilename(workflow.getOriginalFilename());
        view.setDocumentRevision(workflow.getDocumentRevision());
        view.setWorkflowRevision(workflow.getWorkflowRevision());
        view.setCreatedAt(workflow.getCreatedAt());
        view.setUpdatedAt(workflow.getUpdatedAt());
        view.setSentAt(workflow.getSentAt());
        view.setCompletedAt(workflow.getCompletedAt());
        view.setCancelledAt(workflow.getCancelledAt());
        view.setArchivedAt(workflow.getArchivedAt());
        view.setDeclinedAt(workflow.getDeclinedAt());
        view.setExpiresAt(workflow.getExpiresAt());
        view.setRetentionUntil(workflow.getRetentionUntil());
        view.setSigningOrder(workflow.isSigningOrder());
        view.setRemindersEnabled(workflow.isRemindersEnabled());
        view.setReminderIntervalHours(workflow.getReminderIntervalHours());
        view.setCallbackUrl(workflow.getCallbackUrl());
        view.setDownloadUrl("/api/v1/security/e-sign/requests/" + workflow.getId() + "/download");
        view.setAuditEventCount(workflow.getAuditTrail().size());
        view.setRecipients(workflow.getRecipients().stream().map(this::toRecipientView).toList());
        view.setFields(workflow.getFields().stream().map(SigningField::new).toList());
        return view;
    }

    private ESignatureRecipientView toRecipientView(SigningRecipient recipient) {
        ESignatureRecipientView view = new ESignatureRecipientView();
        view.setId(recipient.getId());
        view.setName(recipient.getName());
        view.setEmail(recipient.getEmail());
        view.setPhoneNumber(recipient.getPhoneNumber());
        view.setDeliveryChannel(recipient.getDeliveryChannel());
        view.setRole(recipient.getRole());
        view.setSigningOrder(recipient.getSigningOrder());
        Authentication authentication = recipient.getAuthentication();
        view.setAuthenticationMethod(
                authentication == null ? Method.EMAIL_LINK : authentication.getMethod());
        view.setAuthenticationConfigured(authentication == null || authentication.isConfigured());
        view.setStatus(recipient.getStatus());
        view.setSentAt(recipient.getSentAt());
        view.setViewedAt(recipient.getViewedAt());
        view.setSignedAt(recipient.getSignedAt());
        view.setDeclinedAt(recipient.getDeclinedAt());
        view.setLastReminderAt(recipient.getLastReminderAt());
        view.setReminderCount(recipient.getReminderCount());
        view.setSignerName(recipient.getSignerName());
        view.setSignatureType(recipient.getSignatureType());
        view.setDeclineReason(recipient.getDeclineReason());
        view.setMetadata(copyStringMap(recipient.getMetadata()));
        return view;
    }

    private ESignatureAuditEventView toAuditView(AuditEvent event) {
        ESignatureAuditEventView view = new ESignatureAuditEventView();
        view.setId(event.getId());
        view.setRequestId(event.getRequestId());
        view.setRecipientId(event.getRecipientId());
        view.setType(event.getType());
        view.setActorName(event.getActorName());
        view.setActorEmail(event.getActorEmail());
        view.setIpAddress(event.getIpAddress());
        view.setUserAgent(event.getUserAgent());
        view.setMessage(event.getMessage());
        view.setTimestamp(event.getTimestamp());
        view.setPreviousHash(event.getPreviousHash());
        view.setEventHash(event.getEventHash());
        view.setDetails(copyStringMap(event.getDetails()));
        return view;
    }

    private void addAudit(
            ESignatureWorkflow workflow,
            AuditEventType type,
            String recipientId,
            ActorContext actor,
            String message,
            Map<String, String> details) {
        AuditEvent event = new AuditEvent();
        event.setId(UUID.randomUUID().toString());
        event.setRequestId(workflow.getId());
        event.setRecipientId(recipientId);
        event.setType(type);
        event.setActorName(actor == null ? null : actor.name());
        event.setActorEmail(actor == null ? null : actor.email());
        event.setIpAddress(actor == null ? null : actor.ipAddress());
        event.setUserAgent(actor == null ? null : actor.userAgent());
        event.setMessage(message);
        event.setTimestamp(Instant.now());
        event.setDetails(copyStringMap(details));
        event.setPreviousHash(
                workflow.getAuditTrail().isEmpty()
                        ? null
                        : workflow.getAuditTrail().getLast().getEventHash());
        event.setEventHash(hashAuditEvent(event));
        workflow.getAuditTrail().add(event);
        enqueueWebhook(workflow, event);
    }

    private boolean verifyAuditIntegrity(ESignatureWorkflow workflow) {
        String previousHash = null;
        for (AuditEvent event : workflow.getAuditTrail()) {
            if (!Objects.equals(previousHash, event.getPreviousHash())
                    || !Objects.equals(hashAuditEvent(event), event.getEventHash())) {
                return false;
            }
            previousHash = event.getEventHash();
        }
        return true;
    }

    private String hashAuditEvent(AuditEvent event) {
        StringBuilder canonical = new StringBuilder();
        appendHashValue(canonical, event.getId());
        appendHashValue(canonical, event.getRequestId());
        appendHashValue(canonical, event.getRecipientId());
        appendHashValue(canonical, event.getType() == null ? null : event.getType().name());
        appendHashValue(canonical, event.getActorName());
        appendHashValue(canonical, event.getActorEmail());
        appendHashValue(canonical, event.getIpAddress());
        appendHashValue(canonical, event.getUserAgent());
        appendHashValue(canonical, event.getMessage());
        appendHashValue(
                canonical, event.getTimestamp() == null ? null : event.getTimestamp().toString());
        appendHashValue(canonical, event.getPreviousHash());
        new TreeMap<>(copyStringMap(event.getDetails()))
                .forEach(
                        (key, value) -> {
                            appendHashValue(canonical, key);
                            appendHashValue(canonical, value);
                        });
        return sha256(canonical.toString().getBytes(StandardCharsets.UTF_8));
    }

    private void appendHashValue(StringBuilder target, String value) {
        String normalized = value == null ? "" : value;
        target.append(normalized.length()).append(':').append(normalized);
    }

    private String sha256(Path path) throws IOException {
        try (InputStream input = Files.newInputStream(path)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) >= 0) {
                digest.update(buffer, 0, read);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private byte[] createEvidencePdf(List<String> lines) throws IOException {
        try (PDDocument document = new PDDocument();
                ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            PDType1Font regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            PDType1Font bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            PDPage page = null;
            PDPageContentStream content = null;
            float y = 0;
            try {
                for (int index = 0; index < lines.size(); index++) {
                    if (content == null || y < 48) {
                        if (content != null) content.close();
                        page = new PDPage(PDRectangle.A4);
                        document.addPage(page);
                        content = new PDPageContentStream(document, page);
                        y = page.getMediaBox().getHeight() - 48;
                    }
                    String line = lines.get(index).replaceAll("[^\\x20-\\x7E]", "?");
                    if (line.length() > 105) line = line.substring(0, 105);
                    content.beginText();
                    content.setFont(index == 0 ? bold : regular, index == 0 ? 16 : 9);
                    content.newLineAtOffset(48, y);
                    content.showText(line);
                    content.endText();
                    y -= index == 0 ? 26 : 14;
                }
            } finally {
                if (content != null) content.close();
            }
            document.save(output);
            return output.toByteArray();
        }
    }

    private void enqueueWebhook(ESignatureWorkflow workflow, AuditEvent event) {
        if (!StringUtils.hasText(workflow.getCallbackUrl())) {
            return;
        }
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("id", event.getId());
            payload.put("type", event.getType().name());
            payload.put("requestId", workflow.getId());
            payload.put("requestStatus", workflow.getStatus().name());
            payload.put("recipientId", event.getRecipientId());
            payload.put("timestamp", event.getTimestamp());
            payload.put("details", copyStringMap(event.getDetails()));

            WebhookDelivery delivery = new WebhookDelivery();
            delivery.setId(UUID.randomUUID().toString());
            delivery.setRequestId(workflow.getId());
            delivery.setEventId(event.getId());
            delivery.setEventType(event.getType());
            delivery.setPayload(objectMapper.writeValueAsString(payload));
            delivery.setCreatedAt(Instant.now());
            delivery.setNextAttemptAt(Instant.now());
            workflow.getWebhookDeliveries().add(delivery);
        } catch (RuntimeException e) {
            log.warn("Unable to enqueue e-signature webhook for request {}", workflow.getId(), e);
        }
    }

    private boolean isWebhookDue(WebhookDelivery delivery, Instant now) {
        return (delivery.getStatus() == WebhookDeliveryStatus.PENDING
                        || delivery.getStatus() == WebhookDeliveryStatus.RETRYING)
                && delivery.getAttemptCount() < MAX_WEBHOOK_ATTEMPTS
                && (delivery.getNextAttemptAt() == null
                        || !delivery.getNextAttemptAt().isAfter(now));
    }

    private void applyWebhookResult(
            WebhookDelivery delivery,
            ESignatureWebhookService.DeliveryResult result,
            Instant attemptedAt) {
        delivery.setAttemptCount(delivery.getAttemptCount() + 1);
        delivery.setLastAttemptAt(attemptedAt);
        delivery.setLastStatusCode(result.statusCode());
        if (result.delivered()) {
            delivery.setStatus(WebhookDeliveryStatus.DELIVERED);
            delivery.setDeliveredAt(attemptedAt);
            delivery.setNextAttemptAt(null);
            delivery.setLastError(null);
            return;
        }
        delivery.setLastError(truncate(result.error(), 500));
        if (delivery.getAttemptCount() >= MAX_WEBHOOK_ATTEMPTS) {
            delivery.setStatus(WebhookDeliveryStatus.FAILED);
            delivery.setNextAttemptAt(null);
            return;
        }
        delivery.setStatus(WebhookDeliveryStatus.RETRYING);
        delivery.setNextAttemptAt(attemptedAt.plus(webhookRetryDelay(delivery.getAttemptCount())));
    }

    private Duration webhookRetryDelay(int attemptCount) {
        long[] minutes = {1, 5, 30, 120, 720, 1440, 2880};
        return Duration.ofMinutes(minutes[Math.min(attemptCount - 1, minutes.length - 1)]);
    }

    private String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }

    private List<SigningField> prepareSigningFields(
            List<SigningField> requestedFields, List<SigningRecipient> recipients) {
        if (requestedFields == null || requestedFields.isEmpty()) {
            return new ArrayList<>();
        }
        List<SigningRecipient> assignableRecipients =
                recipients.stream()
                        .filter(recipient -> recipient.getRole() != SigningRecipient.Role.CC)
                        .toList();
        String soleRecipientId =
                assignableRecipients.size() == 1 ? assignableRecipients.get(0).getId() : null;

        List<SigningField> fields = new ArrayList<>();
        for (int index = 0; index < requestedFields.size(); index++) {
            SigningField requestedField = requestedFields.get(index);
            if (requestedField == null) {
                fields.add(null);
                continue;
            }
            SigningField field = new SigningField(requestedField);
            field.setId(requestedOrGeneratedId(field.getId(), "field"));
            field.setName(defaultIfBlank(field.getName(), "field-" + (index + 1)));
            field.setLabel(defaultIfBlank(field.getLabel(), field.getName()));
            if (StringUtils.hasText(field.getRecipientId())) {
                field.setRecipientId(field.getRecipientId().trim());
            } else if (soleRecipientId != null) {
                field.setRecipientId(soleRecipientId);
            }
            fields.add(field);
        }
        return fields;
    }

    private void validateSigningModel(
            List<SigningRecipient> recipients, List<SigningField> fields) {
        List<ValidationIssue> issues = SigningModelValidator.validate(recipients, fields);
        if (issues.isEmpty()) {
            return;
        }
        String details =
                String.join(
                        "; ",
                        issues.stream()
                                .map(issue -> issue.path() + ": " + issue.message())
                                .toList());
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, details);
    }

    private String requestedOrGeneratedId(String requestedId, String modelName) {
        if (!StringUtils.hasText(requestedId)) {
            return UUID.randomUUID().toString();
        }
        String normalized = requestedId.trim();
        if (!SAFE_ID_PATTERN.matcher(normalized).matches()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Invalid " + modelName + " id");
        }
        return normalized;
    }

    private void validateCreateRequest(ESignatureCreateRequest request) {
        if (request.getRecipients() == null || request.getRecipients().isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "At least one recipient is required");
        }
        if (request.getExpiresAt() != null && !request.getExpiresAt().isAfter(Instant.now())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Expiry must be in the future");
        }
        if (request.getReminderIntervalHours() != null && request.getReminderIntervalHours() < 1) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Reminder interval must be at least one hour");
        }
        for (ESignatureRecipientRequest recipient : request.getRecipients()) {
            if (recipient == null) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "Recipient must not be null");
            }
            if (!StringUtils.hasText(recipient.getName())) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "Recipient name is required");
            }
            if (!StringUtils.hasText(recipient.getEmail())
                    || !RegexPatternUtils.getInstance()
                            .getEmailValidationPattern()
                            .matcher(recipient.getEmail().trim())
                            .matches()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "Recipient email is invalid");
            }
            DeliveryChannel deliveryChannel =
                    recipient.getDeliveryChannel() == null
                            ? DeliveryChannel.EMAIL
                            : recipient.getDeliveryChannel();
            if (deliveryChannel == DeliveryChannel.SMS
                    && (!StringUtils.hasText(recipient.getPhoneNumber())
                            || !recipient
                                    .getPhoneNumber()
                                    .trim()
                                    .matches("^\\+[1-9][0-9]{7,14}$"))) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "SMS recipient phone number must use E.164 format");
            }
            Method authenticationMethod =
                    recipient.getAuthenticationMethod() == null
                            ? Method.EMAIL_LINK
                            : recipient.getAuthenticationMethod();
            if (authenticationMethod == Method.ACCESS_CODE
                    && (!StringUtils.hasText(recipient.getAccessCode())
                            || recipient.getAccessCode().length() < 6
                            || recipient.getAccessCode().length() > 128)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Recipient access code must contain between 6 and 128 characters");
            }
        }
    }

    private void validatePdfFile(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A PDF file is required");
        }
        String filename = sanitizeOriginalFilename(file.getOriginalFilename());
        if (!PDF_EXTENSION_PATTERN.matcher(filename).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File must be a PDF");
        }
        if (file.getSize() > MAX_DOCUMENT_BYTES) {
            throw new ResponseStatusException(
                    HttpStatus.PAYLOAD_TOO_LARGE, "PDF exceeds the 100 GiB workflow limit");
        }
        byte[] header = new byte[5];
        try (InputStream inputStream = file.getInputStream()) {
            if (inputStream.readNBytes(header, 0, header.length) != header.length
                    || header[0] != '%'
                    || header[1] != 'P'
                    || header[2] != 'D'
                    || header[3] != 'F'
                    || header[4] != '-') {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "File content must be a PDF");
            }
        }
    }

    private String sanitizeOriginalFilename(String filename) {
        String simple = Filenames.toSimpleFileName(filename);
        if (!StringUtils.hasText(simple)) {
            return "document.pdf";
        }
        return simple;
    }

    private WorkflowStatus parseWorkflowStatus(String status) {
        if (!StringUtils.hasText(status)) {
            return null;
        }
        try {
            return WorkflowStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown workflow status");
        }
    }

    private AuditEventType parseAuditEventType(String type) {
        if (!StringUtils.hasText(type)) {
            return null;
        }
        try {
            return AuditEventType.valueOf(type.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown audit event type");
        }
    }

    private void ensureWorkflowCanContinue(ESignatureWorkflow workflow) {
        if (!isActiveWorkflow(workflow)) {
            throw new CodedResponseStatusException(
                    HttpStatus.CONFLICT,
                    ESignatureErrorCode.WORKFLOW_STATE_INVALID,
                    "E-signature request is not active: " + workflow.getStatus(),
                    Map.of("currentStatus", workflow.getStatus().name()));
        }
    }

    private void ensureSignerFieldsAssigned(ESignatureWorkflow workflow) {
        for (SigningRecipient recipient : workflow.getRecipients()) {
            if (recipient.getRole() != SigningRecipient.Role.SIGNER) {
                continue;
            }
            boolean hasField =
                    workflow.getFields().stream()
                            .anyMatch(
                                    field ->
                                            field != null
                                                    && Objects.equals(
                                                            field.getRecipientId(),
                                                            recipient.getId()));
            if (!hasField) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "Every signer must have at least one assigned field");
            }
        }
    }

    private boolean isActiveWorkflow(ESignatureWorkflow workflow) {
        return ESignatureWorkflowTransitions.isActive(workflow.getStatus());
    }

    private void ensureRecipientCanAct(SigningRecipient recipient) {
        if (recipient.getRole() == SigningRecipient.Role.CC) {
            throw recipientConflict(
                    HttpStatus.CONFLICT, recipient, "Copy recipients cannot sign or decline");
        }
        switch (recipient.getStatus()) {
            case PENDING ->
                    throw recipientConflict(
                            HttpStatus.CONFLICT,
                            recipient,
                            "Recipient has not been sent a signing request");
            case SIGNED ->
                    throw recipientConflict(
                            HttpStatus.CONFLICT, recipient, "Recipient has already signed");
            case DECLINED ->
                    throw recipientConflict(
                            HttpStatus.CONFLICT, recipient, "Recipient has declined");
            case EXPIRED ->
                    throw recipientConflict(
                            HttpStatus.GONE, recipient, "Recipient signing token expired");
            default -> {}
        }
    }

    private CodedResponseStatusException recipientConflict(
            HttpStatus status, SigningRecipient recipient, String message) {
        return new CodedResponseStatusException(
                status,
                ESignatureErrorCode.RECIPIENT_STATE_INVALID,
                message,
                Map.of("recipientStatus", recipient.getStatus().name()));
    }

    private void ensureRecipientInActiveOrder(
            ESignatureWorkflow workflow, SigningRecipient recipient) {
        if (workflow.isSigningOrder() && !isRecipientInActiveOrder(workflow, recipient)) {
            throw new CodedResponseStatusException(
                    HttpStatus.CONFLICT,
                    ESignatureErrorCode.SIGNING_ORDER_BLOCKED,
                    "This recipient is not next in the signing order");
        }
    }

    private void verifyRecipientAuthentication(
            ESignatureWorkflow workflow, SigningRecipient recipient, String accessCode)
            throws IOException {
        Authentication authentication = recipient.getAuthentication();
        if (authentication == null
                || authentication.getMethod() == Method.EMAIL_LINK
                || authentication.getMethod() == Method.EMAIL_OTP) {
            return;
        }
        Instant now = Instant.now();
        if (authentication.getLockedUntil() != null
                && authentication.getLockedUntil().isAfter(now)) {
            throw new ResponseStatusException(
                    HttpStatus.TOO_MANY_REQUESTS, "Recipient authentication is temporarily locked");
        }
        if (authentication.getMethod() == Method.ACCESS_CODE
                && SigningAccessCodeHasher.matches(
                        accessCode, authentication.getAccessCodeHash())) {
            if (authentication.getFailedAttempts() > 0 || authentication.getLockedUntil() != null) {
                authentication.setFailedAttempts(0);
                authentication.setLockedUntil(null);
                saveActivity(workflow);
            }
            return;
        }
        authentication.setFailedAttempts(authentication.getFailedAttempts() + 1);
        AuditEventType eventType = AuditEventType.RECIPIENT_AUTHENTICATION_FAILED;
        if (authentication.getFailedAttempts() >= MAX_AUTHENTICATION_ATTEMPTS) {
            authentication.setLockedUntil(now.plus(AUTHENTICATION_LOCK_DURATION));
            eventType = AuditEventType.RECIPIENT_AUTHENTICATION_LOCKED;
        }
        addAudit(
                workflow,
                eventType,
                recipient.getId(),
                ActorContext.system(),
                "Recipient authentication attempt rejected",
                Map.of("attemptCount", String.valueOf(authentication.getFailedAttempts())));
        saveActivity(workflow);
        throw new ResponseStatusException(
                eventType == AuditEventType.RECIPIENT_AUTHENTICATION_LOCKED
                        ? HttpStatus.TOO_MANY_REQUESTS
                        : HttpStatus.UNAUTHORIZED,
                eventType == AuditEventType.RECIPIENT_AUTHENTICATION_LOCKED
                        ? "Recipient authentication is temporarily locked"
                        : "Recipient authentication failed");
    }

    private boolean isTerminalRecipient(SigningRecipient recipient) {
        return ESignatureWorkflowTransitions.isTerminal(recipient.getStatus());
    }

    private boolean allRecipientsSigned(ESignatureWorkflow workflow) {
        return workflow.getRecipients().stream()
                .filter(recipient -> recipient.getRole() != SigningRecipient.Role.CC)
                .allMatch(recipient -> recipient.getStatus() == Status.SIGNED);
    }

    private boolean isRecipientInActiveOrder(
            ESignatureWorkflow workflow, SigningRecipient recipient) {
        int activeOrder =
                workflow.getRecipients().stream()
                        .filter(candidate -> candidate.getRole() != SigningRecipient.Role.CC)
                        .filter(candidate -> !isTerminalRecipient(candidate))
                        .mapToInt(SigningRecipient::getSigningOrder)
                        .min()
                        .orElse(recipient.getSigningOrder());
        return recipient.getSigningOrder() == activeOrder;
    }

    private Map<String, String> copyStringMap(Map<String, String> source) {
        if (source == null || source.isEmpty()) {
            return new LinkedHashMap<>();
        }
        Map<String, String> copy = new LinkedHashMap<>();
        source.forEach(
                (key, value) -> {
                    if (key != null && value != null) {
                        copy.put(key, value);
                    }
                });
        return copy;
    }

    private Map<String, String> mergeStringMaps(
            Map<String, String> existing, Map<String, String> updates) {
        Map<String, String> merged = copyStringMap(existing);
        merged.putAll(copyStringMap(updates));
        return merged;
    }

    private String defaultIfBlank(String value, String fallback) {
        return StringUtils.hasText(value) ? value.trim() : fallback;
    }

    private void validateSafeId(String requestId) {
        if (!StringUtils.hasText(requestId) || !SAFE_ID_PATTERN.matcher(requestId).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid request id");
        }
    }

    private Path requestPath(String requestId) {
        validateSafeId(requestId);
        return requestsPath.resolve(requestId).normalize();
    }

    private Path metadataPath(String requestId) {
        return requestPath(requestId).resolve(METADATA_FILE);
    }

    private void verifyWithin(Path parent, Path child) {
        Path normalizedParent = parent.toAbsolutePath().normalize();
        Path normalizedChild = child.toAbsolutePath().normalize();
        if (!normalizedChild.startsWith(normalizedParent)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid storage path");
        }
    }

    private ActorContext actorOrSystem(ActorContext actor) {
        return actor == null ? ActorContext.system() : actor;
    }

    private boolean isOwnedBy(ESignatureWorkflow workflow, ActorContext actor) {
        return !StringUtils.hasText(workflow.getOwnerId())
                || actor == null
                || !StringUtils.hasText(actor.principalId())
                || workflow.getOwnerId().equals(actor.principalId());
    }

    private void ensureOwnedBy(ESignatureWorkflow workflow, ActorContext actor) {
        if (!isOwnedBy(workflow, actor)) {
            // Avoid revealing whether another user's request exists.
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "E-signature request not found");
        }
    }

    public record ActorContext(
            String name, String email, String ipAddress, String userAgent, String principalId) {
        public ActorContext(String name, String email, String ipAddress, String userAgent) {
            this(name, email, ipAddress, userAgent, null);
        }

        public static ActorContext system() {
            return new ActorContext("system", null, null, null, null);
        }

        public ActorContext withFallback(String fallbackName, String fallbackEmail) {
            return new ActorContext(
                    StringUtils.hasText(name) ? name : fallbackName,
                    StringUtils.hasText(email) ? email : fallbackEmail,
                    ipAddress,
                    userAgent,
                    principalId);
        }

        public ActorContext withNetworkFallback(
                String fallbackIpAddress, String fallbackUserAgent) {
            return new ActorContext(
                    name,
                    email,
                    StringUtils.hasText(ipAddress) ? ipAddress : fallbackIpAddress,
                    StringUtils.hasText(userAgent) ? userAgent : fallbackUserAgent,
                    principalId);
        }
    }

    private record TokenResolution(ESignatureWorkflow workflow, SigningRecipient recipient) {}

    @Getter
    public static class DocumentDownload {
        private final Path path;
        private final String filename;

        public DocumentDownload(Path path, String filename) {
            this.path = path;
            this.filename = filename;
        }
    }
}
