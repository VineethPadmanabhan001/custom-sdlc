package aisdlc.ingest;

import aisdlc.core.TextFiles;
import aisdlc.docs.HtmlText;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads plain text into a {@link Doc} (O-100). A text of at most {@code splitLines} lines is one chunk: a heading
 * "Text" (chunk ID {@code text}), then its paragraphs, split at blank lines. A longer text is cut into parts of at most
 * {@code splitLines} lines, each cut at the last blank line within the limit (at the limit itself when there is none),
 * each part under a heading "Part 1", "Part 2"... (chunk IDs {@code part-1}, {@code part-2}...).
 */
public final class TextReader {

    /** The heading of a text kept in one chunk. */
    public static final String HEADING = "Text";

    private TextReader() {
    }

    /** Reads a UTF-8 {@code .txt} file. */
    public static Doc read(Path file, int splitLines) {
        return parse(TextFiles.read(file), splitLines);
    }

    /** Reads text held in memory. An empty or blank text gives a document with no blocks. */
    public static Doc parse(String text, int splitLines) {
        int limit = Math.max(1, splitLines);
        String clean = HtmlText.sanitize(text.startsWith("﻿") ? text.substring(1) : text);
        List<String> lines = new ArrayList<>(List.of(clean.split("\n", -1)));
        while (!lines.isEmpty() && lines.get(lines.size() - 1).isBlank()) {
            lines.remove(lines.size() - 1);
        }
        int first = 0;
        while (first < lines.size() && lines.get(first).isBlank()) {
            first++;
        }
        List<Doc.Block> blocks = new ArrayList<>();
        if (first >= lines.size()) {
            return new Doc(List.of(), List.of());
        }
        if (lines.size() - first <= limit) {
            blocks.add(Blocks.heading(1, HEADING));
            paragraphs(lines.subList(first, lines.size()), blocks);
            return new Doc(List.copyOf(blocks), List.of());
        }
        int start = first;
        int part = 0;
        while (start < lines.size()) {
            int end;
            if (lines.size() - start <= limit) {
                end = lines.size();
            } else {
                end = start + limit;
                for (int b = start + limit; b > start; b--) {
                    if (lines.get(b).isBlank()) {
                        end = b;
                        break;
                    }
                }
            }
            blocks.add(Blocks.heading(1, "Part " + (++part)));
            paragraphs(lines.subList(start, end), blocks);
            start = end;
            while (start < lines.size() && lines.get(start).isBlank()) {
                start++;
            }
        }
        return new Doc(List.copyOf(blocks), List.of());
    }

    /** One paragraph per run of lines between blank lines: the lines as written, and a plain form on one line. */
    private static void paragraphs(List<String> lines, List<Doc.Block> out) {
        List<String> current = new ArrayList<>();
        for (String line : lines) {
            if (line.isBlank()) {
                add(current, out);
            } else {
                current.add(line.stripTrailing());
            }
        }
        add(current, out);
    }

    private static void add(List<String> lines, List<Doc.Block> out) {
        if (lines.isEmpty()) {
            return;
        }
        out.add(Blocks.paragraph(Blocks.clean(String.join(" ", lines)), String.join("\n", lines)));
        lines.clear();
    }
}
