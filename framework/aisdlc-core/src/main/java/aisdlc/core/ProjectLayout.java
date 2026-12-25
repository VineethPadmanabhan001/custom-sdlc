package aisdlc.core;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * How a repo's Spring Boot code is laid out (the user, 2026-12-24). Two patterns are in use:
 * <ul>
 *   <li>{@link #APPLICATION}: the code and its tests are in the application, which has its {@code @SpringBootApplication}
 *       class under {@code src/main/java};</li>
 *   <li>{@link #LIBRARY}: an API library that a lightweight application takes as a dependency. The code and all its tests
 *       are in the library, whose only {@code @SpringBootApplication} class is under {@code src/test/java}, for the tests.</li>
 * </ul>
 * {@code project.layout} in the configuration says which one a repo is ({@code library} or {@code application}); the
 * default {@code auto} reads the code. An empty repo (greenfield) shows nothing, so there the setting has to say it.
 */
public enum ProjectLayout {
    APPLICATION,
    LIBRARY,
    /** {@code auto} found no {@code @SpringBootApplication} class anywhere: an empty repo, or another kind of project. */
    UNKNOWN;

    /** The configuration key. */
    public static final String KEY = "project.layout";

    private static final Set<String> SKIP_DIRS = Set.of("target", ".git", "node_modules", ".aisdlc", "build", ".idea", ".mvn");
    private static final Pattern BOOT_APP = Pattern.compile("(?m)^\\s*@SpringBootApplication\\b");
    /**
     * What starts an application in the main sources (review W15): the annotation, or a call that starts Spring, for a
     * class with a company's own annotation, and Kotlin's {@code runApplication}.
     */
    private static final Pattern STARTS_APP = Pattern.compile("(?m)^\\s*@SpringBootApplication\\b"
            + "|\\bSpringApplication\\s*\\.\\s*run\\s*\\(|\\bnew\\s+SpringApplicationBuilder\\s*\\(|\\brunApplication\\s*<");

    /** The layout of the repo at {@code root}: {@code project.layout} when it says one, else what the code shows. */
    public static ProjectLayout of(Path root, Config config) {
        String v = config == null ? "auto" : config.getString(KEY, "auto");
        switch (v == null ? "auto" : v.strip().toLowerCase(Locale.ROOT)) {
            case "library":
                return LIBRARY;
            case "application":
                return APPLICATION;
            default:
                return detect(root);
        }
    }

    /**
     * What the code shows: code that starts an application under {@code src/main/java} or {@code src/main/kotlin}; else an
     * application class only under {@code src/test/java} or {@code src/test/kotlin}; else none. Each search stops at the
     * first file it finds.
     */
    public static ProjectLayout detect(Path root) {
        if (anySource(root, List.of("/src/main/java/", "/src/main/kotlin/"), STARTS_APP)) {
            return APPLICATION;
        }
        return anySource(root, List.of("/src/test/java/", "/src/test/kotlin/"), STARTS_APP) ? LIBRARY : UNKNOWN;
    }

    /**
     * True when a {@code .java} or {@code .kt} file under one of {@code folders} (such as {@code /src/main/java/})
     * matches {@code pattern}. Skips build output and tool folders, and stops at the first match.
     */
    public static boolean anySource(Path root, List<String> folders, Pattern pattern) {
        if (root == null || !Files.isDirectory(root)) {
            return false;
        }
        boolean[] found = {false};
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    return !dir.equals(root) && SKIP_DIRS.contains(dir.getFileName().toString())
                            ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    String n = file.toString().replace('\\', '/');
                    if ((n.endsWith(".java") || n.endsWith(".kt")) && folders.stream().anyMatch(n::contains)
                            && attrs.size() < 1_000_000 && pattern.matcher(TextFiles.read(file)).find()) {
                        found[0] = true;
                        return FileVisitResult.TERMINATE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            throw AisdlcException.internal("cannot search " + root + ": " + e.getMessage(), e);
        }
        return found[0];
    }

    /**
     * The {@code .java} files with {@code @SpringBootApplication} whose path contains {@code folder} (such as
     * {@code /src/main/java/}), skipping build output and tool folders.
     */
    public static List<Path> applicationClasses(Path root, String folder) {
        List<Path> out = new ArrayList<>();
        if (root == null || !Files.isDirectory(root)) {
            return out;
        }
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    return !dir.equals(root) && SKIP_DIRS.contains(dir.getFileName().toString())
                            ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    String n = file.toString().replace('\\', '/');
                    if (n.endsWith(".java") && n.contains(folder) && attrs.size() < 1_000_000
                            && BOOT_APP.matcher(TextFiles.read(file)).find()) {
                        out.add(file);
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            throw AisdlcException.internal("cannot search " + root + ": " + e.getMessage(), e);
        }
        return out;
    }
}
