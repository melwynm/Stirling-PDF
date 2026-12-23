package stirling.software.SPDF.service;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.IllformedLocaleException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentCatalog;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDMetadata;
import org.apache.pdfbox.pdmodel.documentinterchange.logicalstructure.PDMarkInfo;
import org.apache.pdfbox.pdmodel.documentinterchange.logicalstructure.PDStructureElement;
import org.apache.pdfbox.pdmodel.documentinterchange.logicalstructure.PDStructureNode;
import org.apache.pdfbox.pdmodel.documentinterchange.logicalstructure.PDStructureTreeRoot;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDField;
import org.apache.pdfbox.pdmodel.interactive.form.PDTerminalField;
import org.apache.pdfbox.pdmodel.interactive.viewerpreferences.PDViewerPreferences;
import org.apache.xmpbox.XMPMetadata;
import org.apache.xmpbox.schema.DublinCoreSchema;
import org.apache.xmpbox.xml.DomXmpParser;
import org.apache.xmpbox.xml.XmpParsingException;
import org.apache.xmpbox.xml.XmpSerializer;
import org.springframework.stereotype.Service;
import org.verapdf.pdfa.Foundries;
import org.verapdf.pdfa.PDFAParser;
import org.verapdf.pdfa.PDFAValidator;
import org.verapdf.pdfa.flavours.PDFAFlavour;
import org.verapdf.pdfa.results.ValidationResult;
import org.verapdf.pdfa.validation.profiles.RuleId;

import lombok.extern.slf4j.Slf4j;

import stirling.software.SPDF.model.api.misc.AccessibilityReport;
import stirling.software.SPDF.model.api.misc.AccessibilityReport.Check;
import stirling.software.SPDF.model.api.misc.AccessibilityReport.FailedRule;
import stirling.software.SPDF.model.api.misc.AccessibilityReport.PdfUaResult;
import stirling.software.SPDF.model.api.misc.AccessibilityReport.PdfUaStatus;
import stirling.software.SPDF.model.api.misc.AccessibilityReport.Status;
import stirling.software.SPDF.utils.AutoRotateDetection;
import stirling.software.SPDF.utils.AutoRotateDetection.TextDirection;

/** Checks a PDF for common accessibility problems and corrects the ones that need no judgement. */
@Service
@Slf4j
public class AccessibilityService {

    private static final int MAX_LISTED_PAGES = 100;
    private static final int BOOKMARKS_EXPECTED_FROM_PAGES = 21;
    private static final COSName TABS = COSName.getPDFName("Tabs");

    public AccessibilityReport check(PDDocument document, File pdf) throws IOException {
        StructureFacts structure = readStructure(document);
        List<Check> checks = new ArrayList<>();
        checks.add(checkTagged(structure));
        checks.add(checkTextLayer(document));
        checks.add(checkTitle(document));
        checks.add(checkTitleShown(document));
        checks.add(checkLanguage(document));
        checks.add(checkFigures(structure));
        checks.add(checkHeadings(structure));
        checks.add(checkTables(structure));
        checks.add(checkFormFields(document));
        checks.add(checkTabOrder(document));
        checks.add(checkFonts(document));
        checks.add(checkPermissions(document));
        checks.add(checkBookmarks(document));

        return new AccessibilityReport(
                document.getNumberOfPages(),
                countStatus(checks, Status.FAIL),
                countStatus(checks, Status.WARNING),
                countStatus(checks, Status.PASS),
                checks,
                validatePdfUa(pdf));
    }

