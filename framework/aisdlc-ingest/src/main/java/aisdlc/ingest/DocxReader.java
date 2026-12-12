package aisdlc.ingest;

import aisdlc.core.AisdlcException;
import aisdlc.core.Ids;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFComment;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFHyperlink;
import org.apache.poi.xwpf.usermodel.XWPFHyperlinkRun;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFPicture;
import org.apache.poi.xwpf.usermodel.XWPFPictureData;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFSDT;
import org.apache.poi.xwpf.usermodel.XWPFStyle;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;

/**
 * Reads a {@code .docx} with Apache POI into a {@link Doc}. A file whose first bytes are not {@code PK} is refused
 * before POI sees it (open question Q-024: a Confluence "Export to Word" file may be Word HTML).
 */
public final class DocxReader {

    /** What to do when a file is not OOXML (Q-024). */
    public static final String Q024_HINT = "Q-024: a Confluence 'Export to Word' file may be Word HTML saved with a .doc or .docx name. "
            + "Open it in Word, choose Save As, pick 'Word Document (*.docx)', and ingest the saved copy.";

    private static final Pattern HEADING = Pattern.compile("(?i)^heading\\s*(\\d+)$");
    private static final Set<String> CODE_FONTS = Set.of("consolas", "courier new", "courier", "lucida console", "menlo",
            "monaco", "source code pro", "cascadia code", "cascadia mono");

    static {
        // POI logs through log4j-api and no logging provider is shipped: keep its one-line status message off the console.
        for (String key : new String[] {"log4j2.statusLoggerLevel", "log4j2.StatusLogger.level",
            "org.apache.logging.log4j.simplelog.StatusLogger.level"}) {
            if (System.getProperty(key) == null) {
                System.setProperty(key, "OFF");
            }
        }
    }

    private final XWPFDocument word;
    private final List<Doc.Block> blocks = new ArrayList<>();
    private final List<Doc.Image> images = new ArrayList<>();
    private final Map<String, Integer> imageBySha = new HashMap<>();
    private final Map<BigInteger, int[]> counters = new HashMap<>();

    private DocxReader(XWPFDocument word) {
        this.word = word;
    }

    /** Reads the file; exit 2 when it is not a Word document in OOXML form. */
    public static Doc read(Path file) {
        if (!Files.isRegularFile(file)) {
            throw AisdlcException.usage("file not found: " + file);
        }
        String kind = sniff(file);
        if (!kind.startsWith("OOXML")) {
            throw AisdlcException.usage(file.getFileName() + " is not an OOXML .docx (" + kind + "). " + Q024_HINT);
        }
        try (InputStream in = Files.newInputStream(file); XWPFDocument doc = new XWPFDocument(in)) {
            return new DocxReader(doc).parse();
        } catch (AisdlcException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw AisdlcException.usage("cannot read " + file.getFileName() + " as a Word document: " + e.getMessage());
        }
    }

    /** Names the format by the first bytes: starts with "OOXML" for a zip container. */
    public static String sniff(Path file) {
        byte[] head = new byte[1024];
        int n;
        try (InputStream in = Files.newInputStream(file)) {
            n = in.readNBytes(head, 0, head.length);
        } catch (IOException e) {
            throw AisdlcException.usage("cannot read " + file + ": " + e.getMessage());
        }
        if (n >= 2 && head[0] == 'P' && head[1] == 'K') {
            return "OOXML";
        }
        if (n >= 4 && (head[0] & 0xFF) == 0xD0 && (head[1] & 0xFF) == 0xCF && (head[2] & 0xFF) == 0x11
                && (head[3] & 0xFF) == 0xE0) {
            return "old binary Word 97-2003 format";
        }
        String text = new String(head, 0, n, StandardCharsets.UTF_8).replace("﻿", "").stripLeading().toLowerCase(Locale.ROOT);
        if (text.startsWith("mime-version")) {
            return "Word HTML export, a MIME web archive";
        }
        if (text.contains("<html") || text.startsWith("<!doctype html")) {
            return "Word HTML export";
        }
        if (text.startsWith("<?xml")) {
            return "XML text, not a zip container";
        }
        return n == 0 ? "empty file" : "unknown format";
    }

