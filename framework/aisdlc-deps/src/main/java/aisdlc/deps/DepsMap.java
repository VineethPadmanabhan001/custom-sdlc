package aisdlc.deps;

import aisdlc.core.Clock;
import aisdlc.core.Config;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.ProcessRunner;
import aisdlc.core.TextFiles;
import aisdlc.core.UserHome;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.stream.Stream;

/**
 * The internal dependency map (DD-29; slice 2 spec section 9.1). The only writer of {@code .aisdlc/local/deps.md},
 * {@code .aisdlc/local/deps.json} and the derived cache {@code <user home>\cache\deps\}.
 *
 * <p><b>For the engine</b> (WP62): {@code DepsMap.forRepo(root, config, runner).build()} builds and writes the map and
 * returns a {@link Result}. It never throws for a Maven failure: {@link Result#failed()} is then true and
 * {@link Result#summary()} says what went wrong, for {@code deps.failed} ({@code infrastructure}). {@link #read(Paths)}
 * gives the stored map, and {@link #pomSha256(Path)} the hash its header holds, so a caller can tell a stale map.
 *
 * <p>What a build does:
 * <ol>
 *   <li>The graph: {@code dependency:tree} in the repo ({@link DependencyTree}); the lines whose group starts with one of
 *       {@code deps.internalGroups} are kept, at the version and scope the service resolves. The service's own modules
 *       are not.</li>
 *   <li>The walk (T-29): the service's parent chain and imported BOMs, then each internal artifact of the tree, then
 *       each internal artifact's own parent chain and imported BOMs, nearest first, up to {@code deps.maxDepth} and
 *       {@code deps.maxArtifacts}; what a limit cut is listed. Each POM comes from the local Maven repository, else
 *       through {@code dependency:get ...:pom -Dtransitive=false}; a version written as a property is looked up in the
 *       chain's {@code <properties>}, and one that is not found is listed as "version not resolved".</li>
 *   <li>The API of each internal library (T-13), in {@link ApiCache}: the sources jar, or the signatures {@code javap}
 *       gives, or neither ({@code deps.api}: {@code auto} and {@code sources} try the sources first, {@code signatures}
 *       goes straight to {@code javap}).</li>
 *   <li>The map: {@code deps.md} for agents and people, {@code deps.json} for the jar.</li>
 * </ol>
 */
public final class DepsMap {

    public static final int SCHEMA = 1;
    /** The API modes {@code deps.api} may name. */
    public static final List<String> API_MODES = List.of("auto", "sources", "signatures");
    /** The most cut entries kept in the map; the count says how many there were. */
    static final int MAX_CUT_LISTED = 100;
    /** The longest parent chain read for properties. */
    private static final int MAX_CHAIN = 12;

    /** How an artifact is reached. */
    public enum Kind {
        PARENT("parent"), DEPENDENCY("dependency"), BOM("bom");

        private final String word;

        Kind(String word) {
            this.word = word;
        }

        public String word() {
            return word;
        }

        static Kind fromWord(String w) {
            for (Kind k : values()) {
                if (k.word.equals(w)) {
                    return k;
                }
            }
            return DEPENDENCY;
        }
    }

    /** What the cache holds of an artifact's API. A parent and a BOM have no API: their POM is the content. */
    public enum Api {
        SOURCES("sources"), SIGNATURES("signatures only"), NONE("no API listed"), POM("POM only");

        private final String word;

        Api(String word) {
            this.word = word;
        }

        public String word() {
            return word;
        }

        static Api fromWord(String w) {
            for (Api a : values()) {
                if (a.word.equals(w)) {
                    return a;
                }
            }
            return NONE;
        }
    }

    /** How a build ended. */
    public enum Outcome {
        /** Every internal artifact found was mapped. */
        BUILT("built"),
        /** The map was built, but something did not resolve: see {@link Result#missing()}. */
        PARTIAL("partial"),
        /** Maven did not run, or the tree did not resolve: see {@link Result#failure()}. The map holds what was found. */
        FAILED("failed"),
        /** {@code deps.internalGroups} is empty: nothing was run or written. */
        NOT_CONFIGURED("not configured"),
        /** The repo has no {@code pom.xml}: nothing was run or written. */
        NO_POM("no pom");

