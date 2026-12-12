package probe;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFComment;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFPictureData;
import org.apache.poi.xwpf.usermodel.XWPFStyle;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;

/**
 * Spike check 10: can Apache POI read a Word file the way the ingest step needs?
 *
 * Usage: java -jar target/poi-probe.jar [docx-path] [out-dir]
 * Exit codes: 0 read fine, 1 POI failed, 2 not a Word file we can read (see message), 4 bad arguments.
 */
public class PoiProbe {

    private static final String DEFAULT_DOCX = "../../../docs/sample-design/order-status-api-design.docx";
    private static final Pattern HEADING = Pattern.compile("(?i)^heading\\s*(\\d+)$");

    private final StringBuilder report = new StringBuilder();

    public static void main(String[] args) throws Exception {
        Path docx = Path.of(args.length > 0 ? args[0] : DEFAULT_DOCX);
        Path out = Path.of(args.length > 1 ? args[1] : "out");
        PoiProbe probe = new PoiProbe();
        int code;
        try {
            code = probe.run(docx, out);
        } catch (Exception e) {
            probe.say("");
            probe.say("RESULT: FAIL. POI could not read the file: " + e);
            StackTraceElement[] st = e.getStackTrace();
            for (int i = 0; i < Math.min(st.length, 8); i++) {
                probe.say("    at " + st[i]);
            }
            code = 1;
        }
        probe.save(out, docx);
        System.exit(code);
    }

    private int run(Path docx, Path out) throws IOException {
        say("POI probe, check 10");
        say("File: " + docx.toAbsolutePath().normalize());
        say("Java: " + System.getProperty("java.version"));
        if (!Files.isRegularFile(docx)) {
            say("RESULT: FAIL. File not found. Pass the path as the first argument.");
            return 4;
        }
        say("Size: " + Files.size(docx) + " bytes");

        // Step 1: look at the first bytes, before POI sees the file (open question Q-024).
        String kind = sniff(docx);
        say("Format by first bytes: " + kind);
        if (!kind.startsWith("OOXML")) {
            say("RESULT: FAIL. This is not an OOXML .docx, so POI's XWPF reader cannot read it.");
            say("  Q-024: a Confluence 'Export to Word' file may be a Word HTML (MIME) file with a .doc or .docx name.");
            say("  Fallback from design section 9: the Word re-save path (open the file in Word, Save As .docx), then run this probe again.");
            return 2;
        }

        Files.createDirectories(out);
        try (InputStream in = Files.newInputStream(docx); XWPFDocument doc = new XWPFDocument(in)) {
            headingsListsAndTables(doc);
            images(doc, out);
            comments(doc);
        }
        say("");
        say("RESULT: the file was read. Now compare the counts above with what Word shows (see README, check 10).");
        return 0;
    }

    // ---- format check ----

    static String sniff(Path file) throws IOException {
        byte[] head = new byte[1024];
        int n;
        try (InputStream in = Files.newInputStream(file)) {
            n = in.readNBytes(head, 0, head.length);
        }
        if (n >= 4 && head[0] == 'P' && head[1] == 'K') {
            return "OOXML (starts with PK, a zip container: .docx)";
        }
        if (n >= 4 && (head[0] & 0xFF) == 0xD0 && (head[1] & 0xFF) == 0xCF && (head[2] & 0xFF) == 0x11 && (head[3] & 0xFF) == 0xE0) {
            return "OLE2 binary (old Word 97-2003 .doc)";
        }
        String text = new String(head, 0, n, StandardCharsets.UTF_8).replace(String.valueOf((char) 0xFEFF), "").stripLeading();
        String lower = text.toLowerCase();
        if (lower.startsWith("mime-version")) {
            return "Word HTML export (MIME-Version header, a web archive)";
        }
        if (lower.contains("<html") || lower.startsWith("<!doctype html")) {
            return "Word HTML export (starts with HTML)";
        }
        if (lower.startsWith("<?xml")) {
            return "XML text (Word 2003 XML or flat OPC), not a zip .docx";
        }
        return "unknown (first bytes: " + hex(head, Math.min(n, 8)) + ")";
    }

