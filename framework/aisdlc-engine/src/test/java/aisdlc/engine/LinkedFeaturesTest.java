package aisdlc.engine;

import static aisdlc.engine.BuildFakes.STATUS;
import static aisdlc.engine.BuildFakes.UNKNOWN;
import static aisdlc.engine.BuildFakes.write;
import static aisdlc.engine.Support.assertExit;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.Ids;
import aisdlc.core.ProcessRunner;
import aisdlc.core.TextFiles;
import aisdlc.core.UserHome;
import aisdlc.ingest.InputModel;
import aisdlc.questions.Notes;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Linked features (slice 2, step 6; DD-30; WP65's proof, spec 13.1): two temp repos registered in a temp
 * {@code repos.json} in the test's own user home (never the developer's real one).
 *
 * <ul>
 *   <li>{@code start --linked-to} records the link and builds the technical source {@code linked-<home>} from the home
 *       feature's TRs for this repo, its active notes and its knowledge; the home is never written; a missing home is
 *       refused;</li>
 *   <li>the home finds its linked features through {@code repos.json} only;</li>
 *   <li>a task whose {@code Needs} is not met answers {@code human} {@code needs}; a {@code P<n>} need is met when the
 *       linked phase's stage 8 is left, or by {@code needs done}; a {@code #released} need only by {@code needs done};</li>
 *   <li>the {@code install} step runs once at the end of a linked feature's phase, after a green precheck, and a failure
 *       only warns;</li>
 *   <li>the planner's brief and a phase PR's description name the linked features; a feature with no link is as
 *       before.</li>
 * </ul>
 */
class LinkedFeaturesTest {

    static final String F = TestEnv.FEATURE;
    static final String LIB = "util-x";

    /** The home feature's record: TR-02 belongs in util-x (by its remote's name), TR-03 in another repo. */
    static final String HOME_CLARIFICATIONS = """
            # Clarifications: order-status

            ## Clarifications

            None.

            ## Requirements

            - FR-01: The status of a known order is returned.

            ## Technical requirements

            ### TR-01: The service caches the lookups
            - Statement: The service keeps the last lookups in a cache.
            - Source: DN-001
            - Status: agreed

            ### TR-02: A shared library parses carrier codes
            - Statement: Carrier codes are parsed in a new shared library.
            - Source: DN-001
            - Status: agreed
            - Repo: util-x

            ### TR-03: Another library writes the audit log
            - Statement: The audit log is written by a library of its own.
            - Source: DN-002
            - Status: assumption
            - Answerer: tech-lead
            - Repo: audit-lib

            ## Knowledge applied

            - integration.carrier-gateway (team): alias "carrier gateway" in DN-001
            """;

    @TempDir
    Path tmp;

    UserHome home;
    TestEnv homeEnv;
    Engine homeEngine;
    TestEnv libEnv;
    Engine libEngine;

    @BeforeEach
    void setUp() throws IOException {
        home = UserHome.of(tmp.resolve("user-home"));
        homeEnv = new TestEnv(tmp.resolve("home"));
        homeEngine = homeEnv.engineWithUserHome(home);
        libEnv = new TestEnv(tmp.resolve("lib"));
        // the library's clone: its folder is "repo", its remote names it util-x
        libEnv.git.run("remote", "add", "origin", "https://dev.azure.com/acme/shop/_git/util-x");
        libEngine = libEnv.engineWithUserHome(home);
    }

    private String linkedTo() {
        return homeEnv.root + "#" + F;
    }

    /** The home feature started, with its record and two notes, one of them withdrawn. */
    private void homeWithRecord() {
        new StartService(homeEngine).start(F, "full");
        TextFiles.write(homeEnv.featureDir().resolve("clarifications.md"), HOME_CLARIFICATIONS);
        GatherInputs inputs = new GatherInputs(homeEngine);
        inputs.noteAdd(F, "Carrier codes go to a new shared library, util-x.\n# Not a heading\nIt is a Maven project.",
                Notes.CHAT);
        inputs.noteAdd(F, "The audit log goes to audit-lib.", Notes.CHAT);
        inputs.noteWithdraw(F, "DN-002", "the audit log stays in the service");
    }

