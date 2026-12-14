package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The knowledge read log, {@code .aisdlc/local/knowledge/reads.jsonl} (DD-28 layer 3, T-9): one JSON line per
 * {@code knowledge find} or {@code knowledge show}, with {@code at}, {@code feature}, {@code step} (the open step's ID, or
 * null), {@code kind} ({@code find} or {@code show}), {@code id}, {@code section}, {@code ref}, {@code words} and
 * {@code hits}. The review brief lists the reads of its phase's build steps, and the retro reads them.
 */
public final class KnowledgeReads {

    public static final String FIND = "find";
    public static final String SHOW = "show";

    /** One line of the log. */
    public record Read(String at, String feature, String step, String kind, String id, String section, String ref,
                       String words, int hits) {
    }

    private final Engine engine;

    public KnowledgeReads(Engine engine) {
        this.engine = engine;
    }

    /** Appends one read. The feature and its open step are filled in by the caller ({@link #openStep}). */
    public void append(Read r) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("at", r.at());
        o.put("feature", r.feature());
        o.put("step", r.step());
        o.put("kind", r.kind());
        o.put("id", r.id());
        o.put("section", r.section());
        o.put("ref", r.ref());
        o.put("words", r.words());
        o.put("hits", r.hits());
        Path file = engine.paths().knowledgeReads();
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, Json.compact(o) + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw AisdlcException.internal("cannot write " + file + ": " + e.getMessage(), e);
        }
    }

    /** Every read of the feature (all reads when {@code feature} is null), in the order they were made. */
    public List<Read> read(String feature) {
        Path file = engine.paths().knowledgeReads();
        List<Read> out = new ArrayList<>();
        if (!Files.isRegularFile(file)) {
            return out;
        }
        List<String> lines;
        try {
            lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return out;
        }
        for (String line : lines) {
            if (line.isBlank()) {
                continue;
            }
            try {
                JsonNode n = Json.parse(line);
                Read r = new Read(text(n, "at"), text(n, "feature"), text(n, "step"), text(n, "kind"), text(n, "id"),
                        text(n, "section"), text(n, "ref"), text(n, "words"), n.path("hits").asInt(0));
                if (feature == null || feature.equals(r.feature())) {
                    out.add(r);
                }
            } catch (RuntimeException e) {
                // a damaged line is skipped
            }
        }
        return out;
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    /** The open step of the feature whose lease has not run out; null when there is none. */
    public String openStep(String feature) {
        if (feature == null || !engine.store().exists(feature)) {
            return null;
        }
        FeatureState s = engine.store().read(feature);
        return s.openStep != null && !engine.clock().isExpired(s.openStep.leaseUntil) ? s.openStep.id : null;
    }
}
