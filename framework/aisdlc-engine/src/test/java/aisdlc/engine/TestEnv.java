package aisdlc.engine;

import aisdlc.contract.ContractCheck;
import aisdlc.contract.ContractPin;
import aisdlc.core.Clock;
import aisdlc.core.Config;
import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.Json;
import aisdlc.core.Locations;
import aisdlc.core.TextFiles;
import aisdlc.ingest.IngestService;
import aisdlc.questions.NewQuestion;
import aisdlc.questions.Question;
import aisdlc.questions.QuestionService;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/** A temp git repo, the real platform home, a manual clock and the engine, for the engine's tests. */
public final class TestEnv {

    public static final String FEATURE = "order-status";

    public final Path root;
    public final Path outside;
    public final Path platformHome;
    public final Path jar;
    public final Clock.Manual manual;
    public final Clock clock;
    public final Engine engine;
    public final StepEngine steps;
    public final Lifecycle lifecycle;
    public final Git git;
    /** The dependency map's builder (slice 2, DD-29): a fake Maven, so no engine test starts Maven. */
    public final FakeDeps deps;
    /** The local Maven install of a linked feature (slice 2, DD-30): a fake, so no engine test starts Maven. */
    public final FakeInstall install = new FakeInstall();

    public TestEnv(Path tmp) throws IOException {
        this(tmp, false);
    }

    /** With {@code realClock} the engine uses the system clock (for tests that call commands which do). */
    public TestEnv(Path tmp, boolean realClock) throws IOException {
        this(tmp, realClock, null);
    }

    /**
     * With a team kit folder ({@code teamDir}, null for none): the engine finds the kit there, its {@code knowledge/}
     * folder included (slice 2, DD-28). {@link #teamKitWithSamples} makes one with the five sample microskills.
     */
    public TestEnv(Path tmp, boolean realClock, Path teamDir) throws IOException {
        this.manual = realClock ? null : Clock.manual(Instant.parse("2026-12-13T10:00:00Z"));
        this.clock = realClock ? Clock.system() : manual;
        this.root = tmp.resolve("repo");
        this.outside = tmp.resolve("outside");
        Files.createDirectories(outside);
        this.platformHome = Path.of(System.getProperty("basedir", ".")).resolve("../platform").toAbsolutePath().normalize();
        if (!Files.isRegularFile(platformHome.resolve("platform.yaml"))) {
            throw new IllegalStateException("platform home not found at " + platformHome);
        }
        this.jar = tmp.resolve("bin").resolve("aisdlc.jar");
        Files.createDirectories(jar.getParent());
        Files.writeString(jar, "not a real jar");
        this.git = Git.init(root);
        TextFiles.write(root.resolve("README.md"), "# repo\n");
        git.add("README.md");
        // the tests' own setting: no plan review (D-095), so a test of another subject does not meet its reviewer step
        TextFiles.write(root.resolve(".aisdlc/config.yaml"), withTestDefaults(""));
        git.add(".aisdlc/config.yaml");
        git.commit("initial");
        this.deps = new FakeDeps(tmp.resolve("deps-fake"), clock);
        this.engine = new Engine(root, Locations.of(platformHome, teamDir), clock, jar).useDepsBuilder(deps)
                .useInstaller(install);
        this.steps = new StepEngine(engine);
        this.lifecycle = new Lifecycle(engine);
    }