    private void startLib(String name) {
        new StartService(libEngine).start(name, "full", null, null, linkedTo());
    }

    /** Every file of a repo outside .git, to its SHA-256. */
    private static Map<String, String> snapshot(Path root) throws IOException {
        Map<String, String> out = new TreeMap<>();
        try (Stream<Path> s = Files.walk(root)) {
            for (Path p : s.filter(Files::isRegularFile).toList()) {
                String rel = root.relativize(p).toString().replace('\\', '/');
                if (!rel.startsWith(".git/")) {
                    out.put(rel, Ids.sha256(p));
                }
            }
        }
        return out;
    }

    // ---- start --linked-to ----

    @Test
    void startLinkedRecordsTheLinkAndATechnicalSourceAndNeverWritesTheHome() throws IOException {
        homeWithRecord();
        Map<String, String> before = snapshot(homeEnv.root);
        String homeState = TextFiles.read(homeEnv.root.resolve(".aisdlc/local/order-status.json"));

        StartService.Result r = new StartService(libEngine).start(LIB, "full", null, null, linkedTo());
        assertThat(r.linkedTo()).isEqualTo(homeEnv.root + "#" + F);
        assertThat(r.toMap()).containsEntry("linkedTo", homeEnv.root + "#" + F);
        assertThat(r.notes()).anySatisfy(n -> assertThat(n).contains("linked to feature order-status",
                "input source linked-order-status", "kind technical"));

        FeatureState s = libEngine.store().read(LIB);
        assertThat(s.link.homeRepo).isEqualTo(homeEnv.root.toString());
        assertThat(s.link.homeFeature).isEqualTo(F);
        assertThat(s.link.homeRepoId).isEqualTo(Links.repoId(homeEnv.root)).matches("[0-9a-f]{12}");
        assertThat(s.link.at).isNotNull();
        assertThat(s.history.get(0).event).isEqualTo("start");
        assertThat(s.history.get(0).detail).containsEntry("linkedTo", homeEnv.root + "#" + F);
        assertThat(s.history).anyMatch(h -> "input.added".equals(h.event) && "linked-order-status".equals(h.detail.get("name"))
                && "technical".equals(h.detail.get("kind")));
        assertThat(s.inputs.hashes).containsKey("inputs/linked-order-status/manifest.json");

        // an ordinary technical document source (DD-26): its chunks, kind and format
        InputModel.Source source = InputModel.find(libEnv.root, LIB, "linked-order-status").orElseThrow();
        assertThat(source.kind()).isEqualTo("technical");
        assertThat(source.format()).isEqualTo("md");
        assertThat(source.changed()).as("the home's record is as it was added").isNull();
        assertThat(source.origin().path).isEqualTo(homeEnv.featureDir().resolve("clarifications.md").toString());
        assertThat(source.chunks()).extracting(InputModel.Chunk::heading).contains("TR-02: A shared library parses carrier codes",
                "DN-001");
        String text = TextFiles.normalizeNewlines(TextFiles.read(
                libEnv.root.resolve("docs/aisdlc/util-x/inputs/linked-order-status/text.md")));
        assertThat(text).contains("Linked from order-status", homeEnv.root.toString(),
                "TR-02: A shared library parses carrier codes", "- Statement: Carrier codes are parsed in a new shared "
                        + "library.\n- Source: DN-001\n- Status: agreed\n- Repo: util-x",
                "Carrier codes go to a new shared library, util-x.", "\\# Not a heading",
                "- integration.carrier-gateway (team): alias \"carrier gateway\" in DN-001")
                .as("only the TRs for this repo, and only active notes").doesNotContain("TR-01", "TR-03", "audit-lib");
        // the technical track has a source, so the linked feature's grilling has a technical run
        assertThat(new Tracks(libEngine, LIB).hasTechnical()).isTrue();

        // the home is only read
        assertThat(snapshot(homeEnv.root)).isEqualTo(before);
        assertThat(TextFiles.read(homeEnv.root.resolve(".aisdlc/local/order-status.json"))).isEqualTo(homeState);
        // the home's state file has no link and no needs: optional fields, absent when empty, schema unchanged
        assertThat(homeState).doesNotContain("\"link\"").doesNotContain("\"needs\"");
        assertThat(homeEngine.store().read(F).schema).isEqualTo(FeatureState.SCHEMA);
        assertThat(TextFiles.read(libEnv.root.resolve(".aisdlc/local/util-x.json"))).contains("\"link\"")
                .doesNotContain("\"needs\"");
    }

