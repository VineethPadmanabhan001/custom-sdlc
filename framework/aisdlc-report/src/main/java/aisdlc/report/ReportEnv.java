package aisdlc.report;

import aisdlc.core.Clock;
import aisdlc.core.Config;
import aisdlc.core.Locations;
import aisdlc.core.Paths;
import aisdlc.core.ProcessRunner;
import aisdlc.core.StateStore;
import aisdlc.core.Templates;
import aisdlc.core.Trailers;
import java.nio.file.Path;

/**
 * What the report classes need from the outside: the repo, where the platform home and team kit are, the clock, the process
 * runner for git, and the jar's version. {@link #system} gives the real ones; tests pass a manual clock, fixed locations and
 * a fake runner.
 */
public final class ReportEnv {

    private final Path root;
    private final Locations locations;
    private final Clock clock;
    private final ProcessRunner runner;
    private final String version;

    public ReportEnv(Path repoRoot, Locations locations, Clock clock, ProcessRunner runner, String version) {
        this.root = repoRoot.toAbsolutePath().normalize();
        this.locations = locations;
        this.clock = clock;
        this.runner = runner;
        this.version = version;
    }

    /** The real environment for a repo. */
    public static ReportEnv system(Path repoRoot) {
        String v = ReportEnv.class.getPackage().getImplementationVersion();
        return new ReportEnv(repoRoot, Locations.fromEnvironment(), Clock.system(), ProcessRunner.system(),
                v == null || v.isBlank() ? "dev" : v);
    }

    public Path root() {
        return root;
    }

    public Locations locations() {
        return locations;
    }

    public Clock clock() {
        return clock;
    }

    public ProcessRunner runner() {
        return runner;
    }

    /** The version text as written in {@code AI-Framework}: {@code aisdlc 0.1.0}. */
    public String frameworkVersion() {
        return "aisdlc " + Trailers.versionText(version);
    }

    public Paths paths() {
        return new Paths(root);
    }

    public Config config() {
        return Config.load(root, locations);
    }

    public Templates templates() {
        return new Templates(root, locations);
    }

    public StateStore store() {
        return new StateStore(root, clock);
    }
}
