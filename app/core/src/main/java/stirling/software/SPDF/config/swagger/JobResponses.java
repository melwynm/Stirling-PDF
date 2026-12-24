package stirling.software.SPDF.config.swagger;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

import stirling.software.common.model.job.ResultFile;

/** Shapes of the job answers that the controller builds as maps, for the API definition only. */
public final class JobResponses {

    private JobResponses() {}

    @Schema(name = "JobFiles")
    public record JobFiles(
            @Schema(description = "The job ID") String jobId,
            @Schema(description = "Number of result files") int fileCount,
            @Schema(description = "The result files; download each by its fileId")
                    List<ResultFile> files) {}

    @Schema(name = "JobFileList")
    public record JobFileList(
            @Schema(description = "The job ID") String jobId,
            @Schema(description = "Always true in this answer") boolean hasMultipleFiles,
            @Schema(description = "The result files; download each by its fileId")
                    List<ResultFile> files) {}

    @Schema(name = "JobCancellation")
    public record JobCancellation(
            @Schema(description = "Confirmation message") String message,
            @Schema(description = "Whether the job was still waiting in the queue")
                    boolean wasQueued,
            @Schema(description = "Its position in the queue, or n/a if it was already running")
                    String queuePosition) {}
}
