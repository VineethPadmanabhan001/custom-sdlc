package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.Config;
import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.InstallInfo;
import aisdlc.core.Locations;
import aisdlc.core.Paths;
import aisdlc.core.ProcessRunner;
import aisdlc.core.StateStore;
import aisdlc.core.Templates;
import aisdlc.core.UserHome;
import aisdlc.deps.DepsMap;
import aisdlc.deps.Maven;
import aisdlc.guard.GuardInstaller;
import aisdlc.questions.QuestionService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * What the engine's services share for one repo: paths, state store, git, clock, locations of the platform home and the
 * team kit, and the jar the java guard form runs. Configuration is read again on each call to {@link #config()}, so a
 * change in a config file counts at once.
 */
public final class Engine {

    private final Path root;
    private final Locations locations;
    private final Clock clock;
    private final Path jar;
    private final Paths paths;
    private final StateStore store;
    private final Git git;
    private final UserHome userHome;
    private volatile DepsBuilder depsBuilder;
    private volatile Installer installer;

    /**
     * Builds and writes the dependency map of a repo (slice 2, DD-29): {@code DepsMap} over the repo's Maven for real.
     * Tests replace it with a fake ({@link #useDepsBuilder}), so no test starts Maven. Like {@code DepsMap.build}, it
     * returns a result for a Maven failure and does not throw.
     */
    @FunctionalInterface
    public interface DepsBuilder {
        DepsMap.Result build(Path repoRoot, Config config);
    }

    /**
     * Runs the Maven wrapper's {@code install} in a linked feature's repo (slice 2, DD-30): {@code mvnw -B -q install
     * -DskipTests}, so the home feature builds against the snapshot in the local Maven repository. Tests replace it with
     * a fake ({@link #useInstaller}), so no test starts Maven. It returns Maven's result and does not throw for a Maven
     * failure.
     */
    @FunctionalInterface
    public interface Installer {
        ProcessRunner.Result install(Path repoRoot, Config config);
    }

    /** An engine that records nothing in a user-level folder ({@code repos.json} is not written): for tests and tools. */
    public Engine(Path repoRoot, Locations locations, Clock clock, Path jar) {
        this(repoRoot, locations, clock, jar, null);
    }

    /**
     * @param userHome the user-level folder ({@code start} appends the repo to its {@code repos.json}, O-16); null for
     *                 none
     */
    public Engine(Path repoRoot, Locations locations, Clock clock, Path jar, UserHome userHome) {
        this.userHome = userHome;
        this.root = repoRoot.toAbsolutePath().normalize();
        this.locations = locations;
        this.clock = clock;
        this.jar = jar;
        this.paths = new Paths(root);
        this.store = new StateStore(root, clock);
        this.git = new Git(root);
        this.depsBuilder = this::realDeps;
        this.installer = Engine::realInstall;
    }

    /**
     * The engine for a repo as the commands use it: platform home and team kit from the environment (a system property of the same name wins), the system clock and the jar for the repo's hooks.
     */
    public static Engine forRepo(Path repoRoot) {
        UserHome home = UserHome.fromEnvironment();
        return new Engine(repoRoot, Locations.fromEnvironment(), Clock.system(), hooksJar(home, GuardInstaller.runningJar()), home);
    }

    /**
     * The jar a repo's hooks name: the stable copy in {@code <user home>\bin} (O-11), as in the UI. {@code aisdlc.cmd} runs
     * the jar of one version, and {@code update} moves on to another: hooks that name the old one would keep the old guard,
     * and refuse every tool call once its folder is gone. Without a stable copy, the jar that runs.
     */
    static Path hooksJar(UserHome home, Path running) {
        return running == null || home == null || !Files.isRegularFile(home.stableJar()) ? running : home.stableJar();
    }

    /** The user-level folder, or null when this engine records nothing there. */
    public UserHome userHome() {
        return userHome;
    }

    /**
     * The folder the developer chose for clones of other repos ({@code setup --clone-dir}, in {@code install.json}; D-090),
     * or null: each clone then goes beside its repo. Always null without a user-level folder.
     */
    public Path cloneDir() {
        InstallInfo info = userHome == null ? null : InstallInfo.read(userHome);
        return info == null ? null : info.cloneDirPath();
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

    public Path jar() {
        return jar;
    }

    public Paths paths() {
        return paths;
    }

    public StateStore store() {
        return store;
    }

    public Git git() {
        return git;
    }

    public Config config() {
        return Config.load(root, locations);
    }

    public Templates templates() {
        return new Templates(root, locations);
    }

    public QuestionService questions(String feature) {
        return new QuestionService(root, feature, clock, templates());
    }

    /** What builds the dependency map ({@link DepsSteps} calls it). */
    public DepsBuilder depsBuilder() {
        return depsBuilder;
    }

    /** Replaces what builds the dependency map (tests pass a fake); null restores the real one. Returns this engine. */
    public Engine useDepsBuilder(DepsBuilder builder) {
        this.depsBuilder = builder != null ? builder : this::realDeps;
        return this;
    }

    /**
     * The real map: the repo's Maven through the system's process runner, the user home's cache
     * ({@code <user home>\cache\deps}), this engine's clock, {@code .aisdlc/local} for the tree's file.
     */
    private DepsMap.Result realDeps(Path repoRoot, Config config) {
        UserHome home = userHome != null ? userHome : UserHome.fromEnvironment();
        return new DepsMap(repoRoot, DepsMap.Settings.of(config), Maven.forRepo(repoRoot, config, ProcessRunner.system()),
                home.depsCacheDir(), clock, new Paths(repoRoot).localDir()).build();
    }

    /** What runs the local Maven install of a linked feature ({@link InstallStep} calls it). */
    public Installer installer() {
        return installer;
    }

    /** Replaces what runs the local Maven install (tests pass a fake); null restores the real one. Returns this engine. */
    public Engine useInstaller(Installer i) {
        this.installer = i != null ? i : Engine::realInstall;
        return this;
    }

    /** The real install: the repo's Maven wrapper (else {@code mvn}), within {@code precheck.timeoutMinutes}. */
    private static ProcessRunner.Result realInstall(Path repoRoot, Config config) {
        int minutes = Math.max(1, config.getInt("precheck.timeoutMinutes", 30));
        return Maven.forRepo(repoRoot, config, ProcessRunner.system()).run(InstallStep.ARGS, repoRoot,
                java.time.Duration.ofMinutes(minutes));
    }

    /** The feature's state; exit 2 when it has none. */
    public FeatureState state(String feature) {
        return store.read(feature);
    }

    /** The feature's folder relative to the repo, with a trailing slash: {@code docs/aisdlc/<feature>/}. */
    public String featureRel(String feature) {
        return paths.rel(paths.featureDir(feature)) + "/";
    }

    /**
     * True when the feature is complete (O-21): mode understand at stage 6 or more; modes full and quick at stage 13
     * ({@code completedAt} is set when stage 12, the retro, is left; O-114).
     */
    public static boolean isComplete(FeatureState s) {
        if (FeatureState.MODE_UNDERSTAND.equals(s.mode)) {
            return s.stage > Stages.LAST_UNDERSTAND;
        }
        return s.stage >= Stages.COMPLETE;
    }

    /** Features that have a state file and are not complete. */
    public List<String> openFeatures() {
        return store.list().stream().filter(f -> !isComplete(store.read(f))).toList();
    }

    /** The platform home, or exit 2 when it cannot be found. */
    public Path requirePlatformHome() {
        Path home = locations.platformHome();
        if (home == null || !java.nio.file.Files.isDirectory(home)) {
            throw AisdlcException.usage("the platform home was not found (" + home + "); set AISDLC_HOME to the folder "
                    + "that holds platform.yaml, templates and plugin");
        }
        return home;
    }
}