    // ---- body ----

    private Doc parse() {
        for (IBodyElement el : word.getBodyElements()) {
            if (el instanceof XWPFParagraph p) {
                paragraph(p);
            } else if (el instanceof XWPFTable t) {
                table(t);
            } else if (el instanceof XWPFSDT sdt) {
                String text = clean(sdt.getContent().getText());
                if (!text.isEmpty()) {
                    counters.clear();
                    blocks.add(new Doc.Paragraph(text, text, List.of(), List.of()));
                }
            }
        }
        return new Doc(List.copyOf(blocks), List.copyOf(images));
    }

    private void paragraph(XWPFParagraph p) {
        Inline in = inline(p);
        List<String> comments = comments(p);
        int level = headingLevel(p);
        String plain = in.plain();
        if (level >= 0) {
            counters.clear();
            if (!plain.isEmpty()) {
                blocks.add(new Doc.Heading(level, plain, in.images, comments));
            }
            return;
        }
        if (plain.isEmpty() && in.images.isEmpty()) {
            return;
        }
        if (isListItem(p)) {
            BigInteger numId = p.getNumID();
            int depth = p.getNumIlvl() == null ? 0 : Math.max(0, Math.min(8, p.getNumIlvl().intValue()));
            String fmt = p.getNumFmt();
            boolean ordered = fmt != null && !fmt.equalsIgnoreCase("bullet") && !fmt.equalsIgnoreCase("none");
            int number = 0;
            if (numId != null) {
                int[] c = counters.computeIfAbsent(numId, k -> new int[10]);
                c[depth]++;
                for (int i = depth + 1; i < c.length; i++) {
                    c[i] = 0;
                }
                number = c[depth];
            }
            blocks.add(new Doc.ListItem(depth, ordered, Math.max(number, 1), plain, in.markdown(), in.images, comments));
            return;
        }
        counters.clear();
        blocks.add(new Doc.Paragraph(plain, in.markdown(), in.images, comments));
    }

    private void table(XWPFTable t) {
        counters.clear();
        List<List<Doc.Cell>> rows = new ArrayList<>();
        List<Integer> tableImages = new ArrayList<>();
        List<String> tableComments = new ArrayList<>();
        int width = 0;
        for (XWPFTableRow r : t.getRows()) {
            List<Doc.Cell> cells = new ArrayList<>();
            for (XWPFTableCell c : r.getTableCells()) {
                cells.add(cell(c, tableImages, tableComments));
            }
            if (!cells.isEmpty()) {
                rows.add(cells);
                width = Math.max(width, cells.size());
            }
        }
        if (rows.isEmpty()) {
            return;
        }
        for (List<Doc.Cell> row : rows) {
            while (row.size() < width) {
                row.add(new Doc.Cell("", ""));
            }
        }
        blocks.add(new Doc.Table(rows, tableImages, tableComments));
    }

    private Doc.Cell cell(XWPFTableCell c, List<Integer> imagesOut, List<String> commentsOut) {
        List<String> plain = new ArrayList<>();
        List<String> md = new ArrayList<>();
        for (IBodyElement el : c.getBodyElements()) {
            if (el instanceof XWPFParagraph p) {
                Inline in = inline(p);
                if (!in.plain().isEmpty() || !in.images.isEmpty()) {
                    plain.add(in.plain());
                    md.add(in.markdown());
                }
                imagesOut.addAll(in.images);
                commentsOut.addAll(comments(p));
            } else if (el instanceof XWPFTable nested) {
                String text = nestedText(nested);
                if (!text.isEmpty()) {
                    plain.add(text);
                    md.add(text);
                }
            }
        }
        String p = String.join(" ", plain).strip();
        String m = String.join(" ", md).strip().replace("|", "\\|");
        return new Doc.Cell(p, m);
    }

