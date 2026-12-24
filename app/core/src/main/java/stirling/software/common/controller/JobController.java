package stirling.software.common.controller;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

import jakarta.servlet.http.HttpServletRequest;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import stirling.software.SPDF.config.swagger.FileResponse;
import stirling.software.SPDF.config.swagger.JobResponses;
import stirling.software.common.model.job.JobResult;
import stirling.software.common.model.job.ResultFile;
import stirling.software.common.service.FileStorage;
import stirling.software.common.service.JobOwnershipService;
import stirling.software.common.service.JobQueue;
import stirling.software.common.service.TaskManager;
import stirling.software.common.util.RegexPatternUtils;

/** REST controller for job-related endpoints */
@RestController
@RequiredArgsConstructor
@Slf4j
@RequestMapping("/api/v1/general")
@Tag(name = "Job Management", description = "Job Management API")
public class JobController {

    private final TaskManager taskManager;
    private final FileStorage fileStorage;
    private final JobQueue jobQueue;
    private final HttpServletRequest request;

    @Autowired(required = false)
    private JobOwnershipService jobOwnershipService;

    /**
     * Get the status of a job
     *
     * @param jobId The job ID
     * @return The job result
     */
    @GetMapping("/job/{jobId}")
    @ApiResponse(
            responseCode = "200",
            description = "The job status",
            content =
                    @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = JobResult.class)))
    @Operation(
            summary = "Get job status",
            description =
                    "Tells whether a background job is complete, and lists its result files. While the job waits in the queue, the answer holds the same data under jobResult, and its position under queueInfo.")
    public ResponseEntity<?> getJobStatus(
            @Parameter(description = "The job ID that a call with async=true returned")
                    @PathVariable("jobId")
                    String jobId) {
        // Validate job ownership
        if (!validateJobAccess(jobId)) {
            log.warn("Unauthorized attempt to access job status: {}", jobId);
            return ResponseEntity.status(403)
                    .body(Map.of("message", "You are not authorized to access this job"));
        }

        JobResult result = taskManager.getJobResult(jobId);
        if (result == null) {
            return ResponseEntity.notFound().build();
        }

        // Check if the job is in the queue and add queue information
        if (!result.isComplete() && jobQueue.isJobQueued(jobId)) {
            int position = jobQueue.getJobPosition(jobId);
            Map<String, Object> resultWithQueueInfo =
                    Map.of(
                            "jobResult",
                            result,
                            "queueInfo",
                            Map.of("inQueue", true, "position", position));
            return ResponseEntity.ok(resultWithQueueInfo);
        }

        return ResponseEntity.ok(result);
    }

    /**
     * Get the result of a job
     *
     * @param jobId The job ID
     * @return The job result
     */
    @GetMapping("/job/{jobId}/result")
    @ApiResponse(
            responseCode = "200",
            description =
                    "The result file, or JSON when there are several files or the result is not a file",
            content = {
                @Content(
                        mediaType = "application/octet-stream",
                        schema =
                                @Schema(
                                        type = "string",
                                        format = "binary",
                                        description =
                                                "The result file, sent with its own content type")),
                @Content(
                        mediaType = "application/json",
                        schema = @Schema(implementation = JobResponses.JobFileList.class))
            })
    @Operation(
            summary = "Get job result",
            description =
                    "Returns the outcome of a completed background job. A single result file is downloaded directly. Several files are listed as JSON, to download one by one. Answers 400 while the job is running or if it failed.")
    public ResponseEntity<?> getJobResult(
            @Parameter(description = "The job ID that a call with async=true returned")
                    @PathVariable("jobId")
                    String jobId) {
        // Validate job ownership
        if (!validateJobAccess(jobId)) {
            log.warn("Unauthorized attempt to access job result: {}", jobId);
            return ResponseEntity.status(403)
                    .body(Map.of("message", "You are not authorized to access this job"));
        }

        JobResult result = taskManager.getJobResult(jobId);
        if (result == null) {
            return ResponseEntity.notFound().build();
        }

        if (!result.isComplete()) {
            return ResponseEntity.badRequest().body("Job is not complete yet");
        }

        if (result.getError() != null) {
            return ResponseEntity.badRequest().body("Job failed: " + result.getError());
        }

        // Handle multiple files - return metadata for client to download individually
        if (result.hasMultipleFiles()) {
            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(
                            Map.of(
                                    "jobId",
                                    jobId,
                                    "hasMultipleFiles",
                                    true,
                                    "files",
                                    result.getAllResultFiles()));
        }

        // Handle single file (download directly)
        if (result.hasFiles() && !result.hasMultipleFiles()) {
            try {
                List<ResultFile> files = result.getAllResultFiles();
                ResultFile singleFile = files.get(0);
                byte[] fileContent = fileStorage.retrieveBytes(singleFile.getFileId());
                return ResponseEntity.ok()
                        .header("Content-Type", singleFile.getContentType())
                        .header(
                                "Content-Disposition",
                                createContentDispositionHeader(singleFile.getFileName()))
                        .body(fileContent);
            } catch (Exception e) {
                log.error("Error retrieving file for job {}: {}", jobId, e.getMessage(), e);
                return ResponseEntity.internalServerError()
                        .body("Error retrieving file: " + e.getMessage());
            }
        }

        return ResponseEntity.ok(result.getResult());
    }

    // Admin-only endpoints have been moved to AdminJobController in the proprietary package

    /**
     * Cancel a job by its ID
     *
     * <p>This method should only allow cancellation of jobs that were created by the current user.
     * The jobId should be part of the user's session or otherwise linked to their identity.
     *
     * @param jobId The job ID
     * @return Response indicating whether the job was cancelled
     */
    @DeleteMapping("/job/{jobId}")
    @ApiResponse(
            responseCode = "200",
            description = "The job was cancelled",
            content =
                    @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = JobResponses.JobCancellation.class)))
    @Operation(
            summary = "Cancel a job",
            description =
                    "Cancels a job that is queued or running. Answers 400 if the job is already complete.")
    public ResponseEntity<?> cancelJob(
            @Parameter(description = "The job ID that a call with async=true returned")
                    @PathVariable("jobId")
                    String jobId) {
        log.debug("Request to cancel job: {}", jobId);

        // Validate job ownership
        if (!validateJobAccess(jobId)) {
            log.warn("Unauthorized attempt to cancel job: {}", jobId);
            return ResponseEntity.status(403)
                    .body(Map.of("message", "You are not authorized to cancel this job"));
        }

        // First check if the job is in the queue
        boolean cancelled = false;
        int queuePosition = -1;

        if (jobQueue.isJobQueued(jobId)) {
            queuePosition = jobQueue.getJobPosition(jobId);
            cancelled = jobQueue.cancelJob(jobId);
            log.info("Cancelled queued job: {} (was at position {})", jobId, queuePosition);
        }

        // If not in queue or couldn't cancel, try to cancel in TaskManager
        if (!cancelled) {
            JobResult result = taskManager.getJobResult(jobId);
            if (result != null && !result.isComplete()) {
                // Mark as error with cancellation message
                taskManager.setError(jobId, "Job was cancelled by user");
                cancelled = true;
                log.info("Marked job as cancelled in TaskManager: {}", jobId);
            }
        }

        if (cancelled) {
            return ResponseEntity.ok(
                    Map.of(
                            "message",
                            "Job cancelled successfully",
                            "wasQueued",
                            queuePosition >= 0,
                            "queuePosition",
                            queuePosition >= 0 ? queuePosition : "n/a"));
        } else {
            // Job not found or already complete
            JobResult result = taskManager.getJobResult(jobId);
            if (result == null) {
                return ResponseEntity.notFound().build();
            } else if (result.isComplete()) {
                return ResponseEntity.badRequest()
                        .body(Map.of("message", "Cannot cancel job that is already complete"));
            } else {
                return ResponseEntity.internalServerError()
                        .body(Map.of("message", "Failed to cancel job for unknown reason"));
            }
        }
    }

    /**
     * Get the list of files for a job
     *
     * @param jobId The job ID
     * @return List of files for the job
     */
    @GetMapping("/job/{jobId}/result/files")
    @ApiResponse(
            responseCode = "200",
            description = "The result files",
            content =
                    @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = JobResponses.JobFiles.class)))
    @Operation(
            summary = "Get job result files",
            description =
                    "Lists the files a completed background job produced. Answers 400 while the job is running or if it failed.")
    public ResponseEntity<?> getJobFiles(
            @Parameter(description = "The job ID that a call with async=true returned")
                    @PathVariable("jobId")
                    String jobId) {
        // Validate job ownership
        if (!validateJobAccess(jobId)) {
            log.warn("Unauthorized attempt to access job files: {}", jobId);
            return ResponseEntity.status(403)
                    .body(Map.of("message", "You are not authorized to access this job"));
        }

        JobResult result = taskManager.getJobResult(jobId);
        if (result == null) {
            return ResponseEntity.notFound().build();
        }

        if (!result.isComplete()) {
            return ResponseEntity.badRequest().body("Job is not complete yet");
        }

        if (result.getError() != null) {
            return ResponseEntity.badRequest().body("Job failed: " + result.getError());
        }

        List<ResultFile> files = result.getAllResultFiles();
        return ResponseEntity.ok(
                Map.of(
                        "jobId", jobId,
                        "fileCount", files.size(),
                        "files", files));
    }

    /**
     * Get metadata for an individual file by its file ID
     *
     * @param fileId The file ID
     * @return The file metadata
     */
    @GetMapping("/files/{fileId}/metadata")
    @ApiResponse(
            responseCode = "200",
            description = "The file details",
            content =
                    @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = ResultFile.class)))
    @Operation(
            summary = "Get file metadata",
            description = "Returns the name, content type and size of a job result file.")
    public ResponseEntity<?> getFileMetadata(
            @Parameter(description = "The file ID, as listed in the job result")
                    @PathVariable("fileId")
                    String fileId) {
        try {
            String jobKey = taskManager.findJobKeyByFileId(fileId);
            if (jobKey == null) {
                return ResponseEntity.notFound().build();
            }

            if (!validateJobAccess(jobKey)) {
                log.warn("Unauthorized attempt to access file metadata: {}", fileId);
                return ResponseEntity.status(403)
                        .body(Map.of("message", "You are not authorized to access this file"));
            }

            // Find the file metadata from any job that contains this file
            ResultFile resultFile = taskManager.findResultFileByFileId(fileId);

            if (resultFile != null) {
                return ResponseEntity.ok(resultFile);
            }

            if (!isSecurityEnabled()) {
                // Backwards compatibility when ownership service is unavailable
                if (!fileStorage.fileExists(fileId)) {
                    return ResponseEntity.notFound().build();
                }

                // File exists but no metadata found, get basic info efficiently
                long fileSize = fileStorage.getFileSize(fileId);
                return ResponseEntity.ok(
                        Map.of(
                                "fileId",
                                fileId,
                                "fileName",
                                "unknown",
                                "contentType",
                                MediaType.APPLICATION_OCTET_STREAM_VALUE,
                                "fileSize",
                                fileSize));
            }

            return ResponseEntity.notFound().build();
        } catch (Exception e) {
            log.error("Error retrieving file metadata {}: {}", fileId, e.getMessage(), e);
            return ResponseEntity.internalServerError()
                    .body("Error retrieving file metadata: " + e.getMessage());
        }
    }

    /**
     * Download an individual file by its file ID
     *
     * @param fileId The file ID
     * @return The file content
     */
    @GetMapping("/files/{fileId}")
    @FileResponse(description = "The file, sent with its own content type")
    @Operation(
            summary = "Download a file",
            description = "Downloads one job result file by its fileId.")
    public ResponseEntity<?> downloadFile(
            @Parameter(description = "The file ID, as listed in the job result")
                    @PathVariable("fileId")
                    String fileId) {
        try {
            String jobKey = taskManager.findJobKeyByFileId(fileId);
            if (jobKey == null) {
                return ResponseEntity.notFound().build();
            }

            if (!validateJobAccess(jobKey)) {
                log.warn("Unauthorized attempt to download file: {}", fileId);
                return ResponseEntity.status(403)
                        .body(Map.of("message", "You are not authorized to access this file"));
            }

            // Retrieve file content
            byte[] fileContent = fileStorage.retrieveBytes(fileId);

            // Find the file metadata from any job that contains this file
            // This is for getting the original filename and content type
            ResultFile resultFile = taskManager.findResultFileByFileId(fileId);

            String fileName = resultFile != null ? resultFile.getFileName() : "download";
            String contentType =
                    resultFile != null
                            ? resultFile.getContentType()
                            : MediaType.APPLICATION_OCTET_STREAM_VALUE;

            return ResponseEntity.ok()
                    .header("Content-Type", contentType)
                    .header("Content-Disposition", createContentDispositionHeader(fileName))
                    .body(fileContent);
        } catch (Exception e) {
            log.error("Error retrieving file {}: {}", fileId, e.getMessage(), e);
            return ResponseEntity.internalServerError().body("Error retrieving file");
        }
    }

    private boolean isSecurityEnabled() {
        return jobOwnershipService != null;
    }

    /**
     * Create Content-Disposition header with UTF-8 filename support
     *
     * @param fileName The filename to encode
     * @return Content-Disposition header value
     */
    private String createContentDispositionHeader(String fileName) {
        try {
            String encodedFileName =
                    RegexPatternUtils.getInstance()
                            .getPlusSignPattern()
                            .matcher(URLEncoder.encode(fileName, StandardCharsets.UTF_8))
                            .replaceAll("%20"); // URLEncoder uses + for spaces, but we want %20
            return "attachment; filename=\"" + fileName + "\"; filename*=UTF-8''" + encodedFileName;
        } catch (Exception e) {
            // Fallback to basic filename if encoding fails
            return "attachment; filename=\"" + fileName + "\"";
        }
    }

    /**
     * Validate that the current user has access to the given job.
     *
     * @param jobId the job identifier to validate
     * @return true if user has access, false otherwise
     */
    private boolean validateJobAccess(String jobId) {
        // If JobOwnershipService is available (security enabled), use it
        if (jobOwnershipService != null) {
            try {
                return jobOwnershipService.validateJobAccess(jobId);
            } catch (SecurityException e) {
                log.warn("Job ownership validation failed for jobId {}: {}", jobId, e.getMessage());
                return false;
            }
        }

        // Security disabled - allow all access (backwards compatibility)
        // When security is not enabled, any user can access any job by jobId
        return true;
    }
}