    @Test
    void startLinkedIsRefusedWhenTheHomeIsMissingAndMakesNothing() {
        homeWithRecord();
        StartService lib = new StartService(libEngine);
        assertExit(2, () -> lib.start(LIB, "full", null, null, tmp.resolve("nowhere") + "#" + F))
                .hasMessageContaining("no home repo");
        assertExit(2, () -> lib.start(LIB, "full", null, null, homeEnv.root + "#other-feature"))
                .hasMessageContaining("has no feature other-feature");
        assertExit(2, () -> lib.start(LIB, "full", null, null, homeEnv.root.toString())).hasMessageContaining("#");
        assertExit(2, () -> lib.start(LIB, "full", null, null, homeEnv.root + "#Bad Name"));
        assertExit(2, () -> lib.start(LIB, "full", null, null, libEnv.root + "#" + F)).hasMessageContaining("this repo");
        assertThat(libEngine.store().exists(LIB)).isFalse();
        assertThat(libEnv.git.branchExists("aisdlc/util-x/plan")).isFalse();
        assertThat(libEnv.root.resolve("docs/aisdlc/util-x")).doesNotExist();
        // a quoted path is read as the path
        new StartService(libEngine).start(LIB, "full", null, null, "\"" + homeEnv.root + "\"#" + F);
        assertThat(libEngine.store().read(LIB).link.homeFeature).isEqualTo(F);
    }

    // ---- the home finds its linked features (T-14, O-117) ----

    @Test
    void theHomeFindsItsLinkedFeaturesThroughReposJsonOnly() {
        homeWithRecord();
        startLib(LIB);
        // another feature of the library's repo, linked to another home feature: not this one's
        new StartService(libEngine).start("other-lib", "full");

        List<Links.Linked> found = new Links(homeEngine).linkedFeatures(F);
        assertThat(found).singleElement().satisfies(l -> {
            assertThat(l.feature()).isEqualTo(LIB);
            assertThat(l.root()).isEqualTo(libEnv.root);
            assertThat(l.repoId()).isEqualTo(Links.repoId(libEnv.root));
            assertThat(l.describe()).contains("util-x in " + libEnv.root, "stage 0");
        });
        assertThat(new Links(homeEngine).linkedNames(F)).containsExactly(LIB);
        assertThat(new Links(homeEngine).linkedFeatures("another-feature")).isEmpty();
        // the test's repos.json lists both repos
        assertThat(TextFiles.read(home.reposJson())).contains(libEnv.root.toString().replace("\\", "\\\\"));
        // an engine with no user home reads no repos.json, so it finds nothing
        assertThat(new Links(homeEnv.engine).linkedFeatures(F)).isEmpty();
        // the link is found by the repo ID too, when the home's clone path was written another way
        libEngine.store().update(LIB, s -> s.link.homeRepo = "Z:/moved/clone");
        assertThat(new Links(homeEngine).linkedNames(F)).containsExactly(LIB);
        libEngine.store().update(LIB, s -> s.link.homeRepoId = "000000000000");
        assertThat(new Links(homeEngine).linkedNames(F)).isEmpty();
    }

