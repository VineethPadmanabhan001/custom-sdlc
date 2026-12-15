package aisdlc.ingest;

import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.Feature;
import aisdlc.core.Ids;
import aisdlc.core.Paths;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * {@code aisdlc input add} and {@code input remove} (DD-26): extra documents into
 * {@code docs/aisdlc/<feature>/inputs/<name>/} ({@code manifest.json}, {@code text.md}, {@code chunks/<slug>.md},
 * {@code images/}), read with the design's chunking, IDs and re-ingest (DD-12). Each file is one source. A chunk's ID
 * in the manifest is its slug; everywhere else it is qualified, {@code <name>/<slug>} (T-7).
 *
 * <p>The service writes only under {@code inputs/}: it records nothing in the feature state (the engine does) and
 * never touches {@code design/}.
 */
public final class InputService {

    /** The kinds of a source. */
    public static final List<String> KINDS = List.of("functional", "technical", "both");
    /** The kind of a new source when none is given. */
    public static final String DEFAULT_KIND = "both";
    /** The name of the whole text in a source folder. */
    public static final String TEXT_FILE = "text.md";

    private final Paths paths;
    private final Clock clock;
    private final InputSettings settings;

    /** A service with the system clock and the default settings. */
    public InputService(Path repoRoot) {
        this(repoRoot, Clock.system(), InputSettings.DEFAULTS);
    }

    /** A service for the repo, with the clock its timestamps come from and the {@code inputs.*} settings. */
    public InputService(Path repoRoot, Clock clock, InputSettings settings) {
        this.paths = new Paths(repoRoot);
        this.clock = clock;
        this.settings = settings;
    }

