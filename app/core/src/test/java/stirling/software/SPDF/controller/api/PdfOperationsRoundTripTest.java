package stirling.software.SPDF.controller.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import java.util.zip.ZipInputStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDField;
import org.apache.pdfbox.pdmodel.interactive.form.PDTextField;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;

import stirling.software.SPDF.controller.api.misc.StampController;
import stirling.software.SPDF.model.api.PDFWithPageNums;
import stirling.software.SPDF.model.api.general.MergePdfsRequest;
import stirling.software.SPDF.model.api.general.RearrangePagesRequest;
import stirling.software.SPDF.model.api.general.ScalePagesRequest;
import stirling.software.SPDF.model.api.misc.AddStampRequest;
import stirling.software.SPDF.pdf.TextFinder;
import stirling.software.common.service.CustomPDFDocumentFactory;
import stirling.software.common.service.PdfMetadataService;
import stirling.software.common.util.TempFileManager;

/** Runs page tools on real documents and reads the results back. */
class PdfOperationsRoundTripTest {

    @TempDir Path tempDir;

    private final CustomPDFDocumentFactory factory =
            new CustomPDFDocumentFactory(mock(PdfMetadataService.class));
    private final TempFileManager tempFiles = mock(TempFileManager.class);

    @BeforeEach
    void useTempDir() throws IOException {
        lenient()
                .when(tempFiles.createTempFile(anyString()))
                .thenAnswer(
                        call ->
                                Files.createTempFile(tempDir, "test", call.getArgument(0))
                                        .toFile());
        lenient()
                .when(tempFiles.convertMultipartFileToFile(any()))
                .thenAnswer(
                        call -> {
                            Path file = Files.createTempFile(tempDir, "input", ".pdf");
                            Files.write(file, call.<MultipartFile>getArgument(0).getBytes());
                            return file.toFile();
                        });
    }

    @Test
    void mergeListsEveryFileOnLinkedContentsPages() throws Exception {
        List<MultipartFile> files = new ArrayList<>();
        files.add(pdf("Größe اسم.pdf", "first", "second"));
        for (int i = 1; i < 40; i++) {
            files.add(pdf("report " + i + ".pdf", "text " + i));
        }
        MergePdfsRequest request = new MergePdfsRequest();
        request.setFileInput(files.toArray(MultipartFile[]::new));
        request.setSortType("orderProvided");
        request.setGenerateToc(true);
        request.setGenerateTocPage(true);

        byte[] merged = new MergeController(factory, tempFiles).mergePdfs(request, null).getBody();

        try (PDDocument document = Loader.loadPDF(merged)) {
            assertThat(document.getNumberOfPages()).isEqualTo(2 + 41);
            assertThat(text(document, 1)).contains("Contents", "Größe", "report 31");
            assertThat(text(document, 2)).contains("report 39").endsWith("43");
            assertThat(linkTargets(document, 0).subList(0, 3)).containsExactly(2, 4, 5);
            assertThat(linkTargets(document, 0)).hasSize(32);
            assertThat(linkTargets(document, 1)).hasSize(8).last().isEqualTo(42);
            // The bookmarks still open the files, not the contents pages
            var firstBookmark = document.getDocumentCatalog().getDocumentOutline().getFirstChild();
            assertThat(document.getPages().indexOf(firstBookmark.findDestinationPage(document)))
                    .isEqualTo(2);
        }
    }

    @Test
    void splitAcceptsUnsortedAndRepeatedPageNumbers() throws Exception {
        PDFWithPageNums request = new PDFWithPageNums();
        request.setFileInput(pdf("in.pdf", "one", "two", "three", "four"));
        request.setPageNumbers("3,1,3");

        assertThat(split(request)).containsExactly("one", "two three", "four");
    }

    @Test
    void splitKeepsOnlyTheFieldsOfEachPart() throws Exception {
        PDFWithPageNums request = new PDFWithPageNums();
        request.setFileInput(formPdf());
        request.setPageNumbers("1");

        List<List<String>> fields = new ArrayList<>();
        for (byte[] part : splitParts(request)) {
            fields.add(fieldNames(part));
        }
        assertThat(fields).containsExactly(List.of("field1"), List.of("field2", "field3"));
    }