    /**
     * Sets the title and language, makes viewers show the title, and makes the Tab key follow the
     * tags on tagged pages. Adding tags or descriptions needs a person, so that is left alone.
     */
    public void fix(PDDocument document, String title, String language) throws IOException {
        PDDocumentCatalog catalog = document.getDocumentCatalog();

        if (hasText(language)) {
            catalog.setLanguage(parseLanguage(language));
        }

        String effectiveTitle = hasText(title) ? title.trim() : readTitle(document);
        if (hasText(effectiveTitle)) {
            document.getDocumentInformation().setTitle(effectiveTitle);
            writeXmpTitle(document, effectiveTitle);
            PDViewerPreferences preferences = catalog.getViewerPreferences();
            if (preferences == null) {
                preferences = new PDViewerPreferences(new COSDictionary());
            }
            preferences.setDisplayDocTitle(true);
            catalog.setViewerPreferences(preferences);
        }

        if (isTagged(catalog)) {
            for (PDPage page : document.getPages()) {
                if (hasAnnotations(page)) {
                    page.getCOSObject().setItem(TABS, COSName.S);
                }
            }
        }
    }

    static String parseLanguage(String language) {
        try {
            Locale locale = new Locale.Builder().setLanguageTag(language.trim()).build();
            // Longer codes are well formed but reserved, so "english" is a mistake for "en"
            if (locale.getLanguage().length() == 2 || locale.getLanguage().length() == 3) {
                return locale.toLanguageTag();
            }
        } catch (IllformedLocaleException e) {
            log.debug("Not a language tag: {}", e.getMessage());
        }
        throw new IllegalArgumentException(
                "Language must be a language code such as en, en-GB or fr-FR");
    }

    // --- individual checks ---

    private static Check checkTagged(StructureFacts structure) {
        return structure.tagged()
                ? pass("tagged", "The document has tags that describe its structure.")
                : new Check(
                        "tagged",
                        Status.FAIL,
                        "The document has no tags, so screen readers have to guess headings, lists,"
                                + " tables and reading order.",
                        0,
                        List.of(),
                        false);
    }

    private static Check checkTextLayer(PDDocument document) throws IOException {
        List<TextDirection> text = AutoRotateDetection.detectTextDirections(document);
        List<Integer> pages = new ArrayList<>();
        for (int i = 0; i < text.size(); i++) {
            if (text.get(i).glyphCount() == 0 && hasXObject(document.getPage(i))) {
                pages.add(i + 1);
            }
        }
        return onPages(
                "textLayer",
                Status.FAIL,
                pages,
                "Every page with content has real text.",
                "Some pages are images without text, so nothing on them can be read aloud. Run OCR"
                        + " on them first.",
                false);
    }

    private static Check checkTitle(PDDocument document) {
        return hasText(readTitle(document))
                ? pass("documentTitle", "The document has a title.")
                : new Check(
                        "documentTitle",
                        Status.FAIL,
                        "The document has no title.",
                        0,
                        List.of(),
                        true);
    }

    private static Check checkTitleShown(PDDocument document) {
        PDViewerPreferences preferences = document.getDocumentCatalog().getViewerPreferences();
        return preferences != null && preferences.displayDocTitle()
                ? pass("titleShown", "Viewers are told to show the title.")
                : new Check(
                        "titleShown",
                        Status.FAIL,
                        "Viewers show the file name instead of the document title.",
                        0,
                        List.of(),
                        true);
    }

    private static Check checkLanguage(PDDocument document) {
        return hasText(document.getDocumentCatalog().getLanguage())
                ? pass("documentLanguage", "The document states its language.")
                : new Check(
                        "documentLanguage",
                        Status.FAIL,
                        "The document does not state its language, so screen readers may use the"
                                + " wrong pronunciation.",
                        0,
                        List.of(),
                        true);
    }

    private static Check checkFigures(StructureFacts structure) {
        if (structure.figures == 0) {
            return notApplicable("figureDescriptions", "No tagged images were found.");
        }
        return structure.figuresWithoutText == 0
                ? pass("figureDescriptions", "Every tagged image has a description.")
                : new Check(
                        "figureDescriptions",
                        Status.FAIL,
                        "Some tagged images have no description.",
                        structure.figuresWithoutText,
                        firstPages(structure.figurePages),
                        false);
    }

    private static Check checkHeadings(StructureFacts structure) {
        if (!structure.tagged()) {
            return notApplicable("headings", "The document has no tags.");
        }
        return structure.headings > 0
                ? pass("headings", "The document has tagged headings.")
                : new Check(
                        "headings",
                        Status.WARNING,
                        "No headings are tagged. Readers use headings to move around a document.",
                        0,
                        List.of(),
                        false);
    }