    @Test
    void phaseBuiltMeansThePhasesStageEightWasLeft() {
        FeatureState s = new FeatureState();
        s.stage = 4;
        assertThat(Links.phaseBuilt(s, 1)).isFalse();
        s.stage = 8;
        s.phase = 1;
        assertThat(Links.phaseBuilt(s, 1)).isFalse();
        s.stage = 9;
        assertThat(Links.phaseBuilt(s, 1)).isTrue();
        assertThat(Links.phaseBuilt(s, 2)).isFalse();
        s.stage = 8;
        s.phase = 2;
        assertThat(Links.phaseBuilt(s, 1)).isTrue();
        s.stage = 11;
        assertThat(Links.phaseBuilt(s, 2)).isTrue();
        s.stage = Stages.COMPLETE;
        assertThat(Links.phaseBuilt(s, 3)).isTrue();
    }

    // ---- Needs: step answers human until it is met ----

    /** The home at stage 8, phase 1, with BuildFakes' plan and {@code Needs} on P1-T1. */
    private StepEngine homeAtBuild(String needs, BuildFakes.Checks checks) {
        if (!homeEngine.store().exists(F)) {
            new StartService(homeEngine).start(F, "full");
        }
        String plan = BuildFakes.plan(false).replace("  - Tests: OrderStatusContractTest, StatusDerivationTest#shipped\n",
                "  - Tests: OrderStatusContractTest, StatusDerivationTest#shipped\n  - Needs: " + needs + "\n");
        TextFiles.write(homeEnv.featureDir().resolve("plan.md"), plan);
        TextFiles.write(homeEnv.featureDir().resolve("clarifications.md"), BuildFakes.CLARIFICATIONS);
        homeEnv.git.run("add", "-A", "--", "docs");
        homeEnv.git.commit("order-status: documents");
        homeEngine.store().update(F, s -> {
            s.stage = 8;
            s.phase = 1;
        });
        return new StepEngine(homeEngine, StepRegistry.standard(homeEngine).withCheckRunner(checks));
    }

    @Test
    void aTaskWhoseNeedsIsNotMetWaitsUntilTheLinkedPhaseIsBuilt() {
        homeWithRecord();
        startLib(LIB);
        StepEngine steps = homeAtBuild("util-x#P1", new BuildFakes.Checks());

        Answer a = steps.step(F, "cli", false);
        assertThat(a.kind).isEqualTo("human");
        assertThat(a.human.action).isEqualTo(NeedsCheck.ACTION).isIn(Answer.HUMAN_ACTIONS);
        assertThat(a.human.command).isEqualTo("aisdlc needs done P1-T1");
        assertThat(a.message).contains("Task P1-T1 (Status of a known order) waits for a linked feature.",
                "Build linked feature util-x, phase 1, first", "in " + libEnv.root, "stage 0, start",
                "Only the developer runs aisdlc needs done");
        assertThat(homeEngine.store().read(F).work).as("no attempt starts").doesNotContainKey("P1-T1");

        // the linked feature builds its phase 1: still at stage 8, the need is not met
        libEngine.store().update(LIB, s -> {
            s.stage = 8;
            s.phase = 1;
        });
        assertThat(steps.step(F, "cli", false).human.action).isEqualTo("needs");
        // stage 8 of phase 1 left: met
        libEngine.store().update(LIB, s -> s.stage = 9);
        Answer agent = steps.step(F, "cli", false);
        assertThat(agent.kind).isEqualTo("agent");
        assertThat(agent.agent.work).isEqualTo("P1-T1");
        // once the task is under way, its Needs is not asked again
        libEngine.store().update(LIB, s -> s.stage = 4);
        assertThat(steps.step(F, "cli", false).id).as("the open step is shown again").isEqualTo(agent.id);
    }