    /**
     * One source added or added again. {@code origin} is the file's path or the URL; {@code changedChunks} and
     * {@code removedChunks} are qualified chunk IDs (both empty on a first add).
     */
    public record Added(String name, String kind, String format, String origin, int chunks, boolean reAdded,
                        List<String> changedChunks, List<String> removedChunks, int imagesNeedingDescription) {

        /** The fields in order, for JSON output. */
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", name);
            m.put("kind", kind);
            m.put("format", format);
            m.put("origin", origin);
            m.put("chunks", chunks);
            m.put("reAdded", reAdded);
            m.put("changedChunks", changedChunks);
            m.put("removedChunks", removedChunks);
            m.put("imagesNeedingDescription", imagesNeedingDescription);
            return m;
        }
    }

    /** A file or folder not added, and why. */
    public record Skipped(String path, String reason) {
    }

    /** What one {@code input add} did. */
    public record AddResult(List<Added> added, List<Skipped> skipped) {

        /** {@code added} and {@code skipped}, for JSON output. */
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("added", added.stream().map(Added::toMap).toList());
            List<Map<String, Object>> s = new ArrayList<>();
            for (Skipped k : skipped) {
                Map<String, Object> e = new LinkedHashMap<>();
                e.put("path", k.path());
                e.put("reason", k.reason());
                s.add(e);
            }
            m.put("skipped", s);
            return m;
        }
    }

    /** A source removed, with the qualified IDs of the chunks it had. */
    public record Removed(String name, List<String> qualifiedChunkIds) {
    }

    /** The chunk ID used outside the source's own folder: {@code <name>/<slug>}. */
    public static String qualified(String name, String slug) {
        return name + "/" + slug;
    }

    /** As {@link #add(String, List, String, String, Path)}, relative paths from the current folder. */
    public AddResult add(String feature, List<String> paths, String kind, String name) {
        return add(feature, paths, kind, name, Path.of(""));
    }

    /**
     * Adds files and folders as sources. A path may be wrapped in quotes. A folder gives its top-level files, sorted by
     * name. {@code kind} is {@code functional}, {@code technical} or {@code both} (null: {@code both}, or the kind the
     * source has when it is added again). {@code name} is for a single file. A file not read (its format, its size, a
     * missing path, a file its reader refuses) is skipped with the reason; when the command names exactly one path and
     * that path is the file, it is exit 2 instead. A file added before (the same path) or {@code name} of an existing
     * source is a re-add: chunks keep their IDs where the text matches.
     */
    public AddResult add(String feature, List<String> paths, String kind, String name, Path base) {
        Feature.require(feature);
        String k = kind(kind);
        if (name != null) {
            InputNames.require(name);
        }
        if (paths == null || paths.isEmpty()) {
            throw AisdlcException.usage("name a file or folder to add");
        }
        Path dir = (base == null ? Path.of("") : base).toAbsolutePath().normalize();
        boolean one = paths.size() == 1;
        boolean namedFile = false;
        List<Skipped> skipped = new ArrayList<>();
        Set<Path> files = new LinkedHashSet<>();
        for (String raw : paths) {
            String text = unquote(raw);
            Path p = resolve(dir, text);
            if (p == null || !Files.exists(p)) {
                String reason = "no such file or folder: " + text;
                if (one) {
                    throw AisdlcException.usage(reason);
                }
                skipped.add(new Skipped(text, reason));
            } else if (Files.isDirectory(p)) {
                List<Path> inFolder = topLevelFiles(p);
                if (inFolder.isEmpty()) {
                    skipped.add(new Skipped(p.toString(), "the folder has no files"));
                }
                for (Path f : inFolder) {
                    String why = problem(f);
                    if (why != null) {
                        skipped.add(new Skipped(f.toString(), why));
                    } else {
                        files.add(f);
                    }
                }
            } else {
                namedFile = one;
                String why = problem(p);
                if (why != null && one) {
                    throw AisdlcException.usage(why);
                }
                if (why != null) {
                    skipped.add(new Skipped(p.toString(), why));
                } else {
                    files.add(p);
                }
            }
        }
        if (name != null && files.size() != 1) {
            throw AisdlcException.usage("--name is for a single file; this command gives " + files.size() + " files");
        }

        Map<String, Manifest> existing = InputModel.manifests(this.paths, feature, false);
        Set<String> taken = new HashSet<>(InputModel.folders(this.paths, feature));
        List<Added> added = new ArrayList<>();
        for (Path f : files) {
            String sourceName = name != null ? name : byOrigin(existing, f);
            if (sourceName == null) {
                sourceName = InputNames.unique(InputNames.fromFile(f.getFileName().toString()), taken);
            }
            Doc doc;
            try {
                doc = Readers.read(f, settings);
                if (doc.blocks().isEmpty()) {
                    throw AisdlcException.usage(f.getFileName() + " has no headings, text or tables to read");
                }
            } catch (AisdlcException e) {
                if (namedFile || e.exitCode() != AisdlcException.USAGE) {
                    throw e;
                }
                skipped.add(new Skipped(f.toString(), e.getMessage()));
                continue;
            }
            Manifest.Origin origin = new Manifest.Origin();
            origin.path = f.toString();
            origin.repoPath = f.startsWith(this.paths.root()) ? this.paths.rel(f) : null;
            origin.sha256 = Ids.sha256(f);
            Written w = write(feature, sourceName, kind == null ? null : k, Readers.format(f), origin,
                    f.getFileName().toString(), doc);
            taken.add(sourceName);
            existing.put(sourceName, w.manifest());
            added.add(w.added());
        }
        return new AddResult(List.copyOf(added), List.copyOf(skipped));
    }

    /**
     * Adds a page the engine has already fetched (its allow list decides, O-105), as a source of format {@code url}
     * read as Markdown. The name is {@code name}, else that of the source with the same URL (a re-add), else one made
     * from the URL's host and last path segment.
     */
    public Added addText(String feature, String url, String text, String kind, String name) {
        Feature.require(feature);
        String k = kind(kind);
        if (name != null) {
            InputNames.require(name);
        }
        if (url == null || url.isBlank()) {
            throw AisdlcException.usage("the URL of the page is required");
        }
        String u = url.strip();
        Doc doc = MarkdownReader.parse(text == null ? "" : text);
        if (doc.blocks().isEmpty()) {
            throw AisdlcException.usage(u + " gave no text to add");
        }
        Map<String, Manifest> existing = InputModel.manifests(paths, feature, false);
        String sourceName = name;
        if (sourceName == null) {
            for (Map.Entry<String, Manifest> e : existing.entrySet()) {
                if (e.getValue().origin != null && u.equals(e.getValue().origin.url)) {
                    sourceName = e.getKey();
                }
            }
        }
        if (sourceName == null) {
            sourceName = InputNames.unique(urlName(u), new HashSet<>(InputModel.folders(paths, feature)));
        }
        Manifest.Origin origin = new Manifest.Origin();
        origin.url = u;
        origin.sha256 = Ids.sha256(text);
        origin.fetchedAt = clock.iso();
        return write(feature, sourceName, kind == null ? null : k, Readers.URL, origin, u, doc).added();
    }

    /**
     * Adds a source the jar wrote itself (slice 2, DD-30: a linked feature's input, built from its home feature's files),
     * read as Markdown, format {@code md}. {@code originFile} is the file outside this repo it mostly comes from, or null:
     * with it, "changed since it was added" compares that file's SHA-256, as for any file. {@code label} names where the
     * text came from ({@code source.fileName}). A source of that name already there is a re-add: chunks keep their IDs
     * where the text matches.
     */
    public Added addDerived(String feature, String name, String kind, String text, Path originFile, String label) {
        Feature.require(feature);
        String k = kind(kind);
        InputNames.require(name);
        Doc doc = MarkdownReader.parse(text == null ? "" : text);
        if (doc.blocks().isEmpty()) {
            throw AisdlcException.usage("the text of source " + name + " is empty");
        }
        Manifest.Origin origin = new Manifest.Origin();
        Path file = originFile == null ? null : originFile.toAbsolutePath().normalize();
        if (file != null && Files.isRegularFile(file)) {
            origin.path = file.toString();
            origin.repoPath = file.startsWith(paths.root()) ? paths.rel(file) : null;
            origin.sha256 = Ids.sha256(file);
        } else {
            origin.sha256 = Ids.sha256(text);
        }
        return write(feature, name, k, Readers.MD, origin, label, doc).added();
    }

    /** Deletes the source's folder and returns the qualified IDs of the chunks it had; exit 2 when there is none. */
    public Removed remove(String feature, String name) {
        Feature.require(feature);
        if (InputNames.RESERVED.equals(name)) {
            throw AisdlcException.usage("the design is not an extra source: ingest it again to change it");
        }
        if (!InputNames.isValid(name) || !Files.isDirectory(paths.inputDir(feature, name))) {
            throw AisdlcException.usage("no source named " + name);
        }
        Path dir = paths.inputDir(feature, name);
        List<String> ids = new ArrayList<>();
        Path file = paths.inputManifest(feature, name);
        if (Files.isRegularFile(file)) {
            try {
                for (Manifest.ChunkEntry c : InputModel.read(paths, file).chunks) {
                    ids.add(qualified(name, c.id));
                }
            } catch (AisdlcException e) {
                // an unreadable manifest: the folder goes all the same
            }
        }
        deleteTree(dir);
        return new Removed(name, List.copyOf(ids));
    }

    /** Every source of the feature, sorted by name. */
    public List<InputModel.Source> list(String feature) {
        Feature.require(feature);
        return InputModel.load(paths.root(), feature);
    }

    /**
     * The SHA-256 of every file under {@code inputs/}, keyed by its path relative to the feature folder with forward
     * slashes (such as {@code inputs/ia/manifest.json}), sorted by path. The engine keeps it to notice hand edits (T-35).
     */
    public Map<String, String> fileHashes(String feature) {
        Path featureDir = paths.featureDir(feature);
        Path inputs = paths.inputsDir(feature);
        Map<String, String> sorted = new TreeMap<>();
        if (Files.isDirectory(inputs)) {
            try (Stream<Path> s = Files.walk(inputs)) {
                for (Path p : s.filter(Files::isRegularFile).toList()) {
                    sorted.put(featureDir.relativize(p).toString().replace('\\', '/'), Ids.sha256(p));
                }
            } catch (IOException e) {
                throw AisdlcException.internal("cannot list " + inputs + ": " + e.getMessage(), e);
            }
        }
        return new LinkedHashMap<>(sorted);
    }

    // ---- writing ----

    private record Written(Added added, Manifest manifest) {
    }

    /**
     * Reads the source's previous manifest, matches the chunks against it, and writes the folder. A null {@code kind}
     * keeps the kind of a source added again, and is {@code both} for a new one. {@code addedAt} is kept on a re-add.
     */
    private Written write(String feature, String name, String kind, String format, Manifest.Origin origin,
                          String sourceFileName, Doc doc) {
        Path dir = paths.inputDir(feature, name);
        Path manifestFile = paths.inputManifest(feature, name);
        Manifest previous = previous(manifestFile, name);

        SourceFiles.Built built = SourceFiles.build(doc, previous == null ? List.of() : previous.chunks);
        String now = clock.iso();
        Manifest m = new Manifest();
        m.name = name;
        m.kind = kind != null ? kind : previous != null && previous.kind != null ? previous.kind : DEFAULT_KIND;
        m.format = format;
        origin.addedAt = previous != null && previous.origin != null && previous.origin.addedAt != null
                ? previous.origin.addedAt : now;
        m.origin = origin;
        m.source.fileName = sourceFileName;
        m.source.sha256 = origin.sha256;
        m.ingestedAt = now;
        m.chunks.addAll(built.chunks());
        m.removedChunks.addAll(built.removed());
        m.images.addAll(built.images());
        SourceFiles.write(dir, dir.resolve(TEXT_FILE), manifestFile, doc, built.chunkTexts(), m);

        List<String> changed = m.chunks.stream().filter(c -> Manifest.CHANGED.equals(c.status))
                .map(c -> qualified(name, c.id)).toList();
        List<String> removed = m.removedChunks.stream().map(id -> qualified(name, id)).toList();
        int images = (int) m.images.stream().filter(i -> i.needsDescription).count();
        String originText = origin.url != null ? origin.url : origin.path;
        Added a = new Added(name, m.kind, format, originText, m.chunks.size(), previous != null, changed, removed, images);
        return new Written(a, m);
    }

    private Manifest previous(Path manifestFile, String name) {
        if (!Files.isRegularFile(manifestFile)) {
            return null;
        }
        try {
            return InputModel.read(paths, manifestFile);
        } catch (AisdlcException e) {
            throw AisdlcException.usage("cannot read the earlier " + paths.rel(manifestFile) + " (" + e.getMessage()
                    + "); run aisdlc input remove " + name + " and add it again");
        }
    }

    // ---- helpers ----

    private static String kind(String kind) {
        if (kind == null) {
            return DEFAULT_KIND;
        }
        String k = kind.strip().toLowerCase(Locale.ROOT);
        if (!KINDS.contains(k)) {
            throw AisdlcException.usage("--kind must be functional, technical or both, not '" + kind + "'");
        }
        return k;
    }

    /**
     * The path as typed, without one pair of surrounding quotes and the spaces around them. A lone {@code "} at
     * either end goes too: Windows passes {@code "C:\My docs\"} as {@code C:\My docs"}, and no Windows file name holds
     * a {@code "}.
     */
    static String unquote(String raw) {
        String s = raw == null ? "" : raw.strip();
        if (s.length() >= 2 && (s.charAt(0) == '"' || s.charAt(0) == '\'') && s.charAt(s.length() - 1) == s.charAt(0)) {
            return s.substring(1, s.length() - 1).strip();
        }
        if (s.startsWith("\"")) {
            s = s.substring(1).strip();
        }
        if (s.endsWith("\"")) {
            s = s.substring(0, s.length() - 1).strip();
        }
        return s;
    }

    private static Path resolve(Path dir, String text) {
        if (text.isEmpty()) {
            return null;
        }
        try {
            Path p = Path.of(text);
            return (p.isAbsolute() ? p : dir.resolve(p)).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            return null;
        }
    }

    private static List<Path> topLevelFiles(Path folder) {
        try (Stream<Path> s = Files.list(folder)) {
            return s.filter(Files::isRegularFile)
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
        } catch (IOException e) {
            throw AisdlcException.usage("cannot list " + folder + ": " + e.getMessage());
        }
    }

    /** Why the file is not read, or null when it is. */
    private String problem(Path file) {
        String fileName = file.getFileName().toString();
        if (!Files.isRegularFile(file)) {
            return fileName + " is not a regular file";
        }
        if (fileName.startsWith("~$")) {
            return fileName + ": an Office lock file (the document is open), not a document";
        }
        if (Readers.format(file) == null) {
            return Readers.refusal(file);
        }
        try {
            if (Files.size(file) > settings.maxFileBytes()) {
                return fileName + " is over inputs.maxFileMb (" + settings.maxFileMb() + " MB)";
            }
        } catch (IOException e) {
            return "cannot read " + fileName + ": " + e.getMessage();
        }
        return null;
    }

    /** The name of the source that was added from this file before (the same path, or the same path in the repo). */
    private String byOrigin(Map<String, Manifest> existing, Path file) {
        String repoPath = file.startsWith(paths.root()) ? paths.rel(file) : null;
        for (Map.Entry<String, Manifest> e : existing.entrySet()) {
            Manifest.Origin o = e.getValue().origin;
            if (o == null) {
                continue;
            }
            if (o.path != null && samePath(o.path, file)) {
                return e.getKey();
            }
            if (o.repoPath != null && o.repoPath.equals(repoPath)) {
                return e.getKey();
            }
        }
        return null;
    }

    private static boolean samePath(String recorded, Path file) {
        try {
            return Path.of(recorded).toAbsolutePath().normalize().equals(file);
        } catch (InvalidPathException e) {
            return false;
        }
    }

    /** A name from a URL: its host (without {@code www.}) and its last path segment (without an extension). */
    static String urlName(String url) {
        String host = "";
        String segment = "";
        try {
            URI u = new URI(url);
            host = u.getHost() == null ? "" : u.getHost().replaceFirst("^www\\.", "");
            String path = u.getPath() == null ? "" : u.getPath();
            for (String part : path.split("/")) {
                if (!part.isBlank()) {
                    segment = part;
                }
            }
        } catch (URISyntaxException e) {
            return InputNames.slug(url);
        }
        int dot = segment.lastIndexOf('.');
        if (dot > 0) {
            segment = segment.substring(0, dot);
        }
        return InputNames.slug(host + "-" + segment);
    }

    private static void deleteTree(Path dir) {
        try (Stream<Path> s = Files.walk(dir)) {
            for (Path p : s.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(p);
            }
        } catch (IOException e) {
            throw AisdlcException.internal("cannot delete " + dir + ": " + e.getMessage(), e);
        }
    }
}
