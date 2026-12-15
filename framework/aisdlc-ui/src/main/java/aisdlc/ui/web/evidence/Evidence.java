package aisdlc.ui.web.evidence;

import aisdlc.ui.web.live.LiveController;
import java.util.List;

/**
 * A proof as its page shows it (UI redesign plan, step 4): what it is, its facts, and its text. All of it was stored by the
 * tool or by Copilot; the page changes nothing.
 *
 * @param title    what it is, {@code Check PC-0002}
 * @param status   its result in a word, or null
 * @param tone     the status's colour: ok, bad, warn or empty
 * @param what     one sentence: what this record is
 * @param facts    when, how long, for what
 * @param note     why something is missing or cut, or null
 * @param blocks   its text
 * @param steps    a run's steps, or empty
 * @param back     the page it belongs to
 * @param backName that page's name
 */
public record Evidence(String title, String status, String tone, String what, List<Fact> facts, String note,
                       List<Block> blocks, List<LiveController.Call> steps, String back, String backName) {

    /** A label and a value; {@code code} for a command, a commit or a path. */
    public record Fact(String label, String text, boolean code) {
    }

    /** A part of the text: plain text, lines, or the lines of a change. */
    public record Block(String title, String text, List<String> lines, List<DiffLine> diff) {

        public static Block text(String title, String text) {
            return new Block(title, text, List.of(), List.of());
        }

        public static Block lines(String title, List<String> lines) {
            return new Block(title, null, List.copyOf(lines), List.of());
        }
    }

    /** One line of a change; {@code kind}: file, hunk, add, del or same. */
    public record DiffLine(String kind, String text) {

        /** The most lines of a change a page shows. */
        public static final int MAX = 4000;

        /** The lines of a {@code git diff}, at most {@value #MAX}. */
        public static List<DiffLine> of(String diff) {
            List<DiffLine> out = new java.util.ArrayList<>();
            for (String line : diff.split("\n", -1)) {
                if (out.size() >= MAX) {
                    break;
                }
                out.add(new DiffLine(kind(line), line.endsWith("\r") ? line.substring(0, line.length() - 1) : line));
            }
            return out;
        }

        /** What a page says when the change is longer than it shows; else null. */
        public static String note(String diff) {
            return diff.lines().limit(MAX + 1L).count() > MAX ? "Only the first " + MAX + " lines are shown." : null;
        }

        private static String kind(String line) {
            if (line.startsWith("diff --git") || line.startsWith("index ") || line.startsWith("--- ") || line.startsWith("+++ ")
                    || line.startsWith("new file") || line.startsWith("deleted file")) {
                return "file";
            }
            return line.startsWith("@@") ? "hunk" : line.startsWith("+") ? "add" : line.startsWith("-") ? "del" : "same";
        }
    }
}