    private static Check checkTables(StructureFacts structure) {
        if (structure.tables == 0) {
            return notApplicable("tableHeaders", "No tagged tables were found.");
        }
        return structure.tableHeaders > 0
                ? pass("tableHeaders", "Tagged tables use header cells.")
                : new Check(
                        "tableHeaders",
                        Status.FAIL,
                        "Tagged tables have no header cells.",
                        structure.tables,
                        List.of(),
                        false);
    }

    private static Check checkFormFields(PDDocument document) {
        PDAcroForm form = document.getDocumentCatalog().getAcroForm(null);
        int fields = 0;
        int unnamed = 0;
        if (form != null) {
            for (PDField field : form.getFieldTree()) {
                if (field instanceof PDTerminalField) {
                    fields++;
                    if (!hasText(field.getAlternateFieldName())) {
                        unnamed++;
                    }
                }
            }
        }
        if (fields == 0) {
            return notApplicable("formFieldNames", "The document has no form fields.");
        }
        return unnamed == 0
                ? pass("formFieldNames", "Every form field has a description.")
                : new Check(
                        "formFieldNames",
                        Status.FAIL,
                        "Some form fields have no description (tooltip).",
                        unnamed,
                        List.of(),
                        false);
    }

    private static Check checkTabOrder(PDDocument document) {
        List<Integer> pages = new ArrayList<>();
        boolean anyAnnotations = false;
        int number = 0;
        for (PDPage page : document.getPages()) {
            number++;
            if (hasAnnotations(page)) {
                anyAnnotations = true;
                if (!COSName.S.equals(page.getCOSObject().getCOSName(TABS))) {
                    pages.add(number);
                }
            }
        }
        if (!anyAnnotations) {
            return notApplicable("tabOrder", "No links, fields or comments were found.");
        }
        return onPages(
                "tabOrder",
                Status.FAIL,
                pages,
                "The Tab key follows the document structure.",
                "On some pages the Tab key does not follow the document structure.",
                isTagged(document.getDocumentCatalog()));
    }

    private static Check checkFonts(PDDocument document) {
        List<Integer> pages = new ArrayList<>();
        int number = 0;
        for (PDPage page : document.getPages()) {
            number++;
            if (usesFontThatIsNotEmbedded(page.getResources())) {
                pages.add(number);
            }
        }
        return onPages(
                "fontsEmbedded",
                Status.FAIL,
                pages,
                "All fonts are embedded.",
                "Some pages use fonts that are not embedded, so text may look different or be"
                        + " misread.",
                false);
    }

    private static Check checkPermissions(PDDocument document) {
        AccessPermission permission = document.getCurrentAccessPermission();
        return permission == null || permission.canExtractForAccessibility()
                ? pass("assistiveAccess", "Security settings allow screen readers.")
                : new Check(
                        "assistiveAccess",
                        Status.FAIL,
                        "Security settings block screen readers from reading the text.",
                        0,
                        List.of(),
                        false);
    }

    private static Check checkBookmarks(PDDocument document) {
        if (document.getNumberOfPages() < BOOKMARKS_EXPECTED_FROM_PAGES) {
            return notApplicable("bookmarks", "Short documents do not need bookmarks.");
        }
        var outline = document.getDocumentCatalog().getDocumentOutline();
        return outline != null && outline.hasChildren()
                ? pass("bookmarks", "The document has bookmarks.")
                : new Check(
                        "bookmarks",
                        Status.WARNING,
                        "A document of this length is easier to use with bookmarks.",
                        0,
                        List.of(),
                        false);
    }

