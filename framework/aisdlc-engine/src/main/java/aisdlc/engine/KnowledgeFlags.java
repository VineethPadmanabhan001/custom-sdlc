package aisdlc.engine;

import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.knowledge.Catalogue;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The griller's knowledge flags (slice 2, DD-32; spec 10.4). During the technical run the griller may write
 * {@code knowledge-flags.json} in the feature folder: {@code [{"skill": "<id>", "says": "...", "but": "...",
 * "where": "<chunk, DN or dependency>"}]}, one item for each place where a matched skill contradicts the design, a note or
 * the dependency map. After every griller run the jar reads the file, keeps the valid flags in {@code knowledge.flags}
 * (with when and in which step), and deletes the file, so it never reaches the documents commit. A flag is not a
 * question: it interrupts nobody, and the retro reads it.
 *
 * <p>A flag whose skill is not in the catalogue, or that lacks {@code says} or {@code but}, is dropped with a warning; a
 * file that is not JSON is dropped whole with a warning. The warnings go into the next answer's message
 * ({@code knowledge.notices}).
 */
final class KnowledgeFlags {

    /** The history event of a read flags file. */
    static final String EVENT = "knowledge.flags";
    /** The longest text a flag's field keeps. */
    static final int MAX_CHARS = 500;

    private final Engine engine;
    private final KnowledgeLayers layers;

    KnowledgeFlags(Engine engine) {
        this(engine, new KnowledgeLayers(engine));
    }

    KnowledgeFlags(Engine engine, KnowledgeLayers layers) {
        this.engine = engine;
        this.layers = layers;
    }

    /** What one read gave: the flags kept, and a warning for each one dropped. */
    record Result(List<Map<String, Object>> kept, List<String> warnings) {
    }

    /**
     * Reads the flags file of the feature, if there is one: keeps the valid flags in the state, puts the warnings into
     * {@code knowledge.notices}, records {@link #EVENT}, and deletes the file. Nothing happens without the file.
     *
     * @param step the griller step that ran (recorded with each flag); may be null
     */
    Result collect(String feature, String step) {
        Path file = engine.paths().knowledgeFlags(feature);
        if (!Files.isRegularFile(file)) {
            return new Result(List.of(), List.of());
        }
        String rel = engine.paths().rel(file);
        List<Map<String, Object>> kept = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        JsonNode root = null;
        try {
            root = Json.parse(TextFiles.read(file));
        } catch (RuntimeException e) {
            warnings.add("The griller's " + rel + " is not valid JSON, so its knowledge flags were dropped.");
        }
        if (root != null) {
            JsonNode array = root.isObject() ? Json.mapper().createArrayNode().add(root) : root;
            if (!array.isArray()) {
                warnings.add("The griller's " + rel + " is not a JSON array of flags, so it was dropped.");
            } else {
                Catalogue c = layers.catalogue();
                String now = engine.clock().iso();
                int n = 0;
                for (JsonNode item : array) {
                    n++;
                    Map<String, Object> flag = flag(item, n, c, now, step, warnings);
                    if (flag != null) {
                        kept.add(flag);
                    }
                }
            }
        }
        List<String> fresh = new ArrayList<>();
        engine.store().update(feature, st -> {
            FeatureState.Knowledge k = st.knowledgeOrNew();
            for (Map<String, Object> f : kept) {
                if (k.flags.stream().noneMatch(x -> same(x, f))) {
                    k.flags.add(f);
                    fresh.add(String.valueOf(f.get("skill")));
                }
            }
            for (String w : warnings) {
                if (!k.notices.contains(w)) {
                    k.notices.add(w);
                }
            }
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("added", fresh.size());
            d.put("dropped", warnings.size());
            if (step != null) {
                d.put("step", step);
            }
            st.record(engine.clock(), EVENT, d);
        });
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            // left behind, it is read again after the next griller run; its flags are not added twice
        }
        return new Result(kept, warnings);
    }

    private static Map<String, Object> flag(JsonNode item, int n, Catalogue c, String now, String step,
                                            List<String> warnings) {
        if (item == null || !item.isObject()) {
            warnings.add("Knowledge flag " + n + " of the griller is not an object; it was dropped.");
            return null;
        }
        String skill = text(item, "skill");
        String says = text(item, "says");
        String but = text(item, "but");
        String where = text(item, "where");
        if (skill.isEmpty()) {
            warnings.add("Knowledge flag " + n + " of the griller names no skill; it was dropped.");
            return null;
        }
        String id = c.resolve(skill);
        if (!c.contains(id)) {
            warnings.add("The griller flagged " + skill + ", which is not in the knowledge catalogue; the flag was dropped.");
            return null;
        }
        if (says.isEmpty() || but.isEmpty()) {
            warnings.add("The griller's flag on " + id + " lacks what the skill says or what contradicts it; it was dropped.");
            return null;
        }
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("skill", id);
        f.put("says", says);
        f.put("but", but);
        f.put("where", where);
        f.put("at", now);
        if (step != null) {
            f.put("step", step);
        }
        return f;
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.get(field);
        if (v == null || v.isNull()) {
            return "";
        }
        String s = (v.isTextual() ? v.asText() : v.toString()).strip();
        return s.length() <= MAX_CHARS ? s : s.substring(0, MAX_CHARS - 3) + "...";
    }

    private static boolean same(Map<String, Object> a, Map<String, Object> b) {
        return Objects.equals(a.get("skill"), b.get("skill")) && Objects.equals(a.get("says"), b.get("says"))
                && Objects.equals(a.get("but"), b.get("but")) && Objects.equals(a.get("where"), b.get("where"));
    }
}
