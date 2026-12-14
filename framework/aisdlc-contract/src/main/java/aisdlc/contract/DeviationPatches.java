package aisdlc.contract;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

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

    private static final Set<String> METHODS = Set.of("get", "put", "post", "delete", "options", "head", "patch", "trace");

    /**
     * Review finding A12 (N-9): the locations of a patch that are too broad, one message each; empty when all are fine.
     * A location that exists in the pinned contract may not be above an operation, nor above a schema property (outside
     * an operation). Such a location is allowed only for reading it ({@code test}, the {@code from} of a {@code copy}) or
     * for moving it whole to a new name beside it (a path or a component renamed). A location the pinned contract does not
     * have is fine: the patch can only add there.
     */
    public static List<String> tooBroadLocations(JsonNode pinned, List<String> locations, JsonNode ops) {
        List<String> out = new ArrayList<>();
        for (String loc : locations) {
            List<String> t;
            try {
                t = JsonPatch.tokens(loc);
            } catch (IllegalArgumentException e) {
                continue;
            }
            JsonNode node = JsonPatch.valueAt(pinned, loc);
            if (node == null) {
                continue;
            }
            String above = isOperationOrUnder(t) ? null : hasOperations(t, node) ? "operations"
                    : !isPropertyOrUnder(t) && hasProperties(node) ? "schema properties" : null;
            if (above == null || onlyReadOrRenamed(loc, t, ops)) {
                continue;
            }
            out.add("the location " + loc + " is above " + above + ", so the patch could change much more than its "
                    + "deviation. Name the place the change is in: " + (above.equals("operations")
                    ? "an operation, such as /paths/<path>/get, or a place inside it."
                    : "a property, such as " + loc + "/properties/<name>, or a keyword, such as " + loc + "/required."));
        }
        return out;
    }

    private static boolean isPathsLike(String token) {
        return token.equals("paths") || token.equals("webhooks");
    }

    private static boolean isOperationOrUnder(List<String> t) {
        return t.size() >= 3 && isPathsLike(t.get(0)) && METHODS.contains(t.get(2));
    }

    private static boolean isPropertyOrUnder(List<String> t) {
        for (int i = 0; i + 1 < t.size(); i++) {
            if (t.get(i).equals("properties")) {
                return true;
            }
        }
        return false;
    }

    /** True when an operation lies below the location: the document, {@code /paths}, or one path item. */
    private static boolean hasOperations(List<String> t, JsonNode node) {
        if (t.isEmpty()) {
            return hasOperations(List.of("paths"), node.path("paths")) || hasOperations(List.of("webhooks"), node.path("webhooks"));
        }
        if (!isPathsLike(t.get(0)) || t.size() > 2 || !node.isObject()) {
            return false;
        }
        if (t.size() == 2) {
            for (String m : METHODS) {
                if (node.has(m)) {
                    return true;
                }
            }
            return false;
        }
        for (JsonNode item : node) {
            if (hasOperations(List.of(t.get(0), "item"), item)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasProperties(JsonNode node) {
        if (node.isObject() && node.path("properties").isObject() && node.get("properties").size() > 0) {
            return true;
        }
        if (node.isContainerNode()) {
            for (JsonNode child : node) {
                if (hasProperties(child)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** True when every op that reaches the location only reads it, or moves it whole to a new name beside it. */
    private static boolean onlyReadOrRenamed(String loc, List<String> t, JsonNode ops) {
        if (ops == null) {
            return true;
        }
        for (JsonNode op : ops) {
            String name = op.path("op").asText("");
            for (String key : List.of("path", "from")) {
                if (!op.path(key).isTextual()) {
                    continue;
                }
                String p = op.get(key).asText();
                boolean reaches;
                try {
                    reaches = JsonPatch.isAtOrUnder(p, loc);
                } catch (IllegalArgumentException e) {
                    reaches = false;
                }
                if (!reaches || name.equals("test") || key.equals("from") && name.equals("copy")) {
                    continue;
                }
                if (key.equals("from") && name.equals("move") && JsonPatch.tokens(p).equals(t) && renamable(t)
                        && isNewNameBeside(t, op.path("path").asText(""))) {
                    continue;
                }
                return false;
            }
        }
        return true;
    }

    /** A path item ({@code /paths/<path>}) or a component ({@code /components/<kind>/<name>}). */
    private static boolean renamable(List<String> t) {
        return t.size() == 2 && isPathsLike(t.get(0)) || t.size() == 3 && t.get(0).equals("components");
    }

    private static boolean isNewNameBeside(List<String> t, String target) {
        List<String> to;
        try {
            to = JsonPatch.tokens(target);
        } catch (IllegalArgumentException e) {
            return false;
        }
        return to.size() == t.size() && to.subList(0, t.size() - 1).equals(t.subList(0, t.size() - 1))
                && !to.get(t.size() - 1).equals(t.get(t.size() - 1));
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
