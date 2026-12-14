package aisdlc.runner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.copilot.AgentSession;
import aisdlc.copilot.CopilotEngine;
import aisdlc.copilot.EngineException;
import aisdlc.copilot.EngineListener;
import aisdlc.copilot.EngineStatus;
import aisdlc.copilot.FakeCopilotEngine;
import aisdlc.copilot.SessionSpec;
import aisdlc.copilot.TurnResult;
import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.engine.Answer;
import aisdlc.engine.HandOff;
import aisdlc.engine.StepInterceptor;
import aisdlc.engine.StepRegistry;
import aisdlc.engine.TestEnv;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * The runner rows of 13.2 one by one, with the fake engine and the engine test-jar's fakes, no model: what each answer
 * becomes (6.2), the errors (6.5), the CLI holding the step and another feature's run (6.3), and one runner thread per
 * repo (6.1).
 */
@Timeout(value = 5, unit = java.util.concurrent.TimeUnit.MINUTES)
class StageRunnerTest {

    static final String F = RunnerHarness.FEATURE;
    static final Duration WAIT = RunnerHarness.WAIT;

    @TempDir
    Path tmp;

    // ---- 6.2: what each answer becomes ----

    @Test
    void anAgentAnswerRunsOneSessionAndReportsWithTheModelItReported() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            RunView first = h.start();
            assertThat(first.status()).isEqualTo(RunView.Status.STEPPING);
            RunView v = h.settle();

