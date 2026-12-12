package aisdlc.contract;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * A small model of an OpenAPI 3.0/3.1 or Swagger 2.0 document, built over Jackson trees: operations with their
 * responses, and schemas resolved through {@code $ref} to properties with type, format, enum, required, and nested
 * objects and arrays. Property paths use dots, with {@code []} for arrays: {@code shipment.carrier}, {@code lines[].sku}.
 */
public final class OpenApiModel {

    private static final List<String> METHODS = List.of("get", "put", "post", "delete", "patch", "head", "options", "trace");
    private static final int MAX_DEPTH = 12;

    /** A parameter of an operation. */
    public record Parameter(String name, String in, boolean required) {
    }

    /**
     * A schema with {@code $ref}, {@code allOf}, {@code oneOf} and {@code anyOf} resolved. {@code pointer} is where the
     * schema is defined in the document. {@code type} is null when the document gives none. For an array, {@code items}
     * is the element schema. {@code recursive} marks a schema cut where it refers back to itself.
     */
    public record Schema(String pointer, String type, String format, List<String> enumValues, String refName,
                         Map<String, Property> properties, Schema items, boolean recursive) {

        public boolean isObjectWithProperties() {
            return !properties.isEmpty();
        }
    }

    /** A property of an object schema; {@code pointer} is where the property is defined; {@code required} is relative to its parent. */
    public record Property(String name, String pointer, boolean required, Schema schema) {
    }

    /**
     * A property found by walking a schema, with its dotted path. {@code leaf} is false for an object or an array of
     * objects, which are only containers of the leaves below them.
     */
    public record Flat(String path, String pointer, boolean required, boolean leaf, Schema schema) {
        /** The type of the value: for an array of simple values, the type of an element. */
        public String valueType() {
            Schema s = schema;
            while (s.items() != null) {
                s = s.items();
            }
            return s.type();
        }

        public String valueFormat() {
            Schema s = schema;
            while (s.items() != null) {
                s = s.items();
            }
            return s.format();
        }

        public List<String> valueEnum() {
            Schema s = schema;
            while (s.items() != null) {
                s = s.items();
            }
            return s.enumValues();
        }
    }

    /** A response of an operation; {@code schema} is null when it has no body schema. */
    public record Response(String status, String description, Schema schema, String pointer) {
    }

    public record Operation(String method, String path, String operationId, List<Parameter> parameters,
                            Map<String, Response> responses, String pointer) {

        /** The success response with a schema: 200 if present, else the first 2xx. */
        public Optional<Response> successResponse() {
            Response r = responses.get("200");
            if (r != null && r.schema() != null) {
                return Optional.of(r);
            }
            return responses.values().stream()
                    .filter(x -> x.status().startsWith("2") && x.schema() != null).findFirst();
        }

        public String label() {
            return method.toUpperCase(java.util.Locale.ROOT) + " " + path;
        }
    }

    private final JsonNode root;
    private final String version;
    private final List<Operation> operations = new ArrayList<>();

    private OpenApiModel(JsonNode root) {
        this.root = root;
        JsonNode v = root.has("openapi") ? root.get("openapi") : root.get("swagger");
        this.version = v == null ? "" : v.asText();
        readOperations();
    }

    // ---- loading and checking ----

    /** Problems that make a document unusable as a contract; empty when it is OpenAPI 3.0/3.1 or Swagger 2.0 with paths. */
    public static List<String> problems(JsonNode root) {
        List<String> problems = new ArrayList<>();
        if (root == null || !root.isObject()) {
            problems.add("the document is not an object at the top level");
            return problems;
        }
        boolean oas = root.has("openapi");
        boolean swagger = root.has("swagger");
        if (!oas && !swagger) {
            problems.add("neither an 'openapi' nor a 'swagger' key");
        } else {
            String v = (oas ? root.get("openapi") : root.get("swagger")).asText();
            if (oas && !(v.startsWith("3.0") || v.startsWith("3.1"))) {
                problems.add("openapi version " + v + " is not 3.0 or 3.1");
            }
            if (!oas && !v.equals("2.0")) {
                problems.add("swagger version " + v + " is not 2.0");
            }
        }
        if (!root.has("paths") || !root.get("paths").isObject()) {
            problems.add("no 'paths' object");
        }
        return problems;
    }

    /** Builds the model; exit 2 when the document is not OpenAPI 3.0/3.1 or Swagger 2.0. */
    public static OpenApiModel parse(JsonNode root) {
        List<String> problems = problems(root);
        if (!problems.isEmpty()) {
            throw AisdlcException.usage("not an OpenAPI 3.0/3.1 or Swagger 2.0 document: " + String.join("; ", problems));
        }
        return new OpenApiModel(root);
    }

