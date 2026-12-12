package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.Config;
import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.Locations;
import aisdlc.core.Paths;
import aisdlc.core.StateStore;
import aisdlc.core.Templates;
import aisdlc.core.UserHome;
import aisdlc.guard.GuardInstaller;
import aisdlc.questions.QuestionService;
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
    }

    /**
     * The engine for a repo as the commands use it: platform home and team kit from the environment (a system property of the same name wins), the system clock and the running jar.
     */
    public static Engine forRepo(Path repoRoot) {
        return new Engine(repoRoot, Locations.fromEnvironment(), Clock.system(), GuardInstaller.runningJar(),
                UserHome.fromEnvironment());
    }

    /** The user-level folder, or null when this engine records nothing there. */
    public UserHome userHome() {
        return userHome;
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

    /** The feature's state; exit 2 when it has none. */
    public FeatureState state(String feature) {
        return store.read(feature);
    }

    /** The feature's folder relative to the repo, with a trailing slash: {@code docs/aisdlc/<feature>/}. */
    public String featureRel(String feature) {
        return paths.rel(paths.featureDir(feature)) + "/";
    }

    /**
     * True when the feature is complete (O-21): mode understand at stage 6 or more; modes full and quick at stage 12
     * ({@code completedAt} is set when stage 11 is left).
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