    /**
     * A team kit in {@code tmp/team} whose {@code knowledge/} folder holds copies of the platform's five sample microskills
     * ({@code platform/samples/team-kit/knowledge}). It is not a git repo, so its source is {@code team at no commit}.
     */
    public static Path teamKitWithSamples(Path tmp) throws IOException {
        Path platform = Path.of(System.getProperty("basedir", ".")).resolve("../platform").toAbsolutePath().normalize();
        Path from = platform.resolve("samples/team-kit/knowledge");
        Path team = tmp.resolve("team");
        Path to = team.resolve("knowledge");
        try (java.util.stream.Stream<Path> s = Files.walk(from)) {
            for (Path p : s.toList()) {
                Path target = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(p, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
        return team;
    }

    public Engine engineWithTeam(Path team) {
        return new Engine(root, Locations.of(platformHome, team), clock, jar).useDepsBuilder(deps).useInstaller(install);
    }

    /**
     * An engine on this repo with a user-level folder (slice 2, DD-30): {@code start} lists the repo in its
     * {@code repos.json}, and a home feature finds its linked features there. Give the test's own folder, never the
     * developer's real one.
     */
    public Engine engineWithUserHome(aisdlc.core.UserHome home) {
        return new Engine(root, engine.locations(), clock, jar, home).useDepsBuilder(deps).useInstaller(install);
    }

    /** Sets {@code deps.internalGroups} (committed) and writes the service's {@code pom.xml} (slice 2, DD-29). */
    public void internalGroups() {
        config("deps:\n  internalGroups: [\"com.acme.\"]\n");
        FakeDeps.writePom(root);
        git.add("pom.xml");
        git.commit("pom");
    }

    // ---- setup helpers ----

    public void start(String mode) {
        new StartService(engine).start(FEATURE, mode);
    }

    public void start() {
        start("full");
    }

    /** Writes the repo config and commits it, so the tree stays clean. */
    public void config(String yaml) {
        TextFiles.write(root.resolve(".aisdlc/config.yaml"), withTestDefaults(yaml));
        git.add(".aisdlc/config.yaml");
        git.commit("config");
    }

    /**
     * {@code yaml} with the tests' own setting {@code review.plan: off} (D-095), unless it sets {@code review.plan}
     * itself. The platform says on; the tests of the plan review ({@code PlanReviewTest}) turn it on again.
     */
    static String withTestDefaults(String yaml) {
        String off = "  plan: \"off\"\n";
        java.util.regex.Matcher review = java.util.regex.Pattern.compile("(?m)^review:[ \\t]*\\r?\\n((?:[ \\t]+.*\\r?\\n?)*)")
                .matcher(yaml);
        if (!review.find()) {
            return yaml + (yaml.isEmpty() || yaml.endsWith("\n") ? "" : "\n") + "review:\n" + off;
        }
        if (java.util.regex.Pattern.compile("(?m)^[ \\t]+plan:").matcher(review.group(1)).find()) {
            return yaml;
        }
        int at = review.start(1);
        return yaml.substring(0, at) + off + yaml.substring(at);
    }

    public Path resource(String name) throws IOException {
        Path target = outside.resolve(name);
        try (InputStream in = TestEnv.class.getResourceAsStream("/" + name)) {
            Files.copy(in, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        return target;
    }

    public void ingest() throws IOException {
        new IngestService(root, clock).ingest(resource("order-status-api-design.docx"), FEATURE);
    }

    public void ingest(Path docx) {
        new IngestService(root, clock).ingest(docx, FEATURE);
    }

    public void pin() throws IOException {
        new ContractPin(root, clock).pin(resource("orders-api.yaml"), null, FEATURE);
    }

    public void checkContract() {
        new ContractCheck(root, clock).run(FEATURE);
    }

    /** Start, ingest, pin and check the contract: ready for stage 4 (the stage is set to 4). */
    public void readyForGrill() throws IOException {
        start();
        ingest();
        pin();
        checkContract();
        setStage(4);
    }

    /** {@code input done} (slice 2, T-28): stage 1 no longer ends by itself. */
    public void inputDone() {
        new GatherInputs(engine).done(FEATURE);
    }

    public void setStage(int stage) {
        engine.store().update(FEATURE, s -> s.stage = stage);
    }

    public FeatureState state() {
        return engine.store().read(FEATURE);
    }

    public void minutes(long m) {
        manual.advance(Duration.ofMinutes(m));
    }

    public QuestionService questions() {
        return engine.questions(FEATURE);
    }

    public static NewQuestion q(String text, String answerer, boolean blocking, String stakes) {
        return new NewQuestion(text, "why " + text, "recommended " + text, answerer, blocking, stakes, null, null);
    }

    public static NewQuestion q(String text, String answerer, boolean blocking, String stakes, String chunk) {
        return new NewQuestion(text, "why " + text, "recommended " + text, answerer, blocking, stakes, List.of(chunk), null);
    }

    public Question get(String id) {
        return questions().get(id).orElseThrow();
    }

    public JsonNode guardJson() {
        return Json.readTree(root.resolve(".aisdlc/local/guard.json"));
    }

    public Path featureDir() {
        return root.resolve("docs/aisdlc").resolve(FEATURE);
    }

    public Path briefFile(Answer a) {
        return root.resolve(a.agent.brief);
    }

    public String configString(String key) {
        return Config.load(root, engine.locations()).getString(key);
    }
}