    /** Reads a YAML or JSON file. */
    public static OpenApiModel load(Path file) {
        return parse(Json.readYamlTree(file));
    }

    public String version() {
        return version;
    }

    public boolean isSwagger2() {
        return root.has("swagger");
    }

    public JsonNode root() {
        return root;
    }

    public List<Operation> operations() {
        return operations;
    }

    public Optional<Operation> operation(String method, String path) {
        return operations.stream().filter(o -> o.method().equalsIgnoreCase(method) && o.path().equals(path)).findFirst();
    }

    // ---- operations ----

    private void readOperations() {
        JsonNode paths = root.get("paths");
        for (Map.Entry<String, JsonNode> e : iterable(paths)) {
            String path = e.getKey();
            JsonNode item = deref(e.getValue());
            String itemPointer = "/paths/" + escape(path);
            for (String method : METHODS) {
                JsonNode op = item.get(method);
                if (op == null || !op.isObject()) {
                    continue;
                }
                String opPointer = itemPointer + "/" + method;
                List<Parameter> params = new ArrayList<>();
                readParameters(item.get("parameters"), params);
                readParameters(op.get("parameters"), params);
                Map<String, Response> responses = new LinkedHashMap<>();
                for (Map.Entry<String, JsonNode> r : iterable(op.get("responses"))) {
                    String status = r.getKey();
                    JsonNode node = deref(r.getValue());
                    String rp = opPointer + "/responses/" + escape(status);
                    Schema schema = responseSchema(node, r.getValue().has("$ref") ? refPointer(r.getValue().get("$ref").asText()) : rp);
                    String desc = node.has("description") ? node.get("description").asText() : "";
                    responses.put(status, new Response(status, desc, schema, rp));
                }
                String id = op.has("operationId") ? op.get("operationId").asText() : null;
                operations.add(new Operation(method, path, id, params, responses, opPointer));
            }
        }
    }

    private void readParameters(JsonNode list, List<Parameter> out) {
        if (list == null || !list.isArray()) {
            return;
        }
        for (JsonNode p : list) {
            JsonNode n = deref(p);
            if (n.has("name")) {
                out.add(new Parameter(n.get("name").asText(), n.has("in") ? n.get("in").asText() : "",
                        n.has("required") && n.get("required").asBoolean()));
            }
        }
    }

    private Schema responseSchema(JsonNode response, String pointer) {
        JsonNode schema = null;
        String schemaPointer = pointer;
        if (response.has("content") && response.get("content").isObject()) {
            JsonNode content = response.get("content");
            String chosen = null;
            for (Map.Entry<String, JsonNode> m : iterable(content)) {
                if (chosen == null) {
                    chosen = m.getKey();
                }
                if (m.getKey().toLowerCase(java.util.Locale.ROOT).contains("json")) {
                    chosen = m.getKey();
                    break;
                }
            }
            if (chosen != null && content.get(chosen).has("schema")) {
                schema = content.get(chosen).get("schema");
                schemaPointer = pointer + "/content/" + escape(chosen) + "/schema";
            }
        } else if (response.has("schema")) {
            schema = response.get("schema");
            schemaPointer = pointer + "/schema";
        }
        return schema == null ? null : build(schema, schemaPointer, new HashSet<>(), 0);
    }

    // ---- schemas ----