        private final String word;

        Outcome(String word) {
            this.word = word;
        }

        public String word() {
            return word;
        }

        static Outcome fromWord(String w) {
            for (Outcome o : values()) {
                if (o.word.equals(w)) {
                    return o;
                }
            }
            return FAILED;
        }
    }

    /**
     * One line of the map. {@code via} is {@code g:a} of what brought it in (the service's POM, the tree line above, the
     * POM that names it as parent or BOM); {@code depth} is its distance from the service; {@code cache} is its folder
     * under the cache root ({@code g/a/v}); {@code readme} the first line of its README (sources only); {@code packages}
     * its top-level packages; {@code note} why there is no API, or what a limit cut.
     */
    public record Artifact(String groupId, String artifactId, String version, String scope, Kind kind, String via, int depth,
                           Api api, String cache, String readme, List<String> packages, String note) {

        public Artifact {
            packages = packages == null ? List.of() : List.copyOf(packages);
        }

        public Coords coords() {
            return new Coords(groupId, artifactId, version);
        }
    }

    /** Something the walk found but could not map: {@code coordinates} as written ({@code g:a:v}, the version maybe a property). */
    public record Missing(String coordinates, Kind kind, String via, String reason) {
    }

    /** Something a limit kept out: {@code limit} is {@code deps.maxDepth} or {@code deps.maxArtifacts}. */
    public record Cut(String coordinates, Kind kind, String via, String limit) {
    }

    /**
     * A built (or stored) map. {@code failure} is null unless Maven did not run or the tree did not resolve;
     * {@code cutTotal} counts every cut, {@code cut} lists the first {@link #MAX_CUT_LISTED}.
     */
    public record Result(Outcome outcome, String builtAt, String pomSha256, List<String> internalGroups, String api,
                         String cacheRoot, List<Artifact> artifacts, List<Missing> missing, List<Cut> cut, int cutTotal,
                         String failure, List<String> warnings) {

        public Result {
            internalGroups = internalGroups == null ? List.of() : List.copyOf(internalGroups);
            artifacts = artifacts == null ? List.of() : List.copyOf(artifacts);
            missing = missing == null ? List.of() : List.copyOf(missing);
            cut = cut == null ? List.of() : List.copyOf(cut);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }

        /** True when the map is incomplete: Maven failed, or something did not resolve (the engine's {@code deps.failed}). */
        public boolean failed() {
            return outcome == Outcome.FAILED || outcome == Outcome.PARTIAL;
        }

        /** True when a map was written (built, partial or failed). */
        public boolean written() {
            return outcome == Outcome.BUILT || outcome == Outcome.PARTIAL || outcome == Outcome.FAILED;
        }

        public long count(Kind kind) {
            return artifacts.stream().filter(a -> a.kind() == kind).count();
        }

        public long count(Api api) {
            return artifacts.stream().filter(a -> a.api() == api).count();
        }

        /** {@code 6 artifacts (3 parents, 1 BOM, 2 dependencies)}. */
        public String counts() {
            return plural(artifacts.size(), "artifact", "artifacts") + " (" + plural(count(Kind.PARENT), "parent", "parents") + ", "
                    + plural(count(Kind.BOM), "BOM", "BOMs") + ", " + plural(count(Kind.DEPENDENCY), "dependency", "dependencies") + ")";
        }

        /** One line: the outcome, the counts, and the failure or the first missing item. */
        public String summary() {
            return switch (outcome) {
                case NOT_CONFIGURED -> "dependency map not built: deps.internalGroups is empty";
                case NO_POM -> "dependency map not built: the repo has no pom.xml";
                default -> "dependency map " + outcome.word() + ": " + counts() + ", " + missing.size() + " missing, " + cutTotal + " cut"
                        + (failure != null ? "; " + failure
                        : !missing.isEmpty() ? "; " + missing.get(0).coordinates() + ": " + missing.get(0).reason() : "");
            };
        }
    }

