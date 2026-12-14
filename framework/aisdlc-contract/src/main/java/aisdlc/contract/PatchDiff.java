package aisdlc.contract;

import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;

/**
 * The plain difference (section 10.3, N-9): the patch's operations, then for each location it touches a line difference
 * of the value as YAML: removed lines marked {@code -}, added lines {@code +}, with {@value #CONTEXT} unchanged lines
 * around each change. Nothing is cut (review finding A12: DD-22 N-9 asks for the difference, so the 1b spec's 40 lines
 * a side no longer apply). The {@code ask.detail} of a {@code patch} ask shows the contract just before and just after
 * the patch ({@link #renderChange}); the audit report shows pinned against effective.
 */
public final class PatchDiff {

    /** No longer used to cut anything (review finding A12); kept for callers. */
    public static final int MAX_LINES = 40;
    /** Unchanged lines shown before and after each change. */
    public static final int CONTEXT = 3;
    /** An op's value is shown on its line up to this many characters; the difference below it shows the value whole. */
    private static final int MAX_VALUE_CHARS = 200;
    /** Above this many line pairs, the changed middle is shown as removed lines then added lines, without matching. */
    private static final long MAX_CELLS = 4_000_000L;

    private PatchDiff() {
    }

    public static String render(JsonNode pinned, JsonNode effective, DeviationPatches.Patch patch) {
        return render(pinned, effective, patch.deviation(), patch.locations(), patch.ops());
    }

    public static String render(JsonNode pinned, JsonNode effective, String label, List<String> locations, JsonNode ops) {
        return render(pinned, effective, label, locations, ops, "Pinned contract", "Effective contract");
    }

    /**
     * The patch's own change, for the {@code patch} ask: each location it touches just before it and just after it. The
     * patches before it in key order are already applied on both sides, so when two patches change one location (D-001
     * renames a required field, D-005 adds one) each shows only its own change. The audit report keeps
     * {@link #render(JsonNode, JsonNode, DeviationPatches.Patch)}, pinned against effective.
     */
    public static String renderChange(JsonNode before, JsonNode after, DeviationPatches.Patch patch) {
        return render(before, after, patch.deviation(), patch.locations(), patch.ops(), "Before this patch", "After this patch");
    }

