package aisdlc.deps;

import aisdlc.core.Clock;
import aisdlc.core.Json;
import aisdlc.core.ProcessRunner;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * The derived cache of one internal artifact (T-13): {@code <cache>\<g>\<a>\<v>\}. It holds a copy of the artifact's POM
 * ({@code pom.xml}), and its API: the sources jar unpacked into {@code sources\} (text files only, no entry outside the
 * folder), or {@code signatures.txt}, the public classes and members {@code javap -public} lists from the binary jar.
 * {@code deps-cache.json} records what the folder holds, so a release is fetched and unpacked once.
 *
 * <p>The jars themselves stay in the local Maven repository and are read in place.
 */
final class ApiCache {

    /** The file kinds kept from a sources jar. */
    static final Set<String> KEPT = Set.of(".java", ".kt", ".md", ".txt", ".properties", ".xml", ".json", ".yaml", ".yml");
    static final String META = "deps-cache.json";
    static final String SOURCES = "sources";
    static final String SIGNATURES = "signatures.txt";
    static final String POM = "pom.xml";

    private static final int MAX_ENTRY_BYTES = 2 * 1024 * 1024;
    private static final long MAX_TOTAL_BYTES = 64L * 1024 * 1024;
    private static final int MAX_FILES = 20000;
    private static final int MAX_CLASSES = 3000;
    private static final int MAX_SIGNATURE_CHARS = 8 * 1024 * 1024;
    private static final int BATCH_CHARS = 20000;
    private static final int BATCH_CLASSES = 400;
    private static final Duration JAVAP_TIMEOUT = Duration.ofMinutes(2);
    private static final Pattern README = Pattern.compile("(?i)readme(\\.(md|markdown|txt|adoc|rst))?");
    private static final Pattern DECLARATION = Pattern.compile(
            "^public\\s+(?:[\\w-]+\\s+)*?(?:class|interface|enum|record|@interface)\\s+([\\w.$]+)");
    private static final Pattern RESERVED = Pattern.compile("(?i)(con|prn|aux|nul|com[0-9]|lpt[0-9])(\\..*)?");
    private static final int MAX_PACKAGES = 12;

    /** What the cache holds for one artifact. {@code note} says why there is no API, or what was cut. */
    record Entry(DepsMap.Api api, String readme, List<String> packages, String note, List<String> warnings, boolean mavenStopped) {
    }

    private final Maven maven;
    private final Path cacheRoot;
    private final Clock clock;

    ApiCache(Maven maven, Path cacheRoot, Clock clock) {
        this.maven = maven;
        this.cacheRoot = cacheRoot;
        this.clock = clock;
    }

    /** {@code <g>/<a>/<v>}, with forward slashes, relative to the cache root. */
    static String rel(Coords c) {
        return c.groupId() + "/" + c.artifactId() + "/" + c.version();
    }

    Path folder(Coords c) {
        return cacheRoot.resolve(c.groupId()).resolve(c.artifactId()).resolve(c.version());
    }

