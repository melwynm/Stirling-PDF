package stirling.software.SPDF.model.api.misc;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/** Result of an automated accessibility check of one PDF. */
public record AccessibilityReport(
        int totalPages,
        @Schema(description = "Checks that found a problem") int failed,
        @Schema(description = "Checks that found something worth a look") int warnings,
        int passed,
        List<Check> checks,
        PdfUaResult pdfUa) {

    public enum Status {
        PASS,
        WARNING,
        FAIL,
        NOT_APPLICABLE
    }

    public record Check(
            @Schema(description = "Stable identifier of the check", example = "documentLanguage")
                    String id,
            Status status,
            @Schema(description = "What was found, in English") String message,
            @Schema(description = "Number of items affected, 0 when not counted") int count,
            @Schema(description = "1-based numbers of the affected pages, first 100 only")
                    List<Integer> pages,
            @Schema(description = "Whether fix-accessibility can correct it") boolean fixable) {}

    public enum PdfUaStatus {
        COMPLIANT,
        NOT_COMPLIANT,
        UNAVAILABLE
    }

    @Schema(
            description =
                    "PDF/UA-1 machine check by veraPDF. Passing it does not prove that a document is"
                            + " accessible: reading order and the wording of descriptions need a"
                            + " person to review them")
    public record PdfUaResult(PdfUaStatus status, List<FailedRule> failedRules) {}

    public record FailedRule(
            @Schema(description = "Clause of ISO 14289-1", example = "7.1") String clause,
            int testNumber,
            String description,
            int occurrences) {}
}
