package aisdlc.contract;

import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;

/**
 * The plain difference (section 10.3, N-9): for each location a patch touches, one value as YAML (or {@code (absent)}),
 * then the other, at most {@value #MAX_LINES} lines each. The {@code ask.detail} of a {@code patch} ask shows the
 * contract just before and just after the patch ({@link #renderChange}); the audit report shows pinned against effective.
 */
public final class PatchDiff {

    public static final int MAX_LINES = 40;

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
        for (String loc : touched) {
            sb.append('\n').append("Location ").append(loc).append('\n');
            section(sb, leftTitle, JsonPatch.valueAt(left, loc));
            section(sb, rightTitle, JsonPatch.valueAt(right, loc));
        }
        return sb.toString();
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

    private static void section(StringBuilder sb, String title, JsonNode value) {
        sb.append("  ").append(title).append(":\n");
        if (value == null) {
            sb.append("    (absent)\n");
            return;
        }
        String yaml = Json.toYaml(value);
        List<String> lines = new ArrayList<>(List.of(dedent(yaml.stripTrailing()).split("\n")));
        if (lines.size() > MAX_LINES) {
            int cut = lines.size() - (MAX_LINES - 1);
            lines = new ArrayList<>(lines.subList(0, MAX_LINES - 1));
            lines.add("... (" + cut + " more lines)");
        }
        for (String l : lines) {
            sb.append("    ").append(l).append('\n');
        }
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
