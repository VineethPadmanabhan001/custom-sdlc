package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.Feature;
import aisdlc.core.TextFiles;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The developer's comments on a review document (slice 1c, spec 9.8; DD-7, DD-20): {@code clarifications.md} and
 * {@code plan.md} only, written to {@code reviews/clarifications.md} and {@code reviews/plan.md} of the feature folder.
 * The UI writes them only through this class.
 *
 * <p>{@link #add} appends one comment on one block ({@link DocBlocks}), in this form, and the file stays free Markdown,
 * as 1b's planner reads it (O-39) and the griller reads it (O-78):
 *
 * <pre>
 * ### On P1-T2: &lt;the block's first 80 characters, on one line&gt;
 * - At: 2026-12-13T10:00:00Z
 *
 * &lt;the comment, as typed&gt;
 * </pre>
 *
 * A comment is recognised again by its two first lines. Anything else in the file (comments written by hand) is kept,
 * and {@link #review} lists it, with comments whose block is gone, as unmatched.
 */
public final class ReviewComments {

    /** The documents that take comments, by the names the review pages use. */
    public static final List<String> DOCUMENTS = List.of("clarifications.md", "plan.md");

    private static final Pattern ON = Pattern.compile("^### On (\\S+?):(?: (.*))?$");
    private static final Pattern AT = Pattern.compile("^- At: (\\S+)[ \\t]*$");

    /**
     * One comment.
     *
     * @param anchor  the block it is on; null for text written by hand that is not in the comment form
     * @param excerpt the block's excerpt when the comment was made (null for hand-written text)
     * @param at      when it was made (null for hand-written text)
     * @param text    the comment as typed (line breaks {@code \n})
     * @param line    its first line in the comments file (from 1)
     */
    public record Comment(String anchor, String excerpt, String at, String text, int line) {
    }

    /**
     * A document with its comments.
     *
     * @param document  {@code clarifications.md} or {@code plan.md}
     * @param blocks    the document's blocks (empty when it does not exist yet)
     * @param byAnchor  the comments on each block, by anchor, in file order; blocks with none are absent
     * @param unmatched comments whose block is not in the document any more, and text written by hand, in file order
     */
    public record Review(String document, List<DocBlocks.Block> blocks, Map<String, List<Comment>> byAnchor,
                         List<Comment> unmatched) {

        /** The comments on one block (empty when none). */
        public List<Comment> on(String anchor) {
            return byAnchor.getOrDefault(anchor, List.of());
        }
    }

    private final Engine engine;

    public ReviewComments(Engine engine) {
        this.engine = engine;
    }

    /**
     * The document's canonical name: {@code clarifications.md} or {@code plan.md} (the name without {@code .md} is taken
     * too). Any other name is refused (exit 2), so a name never becomes a path of its own.
     */
    public static String document(String doc) {
        String d = doc == null ? "" : doc.strip();
        String name = d.endsWith(".md") ? d : d + ".md";
        if (!DOCUMENTS.contains(name)) {
            throw AisdlcException.usage("review comments are for " + String.join(" and ", DOCUMENTS) + " only, not '" + doc
                    + "'");
        }
        return name;
    }

    /** The document itself: {@code docs/aisdlc/<feature>/<doc>}. */
    public Path documentFile(String feature, String doc) {
        String name = document(doc);
        String f = Feature.require(feature);
        return "plan.md".equals(name) ? engine.paths().planMd(f) : engine.paths().clarificationsMd(f);
    }

    /** Its comments file: {@code docs/aisdlc/<feature>/reviews/<doc>}. */
    public Path commentsFile(String feature, String doc) {
        String name = document(doc);
        String f = Feature.require(feature);
        return "plan.md".equals(name) ? engine.paths().planReviewComments(f) : engine.paths().clarificationsReviewComments(f);
    }

    /** The document's blocks now (empty when it does not exist). */
    public List<DocBlocks.Block> blocks(String feature, String doc) {
        Path file = documentFile(feature, doc);
        return Files.isRegularFile(file) ? DocBlocks.read(file) : List.of();
    }

    /**
     * Appends a comment on the block with {@code anchor} to the document's comments file (made when missing), with the
     * engine's clock for {@code At}. The text is kept as typed; only {@code \r\n} becomes {@code \n} and the line breaks
     * after the last word are dropped. Refused (exit 2) for another document, a document that does not exist, an anchor
     * that names no block of it, or an empty comment.
     *
     * @return the comment as written
     */
    public Comment add(String feature, String doc, String anchor, String text) {
        String name = document(doc);
        Path docFile = documentFile(feature, name);
        if (!Files.isRegularFile(docFile)) {
            throw AisdlcException.usage(name + " does not exist yet for feature " + feature + "; there is nothing to comment on");
        }
        String body = text == null ? "" : TextFiles.normalizeNewlines(text).replaceAll("[\\r\\n]+$", "");
        if (body.isBlank()) {
            throw AisdlcException.usage("the comment is empty");
        }
        DocBlocks.Block block = DocBlocks.find(DocBlocks.read(docFile), anchor).orElseThrow(() -> AisdlcException.usage(
                "no block '" + anchor + "' in " + name + "; the document may have changed: open the review page again"));
        Path file = commentsFile(feature, name);
        String at = engine.clock().iso();
        String entry = entry(block.anchor(), block.excerpt(), at, body);
        int[] line = new int[1];
        engine.store().locked(() -> {
            String before = Files.isRegularFile(file) ? TextFiles.read(file) : "";
            String sep = before.isEmpty() ? "" : before.endsWith("\n\n") ? "" : before.endsWith("\n") ? "\n" : "\n\n";
            String all = before + sep + entry;
            line[0] = (int) (before + sep).chars().filter(c -> c == '\n').count() + 1;
            TextFiles.write(file, all);
            return null;
        });
        return new Comment(block.anchor(), block.excerpt(), at, body, line[0]);
    }

    /** The exact text {@link #add} appends for one comment, with its final line break. */
    static String entry(String anchor, String excerpt, String at, String text) {
        return "### On " + anchor + ":" + (excerpt == null || excerpt.isEmpty() ? "" : " " + excerpt) + "\n"
                + "- At: " + at + "\n"
                + "\n"
                + text + "\n";
    }

    /** The comments in the document's comments file, in file order (empty when it has none). */
    public List<Comment> read(String feature, String doc) {
        Path file = commentsFile(feature, doc);
        return Files.isRegularFile(file) ? parse(TextFiles.read(file)) : List.of();
    }

    /**
     * Parses a comments file: each comment starts with an {@code ### On <anchor>: <excerpt>} line followed by a
     * {@code - At: <time>} line and runs to the next comment. Text before the first comment, when not blank, is one
     * hand-written comment with a null anchor.
     */
    static List<Comment> parse(String content) {
        List<String> lines = List.of(TextFiles.normalizeNewlines(content == null ? "" : content).split("\n", -1));
        List<Comment> out = new ArrayList<>();
        List<Integer> starts = new ArrayList<>();
        for (int i = 0; i + 1 < lines.size(); i++) {
            if (ON.matcher(lines.get(i)).matches() && AT.matcher(lines.get(i + 1)).matches()) {
                starts.add(i);
            }
        }
        int first = starts.isEmpty() ? lines.size() : starts.get(0);
        String hand = trimBlankLines(lines.subList(0, first));
        if (!hand.isEmpty()) {
            out.add(new Comment(null, null, null, hand, firstNonBlank(lines, 0) + 1));
        }
        for (int k = 0; k < starts.size(); k++) {
            int s = starts.get(k);
            int end = k + 1 < starts.size() ? starts.get(k + 1) : lines.size();
            Matcher on = ON.matcher(lines.get(s));
            Matcher at = AT.matcher(lines.get(s + 1));
            on.matches();
            at.matches();
            String text = trimBlankLines(lines.subList(Math.min(s + 2, end), end));
            out.add(new Comment(on.group(1), on.group(2) == null ? "" : on.group(2).strip(), at.group(1), text, s + 1));
        }
        return out;
    }

    /** The document's blocks with their comments, and the comments that match no block (spec 9.8). */
    public Review review(String feature, String doc) {
        String name = document(doc);
        List<DocBlocks.Block> blocks = blocks(feature, name);
        Map<String, List<Comment>> by = new LinkedHashMap<>();
        List<Comment> unmatched = new ArrayList<>();
        for (Comment c : read(feature, name)) {
            if (c.anchor() != null && DocBlocks.find(blocks, c.anchor()).isPresent()) {
                by.computeIfAbsent(c.anchor(), k -> new ArrayList<>()).add(c);
            } else {
                unmatched.add(c);
            }
        }
        return new Review(name, blocks, by, unmatched);
    }

    private static String trimBlankLines(List<String> lines) {
        int a = 0;
        int b = lines.size();
        while (a < b && lines.get(a).isBlank()) {
            a++;
        }
        while (b > a && lines.get(b - 1).isBlank()) {
            b--;
        }
        return String.join("\n", lines.subList(a, b));
    }

    private static int firstNonBlank(List<String> lines, int from) {
        for (int i = from; i < lines.size(); i++) {
            if (!lines.get(i).isBlank()) {
                return i;
            }
        }
        return from;
    }
}
