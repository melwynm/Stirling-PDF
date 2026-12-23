package stirling.software.SPDF.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.documentinterchange.logicalstructure.PDMarkInfo;
import org.apache.pdfbox.pdmodel.documentinterchange.logicalstructure.PDStructureElement;
import org.apache.pdfbox.pdmodel.documentinterchange.logicalstructure.PDStructureTreeRoot;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDTextField;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.verapdf.gf.foundry.VeraGreenfieldFoundryProvider;

import stirling.software.SPDF.model.api.misc.AccessibilityReport;
import stirling.software.SPDF.model.api.misc.AccessibilityReport.Check;
import stirling.software.SPDF.model.api.misc.AccessibilityReport.PdfUaStatus;
import stirling.software.SPDF.model.api.misc.AccessibilityReport.Status;

class AccessibilityServiceTest {

    @TempDir Path tempDir;

    private final AccessibilityService service = new AccessibilityService();

    @BeforeAll
    static void startVeraPdf() {
        VeraGreenfieldFoundryProvider.initialise();
    }

    @Test
    void reportsWhatAPlainDocumentIsMissing() throws Exception {
        try (PDDocument document = documentWithText()) {
            AccessibilityReport report = check(document);

            assertThat(statusOf(report, "tagged")).isEqualTo(Status.FAIL);
            assertThat(statusOf(report, "documentTitle")).isEqualTo(Status.FAIL);
            assertThat(statusOf(report, "titleShown")).isEqualTo(Status.FAIL);
            assertThat(statusOf(report, "documentLanguage")).isEqualTo(Status.FAIL);
            assertThat(statusOf(report, "fontsEmbedded")).isEqualTo(Status.FAIL);
            assertThat(statusOf(report, "textLayer")).isEqualTo(Status.PASS);
            assertThat(statusOf(report, "formFieldNames")).isEqualTo(Status.NOT_APPLICABLE);
            assertThat(statusOf(report, "bookmarks")).isEqualTo(Status.NOT_APPLICABLE);
            assertThat(report.failed()).isEqualTo(5);
            assertThat(report.pdfUa().status()).isEqualTo(PdfUaStatus.NOT_COMPLIANT);
            assertThat(report.pdfUa().failedRules())
                    .isNotEmpty()
                    .allSatisfy(
                            rule -> {
                                assertThat(rule.description()).isNotBlank();
                                assertThat(rule.occurrences()).isPositive();
                            });
        }
    }

    @Test
    void fixingSetsTitleAndLanguageAndSurvivesASave() throws Exception {
        File fixed = tempDir.resolve("fixed.pdf").toFile();
        int before;
        try (PDDocument document = documentWithText()) {
            before = check(document).pdfUa().failedRules().size();
            service.fix(document, " Annual report ", "en-gb");
            document.save(fixed);
        }

        try (PDDocument document = Loader.loadPDF(fixed)) {
            assertThat(document.getDocumentInformation().getTitle()).isEqualTo("Annual report");
            assertThat(document.getDocumentCatalog().getLanguage()).isEqualTo("en-GB");
            AccessibilityReport report = service.check(document, fixed);
            assertThat(statusOf(report, "documentTitle")).isEqualTo(Status.PASS);
            assertThat(statusOf(report, "titleShown")).isEqualTo(Status.PASS);
            assertThat(statusOf(report, "documentLanguage")).isEqualTo(Status.PASS);
            assertThat(statusOf(report, "tagged")).isEqualTo(Status.FAIL);
            assertThat(report.pdfUa().failedRules()).hasSizeLessThan(before);
            // Conformance must never be claimed by the quick fixes
            assertThat(report.pdfUa().status()).isEqualTo(PdfUaStatus.NOT_COMPLIANT);
        }
    }

    @Test
    void fixingKeepsExistingValuesWhenNothingIsGiven() throws Exception {
        try (PDDocument document = documentWithText()) {
            document.getDocumentInformation().setTitle("Kept");
            document.getDocumentCatalog().setLanguage("fr");

            service.fix(document, "", null);

            assertThat(document.getDocumentInformation().getTitle()).isEqualTo("Kept");
            assertThat(document.getDocumentCatalog().getLanguage()).isEqualTo("fr");
            assertThat(document.getDocumentCatalog().getViewerPreferences().displayDocTitle())
                    .isTrue();
        }
    }

    @Test
    void fixingTwiceReplacesTheTitle() throws Exception {
        try (PDDocument document = documentWithText()) {
            service.fix(document, "First", "en");
            service.fix(document, "Second", "en");

            String xmp =
                    new String(document.getDocumentCatalog().getMetadata().toByteArray(), "UTF-8");
            assertThat(xmp).contains("Second").doesNotContain("First");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"english", "e", "en_GB", "12"})
    void rejectsLanguagesThatAreNotCodes(String language) throws Exception {
        try (PDDocument document = documentWithText()) {
            assertThatThrownBy(() -> service.fix(document, null, language))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("language code");
        }
    }

