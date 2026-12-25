package aisdlc.engine;

import aisdlc.core.FeatureState;
import aisdlc.core.ProjectLayout;
import aisdlc.core.TextFiles;
import aisdlc.deps.DepsMap;
import aisdlc.vcs.AdoLinks;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The API libraries an application keeps its API code in (DD-34; the user, 2026-12-24): a lightweight application, such
 * as {@code servicing}, whose endpoints and their tests live in a library repo, such as {@code api-servicing}, named
 * after its artifactId. The developer works in the application only; the workflow clones the library, works in it as a
 * linked feature, and installs its snapshot ({@link LibraryWork}).
 *
 * <p>Which repos, the first that gives any:
 * <ol>
 *   <li>{@code project.libraries} in the configuration: a list of repo names. It works in a new repo too. The value
 *       {@code none} turns the libraries off: the repo keeps its API code itself, and nothing is inferred.</li>
 *   <li>The developer's answer in the feature's grilling (D-089; the user, 2026-12-26: "during the grilling session the
 *       agent can ask and clarify if it is one tier or two tier"): one tier, none; two tier, the libraries named
 *       ({@link LibraryWork#structure}). Most developers set nothing, so this is the usual source.</li>
 *   <li>Inferred, only for a lightweight application, one with no controller of its own in {@code src/main} (review
 *       W6: an application with its own controllers keeps its APIs itself, whatever its dependencies hold): the direct
 *       internal dependencies of the dependency map (DD-29) whose cached sources hold a {@code @RestController} or
 *       {@code @Controller}. A library without sources in the mirror is not found this way. A feature started before
 *       D-089, or one grilled in batch mode, uses this.</li>
 * </ol>
 * A repo that is itself a library ({@link ProjectLayout#LIBRARY}) has none.
 */
final class ProjectLibraries {

    /** The configuration key. */
    static final String KEY = "project.libraries";

    private static final Pattern CONTROLLER = Pattern.compile("(?m)^\\s*@(?:RestController|Controller)\\b");
    /** A bound on the files read in one library's cached sources. */
    private static final int MAX_FILES = 5000;

    private ProjectLibraries() {
    }

    /** The words of {@code project.libraries} that turn the libraries off. */
    private static final Set<String> OFF = Set.of("none", "off", "false", "no");

    /**
     * The repo names for {@code feature} (null for none), in order, without repeats; empty when this repo keeps its API
     * code itself.
     */
    static List<String> of(Engine engine, String feature) {
        List<String> set = engine.config().getStringList(KEY);
        if (off(set)) {
            return List.of();
        }
        List<String> named = names(set);
        if (!named.isEmpty()) {
            return named;
        }
        if (ProjectLayout.of(engine.root(), engine.config()) == ProjectLayout.LIBRARY) {
            return List.of();
        }
        Optional<List<String>> answered = answered(engine, feature);
        if (answered.isPresent()) {
            return answered.get();
        }
        if (hasOwnControllers(engine.root())) {
            return List.of();
        }
        return inferred(engine);
    }

    /** The valid repo names of a list, in order, without repeats. */
    static List<String> names(List<String> values) {
        Set<String> out = new LinkedHashSet<>();
        for (String s : values) {
            String n = s == null ? "" : s.strip();
            if (AdoLinks.validRepoName(n)) {
                out.add(n);
            }
        }
        return List.copyOf(out);
    }

    /**
     * The libraries the developer chose in the feature's grilling (D-089): the last {@value LibraryWork#STRUCTURE} event,
     * an empty list for one tier. Empty when the feature has no such answer (or does not exist).
     */
    static Optional<List<String>> answered(Engine engine, String feature) {
        if (feature == null || !engine.store().exists(feature)) {
            return Optional.empty();
        }
        return answered(engine.store().read(feature));
    }

    static Optional<List<String>> answered(FeatureState s) {
        Optional<List<String>> out = Optional.empty();
        for (FeatureState.HistoryEntry h : s.history) {
            if (LibraryWork.STRUCTURE.equals(h.event) && h.detail != null) {
                List<String> libs = new ArrayList<>();
                if (h.detail.get("libraries") instanceof List<?> l) {
                    l.forEach(x -> libs.add(String.valueOf(x)));
                }
                out = Optional.of(names(libs));
            }
        }
        return out;
    }

    /** True when the configuration settles the libraries (a list, or none), or the repo is a library: nothing to ask. */
    static boolean settled(Engine engine) {
        return !engine.config().getStringList(KEY).isEmpty()
                || ProjectLayout.of(engine.root(), engine.config()) == ProjectLayout.LIBRARY;
    }

    /**
     * The libraries to offer in the grilling's question: the internal dependencies whose sources hold controllers (even
     * when this repo has controllers of its own), then the libraries earlier features of this repo chose.
     */
    static List<String> candidates(Engine engine, String feature) {
        Set<String> out = new LinkedHashSet<>(inferred(engine));
        for (String other : engine.store().list()) {
            if (!other.equals(feature)) {
                try {
                    answered(engine.store().read(other)).ifPresent(out::addAll);
                } catch (RuntimeException e) {
                    // an unreadable state offers nothing
                }
            }
        }
        return List.copyOf(out);
    }

    /** True when {@code project.libraries} is {@code none} (or off, false, no). */
    static boolean off(List<String> values) {
        return values.size() == 1 && values.get(0) != null && OFF.contains(values.get(0).strip().toLowerCase(Locale.ROOT));
    }

    /** True when the configuration names the libraries itself (so an inferred list is not shown as a guess). */
    static boolean configured(Engine engine) {
        List<String> set = engine.config().getStringList(KEY);
        return !set.isEmpty() && !off(set);
    }

    /** True when the application has a controller of its own in its main sources. */
    static boolean hasOwnControllers(Path root) {
        return ProjectLayout.anySource(root, List.of("/src/main/java/", "/src/main/kotlin/"), CONTROLLER);
    }

    /** The direct internal dependencies whose cached sources hold a controller. */
    static List<String> inferred(Engine engine) {
        DepsMap.Result map = DepsMap.read(engine.paths());
        if (map == null || map.cacheRoot() == null) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (DepsMap.Artifact a : map.artifacts()) {
            String scope = a.scope() == null ? "compile" : a.scope().toLowerCase(Locale.ROOT);
            if (a.kind() != DepsMap.Kind.DEPENDENCY || a.depth() > 1 || a.cache() == null
                    || !(scope.equals("compile") || scope.equals("runtime"))
                    || !AdoLinks.validRepoName(a.artifactId()) || out.contains(a.artifactId())) {
                continue;
            }
            if (holdsController(Path.of(map.cacheRoot()).resolve(a.cache()))) {
                out.add(a.artifactId());
            }
        }
        return List.copyOf(out);
    }

    private static boolean holdsController(Path dir) {
        if (!Files.isDirectory(dir)) {
            return false;
        }
        try (Stream<Path> s = Files.walk(dir)) {
            return s.filter(p -> p.toString().endsWith(".java")).limit(MAX_FILES)
                    .anyMatch(p -> CONTROLLER.matcher(read(p)).find());
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static String read(Path p) {
        try {
            return Files.size(p) < 1_000_000 ? TextFiles.read(p) : "";
        } catch (IOException | RuntimeException e) {
            return "";
        }
    }
}