    private static PdfUaResult validatePdfUa(File pdf) {
        try (PDFAParser parser =
                        Foundries.defaultInstance().createParser(pdf, PDFAFlavour.PDFUA_1);
                PDFAValidator validator =
                        Foundries.defaultInstance().createValidator(PDFAFlavour.PDFUA_1, false)) {
            ValidationResult result = validator.validate(parser);
            List<FailedRule> rules = new ArrayList<>();
            for (Map.Entry<RuleId, Integer> entry : result.getFailedChecks().entrySet()) {
                RuleId id = entry.getKey();
                rules.add(
                        new FailedRule(
                                id.getClause(),
                                id.getTestNumber(),
                                result.getValidationProfile().getRuleByRuleId(id).getDescription(),
                                entry.getValue()));
            }
            rules.sort(
                    Comparator.comparing(FailedRule::clause)
                            .thenComparingInt(FailedRule::testNumber));
            return new PdfUaResult(
                    result.isCompliant() ? PdfUaStatus.COMPLIANT : PdfUaStatus.NOT_COMPLIANT,
                    rules);
        } catch (Exception e) {
            // Encrypted and damaged files cannot be parsed; the other checks still stand
            log.warn("PDF/UA validation was not possible: {}", e.getMessage());
            return new PdfUaResult(PdfUaStatus.UNAVAILABLE, List.of());
        }
    }

    // --- reading the document ---

    private static final class StructureFacts {
        private boolean marked;
        private int elements;
        private int figures;
        private int figuresWithoutText;
        private int headings;
        private int tables;
        private int tableHeaders;
        private final Set<Integer> figurePages = new TreeSet<>();

        private boolean tagged() {
            return marked && elements > 0;
        }
    }

    private static StructureFacts readStructure(PDDocument document) {
        StructureFacts facts = new StructureFacts();
        PDDocumentCatalog catalog = document.getDocumentCatalog();
        facts.marked = isTagged(catalog);
        PDStructureTreeRoot root = catalog.getStructureTreeRoot();
        if (root == null) {
            return facts;
        }

        Map<COSDictionary, Integer> pageNumbers = new IdentityHashMap<>();
        int number = 0;
        for (PDPage page : document.getPages()) {
            pageNumbers.put(page.getCOSObject(), ++number);
        }

        Map<String, Object> roleMap = root.getRoleMap();
        Deque<PDStructureNode> pending = new ArrayDeque<>();
        // Damaged files can contain loops
        Set<COSDictionary> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        pending.push(root);
        while (!pending.isEmpty()) {
            PDStructureNode node = pending.pop();
            if (!seen.add(node.getCOSObject())) {
                continue;
            }
            if (node instanceof PDStructureElement element) {
                facts.elements++;
                countElement(facts, element, standardType(element, roleMap), pageNumbers);
            }
            for (Object kid : node.getKids()) {
                if (kid instanceof PDStructureNode child) {
                    pending.push(child);
                }
            }
        }
        return facts;
    }

    /**
     * Resolves a custom type through the role map. PDFBox's getStandardStructureType follows parent
     * links to find the role map and never returns when a damaged file makes them loop.
     */
    private static String standardType(PDStructureElement element, Map<String, Object> roleMap) {
        String type = element.getStructureType();
        Set<String> visited = new HashSet<>();
        while (type != null && visited.add(type) && roleMap.get(type) instanceof String mapped) {
            type = mapped;
        }
        return type == null ? "" : type;
    }

    private static void countElement(
            StructureFacts facts,
            PDStructureElement element,
            String type,
            Map<COSDictionary, Integer> pageNumbers) {
        switch (type) {
            case "Figure" -> {
                facts.figures++;
                if (!hasText(element.getAlternateDescription())
                        && !hasText(element.getActualText())) {
                    facts.figuresWithoutText++;
                    PDPage page = element.getPage();
                    Integer number = page == null ? null : pageNumbers.get(page.getCOSObject());
                    if (number != null) {
                        facts.figurePages.add(number);
                    }
                }
            }
            case "H", "H1", "H2", "H3", "H4", "H5", "H6" -> facts.headings++;
            case "Table" -> facts.tables++;
            case "TH" -> facts.tableHeaders++;
            default -> {
                // Other elements only show that the document is tagged
            }
        }
    }

    private static boolean isTagged(PDDocumentCatalog catalog) {
        PDMarkInfo markInfo = catalog.getMarkInfo();
        return markInfo != null && markInfo.isMarked() && catalog.getStructureTreeRoot() != null;
    }

