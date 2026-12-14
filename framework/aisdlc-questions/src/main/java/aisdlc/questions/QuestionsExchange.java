package aisdlc.questions;

import aisdlc.core.TextFiles;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The Markdown that goes out to a BA or API designer (export) and the file that comes back (import). */
final class QuestionsExchange {

    /** One section of a returned file. {@code text} and {@code by} are empty strings when not filled in. */
    record Returned(String id, String text, String by, String vsAssumption) {
    }

    private static final Pattern HEADING = Pattern.compile("^###\\s+(GQ-\\d+)\\b.*$");
    private static final Pattern EXAMPLE_HEADING = Pattern.compile("(?m)^###\\s+GQ-000\\b.*$");
    private static final Pattern ANSWER = label("Answer");
    private static final Pattern BY = label("Answered by");
    private static final Pattern VS = label("(?:Versus assumption|Compared with the assumption)");

    private QuestionsExchange() {
    }

    private static Pattern label(String name) {
        return Pattern.compile("^\\s*[*_]*\\s*" + name + "\\s*:\\s*[*_]*\\s*(.*)$", Pattern.CASE_INSENSITIVE);
    }

    /**
     * The template's header (everything before its example block), with {@code <feature>} replaced, then one block
     * for each question in the example's layout.
     */
    static String render(String template, String feature, List<Question> questions) {
        String t = TextFiles.normalizeNewlines(template);
        Matcher m = EXAMPLE_HEADING.matcher(t);
        String header = m.find() ? t.substring(0, m.start()) : t;
        header = header.stripTrailing().replace("<feature>", feature);
        StringBuilder sb = new StringBuilder(header).append("\n");
        for (Question q : questions) {
            sb.append("\n### ").append(q.id).append(": ").append(QuestionsMarkdown.oneLine(q.question, 80)).append("\n");
            sb.append("Question: ").append(flat(q.question)).append("\n");
            sb.append("Why it matters: ").append(flat(q.why)).append("\n");
            sb.append("Recommended answer: ").append(flat(q.recommended)).append("\n");
            sb.append("Who should answer: ").append(q.answerer).append("\n");
            if (q.track != null) {
                sb.append("Track: ").append(q.track()).append("\n");
            }
            sb.append("Answer:\n");
            sb.append("Answered by:\n");
        }
        return sb.toString();
    }

    /** Question text on one line each, so the labels at the line starts stay clear for the reader and the parser. */
    private static String flat(String s) {
        return s.strip().replaceAll("\\s*\\n\\s*", " ");
    }

    /** Reads every {@code ### GQ-nnn} section of a returned file. The example section (GQ-000) is ignored. */
    static List<Returned> parse(String markdown) {
        List<Returned> out = new ArrayList<>();
        String[] lines = TextFiles.normalizeNewlines(markdown).split("\n", -1);
        int i = 0;
        while (i < lines.length) {
            Matcher h = HEADING.matcher(lines[i]);
            if (!h.matches()) {
                i++;
                continue;
            }
            String id = h.group(1);
            int j = i + 1;
            while (j < lines.length && !lines[j].startsWith("### ") && !lines[j].startsWith("## ")
                    && !lines[j].startsWith("# ")) {
                j++;
            }
            if (!id.equals("GQ-000")) {
                out.add(section(id, lines, i + 1, j));
            }
            i = j;
        }
        return out;
    }

    private static Returned section(String id, String[] lines, int from, int to) {
        StringBuilder answer = new StringBuilder();
        StringBuilder by = new StringBuilder();
        StringBuilder vs = new StringBuilder();
        StringBuilder target = null;
        for (int k = from; k < to; k++) {
            String line = lines[k];
            Matcher a = ANSWER.matcher(line);
            Matcher b = BY.matcher(line);
            Matcher v = VS.matcher(line);
            if (a.matches()) {
                target = answer;
                append(target, a.group(1));
            } else if (b.matches()) {
                target = by;
                append(target, b.group(1));
            } else if (v.matches()) {
                target = vs;
                append(target, v.group(1));
            } else if (line.strip().equals("---")) {
                target = null;
            } else if (isOtherLabel(line)) {
                target = null;
            } else if (target != null) {
                append(target, line);
            }
        }
        return new Returned(id, answer.toString().strip(), by.toString().strip().replaceAll("\\s+", " "),
                vsValue(vs.toString()));
    }

    private static final Pattern OTHER = Pattern.compile(
            "^\\s*[*_]*\\s*(Question|Why it matters|Recommended answer|Who should answer|Track)\\s*:.*$", Pattern.CASE_INSENSITIVE);

    private static boolean isOtherLabel(String line) {
        return OTHER.matcher(line).matches();
    }

    private static void append(StringBuilder sb, String text) {
        if (sb.length() > 0) {
            sb.append("\n");
        }
        sb.append(text);
    }

    private static String vsValue(String raw) {
        String s = raw.strip().toLowerCase().replace('_', '-').replace(' ', '-');
        if (s.startsWith("as-assumed") || s.equals("same")) {
            return Answer.AS_ASSUMED;
        }
        if (s.startsWith("different") || s.equals("differs")) {
            return Answer.DIFFERENT;
        }
        return null;
    }
}
