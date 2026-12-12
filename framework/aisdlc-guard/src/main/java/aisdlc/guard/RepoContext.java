package aisdlc.guard;

import aisdlc.core.Clock;
import aisdlc.core.Paths;
import java.nio.file.Files;
import java.nio.file.Path;

/** What the rules need to know about the repo: its root, its guard state and the time. */
public record RepoContext(Path repoRoot, GuardState state, Clock clock) {

    /** Reads the guard state of the repo at {@code repoRoot}. */
    public static RepoContext of(Path repoRoot, Clock clock) {
        Path root = repoRoot.toAbsolutePath().normalize();
        return new RepoContext(root, GuardState.read(root), clock);
    }

    /**
     * Finds the repo root from a folder: the nearest folder at or above it that holds {@code .aisdlc/local/guard.json},
     * else the nearest one with a {@code .git}, else null.
     */
    public static Path locate(Path start) {
        Path p = start.toAbsolutePath().normalize();
        Path git = null;
        for (Path d = p; d != null; d = d.getParent()) {
            if (Files.isRegularFile(new Paths(d).guardState())) {
                return d;
            }
            if (git == null && Files.exists(d.resolve(".git"))) {
                git = d;
            }
        }
        return git;
    }
}