    /** The settings of a build: {@code deps.internalGroups}, {@code deps.maxDepth}, {@code deps.maxArtifacts}, {@code deps.api}. */
    public record Settings(List<String> internalGroups, int maxDepth, int maxArtifacts, String api) {

        public Settings {
            internalGroups = internalGroups == null ? List.of()
                    : internalGroups.stream().filter(g -> g != null && !g.isBlank()).map(String::strip).toList();
        }

        public static Settings of(Config config) {
            return new Settings(config.getStringList("deps.internalGroups"), config.getInt("deps.maxDepth", 4),
                    config.getInt("deps.maxArtifacts", 40), config.getString("deps.api", "auto"));
        }
    }

    private final Path repoRoot;
    private final Paths paths;
    private final Settings settings;
    private final Maven maven;
    private final Path cacheRoot;
    private final Clock clock;
    private final Path tmpDir;

    /**
     * @param cacheRoot the derived cache, {@code <user home>\cache\deps} for real
     * @param tmpDir    where the tree's output file goes for the length of the run
     */
    public DepsMap(Path repoRoot, Settings settings, Maven maven, Path cacheRoot, Clock clock, Path tmpDir) {
        this.repoRoot = repoRoot;
        this.paths = new Paths(repoRoot);
        this.settings = settings;
        this.maven = maven;
        this.cacheRoot = cacheRoot.toAbsolutePath().normalize();
        this.clock = clock;
        this.tmpDir = tmpDir;
    }

    /** The real map of a repo: its Maven, the user home's cache, the system clock, {@code .aisdlc/local} for the tree's file. */
    public static DepsMap forRepo(Path repoRoot, Config config, ProcessRunner runner) {
        return new DepsMap(repoRoot, Settings.of(config), Maven.forRepo(repoRoot, config, runner),
                UserHome.fromEnvironment().depsCacheDir(), Clock.system(), new Paths(repoRoot).localDir());
    }

    public Path cacheRoot() {
        return cacheRoot;
    }

    // ---- the build ----

    /** Builds the map and writes it (unless not configured or no POM). Never throws for a Maven failure. */
    public Result build() {
        String at = clock.iso();
        String api = settings.api() == null ? "auto" : settings.api().strip().toLowerCase(Locale.ROOT);
        List<String> warnings = new ArrayList<>();
        if (!API_MODES.contains(api)) {
            warnings.add("deps.api '" + settings.api() + "' is not auto, sources or signatures; auto is used");
            api = "auto";
        }
        if (settings.internalGroups().isEmpty()) {
            return new Result(Outcome.NOT_CONFIGURED, at, null, List.of(), api, cacheRoot.toString(), null, null, null, 0, null, warnings);
        }
        Path pomFile = repoRoot.resolve("pom.xml");
        if (!Files.isRegularFile(pomFile)) {
            return new Result(Outcome.NO_POM, at, null, settings.internalGroups(), api, cacheRoot.toString(), null, null, null, 0,
                    null, warnings);
        }
        Walk walk = new Walk(api, warnings);
        String sha = pomSha256(repoRoot);
        Pom service;
        try {
            service = Pom.read(pomFile);
        } catch (IllegalArgumentException e) {
            walk.failure = "the service's pom.xml cannot be read: " + e.getMessage();
            return write(walk.result(at, sha));
        }
        try {
            walk.links(service, 0, service.coords().key());
            DependencyTree.Tree tree = walk.mavenStopped ? new DependencyTree.Tree(List.of(), List.of(), walk.failure, false)
                    : DependencyTree.run(maven, tmpDir);
            if (!tree.ok()) {
                walk.failure = walk.failure != null ? walk.failure : tree.failure();
                walk.mavenStopped |= !tree.mavenRan();
            }
            Set<String> modules = new HashSet<>();
            tree.modules().forEach(m -> modules.add(m.groupId() + ":" + m.artifactId()));
            for (DependencyTree.Node n : tree.nodes()) {
                if (!Coords.internal(n.groupId(), settings.internalGroups()) || modules.contains(n.groupId() + ":" + n.artifactId())) {
                    continue;
                }
                walk.offer(new Candidate(Kind.DEPENDENCY, n.groupId(), n.artifactId(), n.version(), n.version(), n.scope(), n.type(),
                        n.classifier(), n.via(), n.depth()));
            }
            walk.run();
        } catch (RuntimeException e) {
            // the map never stops the workflow: an unexpected stop is a failed map that keeps what it found
            walk.failure = "the map stopped with " + e.getClass().getSimpleName() + (walk.failure == null ? "" : " after: " + walk.failure);
        }
        return write(walk.result(at, sha));
    }

