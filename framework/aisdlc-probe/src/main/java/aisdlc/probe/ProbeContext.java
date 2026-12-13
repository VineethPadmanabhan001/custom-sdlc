package aisdlc.probe;

import aisdlc.core.Config;
import aisdlc.core.Git;
import aisdlc.core.Locations;
import aisdlc.core.ProcessRunner;
import aisdlc.install.InstallEnvironment;
import aisdlc.install.ProbeHandler;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Everything a probe may touch, as injectable parts. The real set comes from {@link InstallEnvironment#real}; every
 * test builds its own with a temp user home, a fake runner and fake routes, so no test reaches the machine.
 *
 * <p>A probe writes only inside {@link #runDir()}. {@link #shared} carries findings from one probe to a later one
 * (check 2's accepted models to check 3).
 */
public final class ProbeContext {

    private final InstallEnvironment env;
    private final ProbeHandler.Options options;
    private final Path runDir;
    private final Locations locations;
    private final Config config;
    private final Redactor redactor;
    private final Routes routes;
    private final Tuning tuning;
    private final Map<String, Object> shared = new ConcurrentHashMap<>();
    private java.util.function.Supplier<Path> runningJar = aisdlc.guard.GuardInstaller::runningJar;

    public ProbeContext(InstallEnvironment env, ProbeHandler.Options options, Path runDir, Redactor redactor, Routes routes,
                        Tuning tuning) {
        this.env = env;
        this.options = options;
        this.runDir = runDir;
        this.locations = env.locations();
        this.redactor = redactor;
        this.routes = routes;
        this.tuning = tuning;
        this.config = loadConfig(env, locations);
    }

    private static Config loadConfig(InstallEnvironment env, Locations locations) {
        Path repo = Git.findRepoRoot(env.workDir());
        try {
            return Config.load(repo != null ? repo : env.userHome().root(), locations);
        } catch (RuntimeException e) {
            return Config.of(Map.of(), Map.of(), Map.of());
        }
    }

    public InstallEnvironment env() {
        return env;
    }

    public ProbeHandler.Options options() {
        return options;
    }

    /** {@code <user home>\probe\<stamp>}: the only folder a probe writes to. */
    public Path runDir() {
        return runDir;
    }

    public Locations locations() {
        return locations;
    }

    /** The merged configuration at the start of the run (before this run writes anything). */
    public Config config() {
        return config;
    }

    public Redactor redactor() {
        return redactor;
    }

    public Routes routes() {
        return routes;
    }

    public Tuning tuning() {
        return tuning;
    }

    public ProcessRunner runner() {
        return env.runner();
    }

    /** The jar this code runs from (the guard hook runs it), or null when it runs from classes. A test sets its own. */
    public Path runningJar() {
        return runningJar.get();
    }

    public ProbeContext withRunningJar(java.util.function.Supplier<Path> supplier) {
        this.runningJar = supplier;
        return this;
    }

    public Map<String, Object> shared() {
        return shared;
    }

    /** A request for a short command, with the run's time limit. */
    public ProcessRunner.Request quick(List<String> command, Path workDir) {
        return ProcessRunner.Request.of(command, workDir, Duration.ofSeconds(tuning.commandSeconds()));
    }

    /** The folder for this probe's scratch files, created on demand: {@code <run folder>\<name>}. */
    public Path scratch(String name) {
        Path p = runDir.resolve(name);
        try {
            java.nio.file.Files.createDirectories(p);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        return p;
    }
}
