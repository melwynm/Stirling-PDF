package stirling.software.SPDF.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.StringWriter;
import java.util.List;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.QuoteMode;
import org.junit.jupiter.api.Test;

import technology.tabula.RectangularTextContainer;
import technology.tabula.Table;

class FlexibleCSVWriterTest {

    @Test
    void testDefaultConstructor() {
        FlexibleCSVWriter writer = new FlexibleCSVWriter();
        assertNotNull(writer, "The FlexibleCSVWriter instance should not be null");
    }

    @Test
    void testConstructorWithCSVFormat() {
        CSVFormat csvFormat = CSVFormat.DEFAULT;
        FlexibleCSVWriter writer = new FlexibleCSVWriter(csvFormat);
        assertNotNull(
                writer,
                "The FlexibleCSVWriter instance should not be null when initialized with"
                        + " CSVFormat");
    }

    @Test
    void writesFormulaCellsAsText() throws IOException {
        List<RectangularTextContainer> cells =
                List.of(cell("=SUM(A1:A2)"), cell("Alice"), cell("-42"));
        Table table = mock(Table.class);
        when(table.getRows()).thenReturn(List.of(cells));
        StringWriter out = new StringWriter();

        new FlexibleCSVWriter(
                        CSVFormat.EXCEL.builder().setQuoteMode(QuoteMode.ALL).build())
                .write(out, List.of(table));

        assertEquals("\"'=SUM(A1:A2)\",\"Alice\",\"-42\"\r\n", out.toString());
    }

    private static RectangularTextContainer<?> cell(String text) {
        RectangularTextContainer<?> cell = mock(RectangularTextContainer.class);
        when(cell.getText()).thenReturn(text);
        return cell;
    }
}