    /** One artifact the walk may map: {@code rawVersion} as written, {@code version} resolved (null when it could not be). */
    private record Candidate(Kind kind, String groupId, String artifactId, String rawVersion, String version, String scope,
                             String type, String classifier, String via, int depth) {

        String written() {
            return groupId + ":" + artifactId + ":" + (version != null ? version : rawVersion == null ? "(no version)" : rawVersion);
        }
    }

    private record Queued(Candidate candidate, long seq) {
    }

    /** A POM read for the walk, and its file. */
    private record Loaded(Pom pom, Path file) {
    }

    /** The state of one build. */
    private final class Walk {
        final String api;
        final List<String> warnings;
        final List<Artifact> artifacts = new ArrayList<>();
        final List<Missing> missing = new ArrayList<>();
        final List<Cut> cut = new ArrayList<>();
        int cutTotal;
        final Set<String> seen = new HashSet<>();
        final Set<String> missingSeen = new HashSet<>();
        final Map<String, Loaded> poms = new HashMap<>();
        final Map<String, String> pomFailures = new HashMap<>();
        /** Nearest first, then in the order offered: the walk is breadth first, so the limits keep the nearest artifacts. */
        final PriorityQueue<Queued> queue = new PriorityQueue<>(
                Comparator.comparingInt((Queued q) -> q.candidate().depth()).thenComparingLong(Queued::seq));
        final ApiCache cache;
        long seq;
        String failure;
        boolean mavenStopped;

        Walk(String api, List<String> warnings) {
            this.api = api;
            this.warnings = warnings;
            this.cache = new ApiCache(maven, cacheRoot, clock);
        }

        void offer(Candidate c) {
            queue.add(new Queued(c, seq++));
        }

        /** Offers the internal parent and the internal imported BOMs of a POM at {@code depth}, one level further out. */
        void links(Pom pom, int depth, String via) {
            List<Map<String, String>> chain = pom.imports().isEmpty() ? List.of() : chain(pom);
            Coords p = pom.parent();
            if (p != null && Coords.internal(p.groupId(), settings.internalGroups())) {
                // the parent's version can use only the POM's own properties: the parent is not read yet
                String v = Pom.resolve(p.version(), List.of(pom.properties(), Map.of()));
                offer(new Candidate(Kind.PARENT, p.groupId(), p.artifactId(), p.version(), v, null, "pom", null, via, depth + 1));
            }
            for (Coords imp : pom.imports()) {
                String g = Pom.resolve(imp.groupId(), chain);
                String a = Pom.resolve(imp.artifactId(), chain);
                if (g == null || a == null || !Coords.internal(g, settings.internalGroups())) {
                    continue;
                }
                offer(new Candidate(Kind.BOM, g, a, imp.version(), Pom.resolve(imp.version(), chain), "import", "pom", null, via,
                        depth + 1));
            }
        }

        /** The property maps of a POM and its ancestors, nearest first (each POM's properties, then its built-ins). */
        List<Map<String, String>> chain(Pom pom) {
            List<Map<String, String>> chain = new ArrayList<>();
            Pom cur = pom;
            Set<String> visited = new HashSet<>();
            for (int i = 0; cur != null && i < MAX_CHAIN; i++) {
                chain.add(cur.properties());
                chain.add(cur.builtIns());
                Coords p = cur.parent();
                if (p == null || p.version() == null) {
                    break;
                }
                String v = Pom.resolve(p.version(), List.of(cur.properties(), Map.of()));
                Coords pc = new Coords(p.groupId(), p.artifactId(), v);
                if (v == null || !pc.plain() || !visited.add(pc.toString())) {
                    break;
                }
                Loaded l = load(pc);
                cur = l == null ? null : l.pom();
            }
            return chain;
        }