    private static String hex(byte[] b, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            sb.append(String.format("%02X ", b[i]));
        }
        return sb.toString().trim();
    }

    // ---- body: headings, list items, tables ----

    private void headingsListsAndTables(XWPFDocument doc) {
        List<String> headings = new ArrayList<>();
        List<String> listItems = new ArrayList<>();
        List<String> tables = new ArrayList<>();
        int paragraphs = 0;

        for (IBodyElement el : doc.getBodyElements()) {
            if (el instanceof XWPFParagraph p) {
                paragraphs++;
                String text = p.getText().strip();
                int level = headingLevel(doc, p);
                if (level >= 0 && !text.isEmpty()) {
                    headings.add("H" + level + "  " + text);
                } else if (isListItem(doc, p) && !text.isEmpty()) {
                    String lvl = p.getNumIlvl() == null ? "?" : p.getNumIlvl().toString();
                    String fmt = p.getNumFmt() == null ? "?" : p.getNumFmt();
                    listItems.add("level " + lvl + " (" + fmt + ")  " + shorten(text, 90));
                }
            } else if (el instanceof XWPFTable t) {
                int rows = t.getNumberOfRows();
                int cols = 0;
                for (XWPFTableRow r : t.getRows()) {
                    cols = Math.max(cols, r.getTableCells().size());
                }
                String first = "(no rows)";
                if (rows > 0) {
                    List<String> cells = new ArrayList<>();
                    for (XWPFTableCell c : t.getRow(0).getTableCells()) {
                        cells.add(shorten(c.getText().replace('\n', ' ').strip(), 40));
                    }
                    first = String.join(" | ", cells);
                }
                tables.add("table " + (tables.size() + 1) + ": " + rows + " rows x " + cols
                        + " columns. First row: " + first);
            }
        }

        say("");
        say("Body paragraphs (top level, outside tables): " + paragraphs);
        say("");
        say("HEADINGS: " + headings.size());
        headings.forEach(h -> say("  " + h));
        say("");
        say("LIST ITEMS (top level, outside tables): " + listItems.size());
        listItems.stream().limit(40).forEach(l -> say("  " + l));
        if (listItems.size() > 40) {
            say("  ... " + (listItems.size() - 40) + " more");
        }
        say("");
        say("TABLES: " + tables.size());
        tables.forEach(t -> say("  " + t));
        say("  Note: merged cells make the column count the widest row. Nested tables are not counted.");
    }

    /** Returns 1..9 for Heading N, 0 for Title, -1 for anything else. */
    private static int headingLevel(XWPFDocument doc, XWPFParagraph p) {
        String id = p.getStyleID();
        if (id != null) {
            String name = id;
            if (doc.getStyles() != null) {
                XWPFStyle st = doc.getStyles().getStyle(id);
                if (st != null && st.getName() != null) {
                    name = st.getName();
                }
            }
            Matcher m = HEADING.matcher(name.strip());
            if (m.matches()) {
                return Integer.parseInt(m.group(1));
            }
            m = HEADING.matcher(id.strip());
            if (m.matches()) {
                return Integer.parseInt(m.group(1));
            }
            if (name.equalsIgnoreCase("title")) {
                return 0;
            }
        }
        return -1;
    }

    private static boolean isListItem(XWPFDocument doc, XWPFParagraph p) {
        if (p.getNumID() != null) {
            return true;
        }
        String id = p.getStyleID();
        if (id != null && doc.getStyles() != null) {
            XWPFStyle st = doc.getStyles().getStyle(id);
            String name = st != null && st.getName() != null ? st.getName() : id;
            return name.toLowerCase().startsWith("list");
        }
        return false;
    }

    // ---- images ----

    private void images(XWPFDocument doc, Path out) throws IOException {
        Path dir = out.resolve("images");
        Files.createDirectories(dir);
        List<XWPFPictureData> pics = doc.getAllPictures();
        say("");
        say("IMAGES: " + pics.size() + " (distinct image files in the document, saved to " + dir + ")");
        int i = 1;
        for (XWPFPictureData pd : pics) {
            String ext = pd.suggestFileExtension();
            String name = String.format("image-%02d.%s", i++, ext == null ? "bin" : ext);
            byte[] data = pd.getData();
            Files.write(dir.resolve(name), data);
            say("  " + name + "  " + data.length + " bytes  (original name: " + pd.getFileName() + ")");
        }
    }

    // ---- comments ----

    private void comments(XWPFDocument doc) {
        XWPFComment[] comments = doc.getComments();
        say("");
        say("COMMENTS: " + (comments == null ? 0 : comments.length));
        if (comments != null) {
            for (XWPFComment c : comments) {
                say("  [" + c.getId() + "] " + c.getAuthor() + ": " + shorten(c.getText().replace('\n', ' ').strip(), 200));
            }
        }
        if (comments == null || comments.length == 0) {
            say("  (The sample file may have none. A real Confluence export with comments should show them here.)");
        }
    }

    // ---- output ----

    private static String shorten(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 3) + "...";
    }

    private void say(String line) {
        System.out.println(line);
        report.append(line).append(System.lineSeparator());
    }

    private void save(Path out, Path docx) throws IOException {
        Files.createDirectories(out);
        String base = docx.getFileName().toString().replaceAll("[^A-Za-z0-9._-]", "_");
        Path file = out.resolve("poi-report-" + base + ".txt");
        try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(file, StandardCharsets.UTF_8))) {
            w.print(report);
        }
        System.out.println();
        System.out.println("Report written to " + file.toAbsolutePath().normalize());
    }
}
