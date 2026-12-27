package stirling.software.SPDF.controller.api.form;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import stirling.software.common.service.CustomPDFDocumentFactory;

import tools.jackson.databind.json.JsonMapper;

class FormFieldEditingTest {

    private static final String NAME_FIELD =
            "{\"name\":\"fullName\",\"label\":\"Full name\",\"type\":\"text\",\"pageIndex\":0,"
                    + "\"x\":50,\"y\":700,\"width\":200,\"height\":20}";
    private static final String COLOUR_FIELD =
            "{\"name\":\"colour\",\"type\":\"radio\",\"pageIndex\":0,\"x\":50,\"y\":600,"
                    + "\"width\":100,\"height\":60,\"options\":[\"Red\",\"Blue\"]}";

    private FormFillController controller;

    @BeforeEach
    void setUp() throws Exception {
        CustomPDFDocumentFactory factory = mock(CustomPDFDocumentFactory.class);
        when(factory.load(any(MultipartFile.class)))
                .thenAnswer(call -> Loader.loadPDF(call.<MultipartFile>getArgument(0).getBytes()));
        controller = new FormFillController(factory, JsonMapper.builder().build());
    }

    @Test
    void addsFieldsToAPlainPdf() throws IOException {
        ResponseEntity<byte[]> response =
                controller.addFields(
                        pdf(blankPdf()), json("[" + NAME_FIELD + "," + COLOUR_FIELD + "]"));

        assertEquals(HttpStatus.OK, response.getStatusCode());
        try (PDDocument result = Loader.loadPDF(response.getBody())) {
            PDAcroForm form = result.getDocumentCatalog().getAcroForm(null);
            assertEquals("Full name", form.getField("fullName").getAlternateFieldName());
            assertEquals(2, form.getField("colour").getWidgets().size());
        }
    }

    @Test
    void appliesAddModifyAndDeleteTogether() throws IOException {
        byte[] start =
                controller
                        .addFields(
                                pdf(blankPdf()), json("[" + NAME_FIELD + "," + COLOUR_FIELD + "]"))
                        .getBody();

        ResponseEntity<byte[]> response =
                controller.editFields(
                        pdf(start),
                        json(
                                "{\"add\":[{\"name\":\"agree\",\"type\":\"checkbox\",\"pageIndex\":0,"
                                        + "\"x\":50,\"y\":500,\"width\":15,\"height\":15}],"
                                        + "\"modify\":[{\"targetName\":\"fullName\",\"x\":100,"
                                        + "\"required\":true}],\"delete\":[\"colour\"]}"));

        assertNull(response.getHeaders().getFirst(FormFillController.SKIPPED_EDITS_HEADER));
        try (PDDocument result = Loader.loadPDF(response.getBody())) {
            PDAcroForm form = result.getDocumentCatalog().getAcroForm(null);
            assertNotNull(form.getField("agree"));
            assertNull(form.getField("colour"));
            assertTrue(form.getField("fullName").isRequired());
            assertEquals(
                    100f,
                    form.getField("fullName").getWidgets().get(0).getRectangle().getLowerLeftX());
        }
    }

    @Test
    void reportsEditsTheDocumentCouldNotTake() throws IOException {
        ResponseEntity<byte[]> response =
                controller.editFields(
                        pdf(blankPdf()),
                        json("{\"add\":[" + NAME_FIELD + "],\"delete\":[\"missing\"]}"));

        assertEquals(
                "1", response.getHeaders().getFirst(FormFillController.SKIPPED_EDITS_TOTAL_HEADER));
        String skipped =
                new String(
                        Base64.getDecoder()
                                .decode(
                                        response.getHeaders()
                                                .getFirst(FormFillController.SKIPPED_EDITS_HEADER)),
                        StandardCharsets.UTF_8);
        assertTrue(skipped.contains("missing"), skipped);
        try (PDDocument result = Loader.loadPDF(response.getBody())) {
            assertNotNull(result.getDocumentCatalog().getAcroForm(null).getField("fullName"));
        }
    }

    @Test
    void refusesNamesAPdfCannotStoreAndEmptyBatches() throws IOException {
        MultipartFile file = pdf(blankPdf());
        byte[] dotted = json("[" + NAME_FIELD.replace("fullName", "full.name") + "]");

        assertThrows(IllegalArgumentException.class, () -> controller.addFields(file, dotted));
        assertThrows(IllegalArgumentException.class, () -> controller.editFields(file, json("{}")));
    }

    private static byte[] json(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static MultipartFile pdf(byte[] content) {
        return new MockMultipartFile("file", "form.pdf", "application/pdf", content);
    }

    private static byte[] blankPdf() throws IOException {
        try (PDDocument document = new PDDocument();
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            document.addPage(new PDPage());
            document.save(out);
            return out.toByteArray();
        }
    }
}
