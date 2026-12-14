package aisdlc.engine;

import static aisdlc.engine.Support.assertExit;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.questions.NewQuestion;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code state advance|skip}, {@code mode full}, {@code close}, and the exit check of each stage. */
class LifecycleTest {

    @TempDir
    Path tmp;

    TestEnv env;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp);
    }

    // ---- advance ----

    /** A stage handler whose exit check lets something else change the state first (another process, A23). */
    static StageHandler racing(StageHandler real, Runnable race) {
        return new StageHandler() {
            @Override
            public int stage() {
                return real.stage();
            }

            @Override
            public Answer decide(StepContext ctx) {
                return real.decide(ctx);
            }

            @Override
            public List<String> exitCheck(String feature, FeatureState s) {
                race.run();
                return real.exitCheck(feature, s);
            }
        };
    }

    @Test
    void advanceRefusesWhenTheStageChangedWhileItsCheckRan() {
        env.start();
        Lifecycle lc = new Lifecycle(env.engine, StepRegistry.standard(env.engine).with(racing(new StartStage(env.engine),
                () -> env.engine.store().update(TestEnv.FEATURE, s -> s.stage = 3))));
        assertExit(3, () -> lc.advance(TestEnv.FEATURE, null)).hasMessageContaining("changed");
        assertThat(env.state().stage).as("the other change stands; nothing moved on from it").isEqualTo(3);
        assertThat(env.state().history).noneMatch(h -> h.event.equals("state.advance"));
    }

    @Test
    void advanceRefusesWhenAStepOpenedWhileItsCheckRan() {
        env.start();
        Lifecycle lc = new Lifecycle(env.engine, StepRegistry.standard(env.engine).with(racing(new StartStage(env.engine),
                () -> env.engine.store().update(TestEnv.FEATURE, s -> {
                    s.openStep = new FeatureState.OpenStep();
                    s.openStep.id = "S-raced";
                    s.openStep.kind = "agent";
                    s.openStep.leaseUntil = "2026-12-13T14:00:00Z";
                }))));
        assertExit(3, () -> lc.advance(TestEnv.FEATURE, "go")).hasMessageContaining("changed");
        assertThat(env.state().stage).isZero();
        assertThat(env.state().openStep.id).as("the step that opened is kept").isEqualTo("S-raced");
    }

    @Test
    void advanceGoesOnWhenNothingChangedWhileItsCheckRan() {
        env.start();
        Lifecycle lc = new Lifecycle(env.engine, StepRegistry.standard(env.engine).with(racing(new StartStage(env.engine),
                () -> env.engine.store().update(TestEnv.FEATURE, s -> s.record(env.clock, "unrelated", null)))));
        assertThat(lc.advance(TestEnv.FEATURE, null).ok()).isTrue();
        assertThat(env.state().stage).isEqualTo(1);
    }

    @Test
    void advanceMovesOneStageWhenTheCheckPasses() {
        env.start();
        Lifecycle.Moved m = env.lifecycle.advance(TestEnv.FEATURE, null);
        assertThat(m.ok()).isTrue();
        assertThat(m.from()).isZero();
        assertThat(m.to()).isEqualTo(1);
        assertThat(env.state().stage).isEqualTo(1);
        assertThat(env.state().overrides).isEmpty();
        assertThat(env.state().history).anyMatch(h -> h.event.equals("state.advance"));
    }

    @Test
    void aFailingCheckStopsAdvanceWithTheFailuresAndNoOverride() {
        env.start();
        env.setStage(1);
        Lifecycle.Moved m = env.lifecycle.advance(TestEnv.FEATURE, null);
        assertThat(m.status()).isEqualTo("failed");
        assertThat(m.failures()).anyMatch(f -> f.contains("the feature has no input"));
        assertThat(env.state().stage).isEqualTo(1);
        assertThat(env.state().overrides).isEmpty();
    }

    @Test
    void anOverrideGoesOnAndIsRecordedWithItsReason() {
        env.start();
        env.setStage(1);
        Lifecycle.Moved m = env.lifecycle.advance(TestEnv.FEATURE, "no design document yet");
        assertThat(m.ok()).isTrue();
        assertThat(m.overridden()).isTrue();
        FeatureState s = env.state();
        assertThat(s.stage).isEqualTo(2);
        assertThat(s.overrides).hasSize(1);
        assertThat(s.overrides.get(0).stage).isEqualTo(1);
        assertThat(s.overrides.get(0).reason).isEqualTo("no design document yet");
        assertThat(s.overrides.get(0).check).contains("exit check of stage 1").contains("the feature has no input");
        assertThat(s.overrides.get(0).at).isEqualTo("2026-12-13T10:00:00Z");
    }

    @Test
    void aBlockingCheckRefusesEvenWithAnOverride() {
        env.start();
        env.config("checks:\n  ingest:\n    blocking: true\n");
        env.setStage(1);
        Lifecycle.Moved m = env.lifecycle.advance(TestEnv.FEATURE, "please");
        assertThat(m.status()).isEqualTo("blocked");
        assertThat(m.failures()).isNotEmpty();
        assertThat(env.state().stage).isEqualTo(1);
        assertThat(env.state().overrides).isEmpty();
    }

    @Test
    void anEmptyOverrideReasonIsAUsageError() {
        env.start();
        env.setStage(1);
        assertExit(2, () -> env.lifecycle.advance(TestEnv.FEATURE, "  "));
    }

    @Test
    void advanceIsRefusedWhileAStepIsOpen() throws IOException {
        env.readyForGrill();
        env.steps.step(TestEnv.FEATURE, "cli", false);
        assertExit(3, () -> env.lifecycle.advance(TestEnv.FEATURE, null)).hasMessageContaining("step is open");
        env.steps.abandon(TestEnv.FEATURE, false);
        assertThat(env.lifecycle.advance(TestEnv.FEATURE, null).ok()).isTrue();
    }

    @Test
    void advanceFromStage4NeedsAnOverrideForAnOpenBlockingQuestionAndForOneCarriedAsAnAssumption() throws IOException {
        env.readyForGrill();
        env.steps.step(TestEnv.FEATURE, "cli", false);
        env.questions().add(List.of(TestEnv.q("Q one", "developer", true, "high"), TestEnv.q("Q two", "developer", true, "low")));
        env.steps.abandon(TestEnv.FEATURE, true);
        Lifecycle.Moved open = env.lifecycle.advance(TestEnv.FEATURE, null);
        assertThat(open.status()).isEqualTo("failed");
        assertThat(open.failures()).containsExactly("GQ-001 is blocking and still open", "GQ-002 is blocking and still open");

        env.minutes(1);
        env.questions().acceptRecommended("GQ-001");
        env.questions().answer("GQ-002", "fine", null);
        env.questions().setStatus("GQ-002", "answered", null);
        Lifecycle.Moved assumed = env.lifecycle.advance(TestEnv.FEATURE, null);
        assertThat(assumed.failures()).containsExactly("GQ-001 is blocking and carried as an assumption (needs an override with a reason)");
        Lifecycle.Moved ok = env.lifecycle.advance(TestEnv.FEATURE, "the BA is away; assume the recommended answer");
        assertThat(ok.ok()).isTrue();
        assertThat(env.state().stage).isEqualTo(5);
        assertThat(env.state().overrides).hasSize(1);
    }

    @Test
    void advanceFromStage5OfAFullFeatureGoesToStage6() throws IOException {
        env.readyForGrill();
        env.setStage(5);
        TextFiles.write(env.featureDir().resolve("clarifications.md"), Support.validClarifications(env));
        Lifecycle.Moved m = env.lifecycle.advance(TestEnv.FEATURE, null);
        assertThat(m.ok()).isTrue();
        assertThat(m.complete()).isFalse();
        assertThat(env.state().stage).isEqualTo(6);
        // stage 6 is the plan stage now: its exit check is check plan, and there is no plan.md yet
        Lifecycle.Moved plan = env.lifecycle.advance(TestEnv.FEATURE, null);
        assertThat(plan.ok()).isFalse();
        assertThat(plan.failures()).anyMatch(f -> f.contains("plan.md does not exist"));
        assertThat(env.state().stage).isEqualTo(6);
    }

    @Test
    void understandModeEndsAfterStage5WithAHandStepAndRemovesTheGuards() throws IOException {
        env.start("understand");
        env.ingest();
        env.pin();
        env.checkContract();
        env.setStage(5);
        TextFiles.write(env.featureDir().resolve("clarifications.md"), Support.validClarifications(env));
        assertThat(env.root.resolve(".github/copilot/settings.local.json")).exists();
        Lifecycle.Moved m = env.lifecycle.advance(TestEnv.FEATURE, null);
        assertThat(m.ok()).isTrue();
        assertThat(m.complete()).isTrue();
        assertThat(m.handStep()).contains("spec PR").contains("aisdlc/order-status/plan").contains("clarifications.md");
        assertThat(Engine.isComplete(env.state())).isTrue();
        assertThat(env.state().history).anyMatch(h -> h.event.equals("feature.complete"));
        assertThat(env.root.resolve(".github/copilot/settings.local.json")).as("no open feature is left").doesNotExist();
        assertThat(env.root.resolve(".aisdlc/local/guard.json")).doesNotExist();
        assertExit(3, () -> env.lifecycle.advance(TestEnv.FEATURE, null)).hasMessageContaining("complete");
        assertThat(env.steps.step(TestEnv.FEATURE, "cli", false).kind).isEqualTo("done");
    }

    // ---- skip ----

    @Test
    void skippingTheCurrentStageRecordsTheReasonAndMovesOn() {
        env.start();
        env.setStage(1);
        Lifecycle.Moved m = env.lifecycle.skip(TestEnv.FEATURE, 1, "no design document");
        assertThat(m.to()).isEqualTo(2);
        FeatureState s = env.state();
        assertThat(s.skipped).hasSize(1);
        assertThat(s.skipped.get(0).stage).isEqualTo(1);
        assertThat(s.skipped.get(0).reason).isEqualTo("no design document");
    }

    @Test
    void aStageAheadIsRecordedAndPassedWhenReached() {
        env.start();
        env.setStage(3);
        Lifecycle.Moved m = env.lifecycle.skip(TestEnv.FEATURE, 4, "plan from a description");
        assertThat(m.to()).as("the current stage stays").isEqualTo(3);
        env.lifecycle.skip(TestEnv.FEATURE, 3, "no findings needed");
        assertThat(env.state().stage).as("stage 4 is skipped too").isEqualTo(5);
        assertThat(env.state().skipped).hasSize(2);
    }

    @Test
    void skipNeedsAReasonAndAStageNotBehindAndBuilt() {
        env.start();
        env.setStage(2);
        assertExit(2, () -> env.lifecycle.skip(TestEnv.FEATURE, 2, " "));
        assertExit(2, () -> env.lifecycle.skip(TestEnv.FEATURE, 1, "late"));
        // every stage is built since WP21: a stage ahead is skipped when it is reached; a stub could not be skipped
        StubStage stub = new StubStage(7, "WP-test") { };
        Lifecycle withStub = new Lifecycle(env.engine, StepRegistry.standard(env.engine).with(stub));
        assertExit(3, () -> withStub.skip(TestEnv.FEATURE, 7, "later")).hasMessageContaining("slice 1b");
        assertThat(env.state().skipped).isEmpty();
        env.lifecycle.skip(TestEnv.FEATURE, 7, "the plan PR is opened with the first phase");
        assertThat(env.state().skipped).singleElement().satisfies(k -> {
            assertThat(k.stage).isEqualTo(7);
            assertThat(k.phase).isNull();
        });
        assertThat(env.state().stage).isEqualTo(2);
    }

    // ---- mode full ----

    @Test
    void modeFullTurnsAnUnderstandFeatureIntoAFullOneAndKeepsTheStage() {
        env.start("understand");
        env.setStage(4);
        assertThat(env.lifecycle.modeFull(TestEnv.FEATURE)).contains("mode full");
        assertThat(env.state().mode).isEqualTo("full");
        assertThat(env.state().stage).isEqualTo(4);
        assertThat(env.lifecycle.modeFull(TestEnv.FEATURE)).contains("already");
    }

    @Test
    void modeFullOnACompleteFeatureBringsTheGuardsBackAndNoLongerCountsAsComplete() throws IOException {
        env.start("understand");
        env.setStage(5);
        env.lifecycle.skip(TestEnv.FEATURE, 5, "done by hand");
        assertThat(Engine.isComplete(env.state())).isTrue();
        assertThat(env.root.resolve(".github/copilot/settings.local.json")).doesNotExist();
        env.lifecycle.modeFull(TestEnv.FEATURE);
        assertThat(Engine.isComplete(env.state())).isFalse();
        assertThat(env.state().stage).isEqualTo(6);
        assertThat(env.root.resolve(".github/copilot/settings.local.json")).exists();
        Answer next = env.steps.step(TestEnv.FEATURE, "cli", false);
        assertThat(next.kind).as("stage 6 is the planner's now").isEqualTo("agent");
        assertThat(next.agent.name).isEqualTo("aisdlc:planner");
    }

    // ---- close ----

    @Test
    void closeArchivesTheStateEndsTheRunAndRemovesTheGuardsWhenNoFeatureIsLeft() throws IOException {
        env.readyForGrill();
        env.steps.step(TestEnv.FEATURE, "cli", false);
        String msg = env.lifecycle.close(TestEnv.FEATURE);
        assertThat(msg).contains("Closed feature").contains("guards were removed");
        assertThat(env.engine.store().exists(TestEnv.FEATURE)).isFalse();
        assertThat(env.root.resolve(".aisdlc/local/closed/order-status.json")).exists();
        assertThat(env.root.resolve(".aisdlc/local/order-status.hash")).doesNotExist();
        assertThat(env.root.resolve(".github/copilot/settings.local.json")).doesNotExist();
        assertThat(env.root.resolve(".aisdlc/local/guard.json")).doesNotExist();
        assertThat(env.featureDir()).as("the folder stays").exists();
        assertThat(Json.readTree(env.root.resolve(".aisdlc/local/closed/order-status.json")).path("feature").asText())
                .isEqualTo(TestEnv.FEATURE);
    }

    @Test
    void closeKeepsTheGuardsWhileAnotherFeatureIsOpen() throws IOException {
        env.start();
        new StartService(env.engine).start("other-feature", "full");
        env.lifecycle.close(TestEnv.FEATURE);
        assertThat(env.root.resolve(".github/copilot/settings.local.json")).exists();
        assertThat(env.root.resolve(".aisdlc/local/guard.json")).exists();
        assertThat(env.engine.store().list()).containsExactly("other-feature");
    }

    @Test
    void closeOfAnUnknownFeatureIsAUsageError() {
        assertExit(2, () -> env.lifecycle.close("no-such-feature"));
    }

    // ---- exit checks, stage by stage ----

    @Test
    void exitCheckOfStage1PassesOnTheSampleAndSeesDamage() throws IOException {
        env.start();
        env.ingest();
        env.inputDone();
        ExitChecks checks = new ExitChecks(env.engine);
        assertThat(checks.run(TestEnv.FEATURE, env.state(), 1)).isEmpty();

        Path chunk = env.featureDir().resolve("design/chunks/status-derivation.md");
        String text = TextFiles.read(chunk);
        TextFiles.write(chunk, text + "\nextra line\n");
        assertThat(checks.run(TestEnv.FEATURE, env.state(), 1)).anyMatch(f -> f.contains("status-derivation") && f.contains("changed"));
        TextFiles.write(chunk, text);
        Files.delete(env.featureDir().resolve("design/chunks/api-flow.md"));
        assertThat(checks.run(TestEnv.FEATURE, env.state(), 1)).anyMatch(f -> f.contains("api-flow") && f.contains("missing"));
    }

    @Test
    void exitCheckOfStage1SeesATableMissingFromDesignMdAndAMissingImage() throws IOException {
        env.start();
        env.ingest();
        ExitChecks checks = new ExitChecks(env.engine);
        Path md = env.featureDir().resolve("design/design.md");
        String text = TextFiles.read(md);
        TextFiles.write(md, text.replaceFirst("(?m)^\\|---\\|---\\|---\\|---\\|---\\|$", "no table here"));
        assertThat(checks.run(TestEnv.FEATURE, env.state(), 1)).anyMatch(f -> f.contains("table"));
        TextFiles.write(md, text);
        try (var s = Files.list(env.featureDir().resolve("design/images"))) {
            for (Path p : s.toList()) {
                Files.delete(p);
            }
        }
        assertThat(checks.run(TestEnv.FEATURE, env.state(), 1)).anyMatch(f -> f.contains("image") && f.contains("missing"));
    }

    @Test
    void exitCheckOfStage1WithoutAManifestAsksForTheIngest() {
        env.start();
        assertThat(new ExitChecks(env.engine).run(TestEnv.FEATURE, env.state(), 1)).anyMatch(f -> f.contains("aisdlc ingest"));
    }

    @Test
    void exitCheckOfStage2FailsWithoutAPinAndWhenThePinnedFileChanged() throws IOException {
        env.start();
        ExitChecks checks = new ExitChecks(env.engine);
        assertThat(checks.run(TestEnv.FEATURE, env.state(), 2)).anyMatch(f -> f.contains("no pinned contract"));
        env.pin();
        assertThat(checks.run(TestEnv.FEATURE, env.state(), 2)).isEmpty();
        Path pinned = env.root.resolve("docs/aisdlc/contract/orders-api.yaml");
        TextFiles.write(pinned, TextFiles.read(pinned) + "\n# edited\n");
        assertThat(checks.run(TestEnv.FEATURE, env.state(), 2)).anyMatch(f -> f.contains("changed after it was pinned"));
    }

    @Test
    void exitCheckOfStage3NeedsFindingsMadeFromThePinnedContract() throws IOException {
        env.start();
        env.ingest();
        env.pin();
        ExitChecks checks = new ExitChecks(env.engine);
        assertThat(checks.run(TestEnv.FEATURE, env.state(), 3)).anyMatch(f -> f.contains("has not run"));
        env.checkContract();
        assertThat(checks.run(TestEnv.FEATURE, env.state(), 3)).isEmpty();
    }

    @Test
    void exitCheckOfStage4PassesWithNoQuestionsAndFailsOnAnOpenBlockingOne() throws IOException {
        env.readyForGrill();
        ExitChecks checks = new ExitChecks(env.engine);
        assertThat(checks.run(TestEnv.FEATURE, env.state(), 4)).isEmpty();
        env.questions().add(List.of(new NewQuestion("Q", "w", "r", "developer", false, "low", null, null)));
        assertThat(checks.run(TestEnv.FEATURE, env.state(), 4)).as("non-blocking questions may stay open").isEmpty();
        env.questions().add(List.of(TestEnv.q("Blocking", "ba", true, "high")));
        assertThat(checks.run(TestEnv.FEATURE, env.state(), 4)).containsExactly("GQ-002 is blocking and still open");
    }

    @Test
    void exitCheckOfStage5IsTheClarificationsCheck() throws IOException {
        env.readyForGrill();
        ExitChecks checks = new ExitChecks(env.engine);
        assertThat(checks.run(TestEnv.FEATURE, env.state(), 5)).anyMatch(f -> f.contains("does not exist"));
        TextFiles.write(env.featureDir().resolve("clarifications.md"), Support.validClarifications(env));
        assertThat(checks.run(TestEnv.FEATURE, env.state(), 5)).isEmpty();
    }

    @Test
    void exitCheckOfStage0NeedsTheFolderAndTheBranch() throws IOException {
        env.start();
        ExitChecks checks = new ExitChecks(env.engine);
        assertThat(checks.run(TestEnv.FEATURE, env.state(), 0)).isEmpty();
        Files.delete(env.featureDir());
        assertThat(checks.run(TestEnv.FEATURE, env.state(), 0)).anyMatch(f -> f.contains("feature folder"));
    }

    // ---- check state and status ----

    @Test
    void checkStateSeesAStateFileChangedOutsideTheJar() throws IOException {
        env.start();
        assertThat(env.engine.store().check(TestEnv.FEATURE).ok()).isTrue();
        Path file = env.root.resolve(".aisdlc/local/order-status.json");
        TextFiles.write(file, TextFiles.read(file).replace("\"stage\": 0", "\"stage\": 5"));
        var check = env.engine.store().check(TestEnv.FEATURE);
        assertThat(check.ok()).isFalse();
        assertThat(check.problems()).anyMatch(p -> p.contains("changed outside the jar"));
    }

    @Test
    void statusShowsStageModeQuestionsFindingsRunOverridesAndSkips() throws IOException {
        env.readyForGrill();
        env.steps.step(TestEnv.FEATURE, "cli", false);
        env.questions().add(List.of(TestEnv.q("Q dev", "developer", true, "high"), TestEnv.q("Q ba", "ba", false, "low")));
        env.minutes(7);
        env.engine.store().update(TestEnv.FEATURE, s -> {
            s.overrides.add(new FeatureState.Override(1, "x", "because", "2026-12-13T10:00:00Z"));
            s.skipped.add(new FeatureState.Skip(2, "no pin", "2026-12-13T10:00:00Z"));
        });
        StatusService.Report r = new StatusService(env.engine).report(TestEnv.FEATURE);
        String text = String.join("\n", r.lines());
        assertThat(text).contains("mode full, stage 4 (grill)")
                .contains("Branch: aisdlc/order-status/plan")
                .contains("open for 7 min").contains("step --abandon")
                .contains("developer 1 (1 blocking)").contains("ba 1")
                .contains("Findings: 8 open")
                .contains("Override at stage 1").contains("because")
                .contains("Skipped stage 2").contains("no pin");
        assertThat(r.data().get("stage")).isEqualTo(4);
        assertThat(Json.pretty(r.data())).contains("\"ageMinutes\": 7");
    }
}