    private static String nestedText(XWPFTable t) {
        List<String> rows = new ArrayList<>();
        for (XWPFTableRow r : t.getRows()) {
            List<String> cells = new ArrayList<>();
            for (XWPFTableCell c : r.getTableCells()) {
                cells.add(clean(c.getText()));
            }
            rows.add(String.join(" / ", cells));
        }
        return String.join("; ", rows);
    }

    // ---- headings and lists ----

    /** 1..9 for Heading N, 0 for Title, -1 for anything else. */
    private int headingLevel(XWPFParagraph p) {
        String id = p.getStyleID();
        if (id == null) {
            return -1;
        }
        String name = id;
        if (word.getStyles() != null) {
            XWPFStyle st = word.getStyles().getStyle(id);
            if (st != null && st.getName() != null) {
                name = st.getName();
            }
        }
        Matcher m = HEADING.matcher(name.strip());
        if (!m.matches()) {
            m = HEADING.matcher(id.strip());
        }
        if (m.matches()) {
            return Integer.parseInt(m.group(1));
        }
        return name.equalsIgnoreCase("title") ? 0 : -1;
    }

    private boolean isListItem(XWPFParagraph p) {
        if (p.getNumID() != null) {
            return true;
        }
        String id = p.getStyleID();
        if (id != null && word.getStyles() != null) {
            XWPFStyle st = word.getStyles().getStyle(id);
            String name = st != null && st.getName() != null ? st.getName() : id;
            return name.toLowerCase(Locale.ROOT).startsWith("list bullet") || name.toLowerCase(Locale.ROOT).startsWith("list number");
        }
        return false;
    }

    // ---- inline text ----

    private record Segment(String text, boolean code, boolean bold, boolean italic, String href) {
        boolean sameFormat(Segment o) {
            return code == o.code && bold == o.bold && italic == o.italic && java.util.Objects.equals(href, o.href);
        }
    }

    private static final class Inline {
        private final String plain;
        private final String markdown;
        private final List<Integer> images;

        private Inline(String plain, String markdown, List<Integer> images) {
            this.plain = plain;
            this.markdown = markdown;
            this.images = images;
        }

        String plain() {
            return plain;
        }

        String markdown() {
            return markdown;
        }
    }

    private Inline inline(XWPFParagraph p) {
        List<Segment> segments = new ArrayList<>();
        List<Integer> imageNumbers = new ArrayList<>();
        StringBuilder plain = new StringBuilder();
        StringBuilder md = new StringBuilder();
        for (XWPFRun run : p.getRuns()) {
            List<String> descriptions = drawingDescriptions(run);
            int pictureIndex = 0;
            for (XWPFPicture pic : run.getEmbeddedPictures()) {
                String described = pictureIndex < descriptions.size() ? descriptions.get(pictureIndex) : "";
                pictureIndex++;
                Doc.Image image = register(pic, described);
                if (image != null) {
                    flush(segments, md);
                    imageNumbers.add(image.number());
                    md.append("![").append(image.alt()).append("](").append(Doc.IMAGE_ROOT).append('/')
                            .append(image.fileName()).append(')');
                }
            }
            String raw = run.text().replaceAll("[\\t\\r\\n\\u000B\\u000C]+", " ");
            if (raw.isEmpty()) {
                continue;
            }
            plain.append(raw);
            String href = null;
            if (run instanceof XWPFHyperlinkRun hr) {
                XWPFHyperlink link = hr.getHyperlink(word);
                if (link != null && link.getURL() != null && !link.getURL().isBlank()) {
                    href = link.getURL();
                }
            }
            Segment next = new Segment(raw, isCode(run), run.isBold(), run.isItalic(), href);
            if (!segments.isEmpty() && segments.get(segments.size() - 1).sameFormat(next)) {
                Segment last = segments.remove(segments.size() - 1);
                next = new Segment(last.text() + next.text(), next.code(), next.bold(), next.italic(), next.href());
            }
            segments.add(next);
        }
        flush(segments, md);
        return new Inline(plain.toString().replaceAll(" {2,}", " ").strip(), md.toString().strip(), imageNumbers);
    }

