package aisdlc.lint;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Plain, controlled English for the instructions we give the models (A-29): agent files, skills, references, brief
 * templates and instruction files. It scores the share of sentences that pass every rule; {@code lint-kit} and
 * {@code lint-writing} need at least {@link #DEFAULT_MIN_SCORE} percent.
 *
 * <p>The rules follow the published writing principles of ASD-STE100 (Simplified Technical English), written by us. The
 * STE dictionary of approved words is ASD's copyrighted work and is not used; the list of words to avoid is our own.
 * <ul>
 *   <li>{@code long-instruction}: an instruction (a sentence that starts with a verb, or whose main clause does after
 *       "If ...,") has at most {@value #MAX_INSTRUCTION_WORDS} words;</li>
 *   <li>{@code long-sentence}: any other sentence has at most {@value #MAX_DESCRIPTIVE_WORDS} words;</li>
 *   <li>{@code passive}: an instruction is in the active voice;</li>
 *   <li>{@code two-instructions}: an instruction gives one action ("Read the brief and run the tests" gives two);</li>
 *   <li>{@code long-paragraph}: a paragraph has at most {@value #MAX_PARAGRAPH_SENTENCES} sentences; the ones after
 *       that fail;</li>
 *   <li>{@code avoid-word}: no word or phrase from {@link #AVOID} (each has a plainer form).</li>
 * </ul>
 *
 * <p>What is read: Markdown prose. Front matter, fenced code, HTML comments, tables, headings and rules are skipped.
 * Inline code, a link's target, a URL, an {@code <angle>} or a {@code {{placeholder}}} counts as one word. Each list item
 * is a paragraph.
 */
public final class WritingCheck {

    public static final double DEFAULT_MIN_SCORE = 80.0;
    public static final int MAX_INSTRUCTION_WORDS = 20;
    public static final int MAX_DESCRIPTIVE_WORDS = 25;
    public static final int MAX_PARAGRAPH_SENTENCES = 6;

    public static final String LONG_INSTRUCTION = "long-instruction";
    public static final String LONG_SENTENCE = "long-sentence";
    public static final String PASSIVE = "passive";
    public static final String TWO_INSTRUCTIONS = "two-instructions";
    public static final String LONG_PARAGRAPH = "long-paragraph";
    public static final String AVOID_WORD = "avoid-word";

    /** Words that start an instruction. A noun that is also a verb ("test", "plan") counts: the stricter limit applies. */
    static final Set<String> VERBS = Set.of("accept", "add", "answer", "apply", "ask", "attach", "avoid", "begin", "build",
            "call", "carry", "change", "check", "choose", "cite", "close", "commit", "compare", "confirm", "consider", "continue",
            "copy", "create", "decide", "delete", "describe", "do", "don't", "edit", "end", "ensure", "explain", "export", "find",
            "finish", "fix", "flag", "follow", "give", "go", "group", "include", "keep", "leave", "let", "list", "load", "look",
            "make", "map", "mark", "match", "merge", "move", "name", "never", "note", "open", "pass", "pick", "prefer", "print",
            "prove", "push", "put", "quote", "raise", "read", "record", "refuse", "reject", "remove", "repeat", "reply", "report",
            "resume", "return", "review", "run", "save", "say", "search", "send", "set", "show", "skip", "sort", "split", "start",
            "state", "stop", "switch", "take", "tell", "test", "think", "tick", "trace", "treat", "try", "update", "use", "verify",
            "wait", "walk", "work", "write", "always", "only");

    /** Conditions before an instruction's main clause: "If the test fails, run it again." */
    private static final Set<String> CONDITIONS = Set.of("if", "when", "before", "after", "unless", "once", "while", "where",
            "for", "in", "with", "on", "at", "until");

    /** Our own list: each has a plainer form. Whole words or phrases, matched without case. */
    static final List<String> AVOID = List.of("utilize", "utilise", "utilization", "leverage", "facilitate", "in order to",
            "prior to", "subsequently", "commence", "terminate", "approximately", "numerous", "in the event that",
            "with respect to", "due to the fact that", "at this point in time", "ascertain", "endeavour", "endeavor",
            "aforementioned", "henceforth", "herein", "therein", "wherein", "hereby", "whilst", "in terms of", "a number of");

    private static final Pattern AVOID_PATTERN;

    static {
        List<String> parts = new ArrayList<>();
        for (String a : AVOID) {
            parts.add(Pattern.quote(a).replace(" ", "\\E\\s+\\Q"));
        }
        AVOID_PATTERN = Pattern.compile("(?i)\\b(" + String.join("|", parts) + ")\\b");
    }

    private static final Pattern PASSIVE_PATTERN = Pattern.compile("(?i)\\b(am|is|are|was|were|be|been|being)\\b(\\s+not)?"
            + "(\\s+\\w+ly)?\\s+(\\w{2,}ed|built|bought|brought|caught|chosen|done|drawn|driven|found|given|held|hidden|kept|known"
            + "|left|lost|made|meant|paid|proven|put|read|run|said|seen|sent|set|shown|sold|spent|split|spoken|taken|taught|told"
            + "|thought|thrown|understood|won|written)\\b");

    private static final Pattern TWO_ACTIONS;

    static {
        List<String> verbs = new ArrayList<>(VERBS);
        verbs.removeAll(Set.of("always", "only", "never", "don't"));
        TWO_ACTIONS = Pattern.compile("(?i)(,\\s*then\\s|;\\s*then\\s|\\band then\\s|\\band (" + String.join("|", verbs)
                + ") (the|a|an|it|them|each|every|all|its|their|this|that|CODE)\\b)");
    }

    private static final Pattern FENCE = Pattern.compile("^\\s*(```|~~~)");
    private static final Pattern LIST_ITEM = Pattern.compile("^\\s*([-*+]|\\d+[.)])\\s+");
    private static final Pattern INLINE_CODE = Pattern.compile("`[^`]*`");
    private static final Pattern LINK = Pattern.compile("!?\\[([^\\]]*)\\]\\([^)]*\\)");
    private static final Pattern URL = Pattern.compile("https?://\\S+");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{[^}]*\\}\\}|\\$\\{[^}]*\\}|<[^<>\\s][^<>]*>");
    private static final Pattern EMPHASIS = Pattern.compile("\\*\\*|__|\\*");
    private static final Pattern SPLIT = Pattern.compile("(?<=[.!?])[\"')\\]]*\\s+(?=[A-Z0-9\"'(\\[])");
    private static final List<String> ABBREVIATIONS = List.of("e.g.", "i.e.", "etc.", "vs.", "approx.", "No.", "Mr.", "Dr.",
            "cf.");

    /** One sentence that fails, with every rule it breaks. */
    public record Finding(int line, List<String> codes, int words, String text) {
    }

    /** The score of one text. */
    public record Score(int sentences, int passing, List<Finding> findings) {

        /** Percent of sentences that pass; 100 for a text with no sentence. */
        public double percent() {
            return sentences == 0 ? 100.0 : Math.floor(passing * 1000.0 / sentences) / 10.0;
        }

        public boolean meets(double min) {
            return percent() >= min;
        }
    }

    private WritingCheck() {
    }

    /** Scores a Markdown text. */
    public static Score score(String markdown) {
        List<Paragraph> paragraphs = paragraphs(markdown);
        int sentences = 0;
        int passing = 0;
        List<Finding> findings = new ArrayList<>();
        for (Paragraph p : paragraphs) {
            List<String> list = sentences(p.text);
            for (int i = 0; i < list.size(); i++) {
                String s = list.get(i);
                int words = words(s);
                if (words == 0) {
                    continue;
                }
                sentences++;
                List<String> codes = new ArrayList<>();
                boolean instruction = isInstruction(s);
                if (instruction && words > MAX_INSTRUCTION_WORDS) {
                    codes.add(LONG_INSTRUCTION);
                } else if (!instruction && words > MAX_DESCRIPTIVE_WORDS) {
                    codes.add(LONG_SENTENCE);
                }
                if (instruction && PASSIVE_PATTERN.matcher(mainClause(s)).find()) {
                    codes.add(PASSIVE);
                }
                if (instruction && TWO_ACTIONS.matcher(s).find()) {
                    codes.add(TWO_INSTRUCTIONS);
                }
                if (i >= MAX_PARAGRAPH_SENTENCES) {
                    codes.add(LONG_PARAGRAPH);
                }
                Matcher avoid = AVOID_PATTERN.matcher(s);
                if (avoid.find()) {
                    codes.add(AVOID_WORD + " (" + avoid.group(1).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ") + ")");
                }
                if (codes.isEmpty()) {
                    passing++;
                } else {
                    findings.add(new Finding(p.line, List.copyOf(codes), words, excerpt(s)));
                }
            }
        }
        return new Score(sentences, passing, List.copyOf(findings));
    }

    // ---- reading the Markdown ----

    private record Paragraph(int line, String text) {
    }

    private static List<Paragraph> paragraphs(String markdown) {
        String[] lines = markdown.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        List<Paragraph> out = new ArrayList<>();
        StringBuilder current = null;
        int start = 0;
        boolean fence = false;
        boolean comment = false;
        int i = 0;
        if (lines.length > 0 && lines[0].strip().equals("---")) {
            for (i = 1; i < lines.length; i++) {
                if (lines[i].strip().equals("---")) {
                    i++;
                    break;
                }
            }
        }
        for (; i < lines.length; i++) {
            String line = lines[i];
            String t = line.strip();
            if (FENCE.matcher(line).find()) {
                fence = !fence;
                current = flush(out, current, start);
                continue;
            }
            if (fence) {
                continue;
            }
            if (comment || t.startsWith("<!--")) {
                comment = !t.contains("-->");
                current = flush(out, current, start);
                continue;
            }
            if (t.isEmpty() || t.startsWith("#") || t.startsWith("|") || t.matches("[-*_=]{3,}") || t.startsWith(">")
                    && t.length() == 1) {
                current = flush(out, current, start);
                continue;
            }
            Matcher item = LIST_ITEM.matcher(line);
            if (item.find()) {
                current = flush(out, current, start);
                current = new StringBuilder(line.substring(item.end()));
                start = i + 1;
                continue;
            }
            String body = t.startsWith(">") ? t.substring(1).strip() : t;
            if (current == null) {
                current = new StringBuilder(body);
                start = i + 1;
            } else {
                current.append(' ').append(body);
            }
        }
        flush(out, current, start);
        return out;
    }

    private static StringBuilder flush(List<Paragraph> out, StringBuilder current, int start) {
        if (current != null && !current.toString().isBlank()) {
            out.add(new Paragraph(start, current.toString()));
        }
        return null;
    }

    /** The paragraph's sentences, with code, links and placeholders reduced to one word each. */
    static List<String> sentences(String paragraph) {
        String s = INLINE_CODE.matcher(paragraph).replaceAll("CODE");
        s = LINK.matcher(s).replaceAll("$1");
        s = URL.matcher(s).replaceAll("URL");
        s = PLACEHOLDER.matcher(s).replaceAll("X");
        s = EMPHASIS.matcher(s).replaceAll("");
        for (int k = 0; k < ABBREVIATIONS.size(); k++) {
            s = s.replace(ABBREVIATIONS.get(k), "ABBR" + k + "\u0001");
        }
        s = s.replaceAll("\\s+", " ").strip();
        List<String> out = new ArrayList<>();
        for (String part : SPLIT.split(s)) {
            String p = part;
            for (int k = 0; k < ABBREVIATIONS.size(); k++) {
                p = p.replace("ABBR" + k + "\u0001", ABBREVIATIONS.get(k));
            }
            if (!p.isBlank()) {
                out.add(p.strip());
            }
        }
        return out;
    }

    static int words(String sentence) {
        int n = 0;
        for (String w : sentence.split("\\s+")) {
            if (w.codePoints().anyMatch(Character::isLetterOrDigit)) {
                n++;
            }
        }
        return n;
    }

    /** A sentence that starts with a verb, or whose main clause does after a condition ("If ..., run ..."). */
    static boolean isInstruction(String sentence) {
        String[] w = sentence.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9',\\s-]", " ").strip().split("\\s+");
        if (w.length == 0) {
            return false;
        }
        String first = w[0].replace(",", "");
        if (VERBS.contains(first) || first.equals("do") && w.length > 1 && w[1].equals("not")) {
            return true;
        }
        if (CONDITIONS.contains(first)) {
            int comma = sentence.indexOf(',');
            if (comma > 0 && comma < sentence.length() - 1) {
                String[] rest = sentence.substring(comma + 1).toLowerCase(Locale.ROOT).strip().split("\\s+");
                return rest.length > 0 && VERBS.contains(rest[0].replaceAll("[^a-z']", ""));
            }
        }
        return false;
    }

    private static final Pattern SUBORDINATE = Pattern.compile("(?i)\\s(what|that|which|who|whom|whose|when|if|where|as|until"
            + "|because|unless|while|before|after|once)\\s");

    /**
     * An instruction's main clause: after the condition ("If ..., <main>"), and up to the first subordinate clause. The
     * passive rule is about the instruction's own verb, not about "what was asked".
     */
    static String mainClause(String sentence) {
        String s = sentence;
        String[] w = s.strip().split("\\s+", 2);
        if (w.length > 1 && CONDITIONS.contains(w[0].toLowerCase(Locale.ROOT).replace(",", ""))) {
            int comma = s.indexOf(',');
            if (comma > 0) {
                s = s.substring(comma + 1);
            }
        }
        Matcher m = SUBORDINATE.matcher(s);
        return m.find() ? s.substring(0, m.start()) : s;
    }

    private static String excerpt(String s) {
        return s.length() <= 100 ? s : s.substring(0, 97) + "...";
    }
}
