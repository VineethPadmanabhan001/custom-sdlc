package aisdlc.runner;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.copilot.FakeCopilotEngine;
import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.TextFiles;
import aisdlc.engine.SampleStory;
import aisdlc.engine.StartService;
import aisdlc.engine.TestEnv;
import aisdlc.plan.PlanDoc;
import aisdlc.questions.Answer;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * The runner rows of 13.2, end to end: the sample story through the {@link StageRunner} and the fake engine, stages 0
 * to 12 in full mode, and quick mode with and without an API change, each to {@code done} and stage 13 (stage 12 is the
 * retro since slice 2, O-114; with no knowledge it has no signal and calls no model). Every agent
 * step runs in a session of the fake engine; every {@code ask} waits for the developer, except decisions, which the
 * broker accepts; every human step is done through {@code HumanActions}; <b>Next</b> advances and starts the next stage
 * (O-87). No token appears in any event, log line, view, item or file.
 */
@Timeout(value = 10, unit = java.util.concurrent.TimeUnit.MINUTES)
class StoryRunTest {

    @TempDir
    Path tmp;

    /** Each step's token, read from the runner while it holds the step (white box). */
    final List<String> tokens = new ArrayList<>();

    /** Agents that also say their step's token, which the live panel must hide (B-4). */
    void leakyAgents(RunnerHarness h) {
        FakeCopilotEngine.Script story = StoryAgents.script(h.env);
        for (String name : StoryAgents.NAMES) {
            h.copilot().agent(name, turn -> {
                String token = h.runner().heldTokenForTest(RunnerHarness.FEATURE);
                assertThat(token).isNotBlank();
                tokens.add(token);
                turn.message("my token is " + token);
                story.play(turn);
            });
        }
        h.asks.rule(a -> {
            tokens.add(h.runner().heldTokenForTest(RunnerHarness.FEATURE));
            return a.isChoice() ? AskReply.choose("accept", null) : AskReply.waitForDeveloper();
        });
    }