    @Test
    void rearrangeKeepsTheFormOfTheRemainingPages() throws Exception {
        byte[] result = rearrange(formPdf(), "3,1", null);

        assertThat(fieldNames(result)).containsExactlyInAnyOrder("field1", "field3");
        try (PDDocument document = Loader.loadPDF(result)) {
            assertThat(text(document, 1)).isEqualTo("page 3");
        }
    }

    @Test
    void oddEvenMergeUndoesOddEvenSplit() throws Exception {
        MockMultipartFile input = pdf("in.pdf", "one", "two", "three", "four", "five");

        byte[] split = rearrange(input, null, "ODD_EVEN_SPLIT");
        assertThat(pageTexts(split)).containsExactly("one", "three", "five", "two", "four");

        byte[] restored =
                rearrange(
                        new MockMultipartFile("fileInput", "in.pdf", "application/pdf", split),
                        null,
                        "ODD_EVEN_MERGE");
        assertThat(pageTexts(restored)).containsExactly("one", "two", "three", "four", "five");
    }

    @Test
    void scaleAppliesTheRequestedPageSize() throws Exception {
        ScalePagesRequest request = new ScalePagesRequest();
        request.setFileInput(mixedSizes());

        assertThat(scaledSizes(request)).containsExactly("612x792", "420x595");

        request.setPageSize("A4");
        request.setOrientation("LANDSCAPE");
        assertThat(scaledSizes(request)).containsExactly("842x595", "842x595");

        request.setPageSize("A4_LANDSCAPE");
        request.setOrientation("PORTRAIT");
        assertThat(scaledSizes(request)).containsExactly("842x595", "842x595");

        request.setPageSize("CUSTOM");
        request.setCustomUnit("in");
        request.setCustomWidth(5f);
        request.setCustomHeight(3f);
        assertThat(scaledSizes(request)).containsExactly("360x216", "360x216");

        request.setCustomWidth(500f);
        assertThatThrownBy(() -> scaledSizes(request)).hasMessageContaining("customWidth");
    }

    @Test
    void qrStampCanBeScanned() throws Exception {
        String content = "https://example.org/é";
        AddStampRequest request = new AddStampRequest();
        request.setFileInput(pdf("in.pdf", "text"));
        request.setPageNumbers("all");
        request.setStampType("qr");
        request.setStampText(content);
        request.setFontSize(150);
        request.setOpacity(1);
        request.setPosition(5);
        request.setOverrideX(-1);
        request.setOverrideY(-1);
        request.setCustomMargin("medium");
        request.setCustomColor("#000000");

        byte[] stamped = new StampController(factory, tempFiles).addStamp(request).getBody();

        try (PDDocument document = Loader.loadPDF(stamped)) {
            BufferedImage page = new PDFRenderer(document).renderImageWithDPI(0, 150);
            int width = page.getWidth();
            int height = page.getHeight();
            int[] pixels = page.getRGB(0, 0, width, height, null, 0, width);
            var bitmap =
                    new BinaryBitmap(
                            new HybridBinarizer(new RGBLuminanceSource(width, height, pixels)));
            assertThat(new QRCodeReader().decode(bitmap).getText()).isEqualTo(content);
        }
    }

    @Test
    void textSearchCanMatchCase() throws Exception {
        try (PDDocument document =
                Loader.loadPDF(pdf("in.pdf", "May I may MAY mayor").getBytes())) {
            assertThat(matches(document, "May", false)).isEqualTo(3);
            assertThat(matches(document, "May", true)).isEqualTo(1);
        }
    }

    private static int matches(PDDocument document, String term, boolean caseSensitive)
            throws IOException {
        TextFinder finder = new TextFinder(term, false, true, caseSensitive);
        finder.getText(document);
        return finder.getFoundTexts().size();
    }

    private static MockMultipartFile pdf(String name, String... pageTexts) throws IOException {
        try (PDDocument document = new PDDocument()) {
            addPages(document, pageTexts);
            return toFile(name, document);
        }
    }

