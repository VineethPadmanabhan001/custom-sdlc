package aisdlc.ingest;

import aisdlc.core.TextFiles;
import aisdlc.docs.HtmlText;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads Markdown into a {@link Doc} (O-101). ATX headings ({@code #} to {@code ######}) become headings of level 1
 * to 6, so chunks split at {@code #} to {@code ###}; a fenced code block is kept whole as one paragraph; a pipe table
 * (a header row and a separator row) becomes a table; list items stay list items; other text is grouped into
 * paragraphs at blank lines, keeping the raw Markdown and a plain form with the marks taken off. Front matter
 * ({@code ---} to {@code ---} at the very top) is dropped. Setext headings (text underlined with {@code ===} or
 * {@code ---}) are not headings here: they stay text.
 */
public final class MarkdownReader {

    private static final Pattern ATX = Pattern.compile("^ {0,3}(#{1,6})(?:[ \\t]+(.*))?$");
    private static final Pattern CLOSING_HASHES = Pattern.compile("(?:^|[ \\t]+)#+[ \\t]*$");
    private static final Pattern FENCE = Pattern.compile("^ {0,3}(`{3,}|~{3,})(.*)$");
    private static final Pattern LIST_ITEM = Pattern.compile("^([ \\t]*)([-*+]|(\\d{1,9})[.)])(?:[ \\t]+(.*))?$");
    private static final Pattern THEMATIC_BREAK = Pattern.compile("^ {0,3}([-*_])(?:[ \\t]*\\1){2,}[ \\t]*$");
    private static final Pattern DELIMITER_CELL = Pattern.compile(":?-+:?");

    private static final Pattern CODE_SPAN = Pattern.compile("(`+)(.+?)\\1");
    private static final Pattern IMAGE = Pattern.compile("!\\[([^\\]]*)\\]\\([^)]*\\)");
    private static final Pattern LINK = Pattern.compile("\\[([^\\]]+)\\]\\([^)]*\\)");
    private static final Pattern REF_LINK = Pattern.compile("\\[([^\\]]+)\\]\\[[^\\]]*\\]");
    private static final Pattern AUTOLINK = Pattern.compile("<((?:https?|mailto|ftp):[^>\\s]+)>");
    private static final Pattern STAR = Pattern.compile("(?<!\\\\)(\\*{1,3})(?=\\S)(.+?)(?<=[^\\s\\\\])\\1");
    private static final Pattern UNDERSCORE =
            Pattern.compile("(?<![\\p{L}\\p{N}_\\\\])(_{1,3})(?=\\S)(.+?)(?<=[^\\s\\\\])\\1(?![\\p{L}\\p{N}_])");
    private static final Pattern STRIKE = Pattern.compile("~~(?=\\S)(.+?)(?<=\\S)~~");
    private static final Pattern ESCAPE = Pattern.compile("\\\\([!-/:-@\\[-`{-~])");

    private final List<String> lines;
    private final List<Doc.Block> blocks = new ArrayList<>();
    private final List<String> paragraph = new ArrayList<>();
    private final List<Integer> listIndents = new ArrayList<>();
    private Item item;

    /** A list item being read: continuation lines are added until a blank line or another block. */
    private static final class Item {
        private final int depth;
        private final boolean ordered;
        private final int number;
        private final List<String> parts = new ArrayList<>();

        private Item(int depth, boolean ordered, int number) {
            this.depth = depth;
            this.ordered = ordered;
            this.number = number;
        }
    }

    private MarkdownReader(String text) {
        String clean = HtmlText.sanitize(text.startsWith("﻿") ? text.substring(1) : text);
        this.lines = List.of(clean.split("\n", -1));
    }

    /** Reads a UTF-8 {@code .md} file. */
    public static Doc read(Path file) {
        return parse(TextFiles.read(file));
    }

    /** Reads Markdown text held in memory, such as a fetched page. */
    public static Doc parse(String text) {
        return new MarkdownReader(text).parse();
    }

    private Doc parse() {
        int n = lines.size();
        int i = frontMatterEnd();
        while (i < n) {
            String line = lines.get(i);
            if (line.isBlank()) {
                endParagraph();
                endItem();
                i++;
                continue;
            }
            Matcher fence = FENCE.matcher(line);
            if (fence.matches() && !(fence.group(1).charAt(0) == '`' && fence.group(2).contains("`"))) {
                endAll();
                i = fenced(i, fence.group(1));
                continue;
            }
            Matcher atx = ATX.matcher(line);
            if (atx.matches()) {
                endAll();
                heading(atx.group(1).length(), atx.group(2));
                i++;
                continue;
            }
            if (line.contains("|") && i + 1 < n && isDelimiterRow(lines.get(i + 1), cells(line).size())) {
                endAll();
                i = table(i);
                continue;
            }
            Matcher li = LIST_ITEM.matcher(line);
            if (li.matches() && !THEMATIC_BREAK.matcher(line).matches()) {
                endParagraph();
                endItem();
                startItem(li);
                i++;
                continue;
            }
            if (item != null) {
                item.parts.add(line.strip());
            } else {
                listIndents.clear();
                paragraph.add(line.stripTrailing());
            }
            i++;
        }
        endAll();
        return new Doc(List.copyOf(blocks), List.of());
    }

    /** The first line after front matter, or 0 when the text has none. */
    private int frontMatterEnd() {
        if (lines.isEmpty() || !lines.get(0).strip().equals("---")) {
            return 0;
        }
        for (int j = 1; j < lines.size(); j++) {
            if (lines.get(j).strip().equals("---")) {
                return j + 1;
            }
        }
        return 0;
    }

    private void endAll() {
        endParagraph();
        endItem();
        listIndents.clear();
    }

    private void endParagraph() {
        if (paragraph.isEmpty()) {
            return;
        }
        String markdown = String.join("\n", paragraph);
        String plain = plain(markdown);
        paragraph.clear();
        if (!plain.isEmpty() || !markdown.isBlank()) {
            blocks.add(Blocks.paragraph(plain, markdown));
        }
    }

    private void endItem() {
        if (item == null) {
            return;
        }
        String markdown = String.join(" ", item.parts).strip();
        if (!markdown.isEmpty()) {
            blocks.add(new Doc.ListItem(item.depth, item.ordered, item.number, plain(markdown), markdown, List.of(),
                    List.of()));
        }
        item = null;
    }

    private void startItem(Matcher li) {
        int indent = columns(li.group(1));
        while (!listIndents.isEmpty() && listIndents.get(listIndents.size() - 1) > indent) {
            listIndents.remove(listIndents.size() - 1);
        }
        if (listIndents.isEmpty() || listIndents.get(listIndents.size() - 1) < indent) {
            listIndents.add(indent);
        }
        int depth = Math.min(listIndents.size() - 1, 8);
        boolean ordered = li.group(3) != null;
        int number = ordered ? Integer.parseInt(li.group(3)) : 1;
        item = new Item(depth, ordered, number);
        if (li.group(4) != null) {
            item.parts.add(li.group(4).strip());
        }
    }

    private static int columns(String indent) {
        int c = 0;
        for (char ch : indent.toCharArray()) {
            c += ch == '\t' ? 4 : 1;
        }
        return c;
    }

    private void heading(int level, String raw) {
        String text = raw == null ? "" : CLOSING_HASHES.matcher(raw.strip()).replaceFirst("").strip();
        String plain = plain(text);
        if (!plain.isEmpty()) {
            blocks.add(Blocks.heading(level, plain));
        }
    }

    /** Reads a fenced code block from its opening line; returns the line after it. Unclosed, it runs to the end. */
    private int fenced(int start, String fence) {
        List<String> all = new ArrayList<>();
        List<String> code = new ArrayList<>();
        all.add(lines.get(start));
        // a backtick or a tilde: neither has a meaning in a regex
        Pattern close = Pattern.compile("^ {0,3}" + fence.charAt(0) + "{" + fence.length() + ",}[ \\t]*$");
        int i = start + 1;
        while (i < lines.size()) {
            String line = lines.get(i);
            i++;
            if (close.matcher(line).matches()) {
                all.add(line);
                break;
            }
            all.add(line);
            code.add(line);
        }
        while (all.size() > 1 && all.get(all.size() - 1).isBlank()) {
            all.remove(all.size() - 1);
            if (!code.isEmpty()) {
                code.remove(code.size() - 1);
            }
        }
        blocks.add(Blocks.paragraph(String.join("\n", code).strip(), String.join("\n", all)));
        return i;
    }

    // ---- tables ----

    private static boolean isDelimiterRow(String line, int headerCells) {
        if (!line.contains("|") || !line.contains("-")) {
            return false;
        }
        List<String> cells = cells(line);
        if (cells.size() != headerCells) {
            return false;
        }
        for (String c : cells) {
            if (!DELIMITER_CELL.matcher(c).matches()) {
                return false;
            }
        }
        return true;
    }

    /** Reads a pipe table from its header line; returns the line after it. */
    private int table(int start) {
        List<String> header = cells(lines.get(start));
        List<List<Doc.Cell>> rows = new ArrayList<>();
        rows.add(row(header, header.size()));
        int i = start + 2;
        while (i < lines.size()) {
            String line = lines.get(i);
            if (line.isBlank() || !line.contains("|") || ATX.matcher(line).matches() || FENCE.matcher(line).matches()) {
                break;
            }
            rows.add(row(cells(line), header.size()));
            i++;
        }
        blocks.add(new Doc.Table(List.copyOf(rows), List.of(), List.of()));
        return i;
    }

    /** The cells of a row, padded with empty cells to the header's width; cells past it are dropped. */
    private static List<Doc.Cell> row(List<String> raw, int width) {
        List<Doc.Cell> out = new ArrayList<>();
        for (int c = 0; c < width; c++) {
            String markdown = c < raw.size() ? raw.get(c) : "";
            out.add(new Doc.Cell(plain(markdown), markdown));
        }
        return List.copyOf(out);
    }

    /** Splits a table line at the pipes that are not escaped; an escaped pipe stays {@code \|} in the cell. */
    private static List<String> cells(String line) {
        String s = line.strip();
        if (s.startsWith("|")) {
            s = s.substring(1);
        }
        if (s.endsWith("|") && !s.endsWith("\\|")) {
            s = s.substring(0, s.length() - 1);
        }
        List<String> out = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        for (int k = 0; k < s.length(); k++) {
            char c = s.charAt(k);
            if (c == '\\' && k + 1 < s.length()) {
                cell.append(c).append(s.charAt(k + 1));
                k++;
            } else if (c == '|') {
                out.add(cell.toString().strip());
                cell.setLength(0);
            } else {
                cell.append(c);
            }
        }
        out.add(cell.toString().strip());
        return out;
    }

    // ---- plain text ----

    /**
     * The text without its Markdown marks: quote markers, emphasis, strike-through, code ticks, links (their text
     * kept), images (their alt text kept) and backslash escapes; lines joined with a space.
     */
    static String plain(String markdown) {
        List<String> parts = new ArrayList<>();
        for (String line : markdown.split("\n", -1)) {
            String l = line.strip();
            while (l.startsWith(">")) {
                l = l.substring(1).strip();
            }
            if (!l.isEmpty()) {
                parts.add(l);
            }
        }
        String joined = String.join(" ", parts);
        StringBuilder out = new StringBuilder();
        Matcher code = CODE_SPAN.matcher(joined);
        int last = 0;
        while (code.find()) {
            out.append(stripMarks(joined.substring(last, code.start()))).append(code.group(2).strip());
            last = code.end();
        }
        out.append(stripMarks(joined.substring(last)));
        return out.toString().replaceAll("[\\s\\u00A0]+", " ").strip();
    }

    private static String stripMarks(String text) {
        String s = IMAGE.matcher(text).replaceAll("$1");
        s = LINK.matcher(s).replaceAll("$1");
        s = REF_LINK.matcher(s).replaceAll("$1");
        s = AUTOLINK.matcher(s).replaceAll("$1");
        for (int pass = 0; pass < 3; pass++) {
            String before = s;
            s = STAR.matcher(s).replaceAll("$2");
            s = UNDERSCORE.matcher(s).replaceAll("$2");
            s = STRIKE.matcher(s).replaceAll("$1");
            if (s.equals(before)) {
                break;
            }
        }
        return ESCAPE.matcher(s).replaceAll("$1");
    }
}
