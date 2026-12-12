package aisdlc.plan;

import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The operations of an OpenAPI file, read straight from its YAML. {@code check plan} needs only the list, so this does
 * not use the contract module.
 */
public final class ContractOperations {

    private static final List<String> METHODS = List.of("get", "put", "post", "delete", "patch", "head", "options", "trace");

    /** {@code operationId} may be empty; {@code method} is upper case. */
    public record Operation(String operationId, String method, String path) {

        /** What a plan names: the operationId, or {@code METHOD /path} when there is none. */
        public String label() {
            return operationId.isEmpty() ? methodPath() : operationId;
        }

        public String methodPath() {
            return method + " " + path;
        }

        /** True when a task's {@code Operations} list names this operation by ID or by {@code METHOD /path}. */
        public boolean namedBy(Set<String> names) {
            return (!operationId.isEmpty() && names.contains(operationId)) || names.contains(methodPath());
        }
    }

    private ContractOperations() {
    }

    public static List<Operation> read(Path file) {
        return of(Json.readYamlTree(file));
    }

    public static List<Operation> of(JsonNode root) {
        List<Operation> out = new ArrayList<>();
        JsonNode paths = root.path("paths");
        if (!paths.isObject()) {
            return out;
        }
        Iterator<Map.Entry<String, JsonNode>> it = paths.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> p = it.next();
            for (String m : METHODS) {
                JsonNode op = p.getValue().path(m);
                if (op.isObject()) {
                    out.add(new Operation(op.path("operationId").asText(""), m.toUpperCase(Locale.ROOT), p.getKey()));
                }
            }
        }
        return out;
    }

    /** Normalises an {@code Operations} entry: {@code get /orders} becomes {@code GET /orders}; an operationId is unchanged. */
    static String normalize(String entry) {
        String e = entry.strip();
        int sp = e.indexOf(' ');
        if (sp > 0 && e.substring(sp).strip().startsWith("/") && METHODS.contains(e.substring(0, sp).toLowerCase(Locale.ROOT))) {
            return e.substring(0, sp).toUpperCase(Locale.ROOT) + " " + e.substring(sp).strip();
        }
        return e;
    }
}
