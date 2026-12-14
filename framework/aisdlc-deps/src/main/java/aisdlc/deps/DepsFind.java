package aisdlc.deps;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * {@code aisdlc deps find <text|class>} (DD-29): file-and-line hits in the cache folders of the map's artifacts, never
 * whole files. A hit is one line, cut to {@link #MAX_LINE_CHARS}, with its path under the cache root and its number.
 *
 * <p>The search is plain and without case. For a class name ({@code Foo} or {@code com.acme.Foo}) the lines that declare
 * it come first: in its source file, and its block in {@code signatures.txt}. Then every line that holds the text. The
 * files searched are the text files kept from sources jars, {@code signatures.txt} and the POM copies; at most
 * {@code max} hits are given, in the map's order.
 */
public final class DepsFind {

    public static final int DEFAULT_MAX = 20;
    public static final int MAX_MAX = 200;
    static final int MAX_LINE_CHARS = 200;
    private static final long MAX_FILE_BYTES = 8L * 1024 * 1024;
    private static final Pattern QUALIFIED = Pattern.compile("(?:[a-z_][\\w]*\\.)+[A-Z][\\w$]*");
    private static final Pattern SIMPLE = Pattern.compile("[A-Z][\\w$]*");

    /** One hit: the file under the cache root (forward slashes), the line number from 1, and the line. */
    public record Hit(String path, int line, String text) {

        @Override
        public String toString() {
            return path + ":" + line + ": " + text;
        }
    }

    /** The hits, and whether there were more than {@code max}. */
    public record Found(List<Hit> hits, boolean more) {
    }

    private DepsFind() {
    }

    /** Searches the folders of the map's artifacts under {@code cacheRoot}. A blank text gives no hit. */
    public static Found find(DepsMap.Result map, Path cacheRoot, String text, int max) {
        String query = text == null ? "" : text.strip();
        int limit = Math.max(1, Math.min(max, MAX_MAX));
        if (query.isEmpty() || map == null) {
            return new Found(List.of(), false);
        }
        String simple = null;
        String classPath = null;
        if (QUALIFIED.matcher(query).matches()) {
            simple = query.substring(query.lastIndexOf('.') + 1);
            classPath = query.substring(0, query.lastIndexOf('.')).replace('.', '/') + "/" + simple;
        } else if (SIMPLE.matcher(query).matches()) {
            simple = query;
        }
        Pattern declares = simple == null ? null : Pattern.compile(
                "\\b(?:class|interface|enum|record|@interface|object)\\s+(?:[\\w.$]*[.$])?" + Pattern.quote(simple) + "(?![\\w$])");
        String needle = query.toLowerCase(Locale.ROOT);
        Path root = cacheRoot.toAbsolutePath().normalize();

        List<Hit> hits = new ArrayList<>();
        Set<String> taken = new HashSet<>();
        List<Path> files = files(map, root);
        // 1. the lines that declare the class
        if (declares != null) {
            for (Path f : files) {
                String name = f.getFileName().toString();
                boolean source = name.equals(simple + ".java") || name.equals(simple + ".kt");
                boolean signatures = name.equals(ApiCache.SIGNATURES);
                if (!source && !signatures) {
                    continue;
                }
                String rel = root.relativize(f).toString().replace('\\', '/');
                if (source && classPath != null && !rel.endsWith("/" + classPath + name.substring(name.lastIndexOf('.')))) {
                    continue;
                }
                List<String> lines = lines(f);
                for (int i = 0; i < lines.size(); i++) {
                    String l = lines.get(i);
                    if (declares.matcher(l).find() && (classPath == null || source || l.contains(query))) {
                        if (add(hits, taken, rel, i + 1, l, limit)) {
                            return new Found(hits, true);
                        }
                    }
                }
            }
        }
        // 2. every line that holds the text
        for (Path f : files) {
            String rel = root.relativize(f).toString().replace('\\', '/');
            List<String> lines = lines(f);
            for (int i = 0; i < lines.size(); i++) {
                if (lines.get(i).toLowerCase(Locale.ROOT).contains(needle)) {
                    if (add(hits, taken, rel, i + 1, lines.get(i), limit)) {
                        return new Found(hits, true);
                    }
                }
            }
        }
        return new Found(hits, false);
    }

    /** Adds a hit unless it is there; true when the hit would be past the limit (there are more). */
    private static boolean add(List<Hit> hits, Set<String> taken, String rel, int line, String text, int limit) {
        if (!taken.add(rel + ":" + line)) {
            return false;
        }
        if (hits.size() >= limit) {
            return true;
        }
        String t = DepsMap.clean(text).strip();
        hits.add(new Hit(rel, line, t.length() > MAX_LINE_CHARS ? t.substring(0, MAX_LINE_CHARS) + " [...]" : t));
        return false;
    }

    /** The searchable files of the map's artifacts, artifact by artifact, each folder sorted by path. */
    private static List<Path> files(DepsMap.Result map, Path root) {
        List<Path> out = new ArrayList<>();
        Set<String> folders = new HashSet<>();
        for (DepsMap.Artifact a : map.artifacts()) {
            if (a.cache() == null || !folders.add(a.cache()) || !a.coords().plain()) {
                continue;
            }
            Path dir = root.resolve(a.groupId()).resolve(a.artifactId()).resolve(a.version()).normalize();
            if (!dir.startsWith(root) || !Files.isDirectory(dir)) {
                continue;
            }
            try (Stream<Path> walk = Files.walk(dir)) {
                walk.filter(Files::isRegularFile).filter(DepsFind::searchable).sorted().forEach(out::add);
            } catch (IOException | RuntimeException e) {
                // a folder that cannot be read has no hits
            }
        }
        return out;
    }

    private static boolean searchable(Path f) {
        String name = f.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.equals(ApiCache.META)) {
            return false;
        }
        int dot = name.lastIndexOf('.');
        return dot >= 0 && ApiCache.KEPT.contains(name.substring(dot));
    }

    private static List<String> lines(Path f) {
        try {
            if (Files.size(f) > MAX_FILE_BYTES) {
                return List.of();
            }
            return List.of(new String(Files.readAllBytes(f), StandardCharsets.UTF_8).replace("\r", "").split("\n", -1));
        } catch (IOException e) {
            return List.of();
        }
    }
}