    @Test
    void findsImagesWithoutDescriptionsAndTheirPages() throws Exception {
        try (PDDocument document = documentWithText()) {
            PDStructureElement root = tag(document);
            root.appendKid(figure(root, document.getPage(0), null));
            root.appendKid(figure(root, document.getPage(0), "A bar chart"));

            AccessibilityReport report = check(document);

            assertThat(statusOf(report, "tagged")).isEqualTo(Status.PASS);
            Check figures = checkOf(report, "figureDescriptions");
            assertThat(figures.status()).isEqualTo(Status.FAIL);
            assertThat(figures.count()).isEqualTo(1);
            assertThat(figures.pages()).isEqualTo(List.of(1));
            assertThat(statusOf(report, "headings")).isEqualTo(Status.WARNING);
        }
    }

    @Test
    void survivesAStructureTreeThatLoops() throws Exception {
        try (PDDocument document = documentWithText()) {
            PDStructureElement root = tag(document);
            root.appendKid(root);

            assertThat(statusOf(checkWithoutPdfUa(document), "tagged")).isEqualTo(Status.PASS);
        }
    }

    @Test
    void findsScannedPages() throws Exception {
        try (PDDocument document = documentWithText()) {
            PDPage scan = new PDPage();
            document.addPage(scan);
            document.addPage(new PDPage());
            try (PDPageContentStream content = new PDPageContentStream(document, scan)) {
                BufferedImage image = new BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB);
                content.drawImage(LosslessFactory.createFromImage(document, image), 0, 0);
            }

            Check textLayer = checkOf(check(document), "textLayer");

            assertThat(textLayer.status()).isEqualTo(Status.FAIL);
            assertThat(textLayer.pages()).isEqualTo(List.of(2));
        }
    }

    @Test
    void findsFormFieldsWithoutDescriptions() throws Exception {
        try (PDDocument document = documentWithText()) {
            PDAcroForm form = new PDAcroForm(document);
            document.getDocumentCatalog().setAcroForm(form);
            PDTextField field = new PDTextField(form);
            field.setPartialName("name");
            form.getFields().add(field);

            assertThat(statusOf(checkWithoutPdfUa(document), "formFieldNames"))
                    .isEqualTo(Status.FAIL);

            field.setAlternateFieldName("Full name");
            assertThat(statusOf(checkWithoutPdfUa(document), "formFieldNames"))
                    .isEqualTo(Status.PASS);
        }
    }

    @Test
    void fixesTheTabOrderOfTaggedPages() throws Exception {
        try (PDDocument document = documentWithText()) {
            tag(document);
            PDPage page = document.getPage(0);
            page.setAnnotations(List.of(new PDAnnotationLink()));
            assertThat(statusOf(checkWithoutPdfUa(document), "tabOrder")).isEqualTo(Status.FAIL);

            service.fix(document, null, null);

            assertThat(page.getCOSObject().getCOSName(COSName.getPDFName("Tabs")))
                    .isEqualTo(COSName.S);
            assertThat(statusOf(checkWithoutPdfUa(document), "tabOrder")).isEqualTo(Status.PASS);
        }
    }

    private AccessibilityReport check(PDDocument document) throws IOException {
        File file = tempDir.resolve("check.pdf").toFile();
        document.save(file);
        return service.check(document, file);
    }

    private AccessibilityReport checkWithoutPdfUa(PDDocument document) throws IOException {
        AccessibilityReport report =
                service.check(document, tempDir.resolve("missing.pdf").toFile());
        assertThat(report.pdfUa().status()).isEqualTo(PdfUaStatus.UNAVAILABLE);
        return report;
    }

    private static Check checkOf(AccessibilityReport report, String id) {
        return report.checks().stream().filter(c -> c.id().equals(id)).findFirst().orElseThrow();
    }

    private static Status statusOf(AccessibilityReport report, String id) {
        return checkOf(report, id).status();
    }

    private static PDDocument documentWithText() throws IOException {
        PDDocument document = new PDDocument();
        PDPage page = new PDPage();
        document.addPage(page);
        try (PDPageContentStream content = new PDPageContentStream(document, page)) {
            content.beginText();
            content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
            content.newLineAtOffset(72, 700);
            content.showText("Some ordinary text");
            content.endText();
        }
        return document;
    }

    private static PDStructureElement tag(PDDocument document) {
        PDStructureTreeRoot treeRoot = new PDStructureTreeRoot();
        PDStructureElement root = new PDStructureElement("Document", treeRoot);
        treeRoot.appendKid(root);
        document.getDocumentCatalog().setStructureTreeRoot(treeRoot);
        PDMarkInfo markInfo = new PDMarkInfo();
        markInfo.setMarked(true);
        document.getDocumentCatalog().setMarkInfo(markInfo);
        return root;
    }

    private static PDStructureElement figure(
            PDStructureElement parent, PDPage page, String description) {
        PDStructureElement figure = new PDStructureElement("Figure", parent);
        figure.setPage(page);
        if (description != null) {
            figure.setAlternateDescription(description);
        }
        return figure;
    }
}