    @Test
    void needsDoneConfirmsANeedTheJarCannotSee() {
        new StartService(homeEngine).start(F, "full");
        StepEngine steps = homeAtBuild("util-x#P1", new BuildFakes.Checks());
        Answer a = steps.step(F, "cli", false);
        assertThat(a.human.action).isEqualTo("needs");
        assertThat(a.message).contains("The jar finds no linked feature util-x of this feature",
                "aisdlc start util-x --linked-to " + homeEnv.root + "#order-status", "aisdlc needs done P1-T1");

        HumanActions actions = new HumanActions(homeEngine);
        assertExit(2, () -> actions.needsDone(F, "P9-T9", null)).hasMessageContaining("no task P9-T9");
        assertExit(2, () -> actions.needsDone(F, "P1-T2", null)).hasMessageContaining("has no Needs line");
        assertExit(2, () -> actions.needsDone(F, " ", null));
        homeEngine.store().update(F, s -> {
            FeatureState.OpenStep os = new FeatureState.OpenStep();
            os.id = "S-agent";
            os.kind = "agent";
            os.leaseUntil = "2999-01-01T00:00:00Z";
            s.openStep = os;
        });
        assertExit(3, () -> actions.needsDone(F, "P1-T1", null)).hasMessageContaining("human-only");
        homeEngine.store().update(F, s -> s.openStep = null);
        assertThat(homeEngine.store().read(F).needs).isEmpty();

        String line = actions.needsDone(F, "P1-T1", "built on the other laptop");
        assertThat(line).isEqualTo("Confirmed the needs of P1-T1: util-x#P1 (built on the other laptop). The next aisdlc "
                + "step can start the task.");
        FeatureState s = homeEngine.store().read(F);
        assertThat(s.needs).singleElement().satisfies(c -> {
            assertThat(c.task).isEqualTo("P1-T1");
            assertThat(c.need).isEqualTo("util-x#P1");
            assertThat(c.reason).isEqualTo("built on the other laptop");
            assertThat(c.at).isNotNull();
        });
        assertThat(s.history).filteredOn(h -> NeedsCheck.EVENT.equals(h.event)).singleElement()
                .satisfies(h -> assertThat(h.detail).containsEntry("task", "P1-T1")
                        .containsEntry("needs", List.of("util-x#P1")).containsEntry("reason", "built on the other laptop"));
        assertThat(TextFiles.read(homeEnv.root.resolve(".aisdlc/local/order-status.json"))).contains("\"needs\"");

        // again: nothing changes
        assertThat(actions.needsDone(F, "P1-T1", null)).contains("confirmed already");
        assertThat(homeEngine.store().read(F).history).filteredOn(h -> NeedsCheck.EVENT.equals(h.event)).hasSize(1);

        Answer agent = steps.step(F, "cli", false);
        assertThat(agent.kind).isEqualTo("agent");
        assertThat(agent.agent.work).isEqualTo("P1-T1");
    }

    @Test
    void aReleasedNeedIsMetOnlyByTheDevelopersConfirmation() {
        homeWithRecord();
        startLib(LIB);
        libEngine.store().update(LIB, s -> s.stage = Stages.COMPLETE); // the linked feature is complete
        StepEngine steps = homeAtBuild("util-x#released, util-x#P1", new BuildFakes.Checks());

        Answer a = steps.step(F, "cli", false);
        assertThat(a.kind).isEqualTo("human");
        assertThat(a.human.action).isEqualTo("needs");
        assertThat(a.message).contains("Release util-x, then confirm with aisdlc needs done P1-T1.")
                .as("its phase 1 is built").doesNotContain("Build linked feature");

        assertThat(new HumanActions(homeEngine).needsDone(F, "P1-T1", "util-x 1.0.0 is on the feed"))
                .contains("util-x#released", "util-x#P1");
        assertThat(steps.step(F, "cli", false).kind).isEqualTo("agent");
    }

    // ---- the install step of a linked feature ----

    /** The library's feature (named order-status, linked to the home) at stage 8 with BuildFakes' two-phase plan. */
    private StepEngine libAtBuild(BuildFakes.Checks checks) {
        new StartService(homeEngine).start(F, "full");
        new StartService(libEngine).start(F, "full", null, null, linkedTo());
        BuildFakes.readyForBuild(libEnv, false);
        return new StepEngine(libEngine, StepRegistry.standard(libEngine).withCheckRunner(checks));
    }

