package stirling.software.SPDF.controller.api;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import org.apache.pdfbox.contentstream.PDContentStream;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.contentstream.operator.OperatorName;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdfparser.PDFStreamParser;
import org.apache.pdfbox.pdfwriter.ContentStreamWriter;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ModelAttribute;

import io.swagger.v3.oas.annotations.Operation;

import lombok.RequiredArgsConstructor;

import stirling.software.SPDF.config.swagger.StandardPdfResponse;
import stirling.software.common.annotations.AutoJobPostMapping;
import stirling.software.common.annotations.api.GeneralApi;
import stirling.software.common.model.api.PDFFile;
import stirling.software.common.service.CustomPDFDocumentFactory;
import stirling.software.common.util.GeneralUtils;
import stirling.software.common.util.WebResponseUtils;

@GeneralApi
@RequiredArgsConstructor
public class RemoveImagesController {

    private final CustomPDFDocumentFactory pdfDocumentFactory;

    @AutoJobPostMapping(
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE,
            value = "/remove-image-pdf",
            queueable = true,
            resourceWeight = 40)
    @StandardPdfResponse
    @Operation(
            summary = "Remove images from a PDF",
            description =
                    "Removes the images drawn on every page and keeps text and vector graphics. On"
                            + " a scanned PDF this leaves blank pages. Input:PDF Output:PDF Type:SISO")
    public ResponseEntity<byte[]> removeImages(@ModelAttribute PDFFile request) throws IOException {
        try (PDDocument document = pdfDocumentFactory.load(request)) {
            Set<COSBase> visitedForms = Collections.newSetFromMap(new IdentityHashMap<>());
            for (PDPage page : document.getPages()) {
                PDStream contents = new PDStream(document);
                writeTokens(contents, withoutImages(page, visitedForms));
                page.setContents(contents);
                dropImageResources(page.getResources());
            }
            return WebResponseUtils.pdfDocToWebResponse(
                    document,
                    GeneralUtils.generateFilename(
                            request.getFileInput().getOriginalFilename(), "_images_removed.pdf"));
        }
    }

    /** Returns the stream's tokens without image drawing, and cleans the forms it draws. */
    private List<Object> withoutImages(PDContentStream stream, Set<COSBase> visitedForms)
            throws IOException {
        PDResources resources = stream.getResources();
        List<Object> kept = new ArrayList<>();
        int operandStart = 0;
        for (Object token : new PDFStreamParser(stream).parse()) {
            kept.add(token);
            if (!(token instanceof Operator operator)) {
                continue;
            }
            boolean isImage = OperatorName.BEGIN_INLINE_IMAGE.equals(operator.getName());
            if (OperatorName.DRAW_OBJECT.equals(operator.getName())
                    && resources != null
                    && kept.size() - operandStart >= 2
                    && kept.get(kept.size() - 2) instanceof COSName name) {
                isImage = resources.isImageXObject(name);
                if (!isImage && resources.getXObject(name) instanceof PDFormXObject form) {
                    cleanForm(form, visitedForms);
                }
            }
            if (isImage) {
                kept.subList(operandStart, kept.size()).clear();
            }
            operandStart = kept.size();
        }
        return kept;
    }

    private void cleanForm(PDFormXObject form, Set<COSBase> visitedForms) throws IOException {
        if (!visitedForms.add(form.getCOSObject())) {
            return;
        }
        writeTokens(form.getContentStream(), withoutImages(form, visitedForms));
        dropImageResources(form.getResources());
    }

    private void writeTokens(PDStream target, List<Object> tokens) throws IOException {
        try (OutputStream output = target.createOutputStream(COSName.FLATE_DECODE)) {
            new ContentStreamWriter(output).writeTokens(tokens);
        }
    }

    private void dropImageResources(PDResources resources) {
        if (resources == null) {
            return;
        }
        List<COSName> images = new ArrayList<>();
        for (COSName name : resources.getXObjectNames()) {
            if (resources.isImageXObject(name)) {
                images.add(name);
            }
        }
        images.forEach(name -> resources.put(name, (PDXObject) null));
    }
}