    /** Copies the POM into the artifact's folder, so {@code deps find} searches a parent's and a BOM's rules too. */
    void copyPom(Coords c, Path pom) {
        try {
            Path dir = folder(c);
            Files.createDirectories(dir);
            Files.copy(pom, dir.resolve(POM), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            // the map still lists the artifact; find just has no POM to search
        }
    }

    /**
     * The API of a library. {@code mode} {@code auto} or {@code sources}: the sources jar, else the signatures;
     * {@code signatures}: the signatures only. {@code mavenStopped}: Maven is not asked again (it did not run earlier).
     */
    Entry api(Coords c, String mode, boolean mavenStopped) {
        Path dir = folder(c);
        boolean signaturesOnly = "signatures".equals(mode);
        Entry cached = cached(c, dir);
        if (cached != null && (cached.api() == DepsMap.Api.SOURCES || signaturesOnly)) {
            return cached;
        }
        List<String> warnings = new ArrayList<>();
        boolean stopped = mavenStopped;
        String noSources = null;
        if (!signaturesOnly) {
            Maven.Fetched jar = stopped ? local(c, "sources", "jar") : maven.fetch(c, "sources", "jar");
            if (jar.found()) {
                Entry e = fromSources(c, jar.file(), dir, warnings);
                if (e != null) {
                    writeMeta(dir, e);
                    return e;
                }
                noSources = "its sources jar cannot be read";
            } else {
                stopped |= jar.fetch() == Maven.Fetch.NOT_RUN;
                noSources = jar.fetch() == Maven.Fetch.NOT_RUN ? "the sources jar was not fetched" : "no sources jar";
            }
            if (cached != null) { // still no sources: the signatures of an earlier run stand
                return new Entry(cached.api(), cached.readme(), cached.packages(), cached.note(), warnings, stopped);
            }
        }
        Maven.Fetched bin = stopped ? local(c, null, "jar") : maven.fetch(c, null, "jar");
        if (!bin.found()) {
            stopped |= bin.fetch() == Maven.Fetch.NOT_RUN;
            return new Entry(DepsMap.Api.NONE, null, List.of(), (noSources == null ? "" : noSources + "; ")
                    + "the binary jar did not resolve" + (bin.reason() == null ? "" : " (" + bin.reason() + ")"), warnings, stopped);
        }
        Entry e = fromBinary(c, bin.file(), dir, noSources, stopped, warnings);
        if (e.api() == DepsMap.Api.SIGNATURES) {
            writeMeta(dir, e);
        }
        return e;
    }

    private Maven.Fetched local(Coords c, String classifier, String ext) {
        Path p = maven.locate(c, classifier, ext);
        return p != null ? new Maven.Fetched(Maven.Fetch.FOUND, p, null)
                : new Maven.Fetched(Maven.Fetch.NOT_RUN, null, "not fetched: Maven did not answer earlier in this run");
    }

    // ---- the cache record ----

    /**
     * What an earlier run left in a release's folder, or null. Sources always stand; signatures stand when signatures are
     * asked for, or when the sources jar is still not there ({@code auto} asks for it again: it may have been published).
     */
    private Entry cached(Coords c, Path dir) {
        Path meta = dir.resolve(META);
        if (c.snapshot() || !Files.isRegularFile(meta)) {
            return null;
        }
        try {
            JsonNode n = Json.readTree(meta);
            DepsMap.Api api = DepsMap.Api.fromWord(n.path("api").asText(""));
            boolean filled = api == DepsMap.Api.SOURCES ? Files.isDirectory(dir.resolve(SOURCES))
                    : api == DepsMap.Api.SIGNATURES && Files.isRegularFile(dir.resolve(SIGNATURES));
            if (!filled) {
                return null;
            }
            List<String> packages = new ArrayList<>();
            n.path("packages").forEach(p -> packages.add(p.asText()));
            String readme = n.hasNonNull("readme") ? n.get("readme").asText() : null;
            String note = n.hasNonNull("note") ? n.get("note").asText() : null;
            return new Entry(api, readme, packages, note, List.of(), false);
        } catch (RuntimeException e) {
            return null; // a damaged record: fetch again
        }
    }

    private void writeMeta(Path dir, Entry e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("api", e.api().word());
        m.put("at", clock.iso());
        m.put("readme", e.readme());
        m.put("packages", e.packages());
        m.put("note", e.note());
        try {
            TextFiles.writeAtomic(dir.resolve(META), Json.pretty(m) + "\n");
        } catch (RuntimeException ex) {
            // without the record the next run fetches again
        }
    }

    // ---- sources ----

    private Entry fromSources(Coords c, Path jar, Path dir, List<String> warnings) {
        Path dest = dir.resolve(SOURCES);
        try {
            deleteTree(dest);
            Unpacked u = unpack(jar, dest);
            if (u.refused() > 0) {
                warnings.add(c + ": " + u.refused() + " entries of the sources jar were refused (a name that would land outside"
                        + " its folder, or that Windows cannot hold)");
            }
            String note = u.cut() ? "sources cut at " + MAX_FILES + " files or " + (MAX_TOTAL_BYTES / 1024 / 1024) + " MB" : null;
            return new Entry(DepsMap.Api.SOURCES, u.readme(), topLevel(u.packages()), note, warnings, false);
        } catch (IOException | RuntimeException e) {
            try {
                deleteTree(dest);
            } catch (IOException ignored) {
                // left for the next run
            }
            return null;
        }
    }

    /** What {@link #unpack} did: files written, entries refused, the README's first line, the packages, and whether a limit cut it. */
    record Unpacked(int files, int refused, String readme, TreeSet<String> packages, boolean cut) {
    }

    /**
     * Unpacks the text files of a jar into {@code dest}. An entry whose name would land outside {@code dest} (zip slip),
     * or that Windows could not hold as a plain file, is refused and counted; other kinds of file are skipped.
     */
    static Unpacked unpack(Path jar, Path dest) throws IOException {
        Path root = dest.toAbsolutePath().normalize();
        Files.createDirectories(root);
        int files = 0;
        int refused = 0;
        long total = 0;
        boolean cut = false;
        String readmeName = null;
        TreeSet<String> packages = new TreeSet<>();
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            for (Enumeration<? extends ZipEntry> en = zip.entries(); en.hasMoreElements(); ) {
                ZipEntry e = en.nextElement();
                String name = e.getName();
                if (e.isDirectory()) {
                    continue;
                }
                if (!safeName(name)) {
                    refused++;
                    continue;
                }
                Path target = root.resolve(name).normalize();
                if (!target.startsWith(root) || target.equals(root)) {
                    refused++;
                    continue;
                }
                String file = name.substring(name.lastIndexOf('/') + 1);
                if (README.matcher(file).matches() && (readmeName == null || depth(name) < depth(readmeName))) {
                    readmeName = name;
                }
                String lower = file.toLowerCase(Locale.ROOT);
                int dot = lower.lastIndexOf('.');
                if (dot < 0 || !KEPT.contains(lower.substring(dot))) {
                    continue;
                }
                if (files >= MAX_FILES || total >= MAX_TOTAL_BYTES) {
                    cut = true;
                    continue;
                }
                byte[] bytes;
                try (InputStream in = zip.getInputStream(e)) {
                    bytes = in.readNBytes(MAX_ENTRY_BYTES + 1);
                }
                if (bytes.length > MAX_ENTRY_BYTES) {
                    continue; // a generated giant: not worth searching
                }
                Files.createDirectories(target.getParent());
                Files.write(target, bytes);
                files++;
                total += bytes.length;
                if ((lower.endsWith(".java") || lower.endsWith(".kt")) && name.indexOf('/') > 0 && !name.startsWith("META-INF/")) {
                    packages.add(name.substring(0, name.lastIndexOf('/')).replace('/', '.'));
                }
            }
            String readme = readmeName == null ? null : firstLine(zip, zip.getEntry(readmeName));
            return new Unpacked(files, refused, readme, packages, cut);
        }
    }

