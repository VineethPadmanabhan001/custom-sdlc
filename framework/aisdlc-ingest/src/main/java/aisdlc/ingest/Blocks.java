package aisdlc.ingest;

import aisdlc.docs.HtmlText;
import java.util.ArrayList;
import java.util.List;

/** Small builders for the {@link Doc} blocks the readers make, with no images or comments unless given. */
final class Blocks {

    private Blocks() {
    }

    static Doc.Heading heading(int level, String text) {
        return new Doc.Heading(level, text, List.of(), List.of());
    }

    static Doc.Paragraph paragraph(String plain, String markdown) {
        return new Doc.Paragraph(plain, markdown, List.of(), List.of());
    }

    /** A cell whose text needs no Markdown of its own: the Markdown form is the text with pipes escaped. */
    static Doc.Cell cell(String text) {
        return new Doc.Cell(text, text.replace("|", "\\|"));
    }

    /**
     * A table of rows of plain cell text, every row padded with empty cells to the widest; the first row is the header.
     * Null when there are no rows.
     */
    static Doc.Table table(List<List<String>> rows) {
        if (rows.isEmpty()) {
            return null;
        }
        int width = rows.stream().mapToInt(List::size).max().orElse(0);
        if (width == 0) {
            return null;
        }
        List<List<Doc.Cell>> out = new ArrayList<>();
        for (List<String> row : rows) {
            List<Doc.Cell> cells = new ArrayList<>();
            for (String text : row) {
                cells.add(cell(text));
            }
            while (cells.size() < width) {
                cells.add(new Doc.Cell("", ""));
            }
            out.add(List.copyOf(cells));
        }
        return new Doc.Table(List.copyOf(out), List.of(), List.of());
    }

    /** One line of text: control and invisible characters removed, each run of white space one space, trimmed. */
    static String clean(String s) {
        return s == null ? "" : HtmlText.sanitize(s).replaceAll("[\\s\\u00A0]+", " ").strip();
    }
}
