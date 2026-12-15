package aisdlc.ui.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.InstallInfo;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.core.Trailers;
import aisdlc.engine.Answer;
import aisdlc.engine.SampleStory;
import aisdlc.engine.TestEnv;
import aisdlc.plan.PlanDoc;
import aisdlc.runner.LogCapture;
import aisdlc.runner.PendingPermission;
import aisdlc.runner.RunView;
import aisdlc.runner.RunnerHarness;
import aisdlc.runner.StageRunner;
import aisdlc.runner.StoryAgents;
import aisdlc.runner.UsageLine;
import aisdlc.runner.UsageRecorder;
import aisdlc.ui.LaunchTokens;
import aisdlc.ui.PageCollector;
import aisdlc.ui.TestUi;
import aisdlc.ui.UiApplication;
import aisdlc.ui.UiEngines;
import aisdlc.ui.WaitingApprovals;
import aisdlc.ui.e2e.Browser.Form;
import aisdlc.ui.e2e.Browser.Page;
import aisdlc.ui.security.ServerPort;
import aisdlc.ui.security.SessionCookies;
import aisdlc.ui.web.approvals.ScreenPermissionBroker;
import aisdlc.ui.web.features.WebFixture;
import aisdlc.ui.web.live.ScreenRunEvents;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import picocli.CommandLine;
import picocli.CommandLine.Command;

/**
 * The whole slice from the UI (slice 1c, 13.3 and 17 item 1; WP40): MockMvc through the real filters (the launch token
 * once, then the cookie and the Host header on every request, and the Origin header on every change), a temp repo with
 * 1b's sample service and a bare {@code origin}, the fake engine playing the story's agents ({@link Story}), and the fake
 * Maven behind the real precheck. Full mode from <b>Start</b> through stage 12 (the retro, slice 2) to complete (13), then
 * the retro run again from the Retro screen on a new signal; and quick mode with and without an API change.
 *
 * <p>Every step goes through the screens, as a person without JavaScript would click: <b>Start</b> on the features list;
 * <b>Run</b>, <b>Next</b>, the ingest and pin path fields and <b>Inputs complete</b> on the timeline; the answer on the Q&amp;A screen; each patch and
 * file list accepted in the timeline's decision panel ({@code decisions/{stepId}}); each permission request approved on
 * the live panel ({@code POST /approvals/{id}}); each PR number on the PR panel. The test waits only through the runner's
 * {@code await} (the run settles, or a permission request reaches the screen), and once for 1.1 s between grill rounds
 * (the engine's timestamps have one-second resolution, as in 1b's test).
 *
 * <p>Then it checks the files 1b's {@code EndToEndSlice1bTest} checks: branches pushed and stacked, every task ticked,
 * the trailers (with {@code AI-Model-Reported}, O-86), the audit reports, the PR records and files, the effective contract,
 * the measures, the briefs. And section 1's secrets: no step token, launch token or cookie value in any log line, SSE event,
 * page or file of the run.
 */
