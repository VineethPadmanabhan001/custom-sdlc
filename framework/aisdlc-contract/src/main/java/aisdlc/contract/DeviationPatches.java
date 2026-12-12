package aisdlc.contract;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * {@code docs/aisdlc/<feature>/deviation-patches.yaml}, written by the griller (O-1). Reading is forgiving: a patch that
 * is not well formed is kept with its {@code problems}, so the review can refuse it by name instead of failing the file.
 */
public final class DeviationPatches {

    private DeviationPatches() {
    }

    /** One patch. {@code deviation} and {@code ops} may be null when the file left them out. */
    public record Patch(String deviation, List<String> locations, JsonNode ops, List<String> problems) {

        public String label() {
            return deviation == null ? "(no deviation named)" : deviation;
        }
    }

    /** Reads the file; no patches when there is none. A file that is not YAML, or has no {@code patches} list, is an error (exit 1). */
    public static List<Patch> read(Path file) {
        if (!Files.isRegularFile(file)) {
            return List.of();
        }
        JsonNode root;
        try {
            root = Json.readYamlTree(file);
        } catch (AisdlcException e) {
            throw AisdlcException.checkFailed(file.getFileName() + " cannot be read: " + e.getMessage());
        }
        return parse(root, file.getFileName().toString());
    }

    public static List<Patch> parse(JsonNode root, String name) {
        if (root == null || root.isMissingNode() || root.isNull() || (root.isObject() && root.size() == 0)) {
            return List.of();
        }
        if (!root.isObject() || !root.has("patches") || !root.get("patches").isArray()) {
            throw AisdlcException.checkFailed(name + " must have a top-level 'patches' list");
        }
        List<Patch> out = new ArrayList<>();
        for (JsonNode p : root.get("patches")) {
            List<String> problems = new ArrayList<>();
            String deviation = null;
            List<String> locations = new ArrayList<>();
            JsonNode ops = null;
            if (!p.isObject()) {
                problems.add("the entry is not a map");
            } else {
                if (p.has("deviation") && p.get("deviation").isTextual()) {
                    deviation = p.get("deviation").asText().strip();
                } else {
                    problems.add("no 'deviation'");
                }
                JsonNode locs = p.get("locations");
                if (locs == null || !locs.isArray() || locs.isEmpty()) {
                    problems.add("no 'locations'");
                } else {
                    for (JsonNode l : locs) {
                        if (!l.isTextual() || !l.asText().startsWith("/")) {
                            problems.add("the location " + l + " is not a JSON pointer");
                        } else {
                            locations.add(l.asText());
                        }
                    }
                }
                ops = p.get("ops");
                if (ops == null || !ops.isArray() || ops.isEmpty()) {
                    problems.add("no 'ops'");
                    ops = null;
                } else {
                    problems.addAll(JsonPatch.shapeProblems(ops));
                }
            }
            out.add(new Patch(deviation, List.copyOf(locations), ops, problems));
        }
        return out;
    }
}