    @Test
    void theInstallRunsOnceWhenAPhaseOfALinkedFeatureIsBuilt() {
        BuildFakes.Checks checks = new BuildFakes.Checks();
        StepEngine steps = libAtBuild(checks);
        checks.green().green();
        Answer a = steps.step(F, "cli", false);
        write(libEnv, STATUS, "class Status { }\n");
        Answer second = steps.after(F, a.id, a.token, null, false);
        assertThat(libEnv.install.calls).as("not before the phase's last task").isEmpty();
        write(libEnv, UNKNOWN, "class Unknown { }\n");
        Answer done = steps.after(F, second.id, second.token, null, false);

        assertThat(done.kind).isEqualTo("done");
        assertThat(done.message).contains("Phase P1 is built", "The library of phase P1 is installed in the local Maven "
                + "repository (mvnw -B -q install -DskipTests). The home feature order-status can build against it.");
        assertThat(libEnv.install.calls).containsExactly(libEnv.root);
        assertThat(InstallStep.ARGS).containsExactly("-B", "-q", "install", "-DskipTests");
        FeatureState s = libEnv.state();
        assertThat(s.mechanical).as("the marker is cleared").isNull();
        assertThat(s.history).filteredOn(h -> InstallStep.EVENT.equals(h.event)).singleElement()
                .satisfies(h -> assertThat(h.detail).containsEntry("phase", "P1").containsEntry("outcome", "installed")
                        .containsEntry("exitCode", 0).doesNotContainKey("cause"));

        // once: the next step does not install again
        assertThat(steps.step(F, "cli", false).kind).isEqualTo("done");
        assertThat(libEnv.install.calls).hasSize(1);
        // the home is not linked: its own builds never install
        assertThat(homeEnv.install.calls).isEmpty();
    }

    @Test
    void aFailedInstallIsInfrastructureAndOnlyWarns() {
        BuildFakes.Checks checks = new BuildFakes.Checks();
        StepEngine steps = libAtBuild(checks);
        libEnv.install.failing();
        checks.green().green();
        Answer a = steps.step(F, "cli", false);
        write(libEnv, STATUS, "class Status { }\n");
        Answer second = steps.after(F, a.id, a.token, null, false);
        write(libEnv, UNKNOWN, "class Unknown { }\n");
        Answer done = steps.after(F, second.id, second.token, null, false);

        assertThat(done.kind).as("a failure never stops the stage").isEqualTo("done");
        assertThat(done.message).contains("Phase P1 is built", "The local install of phase P1 failed (exit code 1: "
                + "[ERROR] Failed to execute goal install: the repo cannot be reached). The workflow goes on; run mvnw -B "
                + "-q install -DskipTests in this repo by hand");
        assertThat(libEnv.state().history).filteredOn(h -> InstallStep.EVENT.equals(h.event)).singleElement()
                .satisfies(h -> assertThat(h.detail).containsEntry("outcome", "failed").containsEntry("cause",
                        "infrastructure").containsEntry("exitCode", 1));
        assertThat(libEnv.state().mechanical).isNull();
        // not tried again
        steps.step(F, "cli", false);
        assertThat(libEnv.install.calls).hasSize(1);
    }

