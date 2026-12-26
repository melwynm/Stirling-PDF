package stirling.software.SPDF.utils;

import java.io.IOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDBorderStyleDictionary;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination;

import lombok.experimental.UtilityClass;

import stirling.software.SPDF.utils.text.TocFontResolver;

/** Contents pages for a merged document: one line per merged file, linked to its first page. */
@UtilityClass
public class MergeContentsPages {

    static final int ENTRIES_PER_PAGE = 32;

    private static final String TITLE = "Contents";
    private static final float TITLE_SIZE = 16;
    private static final float TITLE_OFFSET = 70;
    private static final float FONT_SIZE = 10;
    private static final float FIRST_LINE_OFFSET = 130;
    private static final float LINE_HEIGHT = 20;
    private static final float SIDE_MARGIN = 80;

    /**
     * @param title the name to list
     * @param pageCount how many pages the file added to the merged document
     */
    public record Entry(String title, int pageCount) {}

    /** Puts contents pages in front of {@code document}, which holds the entries in order. */
    public void insert(PDDocument document, List<Entry> entries) throws IOException {
        int contentsPageCount = Math.ceilDiv(entries.size(), ENTRIES_PER_PAGE);
        PDPage firstPage = document.getPage(0);
        TocFontResolver fonts = new TocFontResolver(document);

        List<PDPage> contentsPages = new ArrayList<>();
        int fileStart = 0;
        for (int i = 0; i < contentsPageCount; i++) {
            PDPage page = new PDPage(PDRectangle.A4);
            contentsPages.add(page);
            try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                if (i == 0) {
                    drawTitle(content);
                }
                int from = i * ENTRIES_PER_PAGE;
                int to = Math.min(from + ENTRIES_PER_PAGE, entries.size());
                for (int line = 0; line < to - from; line++) {
                    Entry entry = entries.get(from + line);
                    float y = PDRectangle.A4.getHeight() - FIRST_LINE_OFFSET - line * LINE_HEIGHT;
                    int pageNumber = contentsPageCount + fileStart + 1;
                    drawEntry(content, fonts, entry.title(), pageNumber, y);
                    if (fileStart < document.getNumberOfPages()) {
                        page.getAnnotations().add(link(document.getPage(fileStart), y));
                    }
                    fileStart += entry.pageCount();
                }
            }
        }
        for (PDPage page : contentsPages) {
            document.getPages().insertBefore(page, firstPage);
        }
    }

    private void drawTitle(PDPageContentStream content) throws IOException {
        PDFont font = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
        float width = font.getStringWidth(TITLE) / 1000 * TITLE_SIZE;
        content.beginText();
        content.setFont(font, TITLE_SIZE);
        content.newLineAtOffset(
                (PDRectangle.A4.getWidth() - width) / 2, PDRectangle.A4.getHeight() - TITLE_OFFSET);
        content.showText(TITLE);
        content.endText();
    }

    private void drawEntry(
            PDPageContentStream content,
            TocFontResolver fonts,
            String title,
            int pageNumber,
            float y)
            throws IOException {
        PDFont font = fonts.primaryFont();
        String number = String.valueOf(pageNumber);
        float right = PDRectangle.A4.getWidth() - SIDE_MARGIN;
        float numberX = right - font.getStringWidth(number) / 1000 * FONT_SIZE;
        float dotWidth = font.getStringWidth(".") / 1000 * FONT_SIZE;
        float dotsEnd = numberX - 2 * dotWidth;

        List<TocFontResolver.TextRun> runs =
                fonts.fitToWidth(
                        Normalizer.normalize(title, Normalizer.Form.NFC),
                        FONT_SIZE,
                        dotsEnd - SIDE_MARGIN);
        content.beginText();
        content.newLineAtOffset(SIDE_MARGIN, y);
        for (TocFontResolver.TextRun run : runs) {
            content.setFont(run.font(), FONT_SIZE);
            content.showText(run.text());
        }
        content.endText();

        float dotsStart = SIDE_MARGIN + TocFontResolver.width(runs, FONT_SIZE) + dotWidth;
        int dots = Math.max(0, (int) ((dotsEnd - dotsStart) / dotWidth));
        content.beginText();
        content.setFont(font, FONT_SIZE);
        content.newLineAtOffset(dotsEnd - dots * dotWidth, y);
        content.showText(".".repeat(dots));
        content.endText();

        content.beginText();
        content.newLineAtOffset(numberX, y);
        content.showText(number);
        content.endText();
    }

    private PDAnnotationLink link(PDPage target, float y) {
        PDPageFitDestination destination = new PDPageFitDestination();
        destination.setPage(target);
        PDBorderStyleDictionary border = new PDBorderStyleDictionary();
        border.setWidth(0);

        PDAnnotationLink link = new PDAnnotationLink();
        link.setDestination(destination);
        link.setBorderStyle(border);
        link.setRectangle(
                new PDRectangle(
                        SIDE_MARGIN,
                        y - LINE_HEIGHT / 4,
                        PDRectangle.A4.getWidth() - 2 * SIDE_MARGIN,
                        LINE_HEIGHT));
        return link;
    }
}
