package stirling.software.SPDF.exception;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.MessageSource;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.server.ResponseStatusException;

import jakarta.servlet.http.HttpServletRequest;

class GlobalExceptionHandlerTest {

    private GlobalExceptionHandler handler;
    private HttpServletRequest request;

    @BeforeEach
    void setUp() {
        MessageSource messageSource = mock(MessageSource.class);
        Environment environment = mock(Environment.class);
        request = mock(HttpServletRequest.class);

        when(messageSource.getMessage(anyString(), any(), anyString(), any(Locale.class)))
                .thenAnswer(invocation -> invocation.getArgument(2));
        when(environment.getActiveProfiles()).thenReturn(new String[0]);
        when(request.getRequestURI()).thenReturn("/api/v1/general/rotate-pdf");

        handler = new GlobalExceptionHandler(messageSource, environment);
    }

    @Test
    void maxUploadSizeExceededReturnsStructuredPayloadTooLargeProblem() {
        ResponseEntity<ProblemDetail> response =
                handler.handleMaxUploadSize(
                        new MaxUploadSizeExceededException(4L * 1024 * 1024), request);

        assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals(4L, response.getBody().getProperties().get("maxSizeMB"));
        assertEquals(
                "Reduce the file size to be within the upload limit.",
                response.getBody().getProperties().get("actionRequired"));
    }

    @Test
    void responseStatusExceptionKeepsItsStatusAndExposesTheErrorCode() {
        ResponseEntity<ProblemDetail> plain =
                handler.handleResponseStatus(
                        new ResponseStatusException(
                                HttpStatus.GONE, "This signing request has expired"),
                        request);

        assertEquals(HttpStatus.GONE, plain.getStatusCode());
        assertNotNull(plain.getBody());
        assertEquals("This signing request has expired", plain.getBody().getDetail());
        assertEquals(null, plain.getBody().getProperties().get("code"));

        ResponseEntity<ProblemDetail> coded =
                handler.handleResponseStatus(
                        new CodedResponseStatusException(
                                HttpStatus.CONFLICT,
                                "WORKFLOW_REVISION_STALE",
                                "The e-signature request changed since it was last read",
                                Map.of("currentWorkflowRevision", 7L)),
                        request);

        assertEquals(HttpStatus.CONFLICT, coded.getStatusCode());
        assertNotNull(coded.getBody());
        assertEquals("WORKFLOW_REVISION_STALE", coded.getBody().getProperties().get("code"));
        assertEquals(7L, coded.getBody().getProperties().get("currentWorkflowRevision"));
        assertEquals(HttpStatus.CONFLICT.value(), coded.getBody().getStatus());
    }

    @Test
    void handleNoResource_returnsNotFound() {
        when(request.getRequestURI()).thenReturn("/api/v1/general/nope");

        ResponseEntity<ProblemDetail> response =
                handler.handleNoResource(
                        new org.springframework.web.servlet.resource.NoResourceFoundException(
                                org.springframework.http.HttpMethod.POST,
                                "/api/v1/general/nope",
                                "api/v1/general/nope"),
                        request);

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
    }
}