    private static String render(JsonNode left, JsonNode right, String label, List<String> locations, JsonNode ops,
                                 String leftTitle, String rightTitle) {
        List<String> touched = new ArrayList<>();
        for (String loc : locations) {
            if (touches(loc, ops)) {
                touched.add(loc);
            }
        }
        if (touched.isEmpty()) {
            touched.addAll(locations);
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Deviation ").append(label).append(": what the patch changes in the contract\n");
        operations(sb, ops);
        for (String loc : touched) {
            JsonNode before = JsonPatch.valueAt(left, loc);
            JsonNode after = JsonPatch.valueAt(right, loc);
            sb.append('\n').append("Location ").append(loc).append('\n');
            sb.append("  ").append(leftTitle).append(": ").append(before == null ? "(absent)" : "the lines marked -").append('\n');
            sb.append("  ").append(rightTitle).append(": ").append(after == null ? "(absent)" : "the lines marked +").append('\n');
            hunks(sb, diff(lines(before), lines(after)));
        }
        return sb.toString();
    }

    /** One line for each operation, numbered from 1. */
    private static void operations(StringBuilder sb, JsonNode ops) {
        if (ops == null || !ops.isArray() || ops.isEmpty()) {
            return;
        }
        sb.append("Operations:\n");
        int n = 1;
        for (JsonNode op : ops) {
            sb.append("  ").append(n++).append(". ").append(describe(op)).append('\n');
        }
    }

    private static String describe(JsonNode op) {
        String path = op.path("path").asText("");
        String from = op.path("from").asText("");
        String value = op.has("value") ? value(op.get("value")) : "";
        return switch (op.path("op").asText("")) {
            case "add" -> "add " + path + ": " + value;
            case "remove" -> "remove " + path;
            case "replace" -> "replace " + path + " with " + value;
            case "move" -> "move " + from + " to " + path;
            case "copy" -> "copy " + from + " to " + path;
            case "test" -> "test that " + path + " is " + value;
            default -> op.toString();
        };
    }

    private static String value(JsonNode v) {
        String text = v.toString();
        return text.length() <= MAX_VALUE_CHARS ? text
                : text.substring(0, MAX_VALUE_CHARS) + "... (cut here; the difference below shows it whole)";
    }

    private static List<String> lines(JsonNode value) {
        if (value == null) {
            return List.of();
        }
        return List.of(dedent(Json.toYaml(value).stripTrailing()).split("\n"));
    }

    /** The line difference: each entry is a mark ({@code ' '}, {@code '-'} or {@code '+'}) and a line. */
    private record Line(char mark, String text) {
    }

    private static List<Line> diff(List<String> a, List<String> b) {
        int pre = 0;
        while (pre < a.size() && pre < b.size() && a.get(pre).equals(b.get(pre))) {
            pre++;
        }
        int suf = 0;
        while (suf < a.size() - pre && suf < b.size() - pre && a.get(a.size() - 1 - suf).equals(b.get(b.size() - 1 - suf))) {
            suf++;
        }
        List<String> am = a.subList(pre, a.size() - suf);
        List<String> bm = b.subList(pre, b.size() - suf);
        List<Line> out = new ArrayList<>();
        for (int i = 0; i < pre; i++) {
            out.add(new Line(' ', a.get(i)));
        }
        if ((long) am.size() * bm.size() > MAX_CELLS) {
            am.forEach(l -> out.add(new Line('-', l)));
            bm.forEach(l -> out.add(new Line('+', l)));
        } else {
            int n = am.size();
            int m = bm.size();
            int[][] common = new int[n + 1][m + 1];
            for (int i = n - 1; i >= 0; i--) {
                for (int j = m - 1; j >= 0; j--) {
                    common[i][j] = am.get(i).equals(bm.get(j)) ? common[i + 1][j + 1] + 1 : Math.max(common[i + 1][j], common[i][j + 1]);
                }
            }
            int i = 0;
            int j = 0;
            while (i < n && j < m) {
                if (am.get(i).equals(bm.get(j))) {
                    out.add(new Line(' ', am.get(i++)));
                    j++;
                } else if (common[i + 1][j] >= common[i][j + 1]) {
                    out.add(new Line('-', am.get(i++)));
                } else {
                    out.add(new Line('+', bm.get(j++)));
                }
            }
            while (i < n) {
                out.add(new Line('-', am.get(i++)));
            }
            while (j < m) {
                out.add(new Line('+', bm.get(j++)));
            }
        }
        for (int k = a.size() - suf; k < a.size(); k++) {
            out.add(new Line(' ', a.get(k)));
        }
        return out;
    }

    /** The changed lines with {@link #CONTEXT} unchanged lines around them; {@code ...} where unchanged lines are left out. */
    private static void hunks(StringBuilder sb, List<Line> d) {
        boolean[] show = new boolean[d.size()];
        boolean any = false;
        for (int i = 0; i < d.size(); i++) {
            if (d.get(i).mark() != ' ') {
                any = true;
                for (int k = Math.max(0, i - CONTEXT); k <= Math.min(d.size() - 1, i + CONTEXT); k++) {
                    show[k] = true;
                }
            }
        }
        if (!any) {
            sb.append("    (no change)\n");
            return;
        }
        boolean skipped = false;
        for (int i = 0; i < d.size(); i++) {
            if (!show[i]) {
                skipped = true;
                continue;
            }
            if (skipped) {
                sb.append("    ...\n");
                skipped = false;
            }
            sb.append("    ").append(d.get(i).mark()).append(' ').append(d.get(i).text()).append('\n');
        }
        if (skipped) {
            sb.append("    ...\n");
        }
    }

    private static boolean touches(String location, JsonNode ops) {
        if (ops == null) {
            return false;
        }
        for (JsonNode op : ops) {
            for (String p : JsonPatch.pointers(op)) {
                try {
                    if (JsonPatch.isAtOrUnder(p, location) || JsonPatch.isAtOrUnder(location, p)) {
                        return true;
                    }
                } catch (IllegalArgumentException e) {
                    // a malformed pointer touches nothing
                }
            }
        }
        return false;
    }

    /** Removes the indent the YAML writer gives a top-level list, so every value starts at the same column. */
    private static String dedent(String text) {
        int min = Integer.MAX_VALUE;
        for (String line : text.split("\n")) {
            if (!line.isBlank()) {
                int n = 0;
                while (n < line.length() && line.charAt(n) == ' ') {
                    n++;
                }
                min = Math.min(min, n);
            }
        }
        if (min == 0 || min == Integer.MAX_VALUE) {
            return text;
        }
        StringBuilder sb = new StringBuilder();
        for (String line : text.split("\n")) {
            sb.append(line.isBlank() ? line : line.substring(min)).append('\n');
        }
        return sb.toString().stripTrailing();
    }
}
