package aisdlc.contract;

import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * {@code docs/aisdlc/contract/deviations.yaml} (section 6.2), written only by the jar. Entries are keyed by
 * {@code <feature>/<deviation id>} (O-34) and written sorted by key with one blank line between them, so two features'
 * additions rarely touch the same lines.
 */
@JsonPropertyOrder({"schema", "contract", "deviations"})
public class DeviationsFile {

    public static final int SCHEMA = 1;
    public static final String ACTIVE = "active";
    public static final String INCORPORATED = "incorporated";
    public static final String CONFLICT = "conflict";

    public int schema = SCHEMA;
    public String contract;
    public Map<String, Entry> deviations = new TreeMap<>();

    /** One accepted deviation with its patch. */
    @JsonPropertyOrder({"feature", "clarification", "title", "findings", "question", "owner", "side", "answer", "status",
            "acceptedAt", "acceptedStep", "locations", "ops"})
    public static class Entry {
        public String feature;
        public String clarification;
        public String title;
        public List<String> findings = new ArrayList<>();
        public String question;
        public String owner;
        /** {@code design} or {@code assumption}. */
        public String side;
        /** The answer's source, or {@code assumption}. */
        public String answer;
        public String status = ACTIVE;
        public String acceptedAt;
        public String acceptedStep;
        public List<String> locations = new ArrayList<>();
        public List<JsonNode> ops = new ArrayList<>();

        @JsonIgnore
        public boolean isActive() {
            return ACTIVE.equals(status);
        }

        /** The ops as one JSON array. */
        @JsonIgnore
        public JsonNode opsNode() {
            return Json.mapper().createArrayNode().addAll(ops);
        }
    }

    /** The key of an entry: {@code <feature>/<deviation id>}. */
    public static String key(String feature, String deviation) {
        return feature + "/" + deviation;
    }

    /** Reads the file; an empty file object (no entries) when there is none. */
    public static DeviationsFile read(Path file) {
        if (!Files.isRegularFile(file)) {
            return new DeviationsFile();
        }
        JsonNode tree = Json.readYamlTree(file);
        if (tree == null || !tree.isObject()) {
            return new DeviationsFile();
        }
        DeviationsFile f = Json.yamlMapper().convertValue(tree, DeviationsFile.class);
        if (f.deviations == null) {
            f.deviations = new TreeMap<>();
        } else {
            f.deviations = new TreeMap<>(f.deviations);
        }
        return f;
    }

    /** The active entries, in key order (the order patches are applied in). */
    public List<Map.Entry<String, Entry>> active() {
        List<Map.Entry<String, Entry>> out = new ArrayList<>();
        for (Map.Entry<String, Entry> e : deviations.entrySet()) {
            if (e.getValue().isActive()) {
                out.add(e);
            }
        }
        return out;
    }

    /** The file's text: a header, then each entry on its own, a blank line between them. */
    public String toText() {
        Map<String, Object> head = new LinkedHashMap<>();
        head.put("schema", SCHEMA);
        head.put("contract", contract);
        StringBuilder sb = new StringBuilder(Json.toYaml(head));
        if (deviations.isEmpty()) {
            return sb.append("deviations: {}\n").toString();
        }
        sb.append("deviations:\n");
        boolean first = true;
        for (Map.Entry<String, Entry> e : new TreeMap<>(deviations).entrySet()) {
            if (!first) {
                sb.append('\n');
            }
            first = false;
            Map<String, Object> one = new LinkedHashMap<>();
            one.put(e.getKey(), e.getValue());
            for (String line : Json.toYaml(one).split("\n")) {
                sb.append("  ").append(line).append('\n');
            }
        }
        return sb.toString();
    }

    public void write(Path file) {
        TextFiles.writeAtomic(file, toText());
    }
}