    private static void flush(List<Segment> segments, StringBuilder md) {
        for (Segment s : segments) {
            md.append(format(s));
        }
        segments.clear();
    }

    private static String format(Segment s) {
        String t = s.text();
        int a = 0;
        int b = t.length();
        while (a < b && t.charAt(a) == ' ') {
            a++;
        }
        while (b > a && t.charAt(b - 1) == ' ') {
            b--;
        }
        if (a == b) {
            return t;
        }
        String core = t.substring(a, b);
        if (s.code()) {
            String fence = core.contains("`") ? "``" : "`";
            core = fence + core + fence;
        } else {
            if (s.bold() && s.italic()) {
                core = "***" + core + "***";
            } else if (s.bold()) {
                core = "**" + core + "**";
            } else if (s.italic()) {
                core = "*" + core + "*";
            }
        }
        if (s.href() != null) {
            core = "[" + core + "](" + s.href() + ")";
        }
        return t.substring(0, a) + core + t.substring(b);
    }

    private static boolean isCode(XWPFRun run) {
        String font = run.getFontFamily();
        if (font == null) {
            return false;
        }
        String f = font.toLowerCase(Locale.ROOT);
        return CODE_FONTS.contains(f) || f.contains("mono");
    }

    /** The alt text (descr) of each drawing in the run, in order; word keeps it on the drawing, not on the picture. */
    private static List<String> drawingDescriptions(XWPFRun run) {
        List<String> out = new ArrayList<>();
        for (org.openxmlformats.schemas.wordprocessingml.x2006.main.CTDrawing d : run.getCTR().getDrawingList()) {
            d.getInlineList().forEach(i -> out.add(i.getDocPr() == null || i.getDocPr().getDescr() == null ? "" : i.getDocPr().getDescr()));
            d.getAnchorList().forEach(a -> out.add(a.getDocPr() == null || a.getDocPr().getDescr() == null ? "" : a.getDocPr().getDescr()));
        }
        return out;
    }

    private Doc.Image register(XWPFPicture pic, String described) {
        XWPFPictureData data = pic.getPictureData();
        if (data == null) {
            return null;
        }
        byte[] bytes = data.getData();
        String sha = Ids.sha256(bytes);
        Integer known = imageBySha.get(sha);
        if (known != null) {
            return images.get(known - 1);
        }
        String ext = data.suggestFileExtension();
        if (ext == null || ext.isBlank()) {
            ext = "bin";
        }
        String raw = !described.isBlank() ? described : pic.getDescription() == null ? "" : pic.getDescription();
        String alt = raw.replaceAll("[\\[\\]\\r\\n]+", " ").strip();
        Doc.Image image = new Doc.Image(images.size() + 1, ext.toLowerCase(Locale.ROOT), bytes, sha, alt.isEmpty() ? "image" : alt);
        images.add(image);
        imageBySha.put(sha, image.number());
        return image;
    }

    // ---- comments ----

    private List<String> comments(XWPFParagraph p) {
        XWPFComment[] all = word.getComments();
        if (all == null || all.length == 0) {
            return List.of();
        }
        Set<String> ids = new LinkedHashSet<>();
        p.getCTP().getCommentRangeStartList().forEach(c -> ids.add(c.getId().toString()));
        for (XWPFRun run : p.getRuns()) {
            run.getCTR().getCommentReferenceList().forEach(c -> ids.add(c.getId().toString()));
        }
        Map<String, String> found = new LinkedHashMap<>();
        for (String id : ids) {
            XWPFComment c = word.getCommentByID(id);
            if (c != null) {
                String text = clean(c.getText());
                String author = c.getAuthor() == null ? "" : c.getAuthor().strip();
                found.put(id, text + (author.isEmpty() ? "" : " (" + author + ")"));
            }
        }
        return new ArrayList<>(found.values());
    }

    private static String clean(String s) {
        return s == null ? "" : s.replaceAll("[\\s\\u00A0]+", " ").strip();
    }
}
