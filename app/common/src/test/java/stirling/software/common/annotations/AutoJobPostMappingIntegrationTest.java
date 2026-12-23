package stirling.software.common.annotations;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import jakarta.servlet.http.HttpServletRequest;

import stirling.software.common.aop.AutoJobAspect;
import stirling.software.common.model.api.PDFFile;
import stirling.software.common.service.FileStorage;
import stirling.software.common.service.JobExecutorService;
import stirling.software.common.service.StoredMultipartFile;

@ExtendWith(MockitoExtension.class)
class AutoJobPostMappingIntegrationTest {

    private AutoJobAspect autoJobAspect;

    @Mock private JobExecutorService jobExecutorService;

    @Mock private HttpServletRequest request;

    @Mock private FileStorage fileStorage;

    @BeforeEach
    void setUp() {
        autoJobAspect = new AutoJobAspect(jobExecutorService, request, fileStorage);
    }

    @Mock private ProceedingJoinPoint joinPoint;

    @Mock private AutoJobPostMapping autoJobPostMapping;

    @Captor private ArgumentCaptor<Supplier<Object>> workCaptor;

    @Captor private ArgumentCaptor<Boolean> asyncCaptor;

    @Captor private ArgumentCaptor<Long> timeoutCaptor;

    @Captor private ArgumentCaptor<Boolean> queueableCaptor;

    @Captor private ArgumentCaptor<Integer> resourceWeightCaptor;

    @Test
    void shouldExecuteWithCustomParameters() throws Throwable {
        // Given
        PDFFile pdfFile = new PDFFile();
        pdfFile.setFileId("test-file-id");
        Object[] args = {pdfFile};

        when(joinPoint.getArgs()).thenReturn(args);
        when(request.getParameter("async")).thenReturn("true");
        when(autoJobPostMapping.timeout()).thenReturn(60000L);
        when(autoJobPostMapping.retryCount()).thenReturn(3);
        when(autoJobPostMapping.trackProgress()).thenReturn(true);
        when(autoJobPostMapping.queueable()).thenReturn(true);
        when(autoJobPostMapping.resourceWeight()).thenReturn(75);

        MultipartFile mockFile = mock(MultipartFile.class);
        when(fileStorage.retrieveFile("test-file-id")).thenReturn(mockFile);

        when(jobExecutorService.runJobGeneric(
                        anyBoolean(), any(Supplier.class), anyLong(), anyBoolean(), anyInt()))
                .thenReturn(ResponseEntity.ok("success"));

        // When
        Object result = autoJobAspect.wrapWithJobExecution(joinPoint, autoJobPostMapping);

        // Then
        assertEquals(ResponseEntity.ok("success"), result);

        verify(jobExecutorService)
                .runJobGeneric(
                        asyncCaptor.capture(),
                        workCaptor.capture(),
                        timeoutCaptor.capture(),
                        queueableCaptor.capture(),
                        resourceWeightCaptor.capture());

        assertTrue(asyncCaptor.getValue(), "Async should be true");
        assertEquals(60000L, timeoutCaptor.getValue(), "Timeout should be 60000ms");
        assertTrue(queueableCaptor.getValue(), "Queueable should be true");
        assertEquals(75, resourceWeightCaptor.getValue(), "Resource weight should be 75");

        // Test that file was resolved
        assertNotNull(pdfFile.getFileInput(), "File input should be set");
    }

    @Test
    void shouldRetryOnError() throws Throwable {
        // Given
        when(joinPoint.getArgs()).thenReturn(new Object[0]);
        when(request.getParameter("async")).thenReturn("false");
        when(autoJobPostMapping.timeout()).thenReturn(-1L);
        when(autoJobPostMapping.retryCount()).thenReturn(2);
        when(autoJobPostMapping.trackProgress()).thenReturn(false);
        when(autoJobPostMapping.queueable()).thenReturn(false);
        when(autoJobPostMapping.resourceWeight()).thenReturn(50);

        // First call throws exception, second succeeds
        when(joinPoint.proceed(any()))
                .thenThrow(new RuntimeException("First attempt failed"))
                .thenReturn(ResponseEntity.ok("retry succeeded"));

        // Mock jobExecutorService to execute the work immediately
        when(jobExecutorService.runJobGeneric(
                        anyBoolean(), any(Supplier.class), anyLong(), anyBoolean(), anyInt()))
                .thenAnswer(
                        invocation -> {
                            Supplier<Object> work = invocation.getArgument(1);
                            return work.get();
                        });

        // When
        Object result = autoJobAspect.wrapWithJobExecution(joinPoint, autoJobPostMapping);

        // Then
        assertEquals(ResponseEntity.ok("retry succeeded"), result);

        // Verify that proceed was called twice (initial attempt + 1 retry)
        verify(joinPoint, times(2)).proceed(any());
    }

