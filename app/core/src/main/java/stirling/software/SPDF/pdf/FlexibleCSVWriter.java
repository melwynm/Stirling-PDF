package stirling.software.SPDF.pdf;

import java.io.IOException;
import java.util.List;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;

import stirling.software.common.util.CsvSanitizer;

import technology.tabula.RectangularTextContainer;
import technology.tabula.Table;
import technology.tabula.writers.CSVWriter;

/** Writes tables in any CSV format, keeping cells that look like formulas as plain text. */
public class FlexibleCSVWriter extends CSVWriter {

    private final CSVFormat format;

    public FlexibleCSVWriter() {
        this(CSVFormat.EXCEL);
    }

    public FlexibleCSVWriter(CSVFormat csvFormat) {
        super(csvFormat);
        this.format = csvFormat;
    }

    @Override
    @SuppressWarnings("rawtypes")
    public void write(Appendable out, List<Table> tables) throws IOException {
        CSVPrinter printer = new CSVPrinter(out, format);
        for (Table table : tables) {
            for (List<RectangularTextContainer> row : table.getRows()) {
                printer.printRecord(
                        row.stream()
                                .map(cell -> CsvSanitizer.sanitizeCell(cell.getText()))
                                .toList());
            }
        }
        printer.flush();
    }
}