            assertThat(v.status()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
            FakeCopilotEngine.Session s = h.copilot().sessions().get(0);
            assertThat(h.copilot().sessions()).hasSize(1);
            assertThat(s.spec().agent()).isEqualTo("aisdlc:griller");
            assertThat(s.spec().model()).isEqualTo("claude-sonnet-5.5");
            assertThat(s.spec().workingDirectory()).isEqualTo(h.env.root);
            String brief = String.valueOf(issued(h.env, "aisdlc:griller").get("brief"));
            assertThat(s.prompts()).containsExactly(HandOff.prompt(brief));
            assertThat(s.isClosed()).isTrue();

            FeatureState st = h.env.state();
            Map<String, Object> session = last(st, "step.session");
            assertThat(session.get("sdkSessionId")).isEqualTo(s.id());
            assertThat(((Number) session.get("pid")).longValue()).isEqualTo(ProcessHandle.current().pid());
            assertThat(last(st, "step.reported").get("reportedModel")).isEqualTo("claude-sonnet-5.5");

            assertThat(h.events.statuses(F)).containsSubsequence(RunView.Status.STEPPING, RunView.Status.AGENT_RUNNING,
                    RunView.Status.STEPPING, RunView.Status.WAITING_FOR_DEVELOPER);
            RunView running = h.events.views().stream().filter(x -> x.status() == RunView.Status.AGENT_RUNNING)
                    .findFirst().orElseThrow();
            assertThat(running.agent()).isEqualTo("aisdlc:griller");
            assertThat(running.sdkSessionId()).isEqualTo(s.id());
            assertThat(running.answer().token).isNull();
            assertThat(h.runner().activity(F).agents()).anySatisfy(a -> {
                assertThat(a.label()).isEqualTo("griller");
                assertThat(a.session()).isEqualTo(s.id());
                assertThat(a.state()).isEqualTo("done");
            });
            assertThat(h.events.items()).isNotEmpty();
        }
    }

    @Test
    void aQuestionWaitsForTheDeveloperAndIsReportedOnceAnswered() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            RunView v = h.startAndSettle();
            assertThat(v.status()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
            assertThat(v.answer().ask.questionId).isEqualTo("GQ-001");
            assertThat(v.answer().token).isNull();
            assertThat(h.asks.seen()).singleElement().satisfies(a -> assertThat(a.token).isNull());

            // a click for another step changes nothing
            RunView other = h.runner().answered(F, "S-000000000000");
            assertThat(other.status()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
            assertThat(other.reason()).contains("not the question");

            // reported before the answer is recorded: the engine refuses, the run parks again with its message
            h.runner().answered(F, v.stepId());
            v = h.settle();
            assertThat(v.status()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
            assertThat(v.reason()).contains("no answer is recorded for GQ-001");

            h.env.questions().answer("GQ-001", "orderId", null, aisdlc.questions.Answer.UI);
            h.runner().answered(F, v.stepId());
            v = h.settle();
            assertThat(v.status()).isEqualTo(RunView.Status.IDLE);
            assertThat(v.answerKind()).isEqualTo("done");
            assertThat(h.env.state().history).anyMatch(e -> "step.reported".equals(e.event)
                    && "GQ-001".equals(e.detail.get("question")));
            assertThat(h.permissions.runsEnded()).containsExactly(F);
        }
    }

    @Test
    void theBrokerMayAnswerAQuestionAtOnceAsTheEvalsDo() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            h.asks.rule(a -> AskReply.answer("orderId, as typed"));
            RunView v = h.startAndSettle();
            assertThat(v.answerKind()).as(v.reason()).isEqualTo("done");
            aisdlc.questions.Question q = h.env.get("GQ-001");
            assertThat(q.answer.text).isEqualTo("orderId, as typed");
            assertThat(q.answer.source).isEqualTo(aisdlc.questions.Answer.UI);
            assertThat(q.answer.by).isEqualTo("developer");
        }
    }

    @Test
    void theBrokerMayAcceptTheRecommendedAnswer() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            h.asks.rule(a -> AskReply.acceptRecommended());
            assertThat(h.startAndSettle().answerKind()).isEqualTo("done");
            assertThat(h.env.get("GQ-001").status).isEqualTo("assumption");
            assertThat(h.env.get("GQ-001").answer.source).isEqualTo("developer, in the UI");
        }
    }

    @Test
    void aDecisionIsReportedWithItsChoiceAndText() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            toStage5(h);
            RunView v = h.next();
            assertThat(v.status()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
            assertThat(v.answer().ask.type).isEqualTo("patch");
            assertThat(v.answer().ask.prompt).contains("D-001");
            String id = v.stepId();

            assertThat(h.runner().choose(F, id, "maybe", null).reason()).contains("'maybe' is not a choice");
            assertThat(h.runner().choose(F, id, "reject", " ").reason()).contains("needs a text");
            assertThat(h.runner().choose(F, "S-000000000000", "accept", null).reason()).contains("not the decision");
            assertThat(h.view().status()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);

            h.runner().choose(F, id, "reject", "the contract is right");
            v = h.settle();
            assertThat(v.status()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
            assertThat(v.stepId()).isNotEqualTo(id);
            Map<String, Object> reported = h.env.state().history.stream()
                    .filter(e -> "step.reported".equals(e.event) && id.equals(e.detail.get("id"))).findFirst()
                    .orElseThrow().detail;
            assertThat(reported.get("choice")).isEqualTo("reject");
            assertThat(reported.get("text")).isEqualTo("the contract is right");

            h.asks.rule(a -> AskReply.choose("accept", null)); // a held decision asked again: the broker accepts
            h.start();
            v = h.settle();
            assertThat(v.answerKind()).as(v.reason()).isEqualTo("done");
            assertThat(last(h.env.state(), "step.reported").get("choice")).isEqualTo("accept");
        }
    }

    @Test
    void humanAndDoneEndTheRunAndTellThePermissionBroker() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.start();
            RunView v = h.startAndSettle();
            assertThat(v.status()).isEqualTo(RunView.Status.IDLE);
            assertThat(v.answerKind()).isEqualTo("done");
            v = h.next();
            assertThat(v.status()).isEqualTo(RunView.Status.IDLE);
            assertThat(v.answerKind()).isEqualTo("human");
            assertThat(v.answer().human.action).isEqualTo("gather-inputs");
            assertThat(h.permissions.runsEnded()).containsExactly(F, F);
            assertThat(h.view().answerKind()).isEqualTo("human");
        }
    }

    @Test
    void aStopEndsTheRun() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            h.copilot().agent("aisdlc:griller", turn -> {
                TextFiles.write(h.env.featureDir().resolve("questions.json"), "{ not json");
                turn.usage("claude-sonnet-5.5", 10, 1);
            });
            RunView v = h.startAndSettle();
            assertThat(v.status()).isEqualTo(RunView.Status.IDLE);
            assertThat(v.answerKind()).isEqualTo("stop");
            assertThat(v.answer().stop.kind).isEqualTo(Answer.STOP_INVALID_RESULT);
            assertThat(h.permissions.runsEnded()).containsExactly(F);
            assertThat(h.env.state().run).isNull();
        }
    }

    @Test
    void nextRefusesWhileTheRunMovesAndReportsAFailedCheck() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            h.copilot().agent("aisdlc:griller", FakeCopilotEngine.Turn::hang);
            h.start();
            h.runner().await(F, x -> x.status() == RunView.Status.AGENT_RUNNING, WAIT);
            assertThatThrownBy(() -> h.runner().next(F, null)).isInstanceOf(AisdlcException.class)
                    .hasMessageContaining("is running");
            h.runner().stopAgent(F);
            assertThat(h.settle().status()).isEqualTo(RunView.Status.ENGINE_PROBLEM);
        }
    }

    // ---- 6.5: errors ----

    @Test
    void eachStartFailureIsAnEngineProblemWithTheFixAndRetryStartsAgain() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            List<EngineException.Kind> kinds = List.of(EngineException.Kind.NOT_FOUND, EngineException.Kind.PROTOCOL,
                    EngineException.Kind.NOT_SIGNED_IN, EngineException.Kind.START_FAILED);
            List<String> fixes = List.of("ui.runtime.cliPath", "aisdlc doctor --probe", "copilot login",
                    "could not be started");
            boolean first = true;
            for (int i = 0; i < kinds.size(); i++) {
                h.copilot().failStart(kinds.get(i));
                if (first) {
                    h.start();
                    first = false;
                } else {
                    h.runner().retry(F);
                }
                RunView v = h.settle();
                assertThat(v.status()).as(kinds.get(i).toString()).isEqualTo(RunView.Status.ENGINE_PROBLEM);
                assertThat(v.reason()).contains(fixes.get(i));
                assertThat(v.answerKind()).isEqualTo("agent");
                assertThat(v.agent()).isEqualTo("aisdlc:griller");
                FeatureState st = h.env.state();
                assertThat(st.openStep).isNotNull();
                assertThat(st.openStep.id).isEqualTo(v.stepId());
            }
            assertThat(h.copilot().sessions()).isEmpty();
            h.copilot().failStart(null);
            h.runner().retry(F);
            assertThat(h.settle().status()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
            assertThat(h.copilot().starts()).isEqualTo(5);
        }
    }

    @Test
    void anAgentThatIsNotLoadedNamesTheFix() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            h.copilot(new FakeCopilotEngine(h.env.clock).agent("aisdlc:planner", t -> { }));
            RunView v = h.startAndSettle();
            assertThat(v.status()).isEqualTo(RunView.Status.ENGINE_PROBLEM);
            assertThat(v.reason()).isEqualTo("the agent `aisdlc:griller` was not found; run `aisdlc setup` or check "
                    + "`agents.grill`");
            assertThat(h.env.state().openStep).isNotNull();
        }
    }

    @Test
    void aSessionErrorLeavesTheStepOpenWithNoReportAndRetryOpensANewSession() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            FakeCopilotEngine.Script story = StoryAgents.script(h.env);
            AtomicInteger turns = new AtomicInteger();
            h.copilot().agent("aisdlc:griller", turn -> {
                if (turns.incrementAndGet() == 1) {
                    turn.usage("claude-sonnet-5.5", 100, 10);
                    turn.fail("the model is overloaded\nsecond line");
                }
                story.play(turn);
            });
            RunView v = h.startAndSettle();
            assertThat(v.status()).isEqualTo(RunView.Status.ENGINE_PROBLEM);
            assertThat(v.reason()).isEqualTo("the model is overloaded");
            FeatureState st = h.env.state();
            assertThat(st.openStep).isNotNull();
            assertThat(st.history).noneMatch(e -> "step.reported".equals(e.event));
            assertThat(new UsageRecorder(h.env.engine.paths()).read(F)).singleElement()
                    .satisfies(u -> assertThat(u.outcome()).isEqualTo("error"));

            h.runner().retry(F);
            v = h.settle();
            assertThat(v.status()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
            assertThat(h.copilot().sessions()).hasSize(2);
            assertThat(h.env.state().history.stream().filter(e -> "step.session".equals(e.event))).hasSize(2);
        }
    }

    @Test
    void aTurnThatDoesNotEndInTimeIsStoppedAndNotReported() throws Exception {
        RunnerSettings quick = RunnerSettings.defaults().withAgentStepTimeout(Duration.ofMillis(300)).withWatchMillis(100);
        try (RunnerHarness h = new RunnerHarness(tmp, quick)) {
            h.env.readyForGrill();
            h.copilot().agent("aisdlc:griller", FakeCopilotEngine.Turn::hang);
            RunView v = h.startAndSettle();
            assertThat(v.status()).isEqualTo(RunView.Status.ENGINE_PROBLEM);
            assertThat(v.reason()).contains("did not end within");
            assertThat(h.env.state().openStep).isNotNull();
            assertThat(new UsageRecorder(h.env.engine.paths()).read(F)).singleElement()
                    .satisfies(u -> assertThat(u.outcome()).isEqualTo("timeout"));
        }
    }

    @Test
    void anEngineThatStoppedIsStartedAgainOnRetry() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            FakeCopilotEngine.Script story = StoryAgents.script(h.env);
            AtomicInteger turns = new AtomicInteger();
            h.copilot().agent("aisdlc:griller", turn -> {
                if (turns.incrementAndGet() == 1) {
                    turn.crash();
                }
                story.play(turn);
            });
            RunView v = h.startAndSettle();
            assertThat(v.status()).isEqualTo(RunView.Status.ENGINE_PROBLEM);
            assertThat(h.copilot().isStarted()).isFalse();
            assertThat(new UsageRecorder(h.env.engine.paths()).read(F)).singleElement()
                    .satisfies(u -> assertThat(u.outcome()).isEqualTo("engine-stopped"));
            h.runner().retry(F);
            assertThat(h.settle().status()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
            assertThat(h.copilot().starts()).isEqualTo(2);
        }
    }

    @Test
    void stopAgentAbortsTheTurnAndTheStepStaysOpen() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            h.copilot().agent("aisdlc:griller", FakeCopilotEngine.Turn::hang);
            RunView started = h.start();
            assertThat(started.status()).as("the call only queues").isEqualTo(RunView.Status.STEPPING);
            h.runner().await(F, x -> x.status() == RunView.Status.AGENT_RUNNING, WAIT);
            assertThat(h.runner().stopAgent(F).status()).isIn(RunView.Status.AGENT_RUNNING, RunView.Status.ENGINE_PROBLEM);
            RunView v = h.settle();
            assertThat(v.status()).isEqualTo(RunView.Status.ENGINE_PROBLEM);
            assertThat(v.reason()).startsWith("stopped by the developer");
            assertThat(h.copilot().lastSession().aborts()).as("sent again until the turn ends").isGreaterThanOrEqualTo(1);
            assertThat(h.env.state().openStep).isNotNull();
            assertThat(h.runner().stopAgent(F).reason()).contains("no agent is running");
        }
    }

    @Test
    void aStepAbandonedFromATerminalEndsTheRunAndAbortsTheSession() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            h.copilot().agent("aisdlc:griller", FakeCopilotEngine.Turn::hang);
            h.start();
            h.runner().await(F, x -> x.status() == RunView.Status.AGENT_RUNNING, WAIT);
            String line = h.env.steps.abandon(F, false); // aisdlc step --abandon, in a terminal
            assertThat(line).contains("Ended the open run");
            RunView v = h.settle();
            assertThat(v.status()).isEqualTo(RunView.Status.IDLE);
            assertThat(v.reason()).contains("abandoned from a terminal");
            assertThat(h.copilot().lastSession().aborts()).isGreaterThanOrEqualTo(1);
            assertThat(h.permissions.runsEnded()).containsExactly(F);
            assertThat(h.runner().heldTokenForTest(F)).isNull();
        }
    }

    @Test
    void anAgentStepAbandonedInTheUiIsAbortedFirst() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            h.copilot().agent("aisdlc:griller", FakeCopilotEngine.Turn::hang);
            h.start();
            h.runner().await(F, x -> x.status() == RunView.Status.AGENT_RUNNING, WAIT);
            String line = h.runner().abandon(F, false);
            assertThat(line).contains("Ended the open run");
            RunView v = h.view();
            assertThat(v.status()).isEqualTo(RunView.Status.IDLE);
            assertThat(v.reason()).isEqualTo(line);
            assertThat(h.env.state().openStep).isNull();
            assertThat(h.env.state().history).anyMatch(e -> "step.abandoned".equals(e.event));
            assertThat(h.permissions.runsEnded()).containsExactly(F);
        }
    }

    // ---- 6.3: held elsewhere, another feature ----

    @Test
    void theCliHoldingTheStepShowsHeldElsewhereUntilItIsAbandoned() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            Answer cli = h.env.steps.step(F, "cli", false); // the CLI's driver took the griller step
            RunView v = h.startAndSettle();
            assertThat(v.status()).isEqualTo(RunView.Status.HELD_ELSEWHERE);
            assertThat(v.reason()).contains("running elsewhere");
            assertThat(v.stepId()).isEqualTo(cli.id);
            assertThat(v.answer().token).isNull();
            assertThat(h.view().status()).isEqualTo(RunView.Status.HELD_ELSEWHERE);
            assertThat(h.copilot().sessions()).isEmpty();

            assertThat(h.runner().resume(F).status()).isEqualTo(RunView.Status.STEPPING);
            assertThat(h.settle().status()).isEqualTo(RunView.Status.HELD_ELSEWHERE);

            h.runner().abandon(F, false); // Abandon it, after the terminal session ended
            assertThat(h.view().status()).isEqualTo(RunView.Status.IDLE);
            assertThat(h.startAndSettle().status()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
        }
    }

    @Test
    void aPrecheckRunningFromTheCliShowsHeldElsewhere() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            long other = ProcessHandle.current().parent().map(ProcessHandle::pid).orElseThrow();
            h.env.engine.store().update(F, s -> {
                FeatureState.Mechanical m = new FeatureState.Mechanical();
                m.kind = "precheck";
                m.id = "PC-1";
                m.startedAt = "2026-12-13T10:00:00Z";
                m.pid = other;
                s.mechanical = m;
            });
            RunView v = h.startAndSettle();
            assertThat(v.status()).isEqualTo(RunView.Status.HELD_ELSEWHERE);
            assertThat(v.reason()).contains("has been running since");
            assertThat(h.view().status()).isEqualTo(RunView.Status.HELD_ELSEWHERE);
        }
    }

    @Test
    void anotherFeaturesOpenRunIsNamed() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            FeatureState billing = FeatureState.create("billing", "full", h.env.clock);
            FeatureState.Run run = new FeatureState.Run();
            run.id = "R-1";
            run.startedAt = h.env.clock.iso();
            run.leaseUntil = h.env.clock.isoPlusMinutes(60);
            run.frontEnd = "cli";
            billing.run = run;
            h.env.engine.store().create(billing);
            RunView v = h.startAndSettle();
            assertThat(v.status()).isEqualTo(RunView.Status.IDLE);
            assertThat(v.otherFeature()).isEqualTo("billing");
            assertThat(v.reason()).contains("a driver run is open for feature billing");
        }
    }

    // ---- 10.4: build lines ----

    @Test
    void theBuildLinesOfATestRunDuringTheTurnAreSent() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            h.env.readyForGrill();
            FakeCopilotEngine.Script story = StoryAgents.script(h.env);
            h.copilot().agent("aisdlc:griller", turn -> {
                // what MavenBuild writes while `aisdlc test` runs in the agent's shell
                java.nio.file.Path pointer = new aisdlc.core.Paths(h.env.root).currentBuild();
                TextFiles.write(h.env.root.resolve(".aisdlc/local/logs/T-1.log"),
                        "[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0\n[INFO] compiling\n");
                new aisdlc.build.CurrentBuild("T-1", "test", F, ".aisdlc/local/logs/T-1.log", h.env.clock.iso(),
                        ProcessHandle.current().pid()).write(pointer);
                long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
                while (h.events.builds().stream().noneMatch(l -> l.text().contains("compiling"))
                        && System.nanoTime() < deadline) {
                    Thread.sleep(50);
                }
                aisdlc.build.CurrentBuild.delete(pointer);
                story.play(turn);
            });
            assertThat(h.startAndSettle().status()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
            assertThat(h.events.builds()).anySatisfy(l -> {
                assertThat(l.text()).startsWith("[INFO] Tests run: 4");
                assertThat(l.important()).isTrue();
                assertThat(l.label()).isEqualTo("build");
            });
            assertThat(h.events.builds()).anySatisfy(l -> {
                assertThat(l.text()).isEqualTo("[INFO] compiling");
                assertThat(l.important()).isFalse();
            });
            assertThat(h.events.all()).anySatisfy(e -> assertThat(e.name()).isEqualTo("build"));
            assertThat(h.runner().builds().polling()).as("followed only while the runner works").isFalse();
        }
    }

    // ---- 6.1: one runner thread per repo ----

    @Test
    void everyEngineCallAndTurnOfTheRepoRunsOnTheRunnersOneThread() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp)) {
            List<String> threads = new CopyOnWriteArrayList<>();
            StepRegistry watched = h.registry.withInterceptor(new ThreadNoter(threads));
            FakeCopilotEngine fake = h.copilot();
            CopilotEngine recording = new Recording(fake, threads);
            StageRunner runner = new StageRunner(watched, () -> recording, h.permissions, h.asks, h.events,
                    RunnerSettings.defaults());
            try {
                h.env.readyForGrill();
                FeatureState billing = FeatureState.create("billing", "full", h.env.clock);
                h.env.engine.store().create(billing);
                runner.start(F, false);
                runner.start("billing", false);
                runner.awaitSettled(F, WAIT);
                runner.awaitSettled("billing", WAIT);
                assertThat(threads).hasSizeGreaterThan(3);
                assertThat(threads).containsOnly(runner.runnerThreadName());
                assertThat(runner.runnerThreadName()).startsWith("aisdlc-runner-")
                        .isNotEqualTo(Thread.currentThread().getName());
                assertThat(h.events.threads()).doesNotContain(runner.runnerThreadName())
                        .doesNotContain(Thread.currentThread().getName());
                assertThat(runner.view("billing").otherFeature()).isEqualTo(F);
            } finally {
                runner.close();
            }
        }
    }

    // ---- helpers ----

    /** Through the griller of stage 4 (the broker accepts the recommended answer), to stage 5. */
    static void toStage5(RunnerHarness h) throws Exception {
        h.env.readyForGrill();
        h.asks.rule(a -> a.isChoice() ? AskReply.waitForDeveloper() : AskReply.acceptRecommended());
        assertThat(h.startAndSettle().answerKind()).isEqualTo("done");
    }

    static Map<String, Object> last(FeatureState s, String event) {
        Map<String, Object> found = null;
        for (FeatureState.HistoryEntry e : s.history) {
            if (event.equals(e.event)) {
                found = e.detail;
            }
        }
        assertThat(found).as("no " + event + " in the history").isNotNull();
        return found;
    }

    static Map<String, Object> issued(TestEnv env, String agent) {
        Map<String, Object> found = null;
        for (FeatureState.HistoryEntry e : env.state().history) {
            if ("step.issued".equals(e.event) && agent.equals(e.detail.get("agent"))) {
                found = e.detail;
            }
        }
        assertThat(found).isNotNull();
        return found;
    }

    /** Notes the thread of each step-engine decision, and decides nothing. */
    static final class ThreadNoter implements StepInterceptor {
        private final List<String> threads;

        ThreadNoter(List<String> threads) {
            this.threads = threads;
        }

        @Override
        public Optional<Answer> before(aisdlc.engine.StepContext ctx) {
            threads.add(Thread.currentThread().getName());
            return Optional.empty();
        }

        @Override
        public String key() {
            return "thread-noter";
        }
    }

    /** An engine that notes the thread of each call the runner makes, then passes it on. */
    static final class Recording implements CopilotEngine {
        private final CopilotEngine inner;
        private final List<String> threads;

        Recording(CopilotEngine inner, List<String> threads) {
            this.inner = inner;
            this.threads = threads;
        }

        @Override
        public EngineStatus start() {
            threads.add(Thread.currentThread().getName());
            return inner.start();
        }

        @Override
        public EngineStatus status() {
            return inner.status();
        }

        @Override
        public List<String> models() {
            return inner.models();
        }

        @Override
        public AgentSession open(SessionSpec spec, EngineListener listener) {
            threads.add(Thread.currentThread().getName());
            AgentSession s = inner.open(spec, listener);
            return new AgentSession() {
                @Override
                public String id() {
                    return s.id();
                }

                @Override
                public TurnResult send(String prompt, Duration timeout) {
                    threads.add(Thread.currentThread().getName());
                    return s.send(prompt, timeout);
                }

                @Override
                public void abort() {
                    s.abort();
                }

                @Override
                public List<String> agents() {
                    return s.agents();
                }

                @Override
                public void close() {
                    s.close();
                }
            };
        }

        @Override
        public AgentSession resume(String sessionId, SessionSpec spec, EngineListener listener,
                                   boolean continuePendingWork) {
            threads.add(Thread.currentThread().getName());
            return inner.resume(sessionId, spec, listener, continuePendingWork);
        }

        @Override
        public void close() {
            inner.close();
        }
    }
}