    @Test
    void shouldHandlePDFFileWithAsyncRequests() throws Throwable {
        // Given
        PDFFile pdfFile = new PDFFile();
        pdfFile.setFileInput(mock(MultipartFile.class));
        Object[] args = {pdfFile};

        when(joinPoint.getArgs()).thenReturn(args);
        when(request.getParameter("async")).thenReturn("true");
        when(autoJobPostMapping.retryCount()).thenReturn(1);

        when(fileStorage.storeFile(any(MultipartFile.class))).thenReturn("stored-file-id");
        when(fileStorage.retrieveFile("stored-file-id")).thenReturn(mock(MultipartFile.class));

        // Mock job executor to return a successful response
        when(jobExecutorService.runJobGeneric(
                        anyBoolean(), any(Supplier.class), anyLong(), anyBoolean(), anyInt()))
                .thenReturn(ResponseEntity.ok("success"));

        // When
        autoJobAspect.wrapWithJobExecution(joinPoint, autoJobPostMapping);

        // Then
        assertEquals(
                "stored-file-id",
                pdfFile.getFileId(),
                "FileId should be set to the stored file id");
        assertNotNull(pdfFile.getFileInput(), "FileInput should be replaced with persistent file");

        // Verify storage operations
        verify(fileStorage).storeFile(any(MultipartFile.class));
        verify(fileStorage).retrieveFile("stored-file-id");
    }

    @Test
    void shouldKeepEveryUploadReadableForAsyncJobs(@TempDir Path tempDir) throws Throwable {
        UploadRequest upload = new UploadRequest();
        upload.fileInput = new MultipartFile[] {upload("a.pdf"), upload("b.pdf")};
        upload.attachments = List.of(upload("c.txt"));
        runWork(new Object[] {upload}, "true");
        when(fileStorage.storeUpload(any(MultipartFile.class)))
                .thenAnswer(invocation -> store(tempDir, invocation.getArgument(0)));
        List<String> read = new ArrayList<>();
        when(joinPoint.proceed(any()))
                .thenAnswer(
                        invocation -> {
                            for (MultipartFile file : upload.fileInput) {
                                read.add(file.getOriginalFilename());
                                assertInstanceOf(StoredMultipartFile.class, file);
                            }
                            read.add(upload.attachments.get(0).getOriginalFilename());
                            return ResponseEntity.ok("done");
                        });

        autoJobAspect.wrapWithJobExecution(joinPoint, autoJobPostMapping);

        assertEquals(List.of("a.pdf", "b.pdf", "c.txt"), read);
        for (String name : read) {
            verify(fileStorage).deleteFile(name);
        }
    }

    @Test
    void shouldRejectRequestWithoutFile() {
        when(joinPoint.getArgs()).thenReturn(new Object[] {new PDFFile()});

        IllegalArgumentException error =
                assertThrows(
                        IllegalArgumentException.class,
                        () -> autoJobAspect.wrapWithJobExecution(joinPoint, autoJobPostMapping));

        assertEquals("Either fileInput or fileId must be provided", error.getMessage());
    }

    @Test
    void shouldWriteJobTicketAsStreamWhenEndpointStreams() throws Throwable {
        when(joinPoint.getArgs()).thenReturn(new Object[0]);
        when(autoJobPostMapping.retryCount()).thenReturn(1);
        MethodSignature signature = mock(MethodSignature.class);
        when(signature.getMethod())
                .thenReturn(StreamingEndpoint.class.getDeclaredMethod("streams"));
        when(joinPoint.getSignature()).thenReturn(signature);
        when(jobExecutorService.runJobGeneric(
                        anyBoolean(), any(Supplier.class), anyLong(), anyBoolean(), anyInt()))
                .thenAnswer(
                        invocation ->
                                ResponseEntity.internalServerError()
                                        .body(Map.of("error", "Job failed: reason")));

        ResponseEntity<?> response =
                (ResponseEntity<?>)
                        autoJobAspect.wrapWithJobExecution(joinPoint, autoJobPostMapping);

        assertEquals(500, response.getStatusCode().value());
        assertEquals(MediaType.APPLICATION_JSON, response.getHeaders().getContentType());
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        assertInstanceOf(StreamingResponseBody.class, response.getBody()).writeTo(output);
        assertEquals("{\"error\":\"Job failed: reason\"}", output.toString());
    }

    private void runWork(Object[] args, String async) {
        when(joinPoint.getArgs()).thenReturn(args);
        when(request.getParameter("async")).thenReturn(async);
        when(autoJobPostMapping.retryCount()).thenReturn(1);
        when(jobExecutorService.runJobGeneric(
                        anyBoolean(), any(Supplier.class), anyLong(), anyBoolean(), anyInt()))
                .thenAnswer(invocation -> invocation.<Supplier<Object>>getArgument(1).get());
    }

    private static MultipartFile upload(String name) {
        return new MockMultipartFile("fileInput", name, "application/pdf", name.getBytes());
    }

    private static StoredMultipartFile store(Path directory, MultipartFile file)
            throws IOException {
        String name = file.getOriginalFilename();
        Path path = Files.write(directory.resolve(name), file.getBytes());
        return new StoredMultipartFile(name, path, file.getName(), name, file.getContentType());
    }

    private static class UploadRequest {
        private MultipartFile[] fileInput;
        private List<MultipartFile> attachments;
    }

    private interface StreamingEndpoint {
        ResponseEntity<StreamingResponseBody> streams();
    }
}
