package aisdlc.contract;

import aisdlc.core.AisdlcException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * RFC 6902 JSON Patch on Jackson trees (section 10.1): {@code add}, {@code remove}, {@code replace}, {@code move},
 * {@code copy} and {@code test}; the array index {@code -}; the pointer escapes {@code ~0} and {@code ~1}. Our own code,
 * no library. The input tree is never changed: {@link #apply} works on a copy. Every error names the patch and the
 * op's index (counted from 0).
 */
public final class JsonPatch {

    public static final Set<String> OPS = Set.of("add", "remove", "replace", "move", "copy", "test");

    private JsonPatch() {
    }

    /** A patch that cannot be applied or is not well formed. Exit 1 (a failed check). */
    public static final class PatchException extends AisdlcException {
        private final String patch;
        private final int index;

        PatchException(String patch, int index, String message) {
            super(CHECK_FAILED, "patch " + patch + (index >= 0 ? ", op " + index : "") + ": " + message);
            this.patch = patch;
            this.index = index;
        }

        public String patch() {
            return patch;
        }

        /** The op's index, counted from 0; -1 when the whole patch is meant. */
        public int index() {
            return index;
        }
    }

    /** Applies the ops (a JSON array) to a copy of {@code doc}. {@code patchName} is only used in error messages. */
    public static JsonNode apply(JsonNode doc, JsonNode ops, String patchName) {
        if (ops == null || !ops.isArray()) {
            throw new PatchException(patchName, -1, "the ops are not a list");
        }
        JsonNode current = doc.deepCopy();
        int i = 0;
        for (JsonNode op : ops) {
            try {
                current = applyOne(current, op);
            } catch (PatchException e) {
                throw e;
            } catch (IllegalArgumentException e) {
                throw new PatchException(patchName, i, e.getMessage() + " (" + describe(op) + ")");
            }
            i++;
        }
        return current;
    }

    /** Problems with the shape of the ops, without applying them; empty when well formed. */
    public static List<String> shapeProblems(JsonNode ops) {
        List<String> problems = new ArrayList<>();
        if (ops == null || !ops.isArray()) {
            problems.add("the ops are not a list");
            return problems;
        }
        int i = 0;
        for (JsonNode op : ops) {
            String p = shapeProblem(op);
            if (p != null) {
                problems.add("op " + i + ": " + p);
            }
            i++;
        }
        return problems;
    }

    /** The pointers an op reads or writes: its {@code path}, and its {@code from} when it has one. */
    public static List<String> pointers(JsonNode op) {
        List<String> out = new ArrayList<>();
        if (op != null && op.isObject()) {
            for (String key : List.of("path", "from")) {
                if (op.has(key) && op.get(key).isTextual()) {
                    out.add(op.get(key).asText());
                }
            }
        }
        return out;
    }

    /** True when {@code pointer} is {@code location} or lies below it (compared by whole tokens, not by text). */
    public static boolean isAtOrUnder(String pointer, String location) {
        List<String> p = tokens(pointer);
        List<String> l = tokens(location);
        return p.size() >= l.size() && p.subList(0, l.size()).equals(l);
    }

    /** The unescaped tokens of a JSON pointer; the empty pointer has none. */
    public static List<String> tokens(String pointer) {
        if (pointer == null) {
            throw new IllegalArgumentException("a pointer is missing");
        }
        if (pointer.isEmpty()) {
            return List.of();
        }
        if (pointer.charAt(0) != '/') {
            throw new IllegalArgumentException("the pointer '" + pointer + "' does not start with '/'");
        }
        List<String> out = new ArrayList<>();
        for (String raw : pointer.substring(1).split("/", -1)) {
            out.add(unescape(raw, pointer));
        }
        return out;
    }

    private static String unescape(String raw, String pointer) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c != '~') {
                sb.append(c);
                continue;
            }
            char next = i + 1 < raw.length() ? raw.charAt(i + 1) : ' ';
            if (next == '0') {
                sb.append('~');
            } else if (next == '1') {
                sb.append('/');
            } else {
                throw new IllegalArgumentException("the pointer '" + pointer + "' has '~' not followed by 0 or 1");
            }
            i++;
        }
        return sb.toString();
    }

    /** The value at the pointer, or null when there is none. */
    public static JsonNode valueAt(JsonNode doc, String pointer) {
        try {
            JsonNode n = doc;
            for (String t : tokens(pointer)) {
                if (n.isObject()) {
                    n = n.get(t);
                } else if (n.isArray() && isIndex(t) && Integer.parseInt(t) < n.size()) {
                    n = n.get(Integer.parseInt(t));
                } else {
                    return null;
                }
                if (n == null) {
                    return null;
                }
            }
            return n;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Equality as RFC 6902 {@code test} defines it: numbers by value, objects without regard to key order. */
    public static boolean same(JsonNode a, JsonNode b) {
        if (a == null || b == null) {
            return a == b;
        }
        if (a.isNumber() && b.isNumber()) {
            return a.decimalValue().compareTo(b.decimalValue()) == 0;
        }
        if (a.isObject() && b.isObject()) {
            if (a.size() != b.size()) {
                return false;
            }
            Iterator<Map.Entry<String, JsonNode>> it = a.properties().iterator();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                if (!b.has(e.getKey()) || !same(e.getValue(), b.get(e.getKey()))) {
                    return false;
                }
            }
            return true;
        }
        if (a.isArray() && b.isArray()) {
            if (a.size() != b.size()) {
                return false;
            }
            for (int i = 0; i < a.size(); i++) {
                if (!same(a.get(i), b.get(i))) {
                    return false;
                }
            }
            return true;
        }
        return a.equals(b);
    }

    // ---- one op ----

    private static String shapeProblem(JsonNode op) {
        if (op == null || !op.isObject()) {
            return "not an object";
        }
        if (!op.has("op") || !op.get("op").isTextual() || !OPS.contains(op.get("op").asText())) {
            return "'op' must be one of add, remove, replace, move, copy, test";
        }
        String name = op.get("op").asText();
        if (!op.has("path") || !op.get("path").isTextual()) {
            return name + " has no 'path'";
        }
        if ((name.equals("move") || name.equals("copy")) && (!op.has("from") || !op.get("from").isTextual())) {
            return name + " has no 'from'";
        }
        if ((name.equals("add") || name.equals("replace") || name.equals("test")) && !op.has("value")) {
            return name + " has no 'value'";
        }
        try {
            for (String p : pointers(op)) {
                tokens(p);
            }
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
        return null;
    }

    private static String describe(JsonNode op) {
        if (op == null || !op.isObject() || !op.has("op")) {
            return "op";
        }
        StringBuilder sb = new StringBuilder(op.get("op").asText());
        if (op.has("from")) {
            sb.append(' ').append(op.get("from").asText()).append(" ->");
        }
        if (op.has("path")) {
            sb.append(' ').append(op.get("path").asText());
        }
        return sb.toString();
    }

    private static JsonNode applyOne(JsonNode doc, JsonNode op) {
        String problem = shapeProblem(op);
        if (problem != null) {
            throw new IllegalArgumentException(problem);
        }
        String name = op.get("op").asText();
        List<String> path = tokens(op.get("path").asText());
        switch (name) {
            case "add":
                return add(doc, path, op.get("value").deepCopy());
            case "remove":
                return remove(doc, path);
            case "replace":
                return replace(doc, path, op.get("value").deepCopy());
            case "test": {
                JsonNode actual = get(doc, path);
                if (!same(actual, op.get("value"))) {
                    throw new IllegalArgumentException("the test failed: the value is " + show(actual) + ", not "
                            + show(op.get("value")));
                }
                return doc;
            }
            case "copy": {
                List<String> from = tokens(op.get("from").asText());
                return add(doc, path, get(doc, from).deepCopy());
            }
            default: { // move
                List<String> from = tokens(op.get("from").asText());
                JsonNode value = get(doc, from).deepCopy();
                if (from.equals(path)) {
                    return doc;
                }
                if (path.size() > from.size() && path.subList(0, from.size()).equals(from)) {
                    throw new IllegalArgumentException("a value cannot move into itself");
                }
                return add(remove(doc, from), path, value);
            }
        }
    }

    private static String show(JsonNode n) {
        String s = n.toString();
        return s.length() > 80 ? s.substring(0, 77) + "..." : s;
    }

    private static JsonNode get(JsonNode doc, List<String> tokens) {
        JsonNode n = doc;
        for (int i = 0; i < tokens.size(); i++) {
            String t = tokens.get(i);
            if (n.isObject()) {
                n = n.get(t);
                if (n == null) {
                    throw new IllegalArgumentException("nothing at " + pointer(tokens.subList(0, i + 1)));
                }
            } else if (n.isArray()) {
                n = n.get(index(t, n.size(), false, tokens.subList(0, i + 1)));
            } else {
                throw new IllegalArgumentException("nothing at " + pointer(tokens.subList(0, i + 1)) + ": the parent is a value");
            }
        }
        return n;
    }

    private static JsonNode parent(JsonNode doc, List<String> tokens) {
        JsonNode n = doc;
        for (int i = 0; i < tokens.size() - 1; i++) {
            n = get(n, List.of(tokens.get(i)));
        }
        return n;
    }

    private static JsonNode replace(JsonNode doc, List<String> path, JsonNode value) {
        get(doc, path);
        if (path.isEmpty()) {
            return value;
        }
        JsonNode parent = parent(doc, path);
        String last = path.get(path.size() - 1);
        if (parent.isObject()) {
            ((ObjectNode) parent).set(last, value);
        } else {
            ((ArrayNode) parent).set(index(last, parent.size(), false, path), value);
        }
        return doc;
    }

    private static JsonNode add(JsonNode doc, List<String> path, JsonNode value) {
        if (path.isEmpty()) {
            return value;
        }
        JsonNode parent = parent(doc, path);
        String last = path.get(path.size() - 1);
        if (parent.isObject()) {
            ((ObjectNode) parent).set(last, value);
        } else if (parent.isArray()) {
            ArrayNode array = (ArrayNode) parent;
            if (last.equals("-")) {
                array.add(value);
            } else {
                array.insert(index(last, array.size(), true, path), value);
            }
        } else {
            throw new IllegalArgumentException("cannot add at " + pointer(path) + ": the parent is a value");
        }
        return doc;
    }

    private static JsonNode remove(JsonNode doc, List<String> path) {
        if (path.isEmpty()) {
            throw new IllegalArgumentException("the whole document cannot be removed");
        }
        get(doc, path);
        JsonNode parent = parent(doc, path);
        String last = path.get(path.size() - 1);
        if (parent.isObject()) {
            ((ObjectNode) parent).remove(last);
        } else {
            ((ArrayNode) parent).remove(index(last, parent.size(), false, path));
        }
        return doc;
    }

    private static boolean isIndex(String t) {
        return t.matches("0|[1-9][0-9]{0,8}");
    }

    private static int index(String token, int size, boolean allowEnd, List<String> where) {
        if (!isIndex(token)) {
            throw new IllegalArgumentException("'" + token + "' is not an array index (at " + pointer(where) + ")");
        }
        int i = Integer.parseInt(token);
        if (i > size || (i == size && !allowEnd)) {
            throw new IllegalArgumentException("the index " + i + " is outside the list of " + size + " (at " + pointer(where) + ")");
        }
        return i;
    }

    private static String pointer(List<String> tokens) {
        StringBuilder sb = new StringBuilder();
        for (String t : tokens) {
            sb.append('/').append(t.replace("~", "~0").replace("/", "~1"));
        }
        return sb.length() == 0 ? "the root" : sb.toString();
    }
}
