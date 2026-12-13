package aisdlc.evals.sdk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.copilot.FakeCopilotEngine;
import aisdlc.copilot.PermissionReply;
import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import aisdlc.core.ProcessRunner;
import aisdlc.engine.TestEnv;
import aisdlc.evals.AnswerKey;
import aisdlc.questions.Question;
import aisdlc.runner.StoryAgents;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code sdk-run} on a fixture workspace with the fake engine and the story's fake agents, no model (WP38; 12.1, B-10): the
 * real stage runner, the eval permission broker and the eval ask broker, to {@code done} in batch, and the rounds with answers.
 */
@Timeout(value = 5, unit = java.util.concurrent.TimeUnit.MINUTES)
class SdkRunTest {

    static final Path KEY = Path.of("..", "evals", "grill", "answer-key.yaml");
    static final String F = TestEnv.FEATURE;

    @TempDir
    Path tmp;

    private TestEnv env;
    private FakeCopilotEngine fake;
    private final StringWriter logText = new StringWriter();

    @BeforeEach
    void setUp() throws IOException {
        // a manual clock: the engine's timestamps have second resolution, so a later round needs a later time (the griller below moves it)
        env = new TestEnv(tmp);
        System.setProperty("AISDLC_HOME", env.platformHome.toString());
        env.readyForGrill();
        fake = StoryAgents.register(new FakeCopilotEngine(env.clock), env);
        FakeCopilotEngine.Script griller = StoryAgents.script(env);
        fake.agent("aisdlc:griller", turn -> {
            griller.play(turn);
            env.minutes(1);
        });
    }

    @AfterEach
    void tearDown() {
        fake.close();
        System.clearProperty("AISDLC_HOME");
    }

    private Path out() {
        return tmp.resolve("eval-out");
    }

    private SdkRun.Options options(boolean batch, ScriptedAnswers answers, RunLimits limits, Path key) {
        return new SdkRun.Options(F, SdkRun.STAGE_GRILL, batch, out(), List.of(), Duration.ofMinutes(2), limits,
                AllowList.parse(AllowList.DEFAULT), answers, key);
    }

    private SdkRun.Result run(SdkRun.Options o) {
        return SdkRun.run(env.engine, () -> fake, o, ProcessRunner.system(), new PrintWriter(logText));
    }

    private JsonNode json(String name) {
        return Json.readTree(out().resolve(name));
    }

    private List<JsonNode> lines(String name) throws IOException {
        List<JsonNode> r = new ArrayList<>();
        for (String l : Files.readAllLines(out().resolve(name))) {
            if (!l.isBlank()) {
                r.add(Json.parse(l));
            }
        }
        return r;
    }

    // ---- batch, to done ----

    @Test
    void aBatchRunGoesToDoneThroughTheRunnerAndWritesEveryOutput() throws Exception {
        SdkRun.Result r = run(options(true, ScriptedAnswers.none(), RunLimits.none(), KEY));

        assertThat(r.outcome()).isEqualTo("done");
        assertThat(r.success()).isTrue();
        assertThat(r.problem()).isNull();
        assertThat(r.sessions()).isEqualTo(1);
        assertThat(r.usage()).singleElement().satisfies(u -> {
            assertThat(u.agent()).isEqualTo("aisdlc:griller");
            assertThat(u.model()).isEqualTo("claude-sonnet-5.5");
            assertThat(u.cost()).isEqualTo(1.0);
            assertThat(u.frontEnd()).as("the UI's route in every part but the screens").isEqualTo("ui");
            assertThat(u.outcome()).isEqualTo("idle");
        });

        // the one session of the story: the griller, on the tier model, with the hand-off prompt
        assertThat(fake.sessions()).hasSize(1);
        assertThat(fake.sessions().get(0).spec().agent()).isEqualTo("aisdlc:griller");
        assertThat(fake.sessions().get(0).spec().model()).isEqualTo("claude-sonnet-5.5");
        assertThat(env.state().grill.batch).isTrue();
        assertThat(env.state().history).anyMatch(h -> "step.reported".equals(h.event)
                && "claude-sonnet-5.5".equals(h.detail.get("reportedModel")));
        assertThat(env.questions().all()).hasSize(1);

        // usage.json: per session, and the totals the existing cost reader finds
        JsonNode usage = json("usage.json");
        assertThat(usage.path("sessions")).hasSize(1);
        assertThat(usage.path("sessions").get(0).path("model").asText()).isEqualTo("claude-sonnet-5.5");
        assertThat(usage.path("sessions").get(0).path("inputTokens").asLong()).isEqualTo(1200);
        assertThat(usage.path("totalPremiumRequestCost").asDouble()).isEqualTo(1.0);
        assertThat(usage.path("totalInputTokens").asLong()).isEqualTo(1200);

        // run.json: the answers met, the final answer, the time taken
        JsonNode run = json("run.json");
        assertThat(run.path("outcome").asText()).isEqualTo("done");
        assertThat(run.path("success").asBoolean()).isTrue();
        assertThat(run.path("batch").asBoolean()).isTrue();
        assertThat(run.path("finalAnswer").path("kind").asText()).isEqualTo("done");
        assertThat(run.path("millis").asLong()).isGreaterThanOrEqualTo(0);
        List<String> kinds = new ArrayList<>();
        run.path("answersMet").forEach(a -> kinds.add(a.path("kind").asText()));
        assertThat(kinds).contains("agent", "done");
        assertThat(run.path("agents")).extracting(JsonNode::asText).containsExactly("aisdlc:griller");
        assertThat(run.path("models")).extracting(JsonNode::asText).containsExactly("claude-sonnet-5.5");
        assertThat(run.path("allow")).extracting(JsonNode::asText).containsExactly("shell(aisdlc:*)", "write");
        assertThat(run.path("permissions").path("refusedByAllowList").asInt()).isZero();

        // the logs exist even when nothing was asked
        assertThat(out().resolve("answers.jsonl")).exists().isEmptyFile();
        assertThat(out().resolve("permissions.jsonl")).exists().isEmptyFile();

        // the snapshot of the workspace, for the parity check
        Path snap = out().resolve("run");
        for (String f : new String[] {"questions.json", "questions.md", "findings.json", "state.json", "brief.md", "workspace.txt",
                "git-status.txt"}) {
            assertThat(snap.resolve(f)).as(f).isRegularFile();
        }
        assertThat(Files.readString(snap.resolve("brief.md"))).contains("grilling round 1");
        assertThat(Files.readString(snap.resolve("workspace.txt")).strip()).isEqualTo(env.root.toString());
        assertThat(Files.readString(snap.resolve("state.json"))).contains("step.issued", "grill.round.completed");

        // the existing grader ran on questions.json and findings.json, with the cost from usage.json
        JsonNode report = json("report.json");
        assertThat(report.path("summary").path("questions").asInt()).isEqualTo(1);
        assertThat(report.path("cost").path("premiumRequests").asDouble()).isEqualTo(1.0);
        assertThat(report.path("cost").path("models")).extracting(JsonNode::asText).contains("claude-sonnet-5.5");
        assertThat(out().resolve("report.md")).isRegularFile();
        assertThat(logText.toString()).contains("sdk-run order-status: done").contains("Recall ");
    }

