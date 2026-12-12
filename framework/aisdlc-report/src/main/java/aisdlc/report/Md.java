package aisdlc.report;

import java.util.ArrayList;
import java.util.List;

/** Small helpers that write Markdown: tables and bullet lists with the text escaped. */
final class Md {

    static final String NONE = "None.";

    private Md() {
    }

    /** One table cell: no line breaks, no raw pipes. Null and blank give a dash. */
    static String cell(Object value) {
        if (value == null) {
            return "-";
        }
        String s = String.valueOf(value).replace("\r", "").replace("\n", " ").replace("|", "\\|").strip();
        return s.isEmpty() ? "-" : s;
    }

    /** A table, or {@code None.} when there is no row. */
    static String table(List<String> headers, List<List<String>> rows) {
        if (rows.isEmpty()) {
            return NONE;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("| ").append(String.join(" | ", headers)).append(" |\n");
        List<String> sep = new ArrayList<>();
        for (int i = 0; i < headers.size(); i++) {
            sep.add("---");
        }
        sb.append("|").append(String.join("|", sep.stream().map(s -> " " + s + " ").toList())).append("|\n");
        for (List<String> row : rows) {
            List<String> cells = new ArrayList<>();
            for (String c : row) {
                cells.add(cell(c));
            }
            sb.append("| ").append(String.join(" | ", cells)).append(" |\n");
        }
        return sb.toString().stripTrailing();
    }

    /** Bullet lines, or {@code None.} when there are none. */
    static String bullets(List<String> lines) {
        if (lines.isEmpty()) {
            return NONE;
        }
        StringBuilder sb = new StringBuilder();
        for (String l : lines) {
            sb.append("- ").append(l.replace("\r", "").replace("\n", " ").strip()).append('\n');
        }
        return sb.toString().stripTrailing();
    }

    /** A sub-heading and its body, for sections that hold several parts. */
    static String part(String heading, String body) {
        return "### " + heading + "\n\n" + body;
    }

    static String join(List<String> parts) {
        return String.join("\n\n", parts);
    }

    static List<String> row(Object... values) {
        List<String> out = new ArrayList<>();
        for (Object v : values) {
            out.add(v == null ? null : String.valueOf(v));
        }
        return out;
    }

    /** At most 10 characters of a commit ID. */
    static String shortSha(String sha) {
        if (sha == null || sha.isBlank()) {
            return null;
        }
        return sha.length() > 10 ? sha.substring(0, 10) : sha;
    }

    static String list(List<String> values) {
        return values == null || values.isEmpty() ? null : String.join(", ", values);
    }

    /** Collapses runs of blank lines, strips the ends and ends with one line break. */
    static String tidy(String text) {
        String t = text.replace("\r\n", "\n").replaceAll("[ \\t]+\\n", "\n").replaceAll("\\n{3,}", "\n\n").strip();
        return t + "\n";
    }
}