    private static void addPages(PDDocument document, String... pageTexts) throws IOException {
        for (String text : pageTexts) {
            PDPage page = new PDPage(PDRectangle.LETTER);
            document.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                content.beginText();
                content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                content.newLineAtOffset(50, 700);
                content.showText(text);
                content.endText();
            }
        }
    }

    /** Three pages with one text field each. */
    private static MockMultipartFile formPdf() throws IOException {
        try (PDDocument document = new PDDocument()) {
            addPages(document, "page 1", "page 2", "page 3");
            PDAcroForm form = new PDAcroForm(document);
            form.setDefaultResources(new PDResources());
            document.getDocumentCatalog().setAcroForm(form);
            for (int i = 0; i < 3; i++) {
                PDTextField field = new PDTextField(form);
                field.setPartialName("field" + (i + 1));
                PDAnnotationWidget widget = field.getWidgets().get(0);
                widget.setRectangle(new PDRectangle(50, 600, 200, 20));
                widget.setPage(document.getPage(i));
                document.getPage(i).getAnnotations().add(widget);
                form.getFields().add(field);
            }
            return toFile("form.pdf", document);
        }
    }

    private static MockMultipartFile mixedSizes() throws IOException {
        try (PDDocument document = new PDDocument()) {
            document.addPage(new PDPage(PDRectangle.LETTER));
            document.addPage(new PDPage(PDRectangle.A5));
            return toFile("in.pdf", document);
        }
    }

    private static MockMultipartFile toFile(String name, PDDocument document) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        document.save(bytes);
        return new MockMultipartFile("fileInput", name, "application/pdf", bytes.toByteArray());
    }

    private List<byte[]> splitParts(PDFWithPageNums request) throws IOException {
        ResponseEntity<StreamingResponseBody> response =
                new SplitPDFController(factory, tempFiles).splitPdf(request);
        ByteArrayOutputStream zip = new ByteArrayOutputStream();
        response.getBody().writeTo(zip);
        List<byte[]> parts = new ArrayList<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip.toByteArray()))) {
            while (in.getNextEntry() != null) {
                parts.add(in.readAllBytes());
            }
        }
        return parts;
    }

    private List<String> split(PDFWithPageNums request) throws IOException {
        List<String> texts = new ArrayList<>();
        for (byte[] part : splitParts(request)) {
            texts.add(String.join(" ", pageTexts(part)));
        }
        return texts;
    }

    private byte[] rearrange(MultipartFile file, String pages, String mode) throws IOException {
        RearrangePagesRequest request = new RearrangePagesRequest();
        request.setFileInput(file);
        request.setPageNumbers(pages);
        request.setCustomMode(mode);
        return new RearrangePagesPDFController(factory).rearrangePages(request).getBody();
    }

    private List<String> scaledSizes(ScalePagesRequest request) throws IOException {
        byte[] scaled = new ScalePagesController(factory).scalePages(request).getBody();
        try (PDDocument document = Loader.loadPDF(scaled)) {
            return IntStream.range(0, document.getNumberOfPages())
                    .mapToObj(i -> document.getPage(i).getMediaBox())
                    .map(box -> Math.round(box.getWidth()) + "x" + Math.round(box.getHeight()))
                    .toList();
        }
    }

    private static List<String> fieldNames(byte[] pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return document.getDocumentCatalog().getAcroForm().getFields().stream()
                    .map(PDField::getPartialName)
                    .toList();
        }
    }

    private static List<String> pageTexts(byte[] pdf) throws IOException {
        List<String> texts = new ArrayList<>();
        try (PDDocument document = Loader.loadPDF(pdf)) {
            for (int page = 1; page <= document.getNumberOfPages(); page++) {
                texts.add(text(document, page));
            }
        }
        return texts;
    }

    private static String text(PDDocument document, int page) throws IOException {
        PDFTextStripper stripper = new PDFTextStripper();
        stripper.setStartPage(page);
        stripper.setEndPage(page);
        return stripper.getText(document).strip();
    }

    private static List<Integer> linkTargets(PDDocument document, int page) throws IOException {
        List<Integer> targets = new ArrayList<>();
        for (var annotation : document.getPage(page).getAnnotations()) {
            var destination = ((PDAnnotationLink) annotation).getDestination();
            targets.add(((PDPageDestination) destination).retrievePageNumber());
        }
        return targets;
    }
}