    @Test
    void withoutAKeyNothingIsGraded() {
        run(options(true, ScriptedAnswers.none(), RunLimits.none(), null));
        assertThat(out().resolve("report.json")).doesNotExist();
        assertThat(out().resolve("run.json")).isRegularFile();
    }

    // ---- the rounds, with the developer's answers ----

    @Test
    void aQuestionGetsTheScriptedAnswerAndTheRoundsGoOnToDone() throws Exception {
        Path f = tmp.resolve("answers.yaml");
        Files.writeString(f, """
                schema: 1
                answers:
                  - match: [['order identifier']]
                    answer: "orderId, as the design says."
                """);
        SdkRun.Result r = run(options(false, ScriptedAnswers.load(f, null), RunLimits.none(), null));

        assertThat(r.outcome()).isEqualTo("done");
        assertThat(r.sessions()).as("round 1, then round 2 after the answer").isEqualTo(2);
        List<JsonNode> answers = lines("answers.jsonl");
        assertThat(answers).hasSize(1);
        assertThat(answers.get(0).path("questionId").asText()).isEqualTo("GQ-001");
        assertThat(answers.get(0).path("reply").asText()).isEqualTo("answer");
        assertThat(answers.get(0).path("matched").asText()).isEqualTo("entry 1, by terms");
        Question q = env.questions().get("GQ-001").orElseThrow();
        assertThat(q.answer.text).isEqualTo("orderId, as the design says.");
        assertThat(q.answer.source).isEqualTo(aisdlc.questions.Answer.UI);
        assertThat(q.status).isEqualTo(Question.ANSWERED);
        assertThat(env.state().grill.batch).isFalse();
        assertThat(json("run.json").path("asksAnswered").asInt()).isEqualTo(1);
    }

    @Test
    void aQuestionWithNoScriptedAnswerGetsItsRecommendedAnswer() throws Exception {
        SdkRun.Result r = run(options(false, ScriptedAnswers.none(), RunLimits.none(), null));
        assertThat(r.outcome()).isEqualTo("done");
        assertThat(lines("answers.jsonl")).singleElement().satisfies(l -> {
            assertThat(l.path("reply").asText()).isEqualTo("accept-recommended");
            assertThat(l.path("matched").isNull()).isTrue();
        });
        assertThat(env.questions().get("GQ-001").orElseThrow().answer.text).isEqualTo("orderId, as the design says");
    }

    // ---- limits ----

    @Test
    void maxSessionsStopsTheRunBeforeTheSessionThatWouldGoOver() throws Exception {
        SdkRun.Result r = run(options(false, answersForTheStory(), new RunLimits(1, 0), null));
        assertThat(r.outcome()).isEqualTo("max-sessions");
        assertThat(r.success()).isFalse();
        assertThat(r.problem()).contains("--max-sessions is 1");
        assertThat(fake.sessions()).hasSize(1);
        assertThat(json("run.json").path("outcome").asText()).isEqualTo("max-sessions");
    }