        /** A POM from the local repository or through Maven, read once per build; null when it cannot be had. */
        Loaded load(Coords c) {
            String key = c.toString();
            if (poms.containsKey(key)) {
                return poms.get(key);
            }
            if (pomFailures.containsKey(key)) {
                return null;
            }
            Maven.Fetched f;
            if (mavenStopped) {
                Path local = maven.locate(c, null, "pom");
                f = local != null ? new Maven.Fetched(Maven.Fetch.FOUND, local, null)
                        : new Maven.Fetched(Maven.Fetch.NOT_RUN, null, "not fetched: Maven did not answer earlier in this run");
            } else {
                f = maven.fetch(c, null, "pom");
            }
            if (!f.found()) {
                if (f.fetch() == Maven.Fetch.NOT_RUN && !mavenStopped) {
                    stop(f.reason());
                }
                pomFailures.put(key, "did not resolve through Maven (" + f.reason() + ")");
                return null;
            }
            try {
                Loaded l = new Loaded(Pom.read(f.file()), f.file());
                poms.put(key, l);
                return l;
            } catch (IllegalArgumentException e) {
                pomFailures.put(key, "its POM cannot be read: " + e.getMessage());
                return null;
            }
        }

        void stop(String reason) {
            mavenStopped = true;
            if (failure == null) {
                failure = "Maven stopped answering: " + reason;
            }
        }

        void run() {
            while (!queue.isEmpty()) {
                Candidate c = queue.poll().candidate();
                String key = c.groupId() + ":" + c.artifactId() + ":" + c.version();
                if (c.version() != null && seen.contains(key)) {
                    continue;
                }
                if (c.depth() > settings.maxDepth()) {
                    cut(c, "deps.maxDepth");
                    continue;
                }
                if (c.version() == null) {
                    miss(c, "version not resolved");
                    continue;
                }
                Coords coords = new Coords(c.groupId(), c.artifactId(), c.version());
                if (!coords.plain()) {
                    miss(c, "its coordinates hold characters the map does not accept");
                    continue;
                }
                if (artifacts.size() >= settings.maxArtifacts()) {
                    cut(c, "deps.maxArtifacts");
                    continue;
                }
                seen.add(key);
                Loaded l = load(coords);
                if (l == null) {
                    miss(c, pomFailures.getOrDefault(coords.toString(), "did not resolve through Maven"));
                    continue;
                }
                cache.copyPom(coords, l.file());
                Api a = Api.POM;
                String readme = null;
                List<String> packages = List.of();
                String note = null;
                if (c.kind() == Kind.DEPENDENCY && c.classifier() == null && library(c.type())) {
                    ApiCache.Entry e = cache.api(coords, api, mavenStopped);
                    a = e.api();
                    readme = e.readme();
                    packages = e.packages();
                    note = e.note();
                    warnings.addAll(e.warnings());
                    if (e.mavenStopped() && !mavenStopped) {
                        stop("a library's jar could not be fetched");
                    }
                } else if (c.kind() == Kind.DEPENDENCY && c.classifier() != null) {
                    a = Api.NONE;
                    note = "an artifact with classifier " + c.classifier() + ": no API is listed for it";
                }
                artifacts.add(new Artifact(c.groupId(), c.artifactId(), c.version(), c.scope(), c.kind(), c.via(), c.depth(), a,
                        ApiCache.rel(coords), readme, packages, note));
                links(l.pom(), c.depth(), coords.key());
            }
        }

        void miss(Candidate c, String reason) {
            if (missingSeen.add(c.written() + "|" + reason)) {
                missing.add(new Missing(c.written(), c.kind(), c.via(), reason));
            }
        }

