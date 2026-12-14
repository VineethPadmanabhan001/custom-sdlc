package aisdlc.ingest;

import aisdlc.core.TextFiles;
import aisdlc.docs.HtmlText;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads an HTML page into a {@link Doc} (O-102). {@code <h1>} to {@code <h3>} become headings of level 1 to 3, so
 * chunks split there; the HTML between them goes through {@link HtmlText#toText} and each line of the result becomes
 * a paragraph (a list item for a line {@code HtmlText} starts with {@code - }). A simple {@code <table>} (rows of
 * {@code <th>} and {@code <td>}) becomes a table in place; a table holding another table is read as text. A
 * {@code <pre>} block is kept as one fenced code paragraph. Text before the first heading is the preamble. As
 * {@code HtmlText} does, the {@code head} and every {@code script}, {@code style}, {@code nav}, {@code header} and
 * {@code footer} element are dropped with their content, before the page is split.
 */
public final class HtmlReader {

    private static final Pattern COMMENT = Pattern.compile("(?s)<!--.*?-->");
    private static final List<String> DROPPED = List.of("head", "script", "style", "nav", "header", "footer");
    private static final Pattern NEXT = Pattern.compile("(?i)<(h[1-3]|table|pre)(?=[\\s>/])[^>]*>");
    private static final Pattern ROW = Pattern.compile("(?i)<tr(?=[\\s>/])[^>]*>");
    private static final Pattern CELL = Pattern.compile("(?i)<t[hd](?=[\\s>/])[^>]*>");

    private final List<Doc.Block> blocks = new ArrayList<>();

    private HtmlReader() {
    }

    /** Reads a UTF-8 {@code .html} or {@code .htm} file. */
    public static Doc read(Path file) {
        return parse(TextFiles.read(file));
    }

    /** Reads HTML held in memory. */
    public static Doc parse(String html) {
        HtmlReader r = new HtmlReader();
        r.body(clean(html));
        return new Doc(List.copyOf(r.blocks), List.of());
    }

    /** The page without comments and without the elements {@code HtmlText} drops with their content. */
    static String clean(String html) {
        String s = COMMENT.matcher(html).replaceAll("");
        for (String name : DROPPED) {
            s = drop(s, name);
        }
        return s;
    }

    /**
     * Removes each outermost {@code <name>} element with its content; an unclosed one runs to the end, as in
     * {@code HtmlText}, except an unclosed {@code head}, which ends at {@code <body>}.
     */
    private static String drop(String html, String name) {
        Pattern tag = Pattern.compile("(?i)<(/?)" + name + "(?=[\\s>/])[^>]*>");
        Matcher m = tag.matcher(html);
        StringBuilder out = new StringBuilder();
        int keepFrom = 0;
        int depth = 0;
        int openAt = -1;
        while (m.find()) {
            boolean closing = !m.group(1).isEmpty();
            boolean selfClosing = m.group().endsWith("/>");
            if (!closing) {
                if (selfClosing) {
                    continue;
                }
                if (depth == 0) {
                    openAt = m.start();
                }
                depth++;
            } else if (depth > 0) {
                depth--;
                if (depth == 0) {
                    out.append(html, keepFrom, openAt).append('\n');
                    keepFrom = m.end();
                }
            }
        }
        if (depth > 0) {
            out.append(html, keepFrom, openAt);
            if (name.equals("head")) {
                // HTML may leave </head> out: the head then ends where the body starts, or nothing is dropped
                Matcher body = Pattern.compile("(?i)<body(?=[\\s>/])").matcher(html);
                out.append(body.find(openAt) ? html.substring(body.start()) : html.substring(openAt));
            }
            return out.toString();
        }
        out.append(html.substring(keepFrom));
        return out.toString();
    }

    private void body(String html) {
        int at = 0;
        Matcher m = NEXT.matcher(html);
        while (at < html.length() && m.find(at)) {
            String name = m.group(1).toLowerCase(java.util.Locale.ROOT);
            int end = closeTag(html, name, m.end());
            if (end < 0) {
                // not closed: read the tag as part of the text around it
                text(html.substring(at, m.end()));
                at = m.end();
                continue;
            }
            text(html.substring(at, m.start()));
            String inner = html.substring(m.end(), innerEnd(html, end));
            if (name.startsWith("h")) {
                String heading = Blocks.clean(HtmlText.toText(inner));
                if (!heading.isEmpty()) {
                    blocks.add(Blocks.heading(name.charAt(1) - '0', heading));
                }
            } else if (name.equals("pre")) {
                String code = HtmlText.toText("<pre>" + inner + "</pre>").strip();
                if (!code.isEmpty()) {
                    String fence = "```";
                    while (code.contains(fence)) {
                        fence += "`";
                    }
                    blocks.add(Blocks.paragraph(code, fence + "\n" + code + "\n" + fence));
                }
            } else {
                table(html.substring(m.start(), end), inner);
            }
            at = end;
        }
        if (at < html.length()) {
            text(html.substring(at));
        }
    }

    /**
     * The index after the closing tag of the element opened before {@code from}, or -1. Tables count nested tables;
     * headings and {@code pre} end at the first closing tag.
     */
    private static int closeTag(String html, String name, int from) {
        Pattern tag = Pattern.compile("(?i)<(/?)" + name + "(?=[\\s>/])[^>]*>");
        Matcher m = tag.matcher(html);
        int depth = 1;
        int at = from;
        while (m.find(at)) {
            at = m.end();
            if (m.group(1).isEmpty()) {
                if (name.equals("table")) {
                    depth++;
                }
                continue;
            }
            depth--;
            if (depth == 0) {
                return m.end();
            }
        }
        return -1;
    }

    /** The index where the closing tag that ends at {@code end} starts. */
    private static int innerEnd(String html, int end) {
        return html.lastIndexOf('<', end - 1);
    }

    /** Each line of the text becomes a paragraph; a line {@code HtmlText} starts with "- " (a list item) a list item. */
    private void text(String html) {
        if (html.isBlank()) {
            return;
        }
        for (String line : HtmlText.toText(html).split("\n")) {
            String l = line.strip();
            if (l.isEmpty()) {
                continue;
            }
            if (l.startsWith("- ") && l.length() > 2) {
                String item = l.substring(2).strip();
                blocks.add(new Doc.ListItem(0, false, 1, item, item, List.of(), List.of()));
            } else {
                blocks.add(Blocks.paragraph(l, l));
            }
        }
    }

    /** A simple table becomes a {@link Doc.Table}, its caption a paragraph before it; anything else is read as text. */
    private void table(String whole, String inner) {
        if (Pattern.compile("(?i)<table(?=[\\s>/])").matcher(inner).find()) {
            text(whole);
            return;
        }
        List<Integer> starts = new ArrayList<>();
        List<Integer> ends = new ArrayList<>();
        Matcher r = ROW.matcher(inner);
        while (r.find()) {
            starts.add(r.start());
            ends.add(r.end());
        }
        if (starts.isEmpty()) {
            text(whole);
            return;
        }
        text(inner.substring(0, starts.get(0)));
        List<List<String>> rows = new ArrayList<>();
        for (int k = 0; k < starts.size(); k++) {
            int stop = k + 1 < starts.size() ? starts.get(k + 1) : inner.length();
            List<String> cells = cells(inner.substring(ends.get(k), stop));
            if (!cells.isEmpty()) {
                rows.add(cells);
            }
        }
        Doc.Table t = Blocks.table(rows);
        if (t != null) {
            blocks.add(t);
        }
    }

    private static List<String> cells(String row) {
        List<String> out = new ArrayList<>();
        Matcher c = CELL.matcher(row);
        List<int[]> spans = new ArrayList<>();
        while (c.find()) {
            spans.add(new int[] {c.start(), c.end()});
        }
        for (int k = 0; k < spans.size(); k++) {
            int stop = k + 1 < spans.size() ? spans.get(k + 1)[0] : row.length();
            out.add(Blocks.clean(HtmlText.toText(row.substring(spans.get(k)[1], stop))));
        }
        return out;
    }
}