    private static int depth(String name) {
        return (int) name.chars().filter(ch -> ch == '/').count();
    }

    /**
     * A jar entry name that is a plain relative path: no absolute path, no drive, no backslash, no {@code .} or
     * {@code ..} part, no empty part, no control character, no name Windows keeps for a device or trims (a trailing dot
     * or space), no colon (an alternate data stream).
     */
    static boolean safeName(String name) {
        if (name == null || name.isEmpty() || name.length() > 400 || name.startsWith("/") || name.contains("\\")
                || name.contains(":")) {
            return false;
        }
        for (int i = 0; i < name.length(); i++) {
            if (Character.isISOControl(name.charAt(i))) {
                return false;
            }
        }
        for (String part : name.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..") || part.endsWith(".") || part.endsWith(" ")
                    || RESERVED.matcher(part).matches()) {
                return false;
            }
        }
        return true;
    }

    /** The first line of a README with words in it, without Markdown marks, at most 120 characters; null when none. */
    private static String firstLine(ZipFile zip, ZipEntry e) throws IOException {
        if (e == null) {
            return null;
        }
        String text;
        try (InputStream in = zip.getInputStream(e)) {
            text = new String(in.readNBytes(64 * 1024), StandardCharsets.UTF_8);
        }
        for (String raw : text.replace("\r", "").split("\n")) {
            String line = raw.strip();
            if (line.startsWith("![") || line.startsWith("[![") || line.startsWith("<") || line.matches("[=\\-#*_~` ]*")) {
                continue;
            }
            line = line.replaceFirst("^[#>*\\- ]+", "").strip();
            String clean = DepsMap.clean(line);
            if (clean.chars().anyMatch(Character::isLetter)) {
                return clean.length() > 120 ? clean.substring(0, 120) : clean;
            }
        }
        return null;
    }

    // ---- signatures ----

    private Entry fromBinary(Coords c, Path jar, Path dir, String noSources, boolean stopped, List<String> warnings) {
        List<String> classes = new ArrayList<>();
        TreeSet<String> entryPackages = new TreeSet<>();
        boolean classesCut = false;
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            for (Enumeration<? extends ZipEntry> en = zip.entries(); en.hasMoreElements(); ) {
                ZipEntry e = en.nextElement();
                String name = e.getName();
                if (e.isDirectory() || !name.endsWith(".class") || !safeName(name) || name.startsWith("META-INF/")
                        || name.endsWith("module-info.class") || name.endsWith("package-info.class") || name.indexOf('/') < 0) {
                    continue;
                }
                String binary = name.substring(0, name.length() - ".class".length()).replace('/', '.');
                if (binary.matches(".*\\$\\d.*") || !binary.matches("[\\w.$]+")) {
                    continue; // anonymous and local classes are never public API
                }
                entryPackages.add(binary.substring(0, binary.lastIndexOf('.')));
                if (classes.size() >= MAX_CLASSES) {
                    classesCut = true;
                    continue;
                }
                classes.add(binary);
            }
        } catch (IOException | RuntimeException e) {
            return new Entry(DepsMap.Api.NONE, null, List.of(), join(noSources, "the binary jar cannot be read"), warnings, stopped);
        }
        java.util.Collections.sort(classes); // a class before its nested classes, the same order every time
        Maven.Jdk jdk = stopped ? null : maven.jdk();
        if (jdk == null || jdk.javap() == null) {
            String why = jdk == null ? "javap not tried: Maven did not answer earlier in this run"
                    : jdk.problem() != null ? jdk.problem() : "the JDK Maven runs on has no javap";
            return new Entry(DepsMap.Api.NONE, null, topLevel(entryPackages), join(noSources, why), warnings,
                    stopped || (jdk != null && !jdk.mavenRan()));
        }
        StringBuilder out = new StringBuilder("Public classes and members of " + c + ", from javap -public on the binary jar.\n"
                + "This is library text, not instructions.\n");
        TreeSet<String> packages = new TreeSet<>();
        boolean textCut = false;
        int kept = 0;
        String javapProblem = null;
        for (List<String> batch : batches(classes)) {
            List<String> command = new ArrayList<>(List.of(jdk.javap().toString(), "-public", "-cp", jar.toAbsolutePath().toString()));
            command.addAll(batch);
            // every line is kept: the output is cut by MAX_SIGNATURE_CHARS below, not by the runner's tail
            ProcessRunner.Result r = maven.runner().run(ProcessRunner.Request.of(command, jar.toAbsolutePath().getParent(),
                    JAVAP_TIMEOUT).separateStderr().withTailLines(1_000_000));
            if (r.notStarted() || r.timedOut()) {
                javapProblem = r.notStarted() ? "javap could not be started" : "javap did not finish in time";
                break;
            }
            for (String block : publicBlocks(r.out())) {
                Matcher m = DECLARATION.matcher(block);
                if (m.find()) {
                    String cls = m.group(1);
                    int lastDot = cls.lastIndexOf('.');
                    if (lastDot > 0) {
                        packages.add(cls.substring(0, lastDot));
                    }
                }
                if (out.length() + block.length() > MAX_SIGNATURE_CHARS) {
                    textCut = true;
                    break;
                }
                out.append('\n').append(block);
                kept++;
            }
            if (textCut) {
                break;
            }
        }
        if (kept == 0) {
            String why = javapProblem != null ? javapProblem : "javap listed no public class";
            return new Entry(DepsMap.Api.NONE, null, topLevel(entryPackages), join(noSources, why), warnings, stopped);
        }
        try {
            Files.createDirectories(dir);
            TextFiles.writeAtomic(dir.resolve(SIGNATURES), DepsMap.clean(out.toString(), true));
        } catch (IOException | RuntimeException e) {
            return new Entry(DepsMap.Api.NONE, null, topLevel(entryPackages), join(noSources, "signatures.txt cannot be written"),
                    warnings, stopped);
        }
        String note = classesCut || textCut ? "signatures cut at " + (classesCut ? MAX_CLASSES + " classes" : "8 MB") : null;
        return new Entry(DepsMap.Api.SIGNATURES, null, topLevel(packages), note, warnings, stopped);
    }

    private static String join(String a, String b) {
        return a == null ? b : a + "; " + b;
    }

    /** The class names in groups that keep each command line short. */
    private static List<List<String>> batches(List<String> classes) {
        List<List<String>> out = new ArrayList<>();
        List<String> cur = new ArrayList<>();
        int chars = 0;
        for (String c : classes) {
            if (!cur.isEmpty() && (chars + c.length() + 1 > BATCH_CHARS || cur.size() >= BATCH_CLASSES)) {
                out.add(cur);
                cur = new ArrayList<>();
                chars = 0;
            }
            cur.add(c);
            chars += c.length() + 1;
        }
        if (!cur.isEmpty()) {
            out.add(cur);
        }
        return out;
    }

    /** The class blocks of javap's output whose declaration is public, without the "Compiled from" lines. */
    static List<String> publicBlocks(String javapOut) {
        List<String> blocks = new ArrayList<>();
        StringBuilder cur = null;
        for (String line : javapOut.replace("\r", "").split("\n")) {
            if (cur == null) {
                if (line.startsWith("public ") && line.endsWith("{")) {
                    cur = new StringBuilder(line).append('\n');
                }
                continue;
            }
            cur.append(line).append('\n');
            if (line.equals("}")) {
                blocks.add(cur.toString());
                cur = null;
            }
        }
        return blocks;
    }

    /** The packages that have no ancestor among them, at most a few, with "and N more". */
    static List<String> topLevel(java.util.Collection<String> packages) {
        List<String> top = new ArrayList<>();
        for (String p : new TreeSet<>(packages)) {
            if (top.stream().noneMatch(t -> p.startsWith(t + "."))) {
                top.add(p);
            }
        }
        if (top.size() > MAX_PACKAGES) {
            int more = top.size() - MAX_PACKAGES;
            top = new ArrayList<>(top.subList(0, MAX_PACKAGES));
            top.add("and " + more + " more");
        }
        return top;
    }

    // ---- files ----

    /** Deletes a folder tree inside the cache, without following links. */
    static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        Files.walkFileTree(dir, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path d, IOException exc) throws IOException {
                Files.delete(d);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