    @Test
    void anInstallThatThrowsOnlyWarnsAndTheInstallWaitsForAGreenPrecheck() {
        BuildFakes.Checks checks = new BuildFakes.Checks();
        StepEngine steps = libAtBuild(checks);
        // the phase is built while the feature is not linked yet: no install
        FeatureState.Link link = libEnv.state().link;
        libEnv.engine.store().update(F, s -> s.link = null);
        checks.green().green();
        Answer a = steps.step(F, "cli", false);
        write(libEnv, STATUS, "class Status { }\n");
        Answer second = steps.after(F, a.id, a.token, null, false);
        write(libEnv, UNKNOWN, "class Unknown { }\n");
        assertThat(steps.after(F, second.id, second.token, null, false).message).doesNotContain("install");
        assertThat(libEnv.install.calls).isEmpty();

        // linked now, but the last precheck (the developer's own, on a changed tree) is red: the install waits
        write(libEnv, "src/main/java/com/example/status/Extra.java", "class Extra { }\n");
        libEnv.engine.store().update(F, s -> {
            s.link = link;
            FeatureState.PrecheckEntry red = new FeatureState.PrecheckEntry();
            red.id = "PC-0100";
            red.result = "red";
            red.at = libEnv.clock.iso();
            s.addPrecheck(red);
        });
        Answer waits = steps.step(F, "cli", false);
        assertThat(waits.kind).isEqualTo("done");
        assertThat(waits.message).contains("The local install of phase P1 (mvnw -B -q install -DskipTests) waits for a "
                + "green precheck of the tree: run aisdlc precheck, then aisdlc step");
        assertThat(libEnv.install.calls).isEmpty();
        assertThat(libEnv.state().history).noneMatch(h -> InstallStep.EVENT.equals(h.event));

        // the developer's green precheck of the tree: the install runs; one that throws only warns
        checks.greenNow(libEnv);
        libEnv.install.throwing = new IllegalStateException("disk full");
        Answer done = steps.step(F, "cli", false);
        assertThat(done.kind).isEqualTo("done");
        assertThat(done.message).contains("The local install of phase P1 failed (IllegalStateException: disk full)");
        assertThat(libEnv.install.calls).hasSize(1);
        assertThat(libEnv.state().mechanical).isNull();
    }

    @Test
    void theRealInstallerIsMavensInstallAndATestEngineNeverStartsIt() {
        assertThat(libEnv.engine.installer()).isSameAs(libEnv.install);
        Engine plain = new Engine(libEnv.root, libEnv.engine.locations(), libEnv.clock, libEnv.jar);
        assertThat(plain.installer()).isNotSameAs(libEnv.install);
        assertThat(plain.useInstaller(libEnv.install).installer()).isSameAs(libEnv.install);
        assertThat(plain.useInstaller(null).installer()).isNotSameAs(libEnv.install);
        FakeInstall f = new FakeInstall();
        f.result = ProcessRunner.Result.success("");
        assertThat(f.install(libEnv.root, null).ok()).isTrue();
    }

    // ---- the planner's brief and check plan ----

    @Test
    void thePlannerBriefOfAHomeFeatureAsksForTheNeedsAndTheReleasedVersionTask() throws IOException {
        DocsFixture.toStage6(homeEnv);
        // no linked feature yet: the brief is as before
        Answer before = new StepEngine(homeEngine).step(F, "cli", false);
        assertThat(TextFiles.read(homeEnv.briefFile(before))).doesNotContain("linked feature").doesNotContain("{{");
        new StepEngine(homeEngine).abandon(F, false);
        homeEngine.store().update(F, s -> s.plan.attempts = 0);

        startLib(LIB);
        Answer a = new StepEngine(homeEngine).step(F, "cli", false);
        assertThat(a.agent.name).isEqualTo("aisdlc:planner");
        String brief = TextFiles.read(homeEnv.briefFile(a));
        assertThat(brief).doesNotContain("{{").contains("The linked features. Part of this work is built in other repos",
                "- util-x in " + libEnv.root + " (stage 0, start)", "`Needs: util-x#P1`",
                "\"Move to the released version of <linked feature>\", with `Needs: <linked feature>#released`",
                "version line in the POM");

        // check plan: a Needs that names no linked feature only warns
        String plan = DocsFixture.validPlan(homeEnv).replaceFirst("(?m)^(  - Tests: .*)$", "$1\n  - Needs: util-x#P1, ghost#released");
        DocsFixture.writePlan(homeEnv, plan);
        Answer done = new StepEngine(homeEngine).after(F, a.id, a.token, "cli", false);
        assertThat(done.kind).isEqualTo("done");
        assertThat(done.message).contains("It warns (1): task P1-T1 needs ghost#released, but this feature has no known "
                + "linked feature ghost");
        assertThat(new PlanStage(homeEngine).exitWarnings(F, homeEngine.store().read(F))).singleElement().asString()
                .contains("ghost");
        assertThat(new Links(homeEngine).namesForPlan(F)).containsExactly(LIB);
    }