    private Schema build(JsonNode node, String pointer, Set<String> stack, int depth) {
        if (node == null || !node.isObject()) {
            return new Schema(pointer, null, null, List.of(), null, Map.of(), null, false);
        }
        if (node.has("$ref")) {
            String ref = node.get("$ref").asText();
            String target = refPointer(ref);
            String name = target.substring(target.lastIndexOf('/') + 1).replace("~1", "/").replace("~0", "~");
            if (stack.contains(target) || depth > MAX_DEPTH) {
                return new Schema(target, "object", null, List.of(), name, Map.of(), null, true);
            }
            JsonNode resolved = deref(node);
            stack.add(target);
            Schema inner = build(resolved, target, stack, depth + 1);
            stack.remove(target);
            return new Schema(inner.pointer(), inner.type(), inner.format(), inner.enumValues(), name, inner.properties(),
                    inner.items(), inner.recursive());
        }
        String type = typeOf(node);
        String format = node.has("format") ? node.get("format").asText() : null;
        List<String> enums = new ArrayList<>();
        if (node.has("enum") && node.get("enum").isArray()) {
            node.get("enum").forEach(v -> enums.add(v.asText()));
        }
        Set<String> required = new LinkedHashSet<>();
        if (node.has("required") && node.get("required").isArray()) {
            node.get("required").forEach(v -> required.add(v.asText()));
        }
        Map<String, Property> props = new LinkedHashMap<>();
        Schema items = null;

        for (String combo : List.of("allOf", "oneOf", "anyOf")) {
            JsonNode parts = node.get(combo);
            if (parts == null || !parts.isArray()) {
                continue;
            }
            for (int i = 0; i < parts.size(); i++) {
                Schema sub = build(parts.get(i), pointer + "/" + combo + "/" + i, stack, depth + 1);
                if (type == null) {
                    type = sub.type();
                }
                if (format == null) {
                    format = sub.format();
                }
                if (enums.isEmpty()) {
                    enums.addAll(sub.enumValues());
                }
                if (items == null) {
                    items = sub.items();
                }
                for (Property p : sub.properties().values()) {
                    // an allOf adds to the object; oneOf and anyOf alternatives are never mandatory
                    props.putIfAbsent(p.name(), combo.equals("allOf") ? p : new Property(p.name(), p.pointer(), false, p.schema()));
                }
                if (combo.equals("allOf")) {
                    sub.properties().values().stream().filter(Property::required).forEach(p -> required.add(p.name()));
                }
            }
        }
        JsonNode properties = node.get("properties");
        if (properties != null && properties.isObject()) {
            for (Map.Entry<String, JsonNode> p : iterable(properties)) {
                String pp = pointer + "/properties/" + escape(p.getKey());
                props.put(p.getKey(), new Property(p.getKey(), pp, false, build(p.getValue(), pp, stack, depth + 1)));
            }
        }
        if (node.has("items")) {
            items = build(node.get("items"), pointer + "/items", stack, depth + 1);
        }
        Map<String, Property> finalProps = new LinkedHashMap<>();
        for (Property p : props.values()) {
            finalProps.put(p.name(), new Property(p.name(), p.pointer(), p.required() || required.contains(p.name()), p.schema()));
        }
        if (type == null) {
            type = items != null ? "array" : !finalProps.isEmpty() ? "object" : null;
        }
        return new Schema(pointer, type, format, List.copyOf(enums), null, finalProps, items, false);
    }

    private static String typeOf(JsonNode node) {
        JsonNode t = node.get("type");
        if (t == null) {
            return null;
        }
        if (t.isArray()) {
            for (JsonNode x : t) {
                if (!"null".equals(x.asText())) {
                    return x.asText();
                }
            }
            return null;
        }
        return t.asText();
    }

    // ---- flattening ----

    /**
     * Every property reachable from the schema, by dotted path in document order; objects come before the properties
     * below them. An array of objects contributes {@code name[]} as its container.
     */
    public static List<Flat> flatten(Schema root) {
        List<Flat> out = new ArrayList<>();
        walk("", root, out, 0);
        return out;
    }

    /** Only the properties that hold a value (not containers). */
    public static List<Flat> leaves(Schema root) {
        return flatten(root).stream().filter(Flat::leaf).toList();
    }

    private static void walk(String prefix, Schema schema, List<Flat> out, int depth) {
        if (depth > MAX_DEPTH) {
            return;
        }
        for (Property p : schema.properties().values()) {
            String path = prefix.isEmpty() ? p.name() : prefix + "." + p.name();
            Schema s = p.schema();
            Schema element = s;
            String elementPath = path;
            while (element.items() != null) {
                element = element.items();
                elementPath += "[]";
            }
            boolean container = element.isObjectWithProperties() && !element.recursive();
            if (container) {
                out.add(new Flat(elementPath, p.pointer(), p.required(), false, s));
                walk(elementPath, element, out, depth + 1);
            } else {
                out.add(new Flat(elementPath, p.pointer(), p.required(), true, s));
            }
        }
    }

    // ---- references and pointers ----

    private static Iterable<Map.Entry<String, JsonNode>> iterable(JsonNode node) {
        if (node == null || !node.isObject()) {
            return List.of();
        }
        return node.properties();
    }

    /** Follows {@code $ref} (local references only) until a node without one; the node itself when it has none. */
    JsonNode deref(JsonNode node) {
        JsonNode n = node;
        for (int i = 0; i < 20 && n != null && n.isObject() && n.has("$ref"); i++) {
            String ref = n.get("$ref").asText();
            if (!ref.startsWith("#")) {
                throw AisdlcException.usage("only local $ref values are supported, found " + ref);
            }
            JsonNode target = root.at(ref.substring(1));
            if (target.isMissingNode()) {
                throw AisdlcException.usage("the reference " + ref + " points to nothing in the contract");
            }
            n = target;
        }
        return n;
    }

    private static String refPointer(String ref) {
        return ref.startsWith("#") ? ref.substring(1) : ref;
    }

    /** Escapes a key for a JSON pointer: {@code ~} and {@code /}. */
    public static String escape(String key) {
        return key.replace("~", "~0").replace("/", "~1");
    }
}
