package aisdlc.probe;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What a run found, and the three ways it is shown: {@code results.json} (section 6.10), {@code results.md}, and the
 * lines on the console. All three are made from the same redacted text, so the console and the files say the same.
 *
 * @param at             when the run started
 * @param version        the aisdlc version
 * @param checks         one entry per probe, in order
 * @param settingsFile   the probe layer file, as a placeholder path
 * @param written        the settings written to it in this run
 * @param withheld       settings that were picked but not written, with the reason
 * @param left           probe keys no check settled in this run, each with the reason
 * @param notes          lines about work done after the probes (the plugin render)
 * @param modelCallsNote the line about model calls: skipped, or the cost that was printed
 */
public record ProbeReport(String at, String version, List<CheckResult> checks, String settingsFile, Map<String, String> written,
                          Map<String, String> withheld, Map<String, String> left, List<String> notes, String modelCallsNote) {

    /** The JSON of section 6.10, plus {@code steps} on a check that has them and {@code withheld} where there are some. */
    public Map<String, Object> toJson() {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("schema", 1);
        root.put("at", at);
        root.put("version", version);
        List<Map<String, Object>> list = new ArrayList<>();
        for (CheckResult c : checks) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.id());
            m.put("title", c.title());
            m.put("mode", c.mode().word());
            m.put("status", c.status().word());
            m.put("evidence", c.evidence());
            m.put("settings", c.settings());
            if (!c.withheld().isEmpty()) {
                m.put("withheld", c.withheld());
            }
            if (!c.steps().isEmpty()) {
                m.put("steps", c.steps());
            }
            list.add(m);
        }
        root.put("checks", list);
        Map<String, Object> w = new LinkedHashMap<>();
        w.put("file", settingsFile);
        w.put("settings", written);
        if (!withheld.isEmpty()) {
            w.put("withheld", withheld);
        }
        if (!left.isEmpty()) {
            w.put("notSettled", left);
        }
        if (!notes.isEmpty()) {
            w.put("notes", notes);
        }
        root.put("written", w);
        return root;
    }

    public int count(Status s) {
        return (int) checks.stream().filter(c -> c.status() == s).count();
    }

    public boolean failed() {
        return count(Status.FAIL) > 0;
    }

    /** One line for the totals. */
    public String totals() {
        return count(Status.PASS) + " passed, " + count(Status.FAIL) + " failed, " + count(Status.SKIPPED) + " skipped, "
                + count(Status.MANUAL) + " manual, " + count(Status.INFO) + " info";
    }

    // ---- text ----

    /** The console lines (without the run folder line, which the runner adds from the real path). */
    public String console() {
        StringBuilder b = new StringBuilder();
        b.append("aisdlc doctor --probe  ").append(at).append("  (aisdlc ").append(version).append(")\n");
        b.append(modelCallsNote).append("\n\n");
        for (CheckResult c : checks) {
            b.append(line(c));
        }
        b.append('\n').append(summary());
        return b.toString();
    }

    /** One check as it prints: the status, number, title and mode, then the evidence and the steps, indented. */
    public static String line(CheckResult c) {
        StringBuilder b = new StringBuilder();
        b.append(String.format("%-7s %2s  %s  [%s]%n", c.status().name(), c.id(), c.title(), c.mode().word()));
        for (String l : wrap(c.evidence(), 96)) {
            b.append("           ").append(l).append('\n');
        }
        if (!c.settings().isEmpty()) {
            c.settings().forEach((k, v) -> b.append("           sets ").append(k).append(": ").append(v).append('\n'));
        }
        c.withheld().forEach((k, v) -> b.append("           not written: ").append(k).append(": ").append(v).append('\n'));
        int n = 1;
        for (String s : c.steps()) {
            List<String> w = wrap(s, 92);
            b.append("           ").append(n++).append(". ").append(w.get(0)).append('\n');
            for (int i = 1; i < w.size(); i++) {
                b.append("              ").append(w.get(i)).append('\n');
            }
        }
        return b.toString();
    }

    /** The summary: totals, what was written, what is still open and why, what was not checked. */
    public String summary() {
        StringBuilder b = new StringBuilder();
        b.append("Summary: ").append(totals()).append('\n');
        if (written.isEmpty()) {
            b.append("Settings written: none").append(withheldNote()).append('\n');
        } else {
            b.append("Settings written to ").append(settingsFile).append(":\n");
            written.forEach((k, v) -> b.append("  ").append(k).append(": ").append(v).append('\n'));
        }
        withheld.forEach((k, v) -> b.append("Not written: ").append(k).append(" (").append(v).append(")\n"));
        if (!left.isEmpty()) {
            b.append("Settings no check settled in this run (the platform's value stays):\n");
            left.forEach((k, v) -> b.append("  ").append(k).append(": ").append(v).append('\n'));
        }
        List<String> notChecked = new ArrayList<>();
        for (CheckResult c : checks) {
            if (c.status() == Status.SKIPPED || c.status() == Status.MANUAL) {
                notChecked.add(c.id() + " (" + c.status().word() + ")");
            }
        }
        if (!notChecked.isEmpty()) {
            b.append("Not checked by this run: ").append(String.join(", ", notChecked)).append(". Their reasons and steps are above.\n");
        }
        notes.forEach(n -> b.append(n).append('\n'));
        return b.toString();
    }

    private String withheldNote() {
        return withheld.isEmpty() ? "" : " (some were picked but not written, see below)";
    }

    /** {@code results.md}. */
    public String markdown() {
        StringBuilder b = new StringBuilder();
        b.append("# aisdlc doctor --probe\n\n");
        b.append("Run ").append(at).append(", aisdlc ").append(version).append(". ").append(modelCallsNote).append("\n\n");
        b.append("| # | Check | Mode | Status | Evidence |\n|---|---|---|---|---|\n");
        for (CheckResult c : checks) {
            b.append("| ").append(c.id()).append(" | ").append(cell(c.title())).append(" | ").append(c.mode().word()).append(" | ")
                    .append(c.status().word()).append(" | ").append(cell(c.evidence()))
                    .append(c.settings().isEmpty() ? "" : " Sets " + cell(c.settings().toString()) + ".").append(" |\n");
        }
        for (CheckResult c : checks) {
            if (!c.steps().isEmpty()) {
                b.append("\n## Check ").append(c.id()).append(": ").append(c.title()).append("\n\n");
                int n = 1;
                for (String s : c.steps()) {
                    b.append(n++).append(". ").append(s).append('\n');
                }
            }
        }
        b.append("\n## Summary\n\n```text\n").append(summary()).append("```\n");
        return b.toString();
    }

    private static String cell(String s) {
        return s.replace("|", "\\|").replace("\n", " ");
    }

    static List<String> wrap(String text, int width) {
        List<String> lines = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String word : text.replace("\n", " ").split(" +")) {
            if (cur.length() > 0 && cur.length() + 1 + word.length() > width) {
                lines.add(cur.toString());
                cur.setLength(0);
            }
            if (cur.length() > 0) {
                cur.append(' ');
            }
            cur.append(word);
        }
        if (cur.length() > 0 || lines.isEmpty()) {
            lines.add(cur.toString());
        }
        return lines;
    }
}
