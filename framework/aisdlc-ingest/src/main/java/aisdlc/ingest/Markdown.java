package aisdlc.ingest;

import java.util.ArrayList;
import java.util.List;

/** Renders {@link Doc} blocks as Markdown: headings, lists, pipe tables, image links, comments as blockquotes. */
final class Markdown {

    private Markdown() {
    }

    /**
     * Renders the blocks. {@code imageRoot} replaces the image placeholder in links, for example {@code images} from
     * {@code design.md} and {@code ../images} from a chunk file. The result ends with one LF (or is empty).
     */
    static String render(List<Doc.Block> blocks, String imageRoot) {
        List<String> parts = new ArrayList<>();
        StringBuilder list = null;
        for (Doc.Block b : blocks) {
            if (b instanceof Doc.ListItem li) {
                if (list == null) {
                    list = new StringBuilder();
                } else {
                    list.append('\n');
                }
                list.append("  ".repeat(li.depth())).append(li.ordered() ? li.number() + ". " : "- ").append(li.markdown());
                if (!li.comments().isEmpty()) {
                    parts.add(list.toString());
                    list = null;
                    parts.add(comments(li.comments()));
                }
                continue;
            }
            if (list != null) {
                parts.add(list.toString());
                list = null;
            }
            if (b instanceof Doc.Heading h) {
                parts.add("#".repeat(Math.min(h.level() + 1, 6)) + " " + h.text());
            } else if (b instanceof Doc.Paragraph p) {
                parts.add(p.markdown());
            } else if (b instanceof Doc.Table t) {
                parts.add(table(t));
            }
            if (!b.comments().isEmpty()) {
                parts.add(comments(b.comments()));
            }
        }
        if (list != null) {
            parts.add(list.toString());
        }
        if (parts.isEmpty()) {
            return "";
        }
        return String.join("\n\n", parts).replace(Doc.IMAGE_ROOT, imageRoot) + "\n";
    }

    private static String comments(List<String> comments) {
        List<String> lines = new ArrayList<>();
        for (String c : comments) {
            lines.add("> Comment: " + c);
        }
        return String.join("\n>\n", lines);
    }

    private static String table(Doc.Table t) {
        List<String> lines = new ArrayList<>();
        List<List<Doc.Cell>> rows = t.rows();
        List<String> head = new ArrayList<>();
        for (Doc.Cell c : rows.get(0)) {
            head.add(c.plain().replace("|", "\\|"));
        }
        lines.add("| " + String.join(" | ", head) + " |");
        lines.add("|" + "---|".repeat(rows.get(0).size()));
        for (int i = 1; i < rows.size(); i++) {
            lines.add(row(rows.get(i)));
        }
        return String.join("\n", lines);
    }

    private static String row(List<Doc.Cell> cells) {
        List<String> texts = new ArrayList<>();
        for (Doc.Cell c : cells) {
            texts.add(c.markdown());
        }
        return "| " + String.join(" | ", texts) + " |";
    }
}
