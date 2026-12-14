package aisdlc.engine;

import aisdlc.core.TextFiles;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A review document ({@code clarifications.md}, {@code plan.md}) split into blocks for the review pages (slice 1c, spec
 * 9.8; O-77): headings, paragraphs, list items, table rows and fenced code. No Markdown is turned into HTML: a block is
 * its text, its kind and level, and an anchor that comments name.
 *
 * <p><b>Anchors.</b> A block whose text starts with an item ID has that ID: {@code C-001}, {@code D-001}, {@code A-001},
 * {@code X-001} (clarifications items), {@code FR-01} (requirements), {@code P1} (phases), {@code P1-T2} (tasks); in a
 * table row, the first cell. Any other block is {@code <heading-slug>#<n>}: the slug of the heading above it and its
 * place under that heading (from 1); before the first heading the slug is {@code top}. A heading without an ID is its
 * slug. Anchors are unique in a document: a repeated ID falls back to the {@code #<n>} form, a repeated slug gets
 * {@code -1}, {@code -2}.
 *
 * <p><b>Blocks.</b> A list item holds its nested lines (a plan task with its keys is one block); a blank line, a heading,
 * a fence, a table row or another item at the same or a lower indent ends it. A table's delimiter row and thematic
 * breaks are not blocks. A fence runs to its closing fence, or to the end of the file.
 */
public final class DocBlocks {

    /** What a block is. */
    public enum Kind { HEADING, PARAGRAPH, LIST_ITEM, TABLE_ROW, CODE }

    /**
     * One block.
     *
     * @param kind    what it is
     * @param level   a heading's level (1 to 6), a list item's indent in spaces, else 0
     * @param text    the text without its Markdown marks: a heading without its {@code #}, a list item without its marker
     *                and check box (nested lines follow, each without its leading spaces), a table row's cells joined by
     *                {@code " | "}, code without its fences
     * @param raw     the block's lines as they are in the file
     * @param checked a task list item's box ({@code [x]} true, {@code [ ]} false); null for any other block
     * @param anchor  the block's anchor, unique in the document
     * @param line    the block's first line in the file (from 1)
     * @param section the slug of the heading the block is under ({@code top} before the first one); a heading's own
     */
    public record Block(Kind kind, int level, String text, String raw, Boolean checked, String anchor, int line,
                        String section) {

        /** The block's first {@value #EXCERPT} characters, on one line (whitespace folded). */
        public String excerpt() {
            return DocBlocks.excerpt(text);
        }
    }

    /** The section of the blocks before the first heading. */
    public static final String TOP = "top";

    /** How long an excerpt is, in characters (spec 9.8). */
    public static final int EXCERPT = 80;

    /** The item IDs an anchor takes, longest form first. */
    static final Pattern ITEM_ID = Pattern.compile("^(?:\\*\\*)?(P\\d+-T\\d+|P\\d+|FR-\\d+|TR-\\d+|[CDAX]-\\d{3,})(?![\\w-])");

    private static final Pattern HEADING = Pattern.compile("^ {0,3}(#{1,6})(?:[ \\t]+(.*?))?[ \\t]*$");
    private static final Pattern CLOSING_HASHES = Pattern.compile("[ \\t]+#+$");
    private static final Pattern FENCE = Pattern.compile("^( {0,3})(`{3,}|~{3,})(.*)$");
    private static final Pattern LIST_ITEM = Pattern.compile("^([ \\t]*)([-*+]|\\d{1,9}[.)])(?:[ \\t]+(.*))?$");
    private static final Pattern CHECKBOX = Pattern.compile("^\\[([ xX])\\](?:[ \\t]+|$)(.*)$", Pattern.DOTALL);
    private static final Pattern TABLE_ROW = Pattern.compile("^ {0,3}\\|.*$");
    private static final Pattern TABLE_DELIMITER =
            Pattern.compile("^ {0,3}\\|?[ \\t]*:?-+:?[ \\t]*(\\|[ \\t]*:?-+:?[ \\t]*)*\\|?[ \\t]*$");
    private static final Pattern THEMATIC_BREAK = Pattern.compile("^ {0,3}([-*_])([ \\t]*\\1){2,}[ \\t]*$");

    private DocBlocks() {
    }

    /** The blocks of a file (UTF-8). */
    public static List<Block> read(Path file) {
        return parse(TextFiles.read(file));
    }

    /** The blocks of a Markdown text, in order. */
    public static List<Block> parse(String markdown) {
        String text = markdown == null ? "" : TextFiles.normalizeNewlines(markdown);
        if (text.startsWith("﻿")) {
            text = text.substring(1);
        }
        List<String> lines = List.of(text.split("\n", -1));
        List<Raw> raws = split(lines);
        return anchor(raws);
    }

    /** The block with this anchor. */
    public static Optional<Block> find(List<Block> blocks, String anchor) {
        if (anchor == null) {
            return Optional.empty();
        }
        for (Block b : blocks) {
            if (b.anchor().equals(anchor)) {
                return Optional.of(b);
            }
        }
        return Optional.empty();
    }

    /** The first {@value #EXCERPT} characters of a text, on one line: runs of whitespace become one space. */
    public static String excerpt(String text) {
        String one = text == null ? "" : text.replaceAll("\\s+", " ").strip();
        if (one.codePointCount(0, one.length()) <= EXCERPT) {
            return one;
        }
        return one.substring(0, one.offsetByCodePoints(0, EXCERPT)).stripTrailing();
    }

    /**
     * A heading's slug: lower case, letters, digits, spaces and hyphens kept, spaces made hyphens
     * ({@code "C-001: Findings recorded"} is {@code c-001-findings-recorded}); {@code section} when nothing is left.
     */
    public static String slug(String heading) {
        String s = heading == null ? "" : heading.toLowerCase(Locale.ROOT).strip();
        s = s.replaceAll("[^\\p{L}\\p{N} \\-]", "").strip().replaceAll(" +", "-");
        return s.isEmpty() ? "section" : s;
    }

    /** The item ID a block's text starts with, or null. */
    static String itemId(String text) {
        if (text == null) {
            return null;
        }
        Matcher m = ITEM_ID.matcher(text.strip());
        return m.find() ? m.group(1) : null;
    }

    // ---- splitting ----

    /** A block before anchoring. */
    private record Raw(Kind kind, int level, String text, String raw, Boolean checked, int line) {
    }

    private static List<Raw> split(List<String> lines) {
        List<Raw> out = new ArrayList<>();
        int i = 0;
        int n = lines.size();
        while (i < n) {
            String l = lines.get(i);
            if (l.isBlank() || THEMATIC_BREAK.matcher(l).matches() && !LIST_ITEM.matcher(l).matches()) {
                i++;
                continue;
            }
            Matcher fence = FENCE.matcher(l);
            if (fence.matches()) {
                i = code(lines, i, fence, out);
                continue;
            }
            Matcher h = HEADING.matcher(l);
            if (h.matches()) {
                String t = h.group(2) == null ? "" : CLOSING_HASHES.matcher(h.group(2)).replaceAll("").strip();
                out.add(new Raw(Kind.HEADING, h.group(1).length(), t, l, null, i + 1));
                i++;
                continue;
            }
            if (TABLE_ROW.matcher(l).matches()) {
                if (!TABLE_DELIMITER.matcher(l).matches()) {
                    out.add(new Raw(Kind.TABLE_ROW, 0, cells(l), l, null, i + 1));
                }
                i++;
                continue;
            }
            Matcher li = LIST_ITEM.matcher(l);
            if (li.matches()) {
                i = listItem(lines, i, li, out);
                continue;
            }
            i = paragraph(lines, i, out);
        }
        return out;
    }

    private static int code(List<String> lines, int start, Matcher open, List<Raw> out) {
        String fence = open.group(2);
        char c = fence.charAt(0);
        Pattern close = Pattern.compile("^ {0,3}" + (c == '`' ? "`" : "~") + "{" + fence.length() + ",}[ \\t]*$");
        List<String> raw = new ArrayList<>();
        List<String> body = new ArrayList<>();
        raw.add(lines.get(start));
        int i = start + 1;
        while (i < lines.size()) {
            String l = lines.get(i);
            raw.add(l);
            i++;
            if (close.matcher(l).matches()) {
                break;
            }
            body.add(l);
        }
        // a fence left open at the end of the file: drop the file's last empty line from the code
        if (i >= lines.size() && !body.isEmpty() && body.get(body.size() - 1).isEmpty()
                && !close.matcher(raw.get(raw.size() - 1)).matches()) {
            body.remove(body.size() - 1);
            raw.remove(raw.size() - 1);
        }
        out.add(new Raw(Kind.CODE, 0, String.join("\n", body), String.join("\n", raw), null, start + 1));
        return i;
    }

    private static int listItem(List<String> lines, int start, Matcher first, List<Raw> out) {
        int indent = width(first.group(1));
        String content = first.group(3) == null ? "" : first.group(3);
        List<String> raw = new ArrayList<>();
        List<String> text = new ArrayList<>();
        raw.add(lines.get(start));
        text.add(content.strip());
        int i = start + 1;
        while (i < lines.size()) {
            String l = lines.get(i);
            if (l.isBlank() || HEADING.matcher(l).matches() || FENCE.matcher(l).matches()
                    || TABLE_ROW.matcher(l).matches() && width(leading(l)) <= indent) {
                break;
            }
            Matcher li = LIST_ITEM.matcher(l);
            if (li.matches() && width(li.group(1)) <= indent) {
                break;
            }
            raw.add(l);
            text.add(l.strip());
            i++;
        }
        String joined = String.join("\n", text);
        Boolean checked = null;
        Matcher box = CHECKBOX.matcher(joined);
        if (box.matches()) {
            checked = !" ".equals(box.group(1));
            joined = box.group(2);
        }
        out.add(new Raw(Kind.LIST_ITEM, indent, joined, String.join("\n", raw), checked, start + 1));
        return i;
    }

    private static int paragraph(List<String> lines, int start, List<Raw> out) {
        List<String> raw = new ArrayList<>();
        int i = start;
        while (i < lines.size()) {
            String l = lines.get(i);
            if (l.isBlank() || (i > start && (HEADING.matcher(l).matches() || FENCE.matcher(l).matches()
                    || TABLE_ROW.matcher(l).matches() || LIST_ITEM.matcher(l).matches()))) {
                break;
            }
            raw.add(l);
            i++;
        }
        List<String> text = new ArrayList<>();
        for (String r : raw) {
            text.add(r.strip());
        }
        out.add(new Raw(Kind.PARAGRAPH, 0, String.join("\n", text), String.join("\n", raw), null, start + 1));
        return i;
    }

    /** A table row's cells, trimmed, joined by {@code " | "}. */
    private static String cells(String row) {
        String r = row.strip();
        if (r.startsWith("|")) {
            r = r.substring(1);
        }
        if (r.endsWith("|") && !r.endsWith("\\|")) {
            r = r.substring(0, r.length() - 1);
        }
        List<String> cells = new ArrayList<>();
        for (String c : r.split("(?<!\\\\)\\|", -1)) {
            cells.add(c.strip());
        }
        return String.join(" | ", cells);
    }

    private static String leading(String l) {
        int k = 0;
        while (k < l.length() && (l.charAt(k) == ' ' || l.charAt(k) == '\t')) {
            k++;
        }
        return l.substring(0, k);
    }

    /** The width of an indent, a tab counting as four spaces. */
    private static int width(String indent) {
        int w = 0;
        for (char ch : indent.toCharArray()) {
            w += ch == '\t' ? 4 : 1;
        }
        return w;
    }

    // ---- anchors ----

    private static List<Block> anchor(List<Raw> raws) {
        List<Block> out = new ArrayList<>();
        Set<String> used = new HashSet<>();
        Set<String> slugs = new HashSet<>();
        String section = TOP;
        slugs.add(TOP); // a heading named "Top" becomes top-1, so its blocks do not take the anchors of the ones before it
        int n = 0;
        for (Raw r : raws) {
            String id = r.kind() == Kind.CODE ? null : itemId(r.text());
            if (r.kind() == Kind.HEADING) {
                String s = slug(r.text());
                String unique = s;
                for (int k = 1; slugs.contains(unique); k++) {
                    unique = s + "-" + k;
                }
                slugs.add(unique);
                section = unique;
                n = 0;
                String a = id != null && !used.contains(id) ? id : unique;
                used.add(a);
                out.add(new Block(r.kind(), r.level(), r.text(), r.raw(), r.checked(), a, r.line(), section));
                continue;
            }
            n++;
            String a = id != null && !used.contains(id) ? id : section + "#" + n;
            used.add(a);
            out.add(new Block(r.kind(), r.level(), r.text(), r.raw(), r.checked(), a, r.line(), section));
        }
        return out;
    }
}