    private ScriptedAnswers answersForTheStory() throws IOException {
        Path f = tmp.resolve("story-answers.yaml");
        Files.writeString(f, "schema: 1\nanswers:\n  - match: [['order identifier']]\n    answer: \"orderId.\"\n");
        return ScriptedAnswers.load(f, null);
    }

    @Test
    void maxCostStopsTheRunWhenTheReportedCostPassesTheCap() throws Exception {
        RunLimits limits = new RunLimits(0, 0.5);
        SdkRun.Result r = run(options(false, answersForTheStory(), limits, null));
        assertThat(r.outcome()).isEqualTo("max-cost");
        assertThat(r.success()).isFalse();
        assertThat(limits.cost()).isEqualTo(1.0);
        assertThat(fake.sessions()).hasSize(1);
    }

    // ---- permissions ----

    @Test
    void permissionRequestsAreAnsweredFromTheAllowListAndEveryDecisionIsLogged() throws Exception {
        List<PermissionReply> replies = new CopyOnWriteArrayList<>();
        FakeCopilotEngine.Script story = StoryAgents.script(env);
        fake.agent("aisdlc:griller", turn -> {
            replies.add(turn.permission("shell", Map.of("fullCommandText", "aisdlc status")));
            replies.add(turn.permission("write", Map.of("fileName", "docs/aisdlc/order-status/new-questions.json")));
            replies.add(turn.permission("shell", Map.of("fullCommandText", "git status")));
            replies.add(turn.permission("shell", Map.of("fullCommandText", "git push origin main")));
            replies.add(turn.permission("url", Map.of("url", "https://example.com/x")));
            replies.add(turn.permission("read", Map.of("path", env.root.resolve("README.md").toString())));
            story.play(turn);
        });
        SdkRun.Result r = run(options(true, ScriptedAnswers.none(), RunLimits.none(), null));
        assertThat(r.outcome()).isEqualTo("done");

        assertThat(replies).extracting(PermissionReply::kind).containsExactly(
                PermissionReply.Kind.ALLOW_ONCE, PermissionReply.Kind.ALLOW_ONCE, PermissionReply.Kind.REJECT,
                PermissionReply.Kind.REJECT, PermissionReply.Kind.REJECT, PermissionReply.Kind.ALLOW_ONCE);
        List<JsonNode> log = lines("permissions.jsonl");
        assertThat(log).extracting(l -> l.path("kind").asText() + ":" + l.path("by").asText() + ":" + l.path("decision").asText())
                .containsExactly("shell:allow-list:allow", "write:allow-list:allow", "shell:allow-list:reject",
                        "shell:guard:reject", "url:guard:reject", "read:allow-list:allow");
        assertThat(log.get(2).path("reason").asText()).contains("git status");
        assertThat(log.get(3).path("reason").asText()).contains("refused by the aisdlc guard");
        JsonNode p = json("run.json").path("permissions");
        assertThat(p.path("allowed").asInt()).isEqualTo(3);
        assertThat(p.path("refusedByAllowList").asInt()).isEqualTo(1);
        assertThat(p.path("refusedByGuard").asInt()).isEqualTo(2);
    }

    // ---- refusals ----

    @Test
    void theStageMustBeTheFeaturesStageAndTheOutputOutsideTheWorkspace() {
        SdkRun.Options clarify = new SdkRun.Options(F, SdkRun.STAGE_CLARIFY, true, out(), List.of(), null, null, null, null, null);
        assertThatThrownBy(() -> run(clarify)).isInstanceOf(AisdlcException.class).hasMessageContaining("stage 4")
                .hasMessageContaining("not at stage 5");
        SdkRun.Options inside = new SdkRun.Options(F, SdkRun.STAGE_GRILL, true, env.root.resolve("eval-out"), List.of(), null, null,
                null, null, null);
        assertThatThrownBy(() -> run(inside)).isInstanceOf(AisdlcException.class).hasMessageContaining("outside the workspace");
        assertThat(fake.sessions()).isEmpty();
        assertThat(env.root.resolve("eval-out")).doesNotExist();
    }

    @Test
    void stageWordsMapToStageNumbers() {
        assertThat(SdkRun.stageOf("grill")).isEqualTo(4);
        assertThat(SdkRun.stageOf("Clarify")).isEqualTo(5);
        assertThat(SdkRun.stageOf("7")).isEqualTo(7);
        assertThatThrownBy(() -> SdkRun.stageOf("build")).isInstanceOf(AisdlcException.class);
    }

    @Test
    void theKeyIsOnlyReadWhenGivenAndIsNotInTheWorkspace() {
        assertThat(AnswerKey.load(KEY).issues()).hasSize(16);
        assertThat(KEY.toAbsolutePath().normalize().startsWith(env.root)).isFalse();
    }
}
