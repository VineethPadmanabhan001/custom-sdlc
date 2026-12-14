package aisdlc.questions;

import aisdlc.core.Json;
import aisdlc.core.Paths;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * What a feature has on the technical track (slice 2, DD-27), read from its files: the notes, and the extra sources with
 * their kinds. The knowledge matches (DD-28) come from the engine and are added with {@link #withKnowledge}.
 *
 * @param activeNotes    IDs of the notes not withdrawn
 * @param withdrawnNotes IDs of the withdrawn notes
 * @param sources        each extra source's name and kind ({@code functional}, {@code technical}, {@code both})
 * @param knowledge      the skill IDs the jar's rules matched for the feature
 */
public record TechnicalSources(Set<String> activeNotes, Set<String> withdrawnNotes, Map<String, String> sources,
                               Set<String> knowledge) {

    public static final String FUNCTIONAL = "functional";
    public static final String TECHNICAL = "technical";
    public static final String BOTH = "both";

    public static TechnicalSources none() {
        return new TechnicalSources(Set.of(), Set.of(), Map.of(), Set.of());
    }

    /** Reads the notes and the extra sources of a feature. */
    public static TechnicalSources read(Path repoRoot, String feature) {
        Set<String> active = new LinkedHashSet<>();
        Set<String> withdrawn = new LinkedHashSet<>();
        for (Notes.Note n : Notes.load(repoRoot, feature).all()) {
            (n.active() ? active : withdrawn).add(n.id());
        }
        Map<String, String> sources = new LinkedHashMap<>();
        Path dir = new Paths(repoRoot).inputsDir(feature);
        if (Files.isDirectory(dir)) {
            try (Stream<Path> s = Files.list(dir)) {
                for (Path p : s.filter(Files::isDirectory).sorted().toList()) {
                    Path m = p.resolve("manifest.json");
                    if (Files.isRegularFile(m)) {
                        JsonNode n = Json.readTree(m);
                        sources.put(p.getFileName().toString(), n.path("kind").asText(BOTH));
                    }
                }
            } catch (IOException e) {
                throw aisdlc.core.AisdlcException.internal("cannot list " + dir + ": " + e.getMessage(), e);
            }
        }
        return new TechnicalSources(active, withdrawn, sources, Set.of());
    }

    public TechnicalSources withKnowledge(Set<String> skills) {
        return new TechnicalSources(activeNotes, withdrawnNotes, sources, Set.copyOf(skills));
    }

    /** True when the technical track has a source: an active note, a technical or both document, or a matched skill. */
    public boolean any() {
        return !activeNotes.isEmpty() || !knowledge.isEmpty()
                || sources.values().stream().anyMatch(k -> TECHNICAL.equals(k) || BOTH.equals(k));
    }

    /** True when an extra source feeds the functional track (kind functional or both). */
    public boolean functionalDocuments() {
        return sources.values().stream().anyMatch(k -> FUNCTIONAL.equals(k) || BOTH.equals(k));
    }
}