        void cut(Candidate c, String limit) {
            String key = c.written();
            if (!seen.add("cut|" + key)) {
                return;
            }
            cutTotal++;
            if (cut.size() < MAX_CUT_LISTED) {
                cut.add(new Cut(key, c.kind(), c.via(), limit));
            }
        }

        Result result(String at, String sha) {
            Outcome o = failure != null ? Outcome.FAILED : !missing.isEmpty() ? Outcome.PARTIAL : Outcome.BUILT;
            return new Result(o, at, sha, settings.internalGroups(), api, cacheRoot.toString(), artifacts, missing, cut, cutTotal,
                    failure, warnings);
        }
    }

    static String plural(long n, String one, String many) {
        return n + " " + (n == 1 ? one : many);
    }

    private static boolean library(String type) {
        return type == null || type.equals("jar") || type.equals("bundle") || type.equals("maven-plugin") || type.equals("ejb");
    }

    // ---- the files ----

    private Result write(Result r) {
        TextFiles.writeAtomic(paths.depsJson(), Json.pretty(MapFiles.json(r)) + "\n");
        TextFiles.writeAtomic(paths.depsMap(), MapFiles.markdown(r));
        return r;
    }

    /** The stored map, or null when there is none or it cannot be read. */
    public static Result read(Paths paths) {
        Path file = paths.depsJson();
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            return MapFiles.fromJson(Json.readTree(file));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** True when there is a stored map and its POM hash is the repo's now. */
    public static boolean current(Path repoRoot) {
        Result stored = read(new Paths(repoRoot));
        return stored != null && stored.pomSha256() != null && stored.pomSha256().equals(pomSha256(repoRoot));
    }

    /**
     * The hash the map's header holds: the SHA-256 of {@code pom.xml} when it is the repo's only POM; with module POMs
     * (to a depth of four folders, not under {@code target}, {@code .git}, {@code .aisdlc} or {@code node_modules}), the
     * SHA-256 over each one's path and bytes, so a change in a module's dependencies is seen too. Null without a POM.
     */
    public static String pomSha256(Path repoRoot) {
        Path root = repoRoot.resolve("pom.xml");
        if (!Files.isRegularFile(root)) {
            return null;
        }
        List<Path> poms = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(repoRoot, 4)) {
            walk.filter(p -> p.getFileName() != null && p.getFileName().toString().equals("pom.xml") && Files.isRegularFile(p))
                    .filter(p -> !ignored(repoRoot.relativize(p)))
                    .forEach(poms::add);
        } catch (IOException | RuntimeException e) {
            poms = List.of(root);
        }
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            if (poms.size() <= 1) {
                sha.update(Files.readAllBytes(root));
            } else {
                poms.sort(Comparator.comparing(p -> repoRoot.relativize(p).toString().replace('\\', '/')));
                for (Path p : poms) {
                    sha.update(repoRoot.relativize(p).toString().replace('\\', '/').getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    sha.update((byte) 0);
                    sha.update(Files.readAllBytes(p));
                    sha.update((byte) 0);
                }
            }
            return HexFormat.of().formatHex(sha.digest());
        } catch (NoSuchAlgorithmException | IOException e) {
            return null;
        }
    }

    private static boolean ignored(Path rel) {
        for (Path part : rel) {
            String s = part.toString();
            if (s.equals("target") || s.equals(".git") || s.equals(".aisdlc") || s.equals("node_modules")) {
                return true;
            }
        }
        return false;
    }

    // ---- text from libraries ----

    /** The text without control characters (line breaks become spaces): library text never moves a terminal or a line. */
    public static String clean(String s) {
        return clean(s, false);
    }

    static String clean(String s, boolean keepNewlines) {
        if (s == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\n' && keepNewlines) {
                sb.append('\n');
            } else if (ch == '\t') {
                sb.append(keepNewlines ? '\t' : ' ');
            } else if (Character.isISOControl(ch) || ch == ' ' || ch == ' ') {
                if (!keepNewlines && (ch == '\n' || ch == '\r')) {
                    sb.append(' ');
                }
            } else {
                sb.append(ch);
            }
        }
        return sb.toString();
    }
}