@SpringBootTest(classes = {UiApplication.class, WebFixture.Config.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
@Timeout(value = 10, unit = TimeUnit.MINUTES)
class UiEndToEndTest {

    /** The preview: every page of the story, in the order a developer meets them (UI redesign, step 0). */
    @RegisterExtension
    static final PageCollector PAGES = new PageCollector();

    static final String F = TestEnv.FEATURE;
    static final String PLAN_BRANCH = SampleStory.PLAN_BRANCH;
    static final String P1 = SampleStory.P1;
    static final String P2 = SampleStory.P2;

    /** The commands the test runs to read the measures and check the state, as 1b's test does. */
    @Command(name = "aisdlc", subcommands = {aisdlc.engine.cli.CheckCommand.class, aisdlc.report.cli.ReportCommand.class})
    static class Root {
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    ServerPort port;
    @Autowired
    LaunchTokens launchTokens;
    @Autowired
    TestUi.Fixture fixture;
    @Autowired
    UiEngines engines;
    @Autowired
    ScreenPermissionBroker broker;
    @Autowired
    ScreenRunEvents events;
    @Autowired
    WaitingApprovals waiting;

    @TempDir
    Path tmp;

    private RunnerHarness h;
    private TestEnv env;
    private StageRunner runner;
    private Browser web;
    private String repo;
    private String base;
    private String launchToken;
    private String cookie;
    private LogCapture logs;
    private AutoCloseable listening;
    private MockHttpServletResponse liveStream;
    private MockHttpServletResponse notifications;
    private boolean approveForTheRun;
    private String out;
    /** Each step token the agents said (the runner holds it; the live panel must mask it). */
    private final List<String> tokens = new CopyOnWriteArrayList<>();
    /** Each approval clicked on the live panel: {@code once} or {@code run}. */
    private final List<String> approvals = new CopyOnWriteArrayList<>();
    /** Every state a permission request of the run went through. */
    private final List<PendingPermission.State> permissionStates = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        h = new RunnerHarness(tmp);
        env = h.env;
        install();
        Files.createDirectories(env.root.resolve(".aisdlc")); // the features list shows a repo with an .aisdlc folder
        WebFixture.listRepos(fixture.home, env.root);
        repo = WebFixture.id(env.root);
        base = "/r/" + repo + "/f/" + F;
        // the repo's runner as the UI wires it (the screens' brokers and events), on the harness's fake Maven and engine
        runner = WebFixture.screenRunner(engines, broker, events, h);
        Story.register(h.copilot(), env, new Story.Options(true, this::sayToken));
        listening = events.listen(repo, F, new ScreenRunEvents.Listener() {
            @Override
            public void permission(PendingPermission p) {
                permissionStates.add(p.state());
            }
        });
        logs = new LogCapture();
        signIn();
    }

    @AfterEach
    void tearDown() throws Exception {
        listening.close();
        logs.close();
        runner.close();
        h.close();
        WebFixture.listRepos(fixture.home);
    }

    // ---- full mode ----

    @Test
    void fullModeFromStartToStageTwelveThroughTheScreens(CapturedOutput output) throws Exception {
        start(Map.of("name", F, "mode", "full"));
        assertThat(env.git.currentBranch()).isEqualTo(PLAN_BRANCH);
        assertThat(featureRow(web.get("/"))).contains(">Full workflow<", "Stage 1 of 12: Gather inputs", "Start the feature");

        // ---- stage 0; stage 1 (Gather inputs) through the design's path field and Inputs complete; stage 2 through
        // the pin's path field; stage 3, the contract check ----
        assertThat(run().answerKind()).isEqualTo(Answer.DONE);
        RunView v = next();
        assertThat(v.answer().human.action).isEqualTo("gather-inputs");
        Page stage1 = timeline();
        assertThat(stage1.html()).contains("Stage 1 of 12", "class=\"input-design\"", "class=\"human-input-done\"",
                "aria-current=\"page\"");
        assertThat(web.submitAndFollow(stage1.formWithClass("input-design"), Map.of("path",
                env.resource("order-status-api-design.docx").toString(), "confirm", "yes")))
                .isEqualTo(base + "/stages/1?result=design-ingested");
        assertThat(web.get(base + "/stages/1?result=design-ingested").html()).contains("The design was read in.",
                ">order-status-api-design.docx<");
        humanButton("human-input-done", Map.of(), "inputs-done");
        assertThat(env.state().inputs.doneAt).isNotNull();
        assertThat(run().answerKind()).isEqualTo(Answer.DONE);
        assertThat(next().answerKind()).isEqualTo(Answer.HUMAN);
        humanButton("human-pin", Map.of("path", env.resource("orders-api.yaml").toString()), "pinned");
        assertThat(run().answerKind()).isEqualTo(Answer.DONE);
        assertThat(next().answerKind()).isEqualTo(Answer.DONE);

        // ---- stage 4: the griller asks GQ-001; the developer answers on the stage's page; round 2 settles it ----
        v = next();
        assertThat(v.status()).isEqualTo(RunView.Status.WAITING_FOR_DEVELOPER);
        assertThat(timeline().html()).contains("Answer 1 question.", "href=\"#GQ-001\"",
                "The workflow is waiting for this answer.", Browser.escape(StoryAgents.QUESTION));
        Thread.sleep(1100); // an answer counts for the next round when it is recorded in a later second
        v = answer("GQ-001", "orderId, as the design says");
        assertThat(v.answerKind()).as(v.reason()).isEqualTo(Answer.DONE);
        aisdlc.questions.Question gq1 = env.get("GQ-001");
        assertThat(gq1.status).isEqualTo("answered");
        assertThat(gq1.answer.text).isEqualTo("orderId, as the design says");
        assertThat(gq1.answer.source).isEqualTo(aisdlc.questions.Answer.UI);

        // ---- stage 5: clarifications, and the two design-side patches accepted in the decision panel ----
        v = next();
        assertThat(v.answer().ask.type).isEqualTo(Answer.ASK_PATCH);
        v = decide("accept", "D-001");
        assertThat(v.answer().ask.type).isEqualTo(Answer.ASK_PATCH);
        assertThat(decide("accept", "D-005").answerKind()).isEqualTo(Answer.DONE);

        // ---- stage 6: the plan; stage 7: the plan PR ----
        assertThat(next().answerKind()).isEqualTo(Answer.DONE);
        assertThat(aisdlc.plan.PlanCheck.check(env.root, F).messages()).isEmpty();
        v = next();
        assertThat(v.answer().human.action).isEqualTo("open-pr");
        assertThat(v.answer().human.pr.target).isEqualTo("main");
        assertThat(timeline().html()).contains("pr-link", "href=\"#handoff\"", "Three steps");
        recordPr(PLAN_BRANCH, 101, "/stages/7");
        assertThat(run().answerKind()).isEqualTo(Answer.DONE);

        // ---- stage 8, P1: the generated contract-test setup, then the builder (its test run approved once) ----
        v = next();
        assertThat(v.answerKind()).as(v.reason()).isEqualTo(Answer.DONE);
        assertThat(env.git.currentBranch()).isEqualTo(P1);

        // ---- stage 9, P1: a blocking finding, the fix (approved once), a second round that resolves it ----
        assertThat(next().answerKind()).isEqualTo(Answer.DONE);
        assertThat(approvals).containsExactly("once", "once");

        // ---- stage 10, P1: the phase PR into the plan branch ----
        v = next();
        assertThat(v.answer().human.pr.branch).isEqualTo(P1);
        assertThat(v.answer().human.pr.target).isEqualTo(PLAN_BRANCH);
        recordPr(P1, 102, "/stages/10?phase=P1");
        assertThat(run().answerKind()).isEqualTo(Answer.DONE);

        // ---- stage 8, P2: the test run allowed for the rest of the run; a file list accepted; red; then green ----
        h.maven.redNext(1);
        approveForTheRun = true;
        v = next();
        assertThat(env.state().phase).isEqualTo(2);
        assertThat(env.git.currentBranch()).isEqualTo(P2);
        assertThat(v.answer().ask.type).isEqualTo(Answer.ASK_FILES);
        assertThat(timeline().html()).contains("changed only files that the task does not list", Story.OUTSIDE);
        v = decide("accept", "P2-T1");
        assertThat(v.answerKind()).as(v.reason()).isEqualTo(Answer.DONE);
        assertThat(env.root.resolve(Story.OUTSIDE)).as("the red attempt is restored").doesNotExist();
        List<aisdlc.copilot.FakeCopilotEngine.Session> builders = h.copilot().sessions().stream()
                .filter(x -> "aisdlc:builder".equals(x.spec().agent())).toList();
        String retry = aisdlc.engine.HandOff.briefOf(builders.get(builders.size() - 1).prompts().get(0));
        assertThat(TextFiles.read(env.root.resolve(retry))).as("attempt 2's brief names the red precheck").contains("compile");
        assertThat(approvals).containsExactly("once", "once", "run");
        assertThat(permissionStates).contains(PendingPermission.State.ALLOWED_FOR_RUN,
                PendingPermission.State.ALLOWED_BY_CHOICE);
        approveForTheRun = false;

        // ---- stage 9, P2: nothing blocking; stage 10, P2; stage 11; stage 12, the retro; complete ----
        assertThat(next().answerKind()).isEqualTo(Answer.DONE);
        v = next();
        assertThat(v.answer().human.pr.target).isEqualTo(P1);
        recordPr(P2, 103, "/stages/10?phase=P2");
        assertThat(run().answerKind()).isEqualTo(Answer.DONE);
        v = next();
        assertThat(v.answer().message).contains("aisdlc report --measures").contains("Audit summary for order-status");
        assertThat(timeline().html()).contains("Audit summary for order-status");
        stageTwelveThenComplete();
        FeatureState s = env.state();
        assertThat(s.stage).isEqualTo(13);
        assertThat(s.completedAt).isNotNull();
        assertThat(featureRow(web.get("/"))).contains(">Complete<");
        assertThat(env.root.resolve(".github/copilot/settings.local.json")).as("no open feature: guards removed").doesNotExist();

        assertTheFilesOf1bFullStory(s);

        // ---- the UI's own records: a session per agent step, a usage line each; nothing waits ----
        List<UsageLine> usage = new UsageRecorder(env.engine.paths()).read(F);
        assertThat(usage).hasSize(11).allSatisfy(u -> {
            assertThat(u.outcome()).isEqualTo("idle");
            assertThat(u.frontEnd()).isEqualTo("ui");
            assertThat(u.model()).isEqualTo(StoryAgents.MODEL);
        }); // griller x2, clarify, planner, P1-T2, reviewer x2, the fix, P2-T1 x2, reviewer
        assertThat(h.copilot().sessions()).hasSize(11).allSatisfy(x -> assertThat(x.isClosed()).isTrue());
        assertThat(broker.pending(repo, F)).isEmpty();
        assertThat(waiting.count()).isZero();

        retroAgainOnTheRetroScreen();
        noSecret(output);
    }

    /**
     * Stage 12, the retro (slice 2, DD-32): Next from stage 11 moves to it and runs it at once. The story has no knowledge,
     * so the evidence holds no signal: {@code done} "nothing to review", and no model is called. Its page says
     * no retro has run yet. Next then completes the feature (stage 13).
     */
    private void stageTwelveThenComplete() throws Exception {
        int sessions = h.copilot().sessions().size();
        RunView v = next();
        assertThat(v.answerKind()).isEqualTo(Answer.DONE);
        assertThat(v.answer().message).contains("Stage 12 (retro): nothing to review").contains("No model was called");
        assertThat(env.state().stage).isEqualTo(12);
        assertThat(h.copilot().sessions()).as("no signal, no model call").hasSize(sessions);
        String html = timeline().html();
        assertThat(html).contains("Stage 12 of 12", "Last step: complete the feature", "No retro has run yet for this feature.",
                "id=\"no-signals\"", "id=\"no-runs\"", "class=\"retro-run\"");
        String done = web.submitAndFollow(timeline().formWithClass("main-next"), Map.of("confirm", "yes"));
        assertThat(done).isEqualTo(base + "/?result=complete");
        runner.awaitSettled(F, WebFixture.WAIT);
        assertThat(env.state().stage).isEqualTo(13);
    }

    /**
     * The retro after completion, through the Retro screen (slice 2, 10.5; T-16). A new signal (a waiver): <b>Run
     * again</b> hands the retro's agent step to the runner, which runs it in a session of the fake engine with the guards
     * back for the run; the agent writes its suggestions file; the jar records it; the screen shows the suggestions (the
     * one from model memory last), the run, and the signal as seen. <b>Run again</b> once more finds nothing new and calls
     * no model.
     */
    private void retroAgainOnTheRetroScreen() throws Exception {
        Path settings = env.root.resolve(".github/copilot/settings.local.json");
        h.copilot().agent("aisdlc:retro", Story.retro(env, this::sayToken, RETRO_SUGGESTIONS));
        env.engine.store().update(F, st -> {
            FeatureState.Waiver w = new FeatureState.Waiver();
            w.id = "messaging.kafka";
            w.reason = "the order events are not on Kafka here";
            w.at = "2026-12-15T10:00:00Z";
            st.knowledgeOrNew().waivers.add(w);
        });
        Page retro = web.get(base + "/stages/12");
        assertThat(retro.html()).contains("data-key=\"" + RETRO_SIGNAL + "\"", ">New<", "No retro has run yet");
        int sessions = h.copilot().sessions().size();

        String to = web.submitAndFollow(retro.formWithClass("retro-run"), Map.of("confirm", "yes"));
        assertThat(to).isEqualTo(base + "/stages/12?result=agent-running");
        RunView v = settle();
        assertThat(v.answerKind()).as(v.reason()).isEqualTo(Answer.DONE);
        assertThat(v.answer().message).contains("The feature is complete");
        assertThat(h.copilot().sessions()).hasSize(sessions + 1);
        assertThat(h.copilot().lastSession().spec().agent()).isEqualTo("aisdlc:retro");
        FeatureState s = env.state();
        assertThat(s.stage).isEqualTo(13);
        assertThat(s.openStep).isNull();
        assertThat(s.retro.seen).containsExactly(RETRO_SIGNAL);
        assertThat(s.retro.runs).singleElement().satisfies(r -> {
            assertThat(r.reportedAt).isNotNull();
            assertThat(r.suggestions).isEqualTo(2);
        });
        assertThat(env.featureDir().resolve("retro-suggestions.json")).as("read, then deleted").doesNotExist();
        assertThat(settings).as("the guards are removed again once the run ends").doesNotExist();

        String html = web.get(base + "/stages/12?result=agent-running").html();
        assertThat(html).contains("the retro agent runs", ">new:messaging.kafka-retry<", ">new:messaging.dead-letter<",
                "From model memory, check it", "data-copy=\"#proposed-1\"", "id=\"proposed-2\"", ">Seen by a run<",
                "data-step=\"" + s.retro.runs.get(0).step + "\"").doesNotContain("No retro has run yet");
        assertThat(html.indexOf("data-suggestion=\"RS-2\"")).as("the one from model memory is last").isPositive()
                .isLessThan(html.indexOf("data-suggestion=\"RS-1\""));

        // nothing new: no model is called
        to = web.submitAndFollow(web.get(base + "/stages/12").formWithClass("retro-run"), Map.of("confirm", "yes"));
        assertThat(to).isEqualTo(base + "/stages/12?result=nothing-new");
        assertThat(web.get(to).html()).contains("Nothing new to review: no model was called.");
        assertThat(h.copilot().sessions()).hasSize(sessions + 1);
        assertThat(env.state().retro.runs).hasSize(1);
    }

    /** The signal of the waiver {@link #retroAgainOnTheRetroScreen} adds. */
    static final String RETRO_SIGNAL = "waiver:messaging.kafka:feature:all";

    /** What the fake retro agent writes: a suggestion from model memory first; the jar lists it last. */
    static final String RETRO_SUGGESTIONS = """
            [{ "skill": "new:messaging.kafka-retry", "kind": "skill-missing", "evidence": ["%1$s"],
               "proposed": "A skill for Kafka retries, from what the model remembers.", "confidence": "low", "fromMemory": true },
             { "skill": "new:messaging.dead-letter", "kind": "skill-missing", "evidence": ["%1$s"],
               "proposed": "Say where a message goes when it cannot be handled.", "confidence": "medium" }]
            """.formatted(RETRO_SIGNAL);

    /** The checks of 1b's full story ({@code EndToEndSlice1bTest}), on what the UI's run left. */
    private void assertTheFilesOf1bFullStory(FeatureState s) throws Exception {
        // ---- stacked branches, all pushed ----
        for (String b : List.of(PLAN_BRANCH, P1, P2)) {
            assertThat(remoteTip(b)).as(b + " is pushed").isEqualTo(tip(b));
        }
        assertThat(env.git.exec("merge-base", "--is-ancestor", PLAN_BRANCH, P1).exitCode()).isZero();
        assertThat(env.git.exec("merge-base", "--is-ancestor", P1, P2).exitCode()).isZero();
        assertThat(s.phaseById("P1").base).isEqualTo(PLAN_BRANCH);
        assertThat(s.phaseById("P2").base).isEqualTo(P1);

        // ---- every task ticked, with who finished it ----
        PlanDoc finalPlan = PlanDoc.parse(env.git.run("show", P2 + ":docs/aisdlc/order-status/plan.md").out());
        assertThat(finalPlan.tasks()).allSatisfy(t -> assertThat(t.ticked()).as(t.id()).isTrue());
        assertThat(finalPlan.task("P1-T2").orElseThrow().finishedBy()).isEqualTo("aisdlc:builder");

        // ---- the trailers: the UI's commits name the model the session reported (O-86) ----
        assertThat(message(commitWithSubject(PLAN_BRANCH, "order-status: documents"))).isEqualTo("order-status: documents\n\n"
                + "AI-Assisted: yes\nAI-Tool: GitHub Copilot\nAI-Agent: aisdlc:griller\nAI-Agent: aisdlc:planner\n"
                + "AI-Task: docs\nAI-Framework: aisdlc dev");
        assertThat(message(commitWithSubject(PLAN_BRANCH, "order-status: audit report plan")))
                .isEqualTo("order-status: audit report plan");
        assertThat(message(commitWithSubject(P1, "P1-T1: contract-test setup (generated)")))
                .isEqualTo("P1-T1: contract-test setup (generated)");
        assertThat(message(commitWithSubject(P1, "P1-T2: Status of a known order"))).isEqualTo(
                "P1-T2: Status of a known order\n\n" + trailers("aisdlc:builder", StoryAgents.MODEL, "P1-T2"));
        assertThat(message(commitWithSubject(P1, "P1: review fixes, round 1"))).isEqualTo(
                "P1: review fixes, round 1\n\n" + trailers("aisdlc:builder", StoryAgents.MODEL, "P1-review-1"));
        assertThat(message(commitWithSubject(P2, "P2-T1: Search orders by customer"))).isEqualTo(
                "P2-T1: Search orders by customer\n\n" + trailers("aisdlc:builder", StoryAgents.MODEL, "P2-T1"));
        assertThat(Trailers.parse(message(commitWithSubject(P1, "order-status: audit report p1")))).isEmpty();
        assertThat(env.git.run("show", P1 + ":" + SampleStory.STATUS).out().strip()).isEqualTo(Story.STATUS_FIXED.strip());

        // ---- the audit reports, one per branch, committed on it ----
        Map<String, String> reports = Map.of(PLAN_BRANCH, "plan", P1, "p1", P2, "p2");
        for (Map.Entry<String, String> e : reports.entrySet()) {
            String text = env.git.run("show", e.getKey() + ":docs/aisdlc/order-status/reports/" + e.getValue() + ".md").out();
            assertThat(text).as(e.getValue()).contains("## 7. Contract deviations").doesNotContain("{{");
        }
        String p1Report = env.git.run("show", P1 + ":docs/aisdlc/order-status/reports/p1.md").out();
        assertThat(p1Report).contains("P1-T2").contains("RF-001").contains("P1-review");

        // ---- the PR records and files ----
        assertThat(s.prs).extracting(p -> p.kind + " " + p.branch + " -> " + p.target + " #" + p.number).containsExactly(
                "plan " + PLAN_BRANCH + " -> main #101", "phase " + P1 + " -> " + PLAN_BRANCH + " #102",
                "phase " + P2 + " -> " + P1 + " #103");
        for (String shortName : List.of("plan", "p1", "p2")) {
            String text = TextFiles.read(env.root.resolve(".aisdlc/local/pr-order-status-" + shortName + ".md"));
            assertThat(text).as(shortName).contains("AI-Assisted: yes").doesNotContain("{{");
        }
        String p2Text = TextFiles.read(env.root.resolve(".aisdlc/local/pr-order-status-p2.md"));
        assertThat(p2Text).startsWith("P2: Search and amounts (order-status)\n")
                .contains("P2-T1: Search orders by customer: aisdlc:builder (claude-sonnet-5.5)")
                .contains("| D-001 | Field orderId; the contract has orderNumber | design | API designers | yes (active) |")
                .contains("| D-002 | Status NEW is in the contract, not in the design | contract | API designers |")
                .contains("| D-003 |").contains("| D-004 | The amount as the contract types it | contract | BA |")
                .contains("| D-005 | customerReference is mandatory | design | API designers | yes (active) |")
                .contains("Target branch: `" + P1 + "`");
        JsonNode effective = Json.readYamlTree(env.root.resolve("docs/aisdlc/contract/orders-api.effective.yaml"));
        assertThat(effective.at("/components/schemas/OrderStatus/required").toString()).contains("orderId")
                .contains("customerReference").doesNotContain("orderNumber");

        // ---- the measures ----
        Path export = env.outside.resolve("measures.json");
        ok("report", "--measures", "--export", export.toString());
        JsonNode m = Json.readTree(export);
        assertThat(m.path("schema").asInt()).isEqualTo(1);
        assertThat(m.path("mode").asText()).isEqualTo("full");
        assertThat(m.path("contractTests").asText()).isEqualTo("on");
        assertThat(m.path("prs").size()).isEqualTo(3);
        assertThat(m.path("leadTime").path("end").isNull()).isFalse();
        JsonNode counts = m.path("counts");
        assertThat(counts.path("attempts").asInt()).isEqualTo(4);
        assertThat(counts.path("failedAttempts").asInt()).isEqualTo(1);
        assertThat(counts.path("reviewRounds").asInt()).isEqualTo(3);
        assertThat(counts.path("questions").asInt()).isEqualTo(1);
        assertThat(counts.path("handTasks").asInt()).isZero();
        List<String> tasks = new ArrayList<>();
        m.path("tasks").forEach(t -> tasks.add(t.path("id").asText()));
        assertThat(tasks).contains("P1-T2", "P2-T1");
        ok("report");
        assertThat(out).contains(PLAN_BRANCH).contains(P1).contains(P2).contains("#103");
        ok("check", "state");
        assertThat(out).contains("passed");

        // ---- the briefs, and the agents that ran ----
        assertBriefsComplete(9);
        assertThat(h.copilot().sessions().stream().map(x -> x.spec().agent()).distinct().toList())
                .contains("aisdlc:griller", "aisdlc:planner", "aisdlc:builder", "aisdlc:reviewer");
    }

    // ---- quick mode ----

    @Test
    void quickModeWithAnApiChangeThroughTheScreens(CapturedOutput output) throws Exception {
        start(Map.of("name", F, "mode", "quick", "description", "Return the order identifier as orderId.",
                "apiChange", "yes"));
        assertThat(env.state().skipped).extracting(k -> k.stage).containsExactlyInAnyOrder(1, 3, 4, 7);
        // a quick change starts at the first stage it does not skip
        assertThat(timeline().html()).contains("Return the order identifier as orderId.", ">Quick change<", "Stage 2 of 12");
        assertThat(run().answerKind()).isEqualTo(Answer.DONE);
        assertThat(next().answerKind()).isEqualTo(Answer.HUMAN);
        assertThat(env.state().stage).isEqualTo(2);
        humanButton("human-pin", Map.of("path", env.resource("orders-api.yaml").toString()), "pinned");
        assertThat(run().answerKind()).isEqualTo(Answer.DONE);
        RunView v = next();
        assertThat(env.state().stage).isEqualTo(5);
        assertThat(v.answer().ask.type).isEqualTo(Answer.ASK_PATCH);
        assertThat(decide("accept", "D-001").answerKind()).isEqualTo(Answer.DONE);
        String griller = h.copilot().sessions().get(0).prompts().get(0);
        assertThat(TextFiles.read(env.root.resolve(aisdlc.engine.HandOff.briefOf(griller))))
                .contains("Return the order identifier as orderId.");
        assertThat(next().answerKind()).isEqualTo(Answer.DONE); // stage 6, the planner
        quickFromStage6(true, 201);
        String prText = TextFiles.read(env.root.resolve(".aisdlc/local/pr-order-status-plan.md"));
        assertThat(prText).contains("order-status/D-001").contains("The order identifier is orderId");
        assertThat(message(commitWithSubject(PLAN_BRANCH, "P1-T1: contract-test setup (generated)")))
                .isEqualTo("P1-T1: contract-test setup (generated)");
        assertThat(message(commitWithSubject(PLAN_BRANCH, "P1-T2: Make the change"))).isEqualTo(
                "P1-T2: Make the change\n\n" + trailers("aisdlc:builder", StoryAgents.MODEL, "P1-T2"));
        noSecret(output);
    }

    @Test
    void quickModeWithoutAnApiChangeThroughTheScreens(CapturedOutput output) throws Exception {
        start(Map.of("name", F, "mode", "quick", "description", "Log the order lookups.", "apiChange", "no"));
        assertThat(env.state().skipped).extracting(k -> k.stage).containsExactlyInAnyOrder(1, 2, 3, 4, 5, 7);
        assertThat(run().answerKind()).isEqualTo(Answer.DONE);
        assertThat(next().answerKind()).isEqualTo(Answer.DONE); // stage 6, the planner
        assertThat(env.state().stage).isEqualTo(6);
        quickFromStage6(false, 301);
        assertThat(message(commitWithSubject(PLAN_BRANCH, "P1-T1: Make the change"))).isEqualTo(
                "P1-T1: Make the change\n\n" + trailers("aisdlc:builder", StoryAgents.MODEL, "P1-T1"));
        assertThat(env.root.resolve("docs/aisdlc/contract/deviations.yaml")).doesNotExist();
        noSecret(output);
    }

    /** Quick mode after the planner's run at stage 6: one phase on the plan branch, one PR into main (1b's checks). */
    private void quickFromStage6(boolean contract, int prNumber) throws Exception {
        assertThat(TextFiles.read(env.featureDir().resolve("plan.md"))).contains("### P1: The quick change");
        String plannerBrief = h.copilot().sessions().stream().filter(x -> "aisdlc:planner".equals(x.spec().agent()))
                .findFirst().orElseThrow().prompts().get(0);
        assertThat(TextFiles.read(env.root.resolve(aisdlc.engine.HandOff.briefOf(plannerBrief)))).contains("(mode: quick)");
        RunView v = next(); // stage 8: 7 is skipped in quick mode; the builder's test run approved once
        assertThat(v.answerKind()).as(v.reason()).isEqualTo(Answer.DONE);
        assertThat(env.state().stage).isEqualTo(8);
        assertThat(env.git.currentBranch()).as("one branch in quick mode (DD-24)").isEqualTo(PLAN_BRANCH);
        assertThat(approvals).containsExactly("once");
        assertThat(next().answerKind()).isEqualTo(Answer.DONE); // stage 9, the reviewer
        v = next(); // stage 10
        assertThat(v.answer().human.action).isEqualTo("open-pr");
        assertThat(v.answer().human.pr.branch).isEqualTo(PLAN_BRANCH);
        assertThat(v.answer().human.pr.target).isEqualTo("main");
        assertThat(v.answer().human.pr.title).isEqualTo("P1: The quick change (order-status)");
        recordPr(PLAN_BRANCH, prNumber, "/stages/10?phase=P1");
        assertThat(run().answerKind()).isEqualTo(Answer.DONE);
        assertThat(next().answerKind()).isEqualTo(Answer.DONE); // stage 11
        stageTwelveThenComplete(); // stage 12, the retro (no signal, no model call), then complete

        FeatureState s = env.state();
        assertThat(s.stage).isEqualTo(13);
        assertThat(env.git.branchExists(P1)).as("quick mode makes no phase branch").isFalse();
        assertThat(s.prs).singleElement().satisfies(p -> {
            assertThat(p.kind).isEqualTo("phase");
            assertThat(p.branch).isEqualTo(PLAN_BRANCH);
            assertThat(p.target).isEqualTo("main");
            assertThat(p.number).isEqualTo(prNumber);
        });
        assertThat(remoteTip(PLAN_BRANCH)).isEqualTo(tip(PLAN_BRANCH));
        String report = env.git.run("show", PLAN_BRANCH + ":docs/aisdlc/order-status/reports/plan.md").out();
        assertThat(report).contains("Make the change").contains("quick");
        String prText = TextFiles.read(env.root.resolve(".aisdlc/local/pr-order-status-plan.md"));
        assertThat(prText).contains("Quick change: ").contains("AI-Assisted: yes").doesNotContain("{{");
        assertThat(PlanDoc.read(env.featureDir().resolve("plan.md")).tasks()).allSatisfy(t -> assertThat(t.ticked()).isTrue());
        ok("report", "--measures", "--json");
        JsonNode m = Json.parse(out);
        assertThat(m.path("mode").asText()).isEqualTo("quick");
        assertThat(m.path("prs").size()).isEqualTo(1);
        List<Integer> skipped = new ArrayList<>();
        m.path("skippedStages").forEach(k -> skipped.add(k.path("stage").asInt()));
        assertThat(skipped).containsAll(List.of(1, 3, 4, 7));
        assertBriefsComplete(3);
        assertThat(broker.pending(repo, F)).isEmpty();
        assertThat(waiting.count()).isZero();
    }

    // ---- the screens, as a person clicks them ----

    /** The launch: the one-time token gives the cookie (8.3), which every later request carries. */
    private void signIn() throws Exception {
        launchToken = launchTokens.newStartToken();
        MockHttpServletResponse res = mvc.perform(get("/launch").param("t", launchToken)
                .header("Host", "127.0.0.1:" + port.get())).andReturn().getResponse();
        assertThat(res.getStatus()).isEqualTo(303);
        String setCookie = res.getHeader("Set-Cookie");
        assertThat(setCookie).startsWith(SessionCookies.NAME + "=");
        cookie = setCookie.substring(SessionCookies.NAME.length() + 1, setCookie.indexOf(';'));
        web = new Browser(mvc, port.get(), cookie, PAGES::keep);
    }

    /** <b>Start</b> on the features list with the form's fields; then the run's streams are opened, as the pages do. */
    private void start(Map<String, String> fields) throws Exception {
        Page list = web.get("/");
        assertThat(list.html()).contains(Browser.escape(env.root.toString()));
        Form form = list.formTo("/r/" + repo + "/features", Map.of());
        assertThat(web.submitAndFollow(form, fields)).startsWith("/r/" + repo + "/f/").endsWith("/?result=created");
        assertThat(env.state().mode).isEqualTo(fields.get("mode"));
        liveStream = web.stream(base + "/live/stream");
        notifications = web.stream("/notifications/stream");
    }

    private Page timeline() throws Exception {
        return web.get(base + "/");
    }

    /** The feature's row on the features list. */
    private static String featureRow(Page list) {
        String html = list.html();
        int at = html.indexOf("data-feature=\"" + F + "\"");
        assertThat(at).as("the row of " + F).isPositive();
        return html.substring(at, html.indexOf("</tr>", at));
    }

    /** Posts the timeline's form with this class; expects the timeline with {@code result}; waits until the run settles. */
    private RunView click(String cssClass, Map<String, String> typed, String result) throws Exception {
        String to = web.submitAndFollow(timeline().formWithClass(cssClass), typed);
        assertThat(to).isEqualTo(base + "/?result=" + result);
        return settle();
    }

    /** <b>Run</b> (or <b>Continue</b>). */
    private RunView run() throws Exception {
        return click("main-run", Map.of(), "started");
    }

    /** <b>Next</b>, confirmed: the exit checks, the move, and the next stage's run (O-87). */
    private RunView next() throws Exception {
        return click("main-next", Map.of("confirm", "yes"), "advanced");
    }

    /** A human button of the timeline (6.7), confirmed. */
    private void humanButton(String cssClass, Map<String, String> typed, String result) throws Exception {
        Map<String, String> fields = new java.util.HashMap<>(typed);
        fields.put("confirm", "yes");
        assertThat(web.submitAndFollow(timeline().formWithClass(cssClass), fields)).isEqualTo(base + "/?result=" + result);
    }

    /**
     * Waits until the run settles. Each permission request that reaches the screen on the way is approved:
     * <b>Allow once</b> on the stage's page, or <b>Allow for this run</b> on the live panel while {@link #approveForTheRun} is set.
     */
    private RunView settle() throws Exception {
        while (true) {
            RunView v = runner.await(F, x -> x.settled()
                    || x.status() == RunView.Status.WAITING_FOR_APPROVAL && !broker.pending(repo, F).isEmpty(),
                    WebFixture.WAIT);
            if (v.settled()) {
                assertThat(v.status()).as("%s; fake engine problems: %s", v, h.copilot().problems())
                        .isIn(RunView.Status.IDLE, RunView.Status.WAITING_FOR_DEVELOPER);
                return v;
            }
            // once from the current stage's "Your turn"; for the run from the live panel: each comes back to its page
            Page stage = timeline();
            assertThat(stage.html()).contains("data-status=\"WAITING_FOR_APPROVAL\"", "agent is waiting", Story.TEST_COMMAND);
            Page live = web.get(base + "/live");
            assertThat(live.html()).contains(Story.TEST_COMMAND, "Allow once", "Allow for this run");
            String how = approveForTheRun ? "run" : "once";
            Form f = approveForTheRun ? live.formWithClass("approve-run") : stage.formWithClass("approve-once");
            assertThat(web.submitAndFollow(f, Map.of())).isEqualTo(base
                    + (approveForTheRun ? "/live?result=allowed-for-run" : "/?result=allowed"));
            approvals.add(how);
        }
    }

    /** Answers the question on stage 4's page; the run carries on. */
    private RunView answer(String questionId, String text) throws Exception {
        Page qa = web.get(base + "/stages/4");
        assertThat(qa.html()).contains(questionId, Browser.escape(StoryAgents.QUESTION));
        Form form = qa.form("the answer of " + questionId, f -> f.action().endsWith("/questions/" + questionId + "/answer"));
        assertThat(web.submitAndFollow(form, Map.of("text", text))).isEqualTo(base + "/stages/4?result=answered");
        return settle();
    }

    /** Takes {@code choice} in the timeline's decision panel; its prompt or detail names {@code shown}. */
    private RunView decide(String choice, String shown) throws Exception {
        Page t = timeline();
        assertThat(t.html()).contains("id=\"decision\"", shown);
        Form form = t.form("the decision " + choice, f -> f.action().startsWith(base + "/decisions/")
                && choice.equals(f.hidden().get("choice")));
        assertThat(web.submitAndFollow(form, Map.of())).isEqualTo(base + "/?result=decided");
        return settle();
    }

    /** Records the PR number of {@code branch} on its stage's page, confirmed; the Pull requests tab shows it too. */
    private void recordPr(String branch, int number, String stage) throws Exception {
        Page page = web.get(base + stage);
        assertThat(page.html()).contains(Browser.escape(branch), "Copy the description");
        Form form = page.formTo("/pr/record", Map.of("branch", branch));
        String to = base + stage + (stage.contains("?") ? "&" : "?") + "result=recorded";
        assertThat(web.submitAndFollow(form, Map.of("number", String.valueOf(number), "confirm", "yes"))).isEqualTo(to);
        assertThat(web.get(to).html()).contains("The pull request&#39;s number is recorded.",
                "You opened pull request " + number + " and recorded its number");
        assertThat(web.get(base + "/pr").html()).contains(">#" + number + "<");
    }

    // ---- secrets (section 1) ----

    /** The step token the runner holds now, which the fake agent says in a message (white box, as the runner's test). */
    private String sayToken() {
        try {
            Method m = StageRunner.class.getDeclaredMethod("heldTokenForTest", String.class);
            m.setAccessible(true);
            String token = (String) m.invoke(runner, F);
            assertThat(token).hasSize(32);
            tokens.add(token);
            return token;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** No step token, launch token or cookie value in any log line, SSE event, page, view or file of the run. */
    private void noSecret(CapturedOutput output) throws IOException {
        String streams = liveStream.getContentAsString(StandardCharsets.UTF_8)
                + notifications.getContentAsString(StandardCharsets.UTF_8);
        assertThat(streams).contains("event:answer", "event:item", "event:permission", "my token is ***");
        assertThat(logs.text()).contains(F + ": AGENT_RUNNING");
        String pages = web.everythingSeen();
        String console = output.getAll();
        List<String> secrets = new ArrayList<>(tokens);
        assertThat(secrets).isNotEmpty();
        secrets.add(launchToken);
        secrets.add(cookie);
        StringBuilder files = new StringBuilder();
        try (Stream<Path> all = Files.walk(env.root)) {
            for (Path f : all.filter(Files::isRegularFile)
                    .filter(p -> !p.toString().contains(".git" + java.io.File.separator)).toList()) {
                files.append(f).append('\n').append(Files.readString(f, StandardCharsets.ISO_8859_1)).append('\n');
            }
        }
        for (String secret : secrets) {
            assertThat(streams).as("SSE events").doesNotContain(secret);
            assertThat(logs.text()).as("the runner's log").doesNotContain(secret);
            assertThat(console).as("the console log").doesNotContain(secret);
            assertThat(pages).as("pages and redirects").doesNotContain(secret);
            assertThat(runner.view(F).json()).doesNotContain(secret);
            assertThat(files.toString()).as("the repo's files").doesNotContain(secret);
        }
    }

    // ---- helpers ----

    /** {@code install.json} naming the harness's stable jar and platform home (O-75: Start installs guards that run it). */
    private void install() {
        InstallInfo info = new InstallInfo();
        info.version = "1.0.0";
        info.jar = env.jar.toString();
        info.platformHome = env.platformHome.toString();
        info.write(fixture.home.installJson());
    }

    private void ok(String... args) {
        List<String> all = new ArrayList<>(List.of(args));
        all.add("--repo");
        all.add(env.root.toString());
        StringWriter o = new StringWriter();
        StringWriter e = new StringWriter();
        CommandLine cl = new CommandLine(new Root());
        cl.setOut(new PrintWriter(o));
        cl.setErr(new PrintWriter(e));
        int code = cl.execute(all.toArray(new String[0]));
        out = o.toString();
        assertThat(code).as(String.join(" ", args) + ": " + out + e).isZero();
    }

    private void assertBriefsComplete(int atLeast) throws IOException {
        try (Stream<Path> s = Files.list(env.root.resolve(".aisdlc/local/briefs"))) {
            List<Path> briefs = s.toList();
            assertThat(briefs).hasSizeGreaterThanOrEqualTo(atLeast);
            for (Path p : briefs) {
                assertThat(TextFiles.read(p)).as(p.toString()).doesNotContain("{{");
            }
        }
    }

    private String message(String rev) {
        return env.git.run("log", "-1", "--format=%B", rev).out().strip();
    }

    private String commitWithSubject(String branch, String subject) {
        for (String line : env.git.run("log", "--format=%H %s", branch).out().split("\n")) {
            int sp = line.indexOf(' ');
            if (sp > 0 && line.substring(sp + 1).equals(subject)) {
                return line.substring(0, sp);
            }
        }
        throw new AssertionError("no commit '" + subject + "' on " + branch);
    }

    private String remoteTip(String branch) {
        Git.Result r = new Git(h.origin).exec("rev-parse", "--verify", "-q", "refs/heads/" + branch);
        return r.exitCode() == 0 ? r.out().trim() : null;
    }

    private String tip(String branch) {
        return env.git.run("rev-parse", branch).out().trim();
    }

    /** The trailers of an agent's commit in a UI session: the reported model (O-86). */
    private static String trailers(String agent, String model, String task) {
        return "AI-Assisted: yes\nAI-Tool: GitHub Copilot\nAI-Agent: " + agent + "\nAI-Model-Reported: " + model
                + "\nAI-Task: " + task + "\nAI-Framework: aisdlc dev";
    }
}
