package aisdlc.ui.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.contract.ContractPin;
import aisdlc.copilot.FakeCopilotEngine;
import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.ProcessRunner;
import aisdlc.core.TextFiles;
import aisdlc.engine.Answer;
import aisdlc.engine.FakeMaven;
import aisdlc.engine.GatherInputs;
import aisdlc.engine.HumanActions;
import aisdlc.engine.Lifecycle;
import aisdlc.engine.PrecheckCheckRunner;
import aisdlc.engine.SampleStory;
import aisdlc.engine.StaleSync;
import aisdlc.engine.StartService;
import aisdlc.engine.StepEngine;
import aisdlc.engine.StepRegistry;
import aisdlc.engine.TestEnv;
import aisdlc.ingest.IngestService;
import aisdlc.questions.QuestionService;
import aisdlc.runner.RunEvents;
import aisdlc.runner.RunView;
import aisdlc.runner.RunnerSettings;
import aisdlc.runner.ScriptedAsks;
import aisdlc.runner.StageRunner;
import aisdlc.runner.TestPermissions;
import aisdlc.vcs.AdoStub;
import aisdlc.vcs.PrService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * The same files from both front ends (slice 1c, 13.3; WP40): two copies of one fixture repo (the sample service of 1b's
 * story, with a bare {@code origin} each), one fixed clock, the same fake agents ({@link Story}).
 *
 * <ul>
 *   <li><b>Copy A, the CLI's way:</b> {@link StepEngine} with front end {@code cli}; the fake agents called directly
 *       ({@link Story#act}, which is {@code StoryAgents.act} plus 1b's reviewer and fixes); the developer's commands as
 *       the CLI's commands carry them out ({@code ingest}, {@code input done}, {@code contract pin}, {@code questions answer},
 *       {@code pr record}, {@code state advance}, {@code step --choice accept}), on the fixed clock.</li>
 *   <li><b>Copy B, the UI's way:</b> {@link StageRunner} with the fake engine playing the same agents in sessions; the
 *       buttons' {@link HumanActions}; answers as the Q&amp;A screen records them, then {@code answered}; decisions with
 *       {@code choose}; <b>Next</b> with {@code next}.</li>
 * </ul>
 *
 * Then {@link Parity} compares {@code plan.md}, {@code questions.json}, {@code clarifications.md},
 * {@code deviations.yaml}, the effective contract, {@code reports/*}, the PR files, and each branch's commits (trees and
 * messages). Only what differs by front end is normalised ({@link Parity#normalise}); anything else that differs fails,
 * naming the file and its first differing line. 1b's full story is compared, and its quick story with an API change.
 *
 * <p>The clock is fixed in both copies and moves only where the story moves it (a minute before the developer answers
 * GQ-001), so every timestamp the jar writes is the same. The CLI's commands themselves build their services on the system
 * clock ({@code Engine.forRepo}), so copy A calls what each command calls, with the command's arguments, on the fixed
 * clock.
 */
@Timeout(value = 10, unit = java.util.concurrent.TimeUnit.MINUTES)
class FrontEndParityTest {

    static final String F = TestEnv.FEATURE;
    static final Duration WAIT = Duration.ofSeconds(60);
    /** The fixed clock of both copies: behind real time, so the fake Maven's Surefire reports count as new. */
    static final Instant START = Instant.now().truncatedTo(ChronoUnit.MINUTES).minus(Duration.ofHours(2));

    @TempDir
    Path tmp;

    private TestEnv fixture;
    private Path docx;
    private Path contract;
    private final List<AutoCloseable> closers = new ArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        Path dir = Files.createDirectories(tmp.resolve("fixture"));
        fixture = new TestEnv(dir, false);
        System.setProperty("AISDLC_HOME", fixture.platformHome.toString());
        SampleStory.service(fixture, dir);
        // one place for the developer's files, so both copies record the same source paths
        docx = fixture.resource("order-status-api-design.docx");
        contract = fixture.resource("orders-api.yaml");
    }

    @AfterEach
    void tearDown() throws Exception {
        for (AutoCloseable c : closers) {
            c.close();
        }
        System.clearProperty("AISDLC_HOME");
    }

    /**
     * A copy of the fixture repo in {@code tmp/<name>}: the fixture's {@code main} with the same commits, its own bare
     * {@code origin}, and the engine on the fixed clock.
     */
    private TestEnv copy(String name) throws IOException {
        Path dir = Files.createDirectories(tmp.resolve(name));
        TestEnv env = new TestEnv(dir, false);
        env.manual.set(START);
        env.git.run("fetch", "-q", fixture.root.toString(), "main");
        env.git.run("reset", "-q", "--hard", "FETCH_HEAD");
        Path origin = dir.resolve("origin.git");
        new Git(dir).run("init", "-q", "--bare", origin.toString());
        env.git.run("remote", "add", "origin", origin.toString());
        env.git.run("push", "-q", "origin", "main");
        assertThat(env.git.run("rev-parse", "HEAD").out().trim())
                .isEqualTo(fixture.git.run("rev-parse", "main").out().trim());
        return env;
    }

    // ---- the story, written once for both front ends ----

    /** One front end: how the developer starts, runs, answers, records and moves on. */
    abstract static class Way {
        final TestEnv env;
        final FakeMaven maven;
        final StepRegistry registry;

        Way(TestEnv env) {
            this.env = env;
            this.maven = new FakeMaven(env.root);
            this.registry = StepRegistry.standard(env.engine).withCheckRunner(new PrecheckCheckRunner(env.engine, maven));
        }

        void start(String mode) {
            new StartService(env.engine).start(F, mode);
        }

        /** Quick mode, as the start skill and the UI's start form both start it (A-7, B-14). */
        void startQuick(String description, String apiChange) {
            Path file = env.featureDir().resolve(StartService.QUICK_DESCRIPTION_FILE);
            TextFiles.write(file, description + "\n");
            new StartService(env.engine).start(F, FeatureState.MODE_QUICK, file, apiChange);
        }

        /** Runs the current stage until it needs the developer, a PR, or is done (decisions are accepted). */
        abstract Answer run();

        /** <b>Next</b>: the stage's exit checks, the move, then the next stage's run. */
        abstract Answer next();

        abstract void ingest(Path docx);

        /** <b>Inputs complete</b> (slice 2, T-28): stage 1 ends only when the developer says so. */
        abstract void inputDone();

        abstract void pin(Path contract);

        /** Answers the question the run waits for, then the run goes on. */
        abstract Answer answer(String questionId, String text);

        abstract void prRecord(int number);
    }

    /** Copy A: the CLI's front end (the driver skill's {@code step} loop and the developer's commands). */
    static final class Cli extends Way {
        private final StepEngine steps;
        private Answer held;

        Cli(TestEnv env) {
            super(env);
            this.steps = new StepEngine(env.engine, registry);
        }

        private Answer carry(Answer a) {
            while (true) {
                if (Answer.AGENT.equals(a.kind)) {
                    Story.act(env, a); // the fake agent, called directly
                    a = steps.after(F, a.id, a.token, StepEngine.FRONT_CLI, false);
                } else if (Answer.ASK.equals(a.kind) && a.isChoice()) {
                    a = steps.after(F, a.id, a.token, StepEngine.FRONT_CLI, false, "accept", null); // step --choice accept
                } else {
                    held = a;
                    return a;
                }
            }
        }

        @Override
        Answer run() {
            return carry(steps.step(F, StepEngine.FRONT_CLI, false));
        }

        @Override
        Answer next() {
            Lifecycle.Moved m = new Lifecycle(env.engine).advance(F, null); // state advance
            assertThat(m.ok()).as("advance from %s: %s", m.from(), m.failures()).isTrue();
            return run();
        }

        @Override
        void ingest(Path docx) {
            // ingest <docx>: the ingest module's command, then the engine's stale marking (engine.cli.IngestCommand)
            new IngestService(env.root, env.clock).ingest(docx.toAbsolutePath().normalize(), F);
            for (String f : env.engine.store().list()) {
                new StaleSync(env.engine).sync(f);
            }
        }

        @Override
        void inputDone() {
            new GatherInputs(env.engine).done(F); // input done: the service InputCommand.Done calls
        }

        @Override
        void pin(Path contract) {
            new ContractPin(env.root, env.clock).pin(contract.toAbsolutePath().normalize(), null, F); // contract pin <file>
        }

        @Override
        Answer answer(String questionId, String text) {
            // questions answer <id> --text <t>: the source is "developer, in chat"
            new QuestionService(env.root, F, env.clock, env.engine.templates()).answer(questionId, text, null);
            assertThat(held.ask.questionId).isEqualTo(questionId);
            return carry(steps.after(F, held.id, held.token, StepEngine.FRONT_CLI, false));
        }

        @Override
        void prRecord(int number) {
            // pr record <n>: the current stage's branch (PrRecordCommand)
            AdoStub stub = AdoStub.forFeature(env.root, ProcessRunner.system(), env.engine.config(), F).withoutFetch();
            new PrService(env.engine.store(), stub, env.engine.git()).record(F, number, null, false);
        }
    }

    /** Copy B: the UI's front end without the screens: the stage runner, the fake engine and the buttons' services. */
    final class Ui extends Way {
        final FakeCopilotEngine copilot;
        final StageRunner runner;
        final HumanActions actions;

        Ui(TestEnv env) {
            super(env);
            this.copilot = Story.register(new FakeCopilotEngine(env.clock), env, Story.Options.plain());
            this.runner = new StageRunner(registry, () -> copilot, new TestPermissions(), ScriptedAsks.waiting(),
                    RunEvents.NONE, RunnerSettings.defaults().withWatchMillis(100));
            this.actions = new HumanActions(registry, maven);
            closers.add(runner);
            closers.add(copilot);
        }

        /** Waits until the run settles; a decision is accepted on the decision panel's endpoint ({@code choose}). */
        private Answer settle() {
            RunView v = runner.awaitSettled(F, WAIT);
            while (v.status() == RunView.Status.WAITING_FOR_DEVELOPER && v.answer().isChoice()) {
                runner.choose(F, v.stepId(), "accept", null);
                v = runner.awaitSettled(F, WAIT);
            }
            assertThat(v.status()).as("%s; engine problems: %s", v, copilot.problems())
                    .isIn(RunView.Status.IDLE, RunView.Status.WAITING_FOR_DEVELOPER);
            return v.answer();
        }

        @Override
        Answer run() {
            runner.start(F, false);
            return settle();
        }

        @Override
        Answer next() {
            Lifecycle.Moved m = runner.next(F, null);
            assertThat(m.ok()).as("advance from %s: %s", m.from(), m.failures()).isTrue();
            return settle();
        }

        @Override
        void ingest(Path docx) {
            actions.ingest(F, docx);
        }

        @Override
        void inputDone() {
            actions.inputDone(F); // the Inputs complete button
        }

        @Override
        void pin(Path contract) {
            actions.contractPin(F, contract, null);
        }

        @Override
        Answer answer(String questionId, String text) {
            RunView v = runner.view(F);
            assertThat(v.answer().ask.questionId).isEqualTo(questionId);
            // the Q&A screen: the answer as typed, with the UI's source, then the runner carries on
            env.questions().answer(questionId, text, null, aisdlc.questions.Answer.UI);
            runner.answered(F, v.stepId());
            return settle();
        }

        @Override
        void prRecord(int number) {
            actions.prRecord(F, number, null, false);
        }
    }

    /** 1b's full story, stage 0 to 12 (the retro, slice 2), then complete (13), the same steps on either front end. */
    static void fullStory(Way w, Path docx, Path contract) {
        w.start("full");
        assertThat(w.run().kind).isEqualTo(Answer.DONE);
        Answer a = w.next();
        assertThat(a.human.action).isEqualTo("gather-inputs"); // stage 1, Gather inputs
        w.ingest(docx);
        assertThat(w.run().human.action).as("stage 1 waits until the inputs are complete").isEqualTo("gather-inputs");
        w.inputDone();
        assertThat(w.run().kind).isEqualTo(Answer.DONE);
        assertThat(w.next().kind).isEqualTo(Answer.HUMAN);
        w.pin(contract);
        assertThat(w.run().kind).isEqualTo(Answer.DONE);
        assertThat(w.next().kind).isEqualTo(Answer.DONE); // stage 3, the contract check

        // stage 4: GQ-001 waits; a minute later the developer answers; round 2 settles it
        a = w.next();
        assertThat(a.ask.questionId).isEqualTo("GQ-001");
        w.env.minutes(1);
        assertThat(w.answer("GQ-001", "orderId, as the design says").kind).isEqualTo(Answer.DONE);

        assertThat(w.next().kind).isEqualTo(Answer.DONE); // stage 5: D-001 and D-005 accepted
        assertThat(w.next().kind).isEqualTo(Answer.DONE); // stage 6: the plan
        a = w.next(); // stage 7: the plan PR
        assertThat(a.human.action).isEqualTo("open-pr");
        w.prRecord(101);
        assertThat(w.run().kind).isEqualTo(Answer.DONE);

        assertThat(w.next().kind).isEqualTo(Answer.DONE); // stage 8, P1
        assertThat(w.next().kind).isEqualTo(Answer.DONE); // stage 9, P1: RF-001, the fix, round 2
        assertThat(w.next().human.pr.target).isEqualTo(SampleStory.PLAN_BRANCH); // stage 10, P1
        w.prRecord(102);
        assertThat(w.run().kind).isEqualTo(Answer.DONE);

        w.maven.redNext(1);
        assertThat(w.next().kind).isEqualTo(Answer.DONE); // stage 8, P2: the file list accepted, red, then green
        assertThat(w.env.state().history).as("the file list of P2-T1's attempt 1 was asked and accepted")
                .anyMatch(e -> "attempt.choice".equals(e.event) && Answer.ASK_FILES.equals(e.detail.get("ask"))
                        && "accept".equals(e.detail.get("choice")));
        assertThat(w.env.root.resolve(Story.OUTSIDE)).as("the red attempt is restored").doesNotExist();
        assertThat(w.next().kind).isEqualTo(Answer.DONE); // stage 9, P2
        assertThat(w.next().human.pr.target).isEqualTo(SampleStory.P1); // stage 10, P2
        w.prRecord(103);
        assertThat(w.run().kind).isEqualTo(Answer.DONE);
        assertThat(w.next().message).contains("Audit summary for order-status"); // stage 11
        retroThenComplete(w);
    }

    /**
     * Stage 12, the retro (slice 2, DD-32): no knowledge, so no signal and no model call on either front end; then Next
     * completes the feature at stage 13.
     */
    static void retroThenComplete(Way w) {
        Answer retro = w.next(); // stage 12
        assertThat(retro.kind).isEqualTo(Answer.DONE);
        assertThat(retro.message).contains("Stage 12 (retro): nothing to review");
        assertThat(w.env.state().stage).isEqualTo(12);
        w.next(); // complete
        assertThat(w.env.state().stage).isEqualTo(13);
        assertThat(w.env.state().retro).as("no retro run, no retro record").isNull();
    }

    @Test
    void fullModeGivesTheSameFilesFromTheCliAndFromTheRunner() throws Exception {
        TestEnv a = copy("cli");
        TestEnv b = copy("ui");
        fullStory(new Cli(a), docx, contract);
        fullStory(new Ui(b), docx, contract);

        Parity parity = new Parity(a, b);
        parity.compareFiles(List.of("docs/aisdlc/order-status/plan.md", "docs/aisdlc/order-status/questions.json",
                "docs/aisdlc/order-status/clarifications.md", "docs/aisdlc/contract/deviations.yaml",
                "docs/aisdlc/contract/orders-api.effective.yaml"));
        parity.compareFolder("docs/aisdlc/order-status/reports", "", 3);
        parity.compareFolder(".aisdlc/local", "pr-order-status-", 3);
        parity.compareBranches(List.of("main", SampleStory.PLAN_BRANCH, SampleStory.P1, SampleStory.P2));
        assertThat(parity.compared()).as("files and messages compared").isGreaterThan(100);
        parity.assertSame();

        // the front ends did differ where they should: the answer's source and the model trailer
        assertThat(TextFiles.read(a.featureDir().resolve("questions.json"))).contains(aisdlc.questions.Answer.CHAT);
        assertThat(TextFiles.read(b.featureDir().resolve("questions.json"))).contains(aisdlc.questions.Answer.UI);
        assertThat(parity.message(a, SampleStory.P1, "P1-T2: Status of a known order"))
                .contains("AI-Model-Configured: " + aisdlc.runner.StoryAgents.MODEL);
        assertThat(parity.message(b, SampleStory.P1, "P1-T2: Status of a known order"))
                .contains("AI-Model-Reported: " + aisdlc.runner.StoryAgents.MODEL);
    }

    /** 1b's quick story with an API change: stages 0, 2, 5, 6, 8 to 11 on one branch, one PR into main. */
    static void quickStory(Way w, Path contract) {
        w.startQuick("Return the order identifier as orderId.", "yes");
        assertThat(w.run().kind).isEqualTo(Answer.DONE);
        assertThat(w.next().kind).isEqualTo(Answer.HUMAN); // stage 2: the pin
        w.pin(contract);
        assertThat(w.run().kind).isEqualTo(Answer.DONE);
        assertThat(w.next().kind).isEqualTo(Answer.DONE); // stage 5: the griller's patch, accepted
        assertThat(w.next().kind).isEqualTo(Answer.DONE); // stage 6: the plan
        assertThat(w.next().kind).isEqualTo(Answer.DONE); // stage 8: the contract-test setup and P1-T2
        assertThat(w.next().kind).isEqualTo(Answer.DONE); // stage 9
        Answer a = w.next(); // stage 10
        assertThat(a.human.pr.target).isEqualTo("main");
        w.prRecord(201);
        assertThat(w.run().kind).isEqualTo(Answer.DONE);
        assertThat(w.next().kind).isEqualTo(Answer.DONE); // stage 11
        retroThenComplete(w);
    }

    @Test
    void quickModeWithAnApiChangeGivesTheSameFilesFromTheCliAndFromTheRunner() throws Exception {
        TestEnv a = copy("cli");
        TestEnv b = copy("ui");
        quickStory(new Cli(a), contract);
        quickStory(new Ui(b), contract);

        Parity parity = new Parity(a, b);
        parity.compareFiles(List.of("docs/aisdlc/order-status/plan.md", "docs/aisdlc/order-status/quick-description.txt",
                "docs/aisdlc/contract/deviations.yaml", "docs/aisdlc/contract/orders-api.effective.yaml"));
        parity.compareFolder("docs/aisdlc/order-status/reports", "", 1);
        parity.compareFolder(".aisdlc/local", "pr-order-status-", 1);
        parity.compareBranches(List.of("main", SampleStory.PLAN_BRANCH));
        assertThat(parity.compared()).as("files and messages compared").isGreaterThan(30);
        parity.assertSame();
        assertThat(parity.message(b, SampleStory.PLAN_BRANCH, "P1-T2: Make the change"))
                .contains("AI-Model-Reported: " + aisdlc.runner.StoryAgents.MODEL);
    }

    /** Reads every regular file under a folder of a repo, by name, for a failure message. */
    static Map<String, Path> files(Path dir, String prefix) throws IOException {
        Map<String, Path> out = new TreeMap<>();
        if (!Files.isDirectory(dir)) {
            return out;
        }
        try (Stream<Path> s = Files.list(dir)) {
            s.filter(Files::isRegularFile).filter(p -> p.getFileName().toString().startsWith(prefix))
                    .forEach(p -> out.put(p.getFileName().toString(), p));
        }
        return out;
    }
}
