package stirling.software.SPDF.controller.api.converters;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;

import stirling.software.SPDF.config.EndpointConfiguration;
import stirling.software.SPDF.model.api.converters.ConvertToImageRequest;
import stirling.software.common.service.CustomPDFDocumentFactory;
import stirling.software.common.util.CheckProgramInstall;
import stirling.software.common.util.GeneralUtils;
import stirling.software.common.util.ProcessExecutor;
import stirling.software.common.util.ProcessExecutor.ProcessExecutorResult;
import stirling.software.common.util.TempFileManager;

class ConvertImgPDFControllerTest {

    @TempDir Path tempDir;

    private Path outputDir;

    @Test
    void returnsEveryPageWhenConvertingToSeparateWebpImages() throws Exception {
        ResponseEntity<?> response = convertToWebp(3);

        List<String> names = new ArrayList<>();
        try (ZipInputStream zip =
                new ZipInputStream(new ByteArrayInputStream((byte[]) response.getBody()))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                names.add(entry.getName());
            }
        }
        assertEquals(
                List.of("page_1.webp", "page_2.webp", "page_3.webp"),
                names.stream().sorted().toList());
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void removesTheWebpOutputDirectory(int pages) throws Exception {
        assertEquals(200, convertToWebp(pages).getStatusCode().value());
        assertFalse(Files.exists(outputDir));
    }

    private ResponseEntity<?> convertToWebp(int pages) throws Exception {
        ConvertToImageRequest request = new ConvertToImageRequest();
        request.setFileInput(
                new MockMultipartFile(
                        "fileInput",
                        "input.pdf",
                        MediaType.APPLICATION_PDF_VALUE,
                        "%PDF-1.7".getBytes()));
        request.setImageFormat("webp");
        request.setSingleOrMultiple("multiple");

        ProcessExecutor executor = mock(ProcessExecutor.class);
        when(executor.runCommandWithOutputHandling(anyList()))
                .thenAnswer(
                        invocation -> {
                            List<String> command = invocation.getArgument(0);
                            outputDir = Path.of(command.get(3));
                            for (int page = 1; page <= pages; page++) {
                                Files.writeString(
                                        outputDir.resolve("page_" + page + ".webp"), "image");
                            }
                            return mock(ProcessExecutorResult.class);
                        });

        try (MockedStatic<CheckProgramInstall> programs = mockStatic(CheckProgramInstall.class);
                MockedStatic<GeneralUtils> utils =
                        mockStatic(GeneralUtils.class, CALLS_REAL_METHODS);
                MockedStatic<ProcessExecutor> executors = mockStatic(ProcessExecutor.class)) {
            programs.when(CheckProgramInstall::isPythonAvailable).thenReturn(true);
            programs.when(CheckProgramInstall::getAvailablePythonCommand).thenReturn("python3");
            utils.when(() -> GeneralUtils.extractScript(any()))
                    .thenReturn(tempDir.resolve("png_to_webp.py"));
            executors
                    .when(
                            () ->
                                    ProcessExecutor.getInstance(
                                            eq(ProcessExecutor.Processes.PYTHON_OPENCV)))
                    .thenReturn(executor);

            return new ConvertImgPDFController(
                            mock(CustomPDFDocumentFactory.class),
                            mock(TempFileManager.class),
                            mock(EndpointConfiguration.class))
                    .convertToImage(request);
        }
    }
}
