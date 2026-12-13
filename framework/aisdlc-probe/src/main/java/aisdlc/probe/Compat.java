package aisdlc.probe;

import aisdlc.core.Json;
import aisdlc.core.Locations;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * {@code platform/compatibility.yaml} (section 6.10) as the probes read it. When the file is missing the probes use the
 * values of the spec's example and say so ({@link #found()}), so a missing file never passes for a match.
 */
public final class Compat {

    private final JsonNode tree;

    private Compat(JsonNode tree) {
        this.tree = tree;
    }

    public static Compat read(Locations locations) {
        Path f = locations.platformFile("compatibility.yaml");
        if (f != null && Files.isRegularFile(f)) {
            try {
                JsonNode n = Json.readYamlTree(f);
                if (n != null && n.isObject()) {
                    return new Compat(n);
                }
            } catch (RuntimeException e) {
                // an unreadable file counts as a missing one
            }
        }
        return new Compat(null);
    }

    /** True when the file was read; false when the probes use the built-in values. */
    public boolean found() {
        return tree != null;
    }

    /** The Copilot CLI versions the release was tested with. */
    public List<String> copilotVersions() {
        List<String> out = new ArrayList<>();
        if (tree != null) {
            tree.path("copilotCli").forEach(n -> out.add(n.asText()));
        }
        return out;
    }

    public List<Integer> legacyProtocols() {
        return protocols("legacy", List.of(2, 3));
    }

    public List<Integer> currentProtocols() {
        return protocols("current", List.of(4));
    }

    private List<Integer> protocols(String which, List<Integer> fallback) {
        if (tree == null || !tree.path("protocols").has(which)) {
            return fallback;
        }
        List<Integer> out = new ArrayList<>();
        tree.path("protocols").path(which).forEach(n -> out.add(n.asInt()));
        return out;
    }

    /** The release the platform was tested for, or null. */
    public String release() {
        return tree != null && tree.hasNonNull("release") ? tree.get("release").asText() : null;
    }

    public String springBoot() {
        return text("springBoot", "4.0.7");
    }

    public String validator() {
        return text("validator", "2.44.9");
    }

    public int serviceJava() {
        return tree != null && tree.path("java").path("service").canConvertToInt() ? tree.path("java").path("service").asInt() : 25;
    }

    private String text(String key, String fallback) {
        return tree != null && tree.hasNonNull(key) ? tree.get(key).asText() : fallback;
    }
}