    @Test
    void fullModeFromStartToStageTwelve() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp); LogCapture logs = new LogCapture()) {
            leakyAgents(h);
            TestEnv env = h.env;
            env.start();

            // stage 0; stages 1 and 2 are the developer's: ingest and pin through the buttons' services
            assertThat(h.startAndSettle().answerKind()).isEqualTo("done");
            RunView v = h.next();
            assertThat(v.answer().human.action).isEqualTo("gather-inputs");
            h.actions.ingest(RunnerHarness.FEATURE, env.resource("order-status-api-design.docx"));
            h.actions.inputDone(RunnerHarness.FEATURE); // the Inputs complete button (slice 2, T-28)
            assertThat(h.startAndSettle().answerKind()).isEqualTo("done");
            v = h.next();
            assertThat(v.answerKind()).isEqualTo("human");
            h.actions.contractPin(RunnerHarness.FEATURE, env.resource("orders-api.yaml"), null);
            assertThat(h.startAndSettle().answerKind()).isEqualTo("done");
            assertThat(h.next().answerKind()).isEqualTo("done"); // stage 3, the contract check

            // stage 4: the griller asks GQ-001; the developer answers on the Q&A screen; round 2 settles it
            v = h.next();
            assertThat(v.status()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
            assertThat(v.answer().ask.questionId).isEqualTo("GQ-001");
            assertThat(v.answer().token).isNull();
            Thread.sleep(1100); // an answer counts for the next round when it is recorded in a later second
            env.questions().answer("GQ-001", "orderId, as the design says", null, Answer.UI);
            h.runner().answered(RunnerHarness.FEATURE, v.stepId());
            v = h.settle();
            assertThat(v.answerKind()).as(v.reason()).isEqualTo("done");
            assertThat(env.get("GQ-001").status).isEqualTo("answered");

            // stage 5: clarifications, and the two design-side patches accepted by the broker
            v = h.next();
            assertThat(v.answerKind()).as(v.reason()).isEqualTo("done");
            assertThat(env.featureDir().resolve("clarifications.md")).exists();

            // stage 6: the plan; stage 7: the plan PR, recorded by hand
            assertThat(h.next().answerKind()).isEqualTo("done");
            v = h.next();
            assertThat(v.answer().human.action).isEqualTo("open-pr");
            h.actions.prRecord(RunnerHarness.FEATURE, 101, null, false);
            assertThat(h.startAndSettle().answerKind()).isEqualTo("done");

            // P1: build, review, PR
            v = h.next();
            assertThat(v.answerKind()).as(v.reason()).isEqualTo("done");
            assertThat(env.git.currentBranch()).isEqualTo(SampleStory.P1);
            assertThat(h.next().answerKind()).isEqualTo("done");
            v = h.next();
            assertThat(v.answer().human.pr.target).isEqualTo(SampleStory.PLAN_BRANCH);
            h.actions.prRecord(RunnerHarness.FEATURE, 102, null, false);
            assertThat(h.startAndSettle().answerKind()).isEqualTo("done");

            // P2: build, review, PR
            assertThat(h.next().answerKind()).isEqualTo("done");
            assertThat(env.git.currentBranch()).isEqualTo(SampleStory.P2);
            assertThat(h.next().answerKind()).isEqualTo("done");
            v = h.next();
            assertThat(v.answer().human.pr.target).isEqualTo(SampleStory.P1);
            h.actions.prRecord(RunnerHarness.FEATURE, 103, null, false);
            assertThat(h.startAndSettle().answerKind()).isEqualTo("done");

            // stage 11, stage 12 (the retro: no signal, no model call), then complete
            v = h.next();
            assertThat(v.answer().message).contains("Audit summary for order-status");
            v = h.next();
            assertThat(v.answerKind()).isEqualTo("done");
            assertThat(v.answer().message).contains("Stage 12 (retro): nothing to review");
            v = h.next();
            assertThat(v.answer().message).contains("The feature is complete");
            FeatureState s = env.state();
            assertThat(s.stage).isEqualTo(13);
            assertThat(s.completedAt).isNotNull();
            assertThat(s.openStep).isNull();
            assertThat(s.run).isNull();

            // every task ticked; the builder's commits name the model the session reported (AI-Model-Reported)
            PlanDoc plan = PlanDoc.parse(env.git.run("show", SampleStory.P2 + ":docs/aisdlc/order-status/plan.md").out());
            assertThat(plan.tasks()).allSatisfy(t -> assertThat(t.ticked()).as(t.id()).isTrue());
            String p1t2 = message(env, SampleStory.P1, "P1-T2: Status of a known order");
            assertThat(p1t2).contains("AI-Agent: aisdlc:builder").contains("AI-Model-Reported: claude-sonnet-5.5")
                    .doesNotContain("AI-Model-Configured");
            assertThat(message(env, SampleStory.P2, "P2-T1: Search orders by customer"))
                    .contains("AI-Model-Reported: claude-sonnet-5.5");
            for (String b : List.of(SampleStory.PLAN_BRANCH, SampleStory.P1, SampleStory.P2)) {
                assertThat(remoteTip(h, b)).as(b + " is pushed").isEqualTo(env.git.run("rev-parse", b).out().trim());
            }

            // every agent step ran in its own session, recorded with step.session; one usage line each
            long sessions = s.history.stream().filter(e -> "step.session".equals(e.event)).count();
            assertThat(h.copilot().sessions()).hasSize((int) sessions);
            assertThat(sessions).isEqualTo(8); // griller x2, clarify, planner, builder x2, reviewer x2
            List<UsageLine> usage = new UsageRecorder(env.engine.paths()).read(RunnerHarness.FEATURE);
            assertThat(usage).hasSize(8).allSatisfy(u -> {
                assertThat(u.outcome()).isEqualTo("idle");
                assertThat(u.frontEnd()).isEqualTo("ui");
                assertThat(u.model()).isEqualTo(StoryAgents.MODEL);
                assertThat(u.inputTokens()).isGreaterThanOrEqualTo(1200);
            });
            assertThat(usage).extracting(UsageLine::agent).contains("aisdlc:griller", "aisdlc:planner",
                    "aisdlc:builder", "aisdlc:reviewer");
            assertThat(h.events.usages()).hasSize(8);
            assertThat(h.copilot().sessions()).allSatisfy(x -> {
                assertThat(x.isClosed()).isTrue();
                assertThat(x.spec().agent()).startsWith("aisdlc:");
                assertThat(x.spec().model()).isEqualTo(StoryAgents.MODEL);
                assertThat(x.prompts()).singleElement().asString().startsWith("Read the brief file at ")
                        .endsWith(" and follow it.");
            });

            // the run ended at each human, stop and done: the broker heard it
            assertThat(h.permissions.runsEnded()).contains(RunnerHarness.FEATURE);
            noToken(h, logs);
        }
    }

    @Test
    void quickModeWithAnApiChangeToStageTwelve() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp); LogCapture logs = new LogCapture()) {
            leakyAgents(h);
            startQuick(h, "Return the order identifier as orderId.", "yes");
            assertThat(h.startAndSettle().answerKind()).isEqualTo("done");
            assertThat(h.next().answerKind()).isEqualTo("human"); // stage 2: pin
            h.actions.contractPin(RunnerHarness.FEATURE, h.env.resource("orders-api.yaml"), null);
            assertThat(h.startAndSettle().answerKind()).isEqualTo("done");
            RunView v = h.next(); // stage 5: the griller's patch, accepted
            assertThat(v.answerKind()).as(v.reason()).isEqualTo("done");
            assertThat(h.asks.seen()).anySatisfy(a -> assertThat(a.ask.type).isEqualTo("patch"));
            assertThat(h.next().answerKind()).isEqualTo("done"); // stage 6, the planner
            quickFromStage6(h, true, 201);
            assertThat(message(h.env, SampleStory.PLAN_BRANCH, "P1-T2: Make the change"))
                    .contains("AI-Model-Reported: claude-sonnet-5.5");
            noToken(h, logs);
        }
    }

    @Test
    void quickModeWithoutAnApiChangeToStageTwelve() throws Exception {
        try (RunnerHarness h = new RunnerHarness(tmp); LogCapture logs = new LogCapture()) {
            leakyAgents(h);
            startQuick(h, "Log the order lookups.", "no");
            assertThat(h.startAndSettle().answerKind()).isEqualTo("done");
            assertThat(h.next().answerKind()).isEqualTo("done"); // stage 6, the planner
            assertThat(h.env.state().stage).isEqualTo(6);
            quickFromStage6(h, false, 301);
            assertThat(message(h.env, SampleStory.PLAN_BRANCH, "P1-T1: Make the change"))
                    .contains("AI-Model-Reported: claude-sonnet-5.5");
            noToken(h, logs);
        }
    }

    // ---- helpers ----

    static void startQuick(RunnerHarness h, String description, String apiChange) {
        Path file = h.env.featureDir().resolve("quick-description.txt");
        TextFiles.write(file, description + "\n");
        new StartService(h.env.engine).start(TestEnv.FEATURE, "quick", file, apiChange);
    }

    /** After the planner's done at stage 6: build, review, the one PR into main, finish. */
    static void quickFromStage6(RunnerHarness h, boolean contract, int pr) {
        RunView v = h.next(); // stage 8 (7 is skipped in quick mode)
        assertThat(v.answerKind()).as(v.reason()).isEqualTo("done");
        assertThat(h.env.git.currentBranch()).isEqualTo(SampleStory.PLAN_BRANCH);
        assertThat(h.next().answerKind()).isEqualTo("done"); // stage 9
        v = h.next(); // stage 10
        assertThat(v.answer().human.action).isEqualTo("open-pr");
        assertThat(v.answer().human.pr.target).isEqualTo("main");
        h.actions.prRecord(RunnerHarness.FEATURE, pr, null, false);
        assertThat(h.startAndSettle().answerKind()).isEqualTo("done");
        assertThat(h.next().answerKind()).isEqualTo("done"); // stage 11
        assertThat(h.next().answer().message).contains("Stage 12 (retro): nothing to review"); // stage 12
        h.next();
        FeatureState s = h.env.state();
        assertThat(s.stage).isEqualTo(13);
        assertThat(s.prs).singleElement().satisfies(p -> assertThat(p.number).isEqualTo(pr));
        assertThat(PlanDoc.read(h.env.featureDir().resolve("plan.md")).tasks())
                .allSatisfy(t -> assertThat(t.ticked()).isTrue());
        assertThat(contract).isEqualTo(h.env.state().skipped.stream().noneMatch(k -> k.stage == 2));
    }

    /** No step token in any event (views, items, agents, permissions, usage), log line, item kept, or file of the repo. */
    void noToken(RunnerHarness h, LogCapture logs) throws IOException {
        assertThat(tokens).isNotEmpty().allSatisfy(t -> assertThat(t).hasSize(32));
        String events = h.events.text();
        String log = logs.text();
        assertThat(log).contains(RunnerHarness.FEATURE + ": AGENT_RUNNING");
        StringBuilder items = new StringBuilder();
        h.runner().activity(RunnerHarness.FEATURE).items(0).forEach(i -> items.append(i.json()).append('\n'));
        h.runner().activity(RunnerHarness.FEATURE).agents().forEach(a -> items.append(a.json()).append('\n'));
        assertThat(events).contains("my token is ***");
        for (String t : tokens) {
            assertThat(events).doesNotContain(t);
            assertThat(log).doesNotContain(t);
            assertThat(items.toString()).doesNotContain(t);
            assertThat(h.view().json()).doesNotContain(t);
        }
        try (Stream<Path> files = Files.walk(h.env.root)) {
            for (Path f : files.filter(Files::isRegularFile).filter(p -> !p.toString().contains(".git" + java.io.File.separator))
                    .toList()) {
                String text = Files.readString(f, java.nio.charset.StandardCharsets.ISO_8859_1);
                for (String t : tokens) {
                    assertThat(text).as(f.toString()).doesNotContain(t);
                }
            }
        }
    }

    static String message(TestEnv env, String branch, String subject) {
        for (String line : env.git.run("log", "--format=%H %s", branch).out().split("\n")) {
            int sp = line.indexOf(' ');
            if (sp > 0 && line.substring(sp + 1).equals(subject)) {
                return env.git.run("log", "-1", "--format=%B", line.substring(0, sp)).out().strip();
            }
        }
        throw new AssertionError("no commit '" + subject + "' on " + branch);
    }

    static String remoteTip(RunnerHarness h, String branch) {
        Git.Result r = new Git(h.origin).exec("rev-parse", "--verify", "-q", "refs/heads/" + branch);
        return r.exitCode() == 0 ? r.out().trim() : null;
    }
}