    // ---- the PR description of a home feature ----

    @Test
    void aHomePhasePrDescriptionListsTheLinkedPrsToMergeAndReleaseFirst() throws IOException {
        PrFixture fx = new PrFixture(tmp.resolve("pr"));
        try {
            fx.phaseBuilt(1);
            Engine prHome = fx.env.engineWithUserHome(home);
            new StartService(libEngine).start(LIB, "full", null, null, fx.env.root + "#" + F);
            libEngine.store().update(LIB, s -> {
                s.stage = 10;
                s.phase = 1;
                FeatureState.Pr pr = new FeatureState.Pr();
                pr.kind = "phase";
                pr.phase = "P1";
                pr.number = 12;
                s.prs.add(pr);
            });
            StepEngine steps = new StepEngine(prHome, StepRegistry.standard(prHome).withCheckRunner(fx.checks));
            Answer a = steps.step(F, "cli", false);
            assertThat(a.human.action).isEqualTo("open-pr");
            String text = TextFiles.read(fx.env.root.resolve(".aisdlc/local/pr-order-status-p1.md"));
            assertThat(text).contains("## Merge and release first", "Merge their PRs and release their libraries before "
                    + "this PR", "- util-x in " + libEnv.root + ": PR 12 (P1), not merged yet.");
            assertThat(text.indexOf("## Merge and release first")).isGreaterThan(text.indexOf("## What this PR covers"))
                    .isLessThan(text.indexOf("## AI assistance"));
            // the plan PR does not need the library; a feature with no linked feature gets no section
            assertThat(new Links(prHome).prSection(F, true)).isEmpty();
            assertThat(new Links(prHome).prSection("no-such-feature", false)).isEmpty();
            assertThat(new Links(fx.env.engine).prSection(F, false)).as("no user home: no link").isEmpty();
        } finally {
            fx.close();
        }
    }

    // ---- a feature with no link ----

    @Test
    void aFeatureWithNoLinkGetsEmptyValuesAndReadsNoReposJson() {
        homeWithRecord();
        Links links = new Links(homeEngine);
        assertThat(links.planner(F)).containsExactly(Map.entry(Links.PLANNER_KEY, ""));
        assertThat(links.prSection(F, false)).isEmpty();
        assertThat(links.namesForPlan(F)).as("no plan").isNull();
        assertThat(Links.linkLine(homeEngine.store().read(F))).isNull();
        startLib(LIB);
        assertThat(Links.linkLine(libEngine.store().read(LIB))).isEqualTo("linked to order-status in " + homeEnv.root);
        assertThat(Links.sourceName("a-very-long-feature-name-of-forty-chars")).hasSizeLessThanOrEqualTo(40)
                .startsWith("linked-").doesNotEndWith("-");
    }

    @Test
    void aTrNamesThisRepoByItsFolderOrItsRemote() {
        Links links = new Links(libEngine);
        assertThat(links.repoNames()).containsExactly("repo", "util-x");
        for (String v : List.of("util-x", "Util-X", "`util-x`", "util-x (a new repo)", "https://dev.azure.com/acme/shop/_git/util-x",
                "D:\\repos\\util-x", "repo", "util-x.git")) {
            assertThat(links.namesThisRepo(v)).as(v).isTrue();
        }
        for (String v : List.of("", "none", "audit-lib", "util-xy", "this one")) {
            assertThat(links.namesThisRepo(v)).as(v).isFalse();
        }
    }
}
