package aisdlc.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SheetReaderTest {

    @TempDir
    Path dir;

    /** Two sheets of data (one with a formula, one starting in column B after empty rows) and an empty sheet. */
    static Path workbook(Path file) throws IOException {
        return TestSupport.xlsx(file, book -> {
            XSSFSheet fields = book.createSheet("Field mapping");
            row(fields, 0, "API field", "Type", "Count");
            row(fields, 1, "orderId", "string", "1");
            XSSFRow r = fields.createRow(2);
            r.createCell(0).setCellValue("status");
            r.createCell(1).setCellValue("enum");
            r.createCell(2).setCellFormula("1+2");
            row(fields, 3, "orderId", "string", "4");
            XSSFSheet codes = book.createSheet("Status codes");
            XSSFRow h = codes.createRow(3);
            h.createCell(1).setCellValue("Code");
            h.createCell(2).setCellValue("Meaning");
            codes.createRow(4); // an empty row
            XSSFRow d = codes.createRow(5);
            d.createCell(1).setCellValue("N");
            d.createCell(2).setCellValue("New");
            d.createCell(4).setCellValue("wide");
            book.createSheet("Empty");
            book.getCreationHelper().createFormulaEvaluator().evaluateAll();
        });
    }

    private static void row(XSSFSheet sheet, int index, String... cells) {
        XSSFRow r = sheet.createRow(index);
        for (int c = 0; c < cells.length; c++) {
            if (cells[c].matches("\\d+")) {
                r.createCell(c).setCellValue(Integer.parseInt(cells[c]));
            } else {
                r.createCell(c).setCellValue(cells[c]);
            }
        }
    }

    @Test
    void oneChunkPerSheetWithOneTableKeyedByTheFirstColumn() throws IOException {
        Doc doc = SheetReader.read(workbook(dir.resolve("map.xlsx")));
        assertThat(TestSupport.chunkIds(doc)).containsExactly("field-mapping", "status-codes", "empty");
        List<Manifest.ChunkEntry> chunks = SourceFiles.build(doc, List.of()).chunks();
        Manifest.TableEntry fields = chunks.get(0).tables.get(0);
        assertThat(fields.header).containsExactly("API field", "Type", "Count");
        assertThat(fields.rows).extracting(r -> r.key).containsExactly("orderId", "status", "orderId#2");
        assertThat(fields.rows.get(1).cells).containsExactly("status", "enum", "3");
        assertThat(fields.rows.get(0).cells).containsExactly("orderId", "string", "1");
    }

    @Test
    void emptyRowsAndEmptyLeadingColumnsAreLeftOutAndRowsArePadded() throws IOException {
        Doc doc = SheetReader.read(workbook(dir.resolve("map.xlsx")));
        Manifest.TableEntry codes = SourceFiles.build(doc, List.of()).chunks().get(1).tables.get(0);
        assertThat(codes.header).containsExactly("Code", "Meaning", "", "");
        assertThat(codes.rows).hasSize(1);
        assertThat(codes.rows.get(0).cells).containsExactly("N", "New", "", "wide");
    }

    @Test
    void anEmptySheetHasItsHeadingAndAParagraph() throws IOException {
        Doc doc = SheetReader.read(workbook(dir.resolve("map.xlsx")));
        assertThat(TestSupport.chunkTexts(doc).get(2)).isEqualTo("## Empty\n\n(empty sheet)\n");
        assertThat(TestSupport.chunkTexts(doc).get(0)).startsWith("## Field mapping\n\n| API field | Type | Count |\n|---|---|---|\n"
                + "| orderId | string | 1 |\n| status | enum | 3 |");
    }

    @Test
    void aFileThatIsNotAWorkbookIsRefused() throws IOException {
        Path bad = Files.writeString(dir.resolve("old.xlsx"), "not a zip");
        assertThatThrownBy(() -> SheetReader.read(bad)).isInstanceOfSatisfying(AisdlcException.class,
                e -> assertThat(e.exitCode()).isEqualTo(2));
    }
}
