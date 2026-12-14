package aisdlc.ingest;

import aisdlc.core.AisdlcException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * Reads an Excel workbook ({@code .xlsx}) into a {@link Doc} (O-103): one chunk per sheet, under a level-1 heading
 * with the sheet's name, holding one table. The first non-empty row is the header; each later non-empty row is a row,
 * keyed by its first column (DD-12). Cell text is what Excel shows ({@link DataFormatter}, US formats, so the text is
 * the same on every machine), a formula cell's last computed value. Columns empty in every row at the left and right
 * are left out. A sheet with no rows gives the heading and the paragraph "(empty sheet)".
 */
public final class SheetReader {

    /** The paragraph of a sheet with no rows. */
    public static final String EMPTY_SHEET = "(empty sheet)";

    private SheetReader() {
    }

    /** Reads the file; exit 2 when it is not an OOXML workbook. */
    public static Doc read(Path file) {
        String kind = DocxReader.sniff(file);
        if (!kind.startsWith("OOXML")) {
            throw AisdlcException.usage(file.getFileName() + " is not an OOXML .xlsx (" + kind
                    + "); open it in Excel, save it as .xlsx and add it again");
        }
        try (InputStream in = Files.newInputStream(file); XSSFWorkbook book = new XSSFWorkbook(in)) {
            return read(book);
        } catch (IOException | RuntimeException e) {
            throw AisdlcException.usage("cannot read " + file.getFileName() + " as an Excel workbook: " + e.getMessage());
        }
    }

    private static Doc read(XSSFWorkbook book) {
        DataFormatter format = new DataFormatter(Locale.US);
        format.setUseCachedValuesForFormulaCells(true);
        List<Doc.Block> blocks = new ArrayList<>();
        for (int s = 0; s < book.getNumberOfSheets(); s++) {
            XSSFSheet sheet = book.getSheetAt(s);
            String name = Blocks.clean(sheet.getSheetName());
            blocks.add(Blocks.heading(1, name.isEmpty() ? "Sheet " + (s + 1) : name));
            Doc.Table table = Blocks.table(rows(sheet, format));
            blocks.add(table != null ? table : Blocks.paragraph(EMPTY_SHEET, EMPTY_SHEET));
        }
        return new Doc(List.copyOf(blocks), List.of());
    }

    /** The non-empty rows, with the columns empty in every row at the left taken off and trailing empty cells dropped. */
    private static List<List<String>> rows(XSSFSheet sheet, DataFormatter format) {
        List<List<String>> rows = new ArrayList<>();
        for (Row row : sheet) {
            List<String> cells = new ArrayList<>();
            for (int c = 0; c < row.getLastCellNum(); c++) {
                Cell cell = row.getCell(c);
                cells.add(cell == null ? "" : Blocks.clean(format.formatCellValue(cell)));
            }
            while (!cells.isEmpty() && cells.get(cells.size() - 1).isEmpty()) {
                cells.remove(cells.size() - 1);
            }
            if (!cells.isEmpty()) {
                rows.add(cells);
            }
        }
        int lead = Integer.MAX_VALUE;
        for (List<String> r : rows) {
            int first = 0;
            while (r.get(first).isEmpty()) {
                first++;
            }
            lead = Math.min(lead, first);
        }
        List<List<String>> out = new ArrayList<>();
        for (List<String> r : rows) {
            out.add(r.subList(lead, r.size()));
        }
        return out;
    }
}
