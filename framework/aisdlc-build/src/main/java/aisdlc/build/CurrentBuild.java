package aisdlc.build;

import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * The pointer {@code .aisdlc/local/logs/current.json} while a run goes (spec 6.4):
 * {@code { id, kind, feature, file, startedAt, pid }}. {@code file} is relative to the repo root. {@code watch} follows it.
 */
public record CurrentBuild(String id, String kind, String feature, String file, String startedAt, long pid) {

    public void write(Path pointer) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("kind", kind);
        m.put("feature", feature);
        m.put("file", file);
        m.put("startedAt", startedAt);
        m.put("pid", pid);
        Json.write(pointer, m);
    }

    public CurrentBuild withPid(long newPid) {
        return new CurrentBuild(id, kind, feature, file, startedAt, newPid);
    }

    /** The pointer, or empty when there is none or it cannot be read. */
    public static Optional<CurrentBuild> read(Path pointer) {
        if (!Files.isRegularFile(pointer)) {
            return Optional.empty();
        }
        try {
            JsonNode n = Json.readTree(pointer);
            if (!n.isObject() || !n.hasNonNull("file")) {
                return Optional.empty();
            }
            return Optional.of(new CurrentBuild(n.path("id").asText(null), n.path("kind").asText(null),
                    n.path("feature").asText(null), n.path("file").asText(), n.path("startedAt").asText(null),
                    n.path("pid").asLong(0)));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    public static void delete(Path pointer) {
        try {
            Files.deleteIfExists(pointer);
        } catch (IOException e) {
            // ignore: a stale pointer only makes watch read a finished log
        }
    }
}