    private static boolean hasAnnotations(PDPage page) {
        var annotations = page.getCOSObject().getCOSArray(COSName.ANNOTS);
        return annotations != null && annotations.size() > 0;
    }

    private static boolean hasXObject(PDPage page) {
        PDResources resources = page.getResources();
        return resources != null && resources.getXObjectNames().iterator().hasNext();
    }

    private static boolean usesFontThatIsNotEmbedded(PDResources resources) {
        if (resources == null) {
            return false;
        }
        for (COSName name : resources.getFontNames()) {
            try {
                PDFont font = resources.getFont(name);
                if (font != null && !font.isEmbedded()) {
                    return true;
                }
            } catch (IOException e) {
                log.debug("Font {} could not be read: {}", name.getName(), e.getMessage());
                return true;
            }
        }
        return false;
    }

    private static String readTitle(PDDocument document) {
        String title = document.getDocumentInformation().getTitle();
        if (hasText(title)) {
            return title;
        }
        XMPMetadata xmp = readXmp(document.getDocumentCatalog().getMetadata());
        DublinCoreSchema dublinCore = xmp == null ? null : xmp.getDublinCoreSchema();
        try {
            return dublinCore == null ? null : dublinCore.getTitle();
        } catch (Exception e) {
            log.debug("XMP title could not be read: {}", e.getMessage());
            return null;
        }
    }

    /** Returns null when there is no XMP metadata or it cannot be parsed. */
    private static XMPMetadata readXmp(PDMetadata metadata) {
        if (metadata == null) {
            return null;
        }
        try (InputStream in = metadata.createInputStream()) {
            DomXmpParser parser = new DomXmpParser();
            parser.setStrictParsing(false);
            return parser.parse(new ByteArrayInputStream(in.readAllBytes()));
        } catch (IOException | XmpParsingException e) {
            log.debug("XMP metadata could not be read: {}", e.getMessage());
            return null;
        }
    }

    private static void writeXmpTitle(PDDocument document, String title) throws IOException {
        PDDocumentCatalog catalog = document.getDocumentCatalog();
        PDMetadata existing = catalog.getMetadata();
        XMPMetadata xmp = existing == null ? XMPMetadata.createXMPMetadata() : readXmp(existing);
        if (xmp == null) {
            // Replacing metadata that cannot be read would throw away what is in it
            log.warn(
                    "XMP metadata could not be read, so only the document information was updated");
            return;
        }
        DublinCoreSchema dublinCore = xmp.getDublinCoreSchema();
        if (dublinCore == null) {
            dublinCore = xmp.createAndAddDublinCoreSchema();
        }
        dublinCore.setTitle(title);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            new XmpSerializer().serialize(xmp, out, true);
            PDMetadata updated = new PDMetadata(document);
            updated.importXMPMetadata(out.toByteArray());
            catalog.setMetadata(updated);
        } catch (Exception e) {
            throw new IOException("The document title could not be written", e);
        }
    }

    // --- building results ---

    private static Check pass(String id, String message) {
        return new Check(id, Status.PASS, message, 0, List.of(), false);
    }

    private static Check notApplicable(String id, String message) {
        return new Check(id, Status.NOT_APPLICABLE, message, 0, List.of(), false);
    }

    private static Check onPages(
            String id,
            Status problemStatus,
            List<Integer> pages,
            String passMessage,
            String problemMessage,
            boolean fixable) {
        return pages.isEmpty()
                ? pass(id, passMessage)
                : new Check(
                        id,
                        problemStatus,
                        problemMessage,
                        pages.size(),
                        firstPages(pages),
                        fixable);
    }

    private static List<Integer> firstPages(Iterable<Integer> pages) {
        List<Integer> first = new ArrayList<>();
        for (Integer page : pages) {
            if (first.size() == MAX_LISTED_PAGES) {
                break;
            }
            first.add(page);
        }
        return first;
    }

    private static int countStatus(List<Check> checks, Status status) {
        return (int) checks.stream().filter(check -> check.status() == status).count();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
