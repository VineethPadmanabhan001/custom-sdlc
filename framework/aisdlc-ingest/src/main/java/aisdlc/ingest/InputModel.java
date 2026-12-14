package aisdlc.ingest;

import aisdlc.core.AisdlcException;
import aisdlc.core.Ids;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The extra sources of a feature (DD-26), read from {@code docs/aisdlc/<f>/inputs/<name>/manifest.json}. A source's
 * chunk IDs here are qualified, {@code <name>/<slug>} (T-7); the design's stay unqualified.
 */
public final class InputModel {

    /** {@link Source#changed()} when the file at the origin has another SHA-256 than when it was added. */
    public static final String CHANGED = "changed since it was added";
    /** {@link Source#changed()} when the file at the origin is gone. */
    public static final String GONE = "no longer at its path";

    private static final Pattern QUALIFIED = Pattern.compile("([a-z0-9][a-z0-9-]*)/([a-z0-9]+(?:-[a-z0-9]+)*)");

    /**
     * One source. {@code chunks} in document order; {@code changed} is null when the origin file is as it was added
     * (and for a URL), else {@link #CHANGED} or {@link #GONE}.
     */
    public record Source(String name, String kind, String format, Manifest.Origin origin, List<Chunk> chunks,
                         int imagesNeedingDescription, String changed) {
    }

    /** One chunk: its qualified ID, heading, file (relative to the repo root, forward slashes) and last status. */
    public record Chunk(String id, String heading, String file, String status) {
    }

    /** A qualified chunk ID taken apart: the source's name and the chunk's ID within the source. */
    public record Ref(String name, String slug) {
    }

    private InputModel() {
    }

    /** Every source of the feature, sorted by name; empty when it has none. */
    public static List<Source> load(Path repoRoot, String feature) {
        Paths paths = new Paths(repoRoot);
        List<Source> out = new ArrayList<>();
        for (Map.Entry<String, Manifest> e : manifests(paths, feature, true).entrySet()) {
            out.add(source(paths, feature, e.getKey(), e.getValue()));
        }
        return List.copyOf(out);
    }

    /** The source of that name, if the feature has one. */
    public static Optional<Source> find(Path repoRoot, String feature, String name) {
        if (!InputNames.isValid(name)) {
            return Optional.empty();
        }
        Paths paths = new Paths(repoRoot);
        Path file = paths.inputManifest(feature, name);
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        return Optional.of(source(paths, feature, name, read(paths, file)));
    }

    /** The chunks of every source, sources by name, chunks in document order. */
    public static List<Chunk> allChunks(Path repoRoot, String feature) {
        List<Chunk> out = new ArrayList<>();
        for (Source s : load(repoRoot, feature)) {
            out.addAll(s.chunks());
        }
        return List.copyOf(out);
    }

    /** True for an extra source's chunk ID, {@code <name>/<slug>}; false for a design chunk ID. */
    public static boolean isQualified(String chunkId) {
        if (chunkId == null) {
            return false;
        }
        var m = QUALIFIED.matcher(chunkId);
        return m.matches() && InputNames.isValid(m.group(1)) && ChunkIds.isValid(m.group(2));
    }

    /** Takes a qualified chunk ID apart; exit 2 when it is not one. */
    public static Ref split(String qualified) {
        if (!isQualified(qualified)) {
            throw AisdlcException.usage("not a chunk ID of an extra source (<name>/<chunk>): " + qualified);
        }
        int slash = qualified.indexOf('/');
        return new Ref(qualified.substring(0, slash), qualified.substring(slash + 1));
    }

    // ---- package-private: shared with InputService ----

    /**
     * The manifests under {@code inputs/}, by folder name in order. A folder with no {@code manifest.json} is left
     * out; an unreadable manifest is exit 2 when {@code strict}, else left out.
     */
    static Map<String, Manifest> manifests(Paths paths, String feature, boolean strict) {
        Map<String, Manifest> out = new LinkedHashMap<>();
        for (String name : folders(paths, feature)) {
            Path file = paths.inputManifest(feature, name);
            if (!Files.isRegularFile(file)) {
                continue;
            }
            try {
                out.put(name, read(paths, file));
            } catch (AisdlcException e) {
                if (strict) {
                    throw e;
                }
            }
        }
        return out;
    }

    /** The names of the folders under {@code inputs/} that are valid source names, sorted. */
    static List<String> folders(Paths paths, String feature) {
        Path dir = paths.inputsDir(feature);
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(Files::isDirectory).map(p -> p.getFileName().toString()).filter(InputNames::isValid)
                    .sorted().toList();
        } catch (IOException e) {
            throw AisdlcException.internal("cannot list " + dir + ": " + e.getMessage(), e);
        }
    }

    /** Reads a source's manifest; exit 2 when it is not JSON or has another schema. */
    static Manifest read(Paths paths, Path file) {
        Manifest m = Json.read(file, Manifest.class);
        if (m.schema != Manifest.SCHEMA) {
            throw AisdlcException.usage(paths.rel(file) + " has schema " + m.schema + "; this jar reads " + Manifest.SCHEMA);
        }
        return m;
    }

    /** The file an origin names: its path, else (when that is gone) its path inside this repo; null when neither is there. */
    static Path originFile(Paths paths, Manifest.Origin o) {
        if (o == null) {
            return null;
        }
        if (o.path != null) {
            try {
                Path p = Path.of(o.path);
                if (Files.isRegularFile(p)) {
                    return p;
                }
            } catch (InvalidPathException e) {
                // not a path on this machine: try the repo path
            }
        }
        if (o.repoPath != null) {
            Path p = paths.root().resolve(o.repoPath).normalize();
            if (p.startsWith(paths.root()) && Files.isRegularFile(p)) {
                return p;
            }
        }
        return null;
    }

    private static Source source(Paths paths, String feature, String name, Manifest m) {
        Path dir = paths.inputDir(feature, name);
        List<Chunk> chunks = new ArrayList<>();
        for (Manifest.ChunkEntry e : m.chunks) {
            chunks.add(new Chunk(InputService.qualified(name, e.id), e.heading, paths.rel(dir.resolve(e.file)), e.status));
        }
        int images = (int) m.images.stream().filter(i -> i.needsDescription).count();
        return new Source(name, m.kind, m.format, m.origin, List.copyOf(chunks), images, changed(paths, m.origin));
    }

    private static String changed(Paths paths, Manifest.Origin o) {
        if (o == null || (o.path == null && o.repoPath == null)) {
            return null;
        }
        Path file = originFile(paths, o);
        if (file == null) {
            return GONE;
        }
        return Ids.sha256(file).equals(o.sha256) ? null : CHANGED;
    }
}
