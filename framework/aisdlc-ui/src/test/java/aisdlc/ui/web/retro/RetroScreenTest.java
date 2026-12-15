package aisdlc.ui.web.retro;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import aisdlc.ui.PageCollector;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.engine.OpenStepView;
import aisdlc.engine.RetroService;
import aisdlc.engine.ReviewFindings;
import aisdlc.engine.StepEngine;
import aisdlc.engine.TestEnv;
import aisdlc.runner.RunView;
import aisdlc.runner.StageRunner;
import aisdlc.ui.UiApplication;
import aisdlc.ui.UiEngines;
import aisdlc.ui.UiRunners;
import aisdlc.ui.web.questions.ScreenEnv;
import aisdlc.ui.web.stages.Times;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The Retro screen (slice 2, 10.5; DD-32), as a {@code @WebMvcTest} slice over a temp repo with a mocked runner, so no
 * agent runs and no model is called. The evidence as signals (new ones marked) and context; the suggestions with their
 * source, owner, kind, evidence and confidence, those from model memory last and marked, each proposed text in a
 * {@code <pre>} with a copy button; the runs; a plain line before any retro. <b>Run again</b>: its confirmation; nothing
 * new is {@code done} with no step issued; a new signal issues the retro's agent step and hands it to the runner
 * ({@code resume}); stage 12 is the runner's {@code start}; the refusals (a step runs, a step is open, before stage 12, a
 * dirty tree) are 422 with the message.
 */
@WebMvcTest(controllers = RetroController.class)
@ContextConfiguration(classes = UiApplication.class)
@Import(ScreenEnv.class)
class RetroScreenTest {

    /** The preview, and the markup contract of the Retro screen (UI redesign, step 0). */
    @RegisterExtension
    static final PageCollector PAGES = new PageCollector("retro");

    private static final String F = TestEnv.FEATURE;
    private static final String HOSTILE = "</script><script>alert(1)</script><img src=x onerror=alert(1)>";
    private static final String WAIVER_NEW = "waiver:resilience.timeouts:feature:all";
    private static final String WAIVER_SEEN = "waiver:security.endpoint-auth:P1-T2:M6";

    @Autowired
    MockMvc mvc;
    @Autowired
    ScreenEnv.Holder h;
    @Autowired
    UiEngines engines;
    @MockitoBean
    UiRunners runners;

    StageRunner runner;
    Path stray;

    @BeforeEach
    void setUp() throws Exception {
        h.fresh();
        Files.deleteIfExists(h.env.engine.paths().retroJson(F));
        Files.deleteIfExists(h.env.engine.paths().retroReport(F));
        Files.deleteIfExists(h.env.engine.paths().reviewFindingsJson(F, 1));
        h.env.engine.store().update(F, s -> {
            s.mode = FeatureState.MODE_FULL;
            s.stage = 13;
            s.retro = null;
            s.knowledge = null;
            s.history.removeIf(e -> "step.issued".equals(e.event));
        });
        runner = mock(StageRunner.class);
        when(runners.forRepo(any())).thenReturn(runner);
        when(runners.forRepoId(anyString())).thenReturn(runner);
        when(runner.view(F)).thenReturn(view(RunView.Status.IDLE));
        // the step engine Run again calls: over the repo's own engine (the mocked runner has no registry)
        engines.perRepo(h.env.root, StepEngine.class, e -> new StepEngine(h.env.engine));
        stray = null;
    }

    @AfterEach
    void tearDown() throws IOException {
        if (stray != null) {
            Files.deleteIfExists(stray);
        }
        if (h.env.state().openStep != null) {
            new StepEngine(h.env.engine).abandon(F, false); // the guards the retro put back go again
        }
    }

    private static RunView view(RunView.Status status) {
        return new RunView(F, status, null, null, null, null, Instant.now(), null);
    }

    private String base() {
        return h.base() + "/retro";
    }

    /** Stage 12's page, which shows the retro. */
    private String stage() {
        return h.base() + "/stages/12";
    }

    private String page(String path) throws Exception {
        MvcResult r = mvc.perform(get(path)).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        return PAGES.keep(path, r.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private MvcResult runAgain(boolean confirmed) throws Exception {
        return mvc.perform(confirmed ? post(base() + "/run").param("confirm", "yes") : post(base() + "/run")).andReturn();
    }

    private static String body(MvcResult r) throws Exception {
        return r.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private void waiver(String id, String task, String rule, String reason) {
        h.env.engine.store().update(F, s -> {
            FeatureState.Waiver w = new FeatureState.Waiver();
            w.id = id;
            w.task = task;
            w.rule = rule;
            w.reason = reason;
            w.at = "2026-12-15T10:00:00Z";
            s.knowledgeOrNew().waivers.add(w);
        });
    }

    private boolean anyStepIssued() {
        return h.env.state().history.stream().anyMatch(e -> "step.issued".equals(e.event));
    }

    private static String between(String s, String from, String to) {
        int a = s.indexOf(from);
        assertThat(a).as("'" + from + "' in the page").isGreaterThanOrEqualTo(0);
        int b = s.indexOf(to, a + from.length());
        return s.substring(a, b < 0 ? s.length() : b);
    }

    // ---- no retro yet ----

    @Test
    void beforeAnyRetroAPlainLineSaysSoAndBeforeStage12ThereIsNoRunAgain() throws Exception {
        h.env.setStage(4);
        String html = page(stage());
        assertThat(html).contains("No retro has run yet for this feature.", "id=\"not-yet\"", "The retro comes at stage 12",
                "id=\"no-signals\"", "id=\"no-context\"", "id=\"no-runs\"", "id=\"no-suggestions\"")
                .doesNotContain("class=\"retro-run\"");

        // mode understand has no stage 12: its last stage shows the retro once the feature is complete (O-115)
        h.env.engine.store().update(F, s -> {
            s.mode = FeatureState.MODE_UNDERSTAND;
            s.stage = 5;
        });
        assertThat(page(h.base() + "/stages/5")).doesNotContain("class=\"retro-run\"");
        h.env.engine.store().update(F, s -> s.stage = 6);
        assertThat(page(h.base() + "/stages/5")).contains("class=\"retro-run\"");
        mvc.perform(get(stage())).andExpect(status().isNotFound());

        // complete, with no retro run: the plain line, and Run again
        h.env.engine.store().update(F, s -> {
            s.mode = FeatureState.MODE_FULL;
            s.stage = 13;
        });
        html = page(stage());
        assertThat(html).contains("No retro has run yet for this feature.", "data-complete=\"yes\"", "class=\"retro-run\"",
                "action=\"" + base() + "/run\"", "data-confirm=", "name=\"confirm\" value=\"\"")
                .doesNotContain("id=\"not-yet\"");
    }

    // ---- the evidence, the suggestions, the runs ----

    @Test
    void theEvidenceTheSuggestionsWithMemoryOnesLastAndTheRunsAreShown() throws Exception {
        waiver("security.endpoint-auth", "P1-T2", "M6", "the gateway keeps the session");
        waiver("resilience.timeouts", null, null, "no back-end call " + HOSTILE);
        ReviewFindings f = new ReviewFindings("P1");
        f.findings.add(finding("RF-002", "Name the constant"));
        f.findings.add(finding("RF-003", "Name  the constant"));
        f.write(h.env.engine.paths(), F);
        h.env.engine.store().update(F, s -> {
            FeatureState.Retro r = s.retroOrNew();
            r.seen.add(WAIVER_SEEN);
            r.report = ".aisdlc/local/retro/order-status.md";
            r.json = ".aisdlc/local/retro/order-status.json";
            r.runs.add(run("S-R1", "2026-12-15T10:00:00Z", "2026-12-15T10:05:00Z", 1, 1, 3));
            r.runs.add(run("S-R2", "2026-12-15T11:00:00Z", null, 2, 1, null));
        });
        RetroService.ReportFile report = new RetroService.ReportFile();
        report.feature = F;
        report.updatedAt = "2026-12-15T10:04:00Z";
        report.suggestions.add(suggestion("RS-1", "integration.carrier-gateway", "team", "tech-lead", "better-option",
                List.of(WAIVER_SEEN), "Use the client's builder API.", "low", true));
        report.suggestions.add(suggestion("RS-2", "new:messaging.kafka-retry", null, null, "skill-missing",
                List.of(WAIVER_SEEN), "A skill for Kafka retries.", "medium", false));
        report.suggestions.add(suggestion("RS-3", "security.endpoint-auth", "platform-shared", null, "rule-unclear",
                List.of(WAIVER_SEEN, "repeat:name the constant"), "M6. " + HOSTILE, "high", false));
        Files.createDirectories(h.env.engine.paths().retroJson(F).getParent());
        Files.writeString(h.env.engine.paths().retroJson(F), Json.pretty(report));

        String html = page(stage());
        assertThat(html).doesNotContain("No retro has run yet").doesNotContain(HOSTILE)
                .contains("&lt;/script&gt;&lt;script&gt;alert(1)&lt;/script&gt;");

        // the signals: the seen one, then the new one, marked
        String seen = between(html, "data-key=\"" + WAIVER_SEEN + "\"", "</li>");
        assertThat(seen).contains(">Seen by a run<", ", about security.endpoint-auth",
                "The developer waived security.endpoint-auth, rule M6 for task P1-T2. Reason: the gateway keeps the session.")
                .doesNotContain(">New<");
        String fresh = between(html, "data-key=\"" + WAIVER_NEW + "\"", "</li>");
        assertThat(fresh).contains(">New<", "the whole skill for the whole feature");
        assertThat(html).contains("Also given to the agent as background: 1");
        // the context: the repeated finding with no rule
        assertThat(between(html, "<ul class=\"context\"", "</ul>")).contains("data-key=\"repeat:name the constant\"",
                "2 review findings cite no rule");

        // the suggestions: RS-2 and RS-3, then RS-1 from model memory, marked
        String suggestions = between(html, "id=\"suggestions\"", "id=\"runs\"");
        int rs2 = suggestions.indexOf("data-suggestion=\"RS-2\"");
        int rs3 = suggestions.indexOf("data-suggestion=\"RS-3\"");
        int rs1 = suggestions.indexOf("data-suggestion=\"RS-1\"");
        assertThat(rs2).isPositive().isLessThan(rs3);
        assertThat(rs3).isLessThan(rs1);
        assertThat(suggestions.split("From model memory, check it", -1)).as("one mark").hasSize(2);
        assertThat(suggestions.substring(rs1)).contains("From model memory, check it", "integration.carrier-gateway",
                "Owner: tech-lead (team)", ">Better option<", ">Low<", "Use the client&#39;s builder API.");
        assertThat(between(suggestions, "data-suggestion=\"RS-2\"", "</article>")).contains("new:messaging.kafka-retry",
                "a new skill: the team kit&#39;s owner decides where it goes", ">Skill missing<", ">Medium<");
        assertThat(between(suggestions, "data-suggestion=\"RS-3\"", "</article>")).contains("Owner: not named (platform-shared)",
                ">" + WAIVER_SEEN + "<", "repeat:name the constant", ">High<");
        // each proposed text in a <pre>, selectable without JavaScript, with a copy button for app.js
        assertThat(suggestions).contains("<pre class=\"mono block proposed\" id=\"proposed-1\">A skill for Kafka retries.</pre>",
                "<button type=\"button\" class=\"copy\" data-copy=\"#proposed-1\">Copy the proposed text</button>",
                "id=\"proposed-2\"", "data-copy=\"#proposed-3\"");
        assertThat(suggestions).contains("3 suggestions", "those from model memory are last",
                "Kept on this machine, not committed: .aisdlc/local/retro/order-status.md");

        // the runs
        String runs = between(html, "id=\"runs\"", "</table>");
        assertThat(between(runs, "data-step=\"S-R1\"", "</tr>")).contains(Times.local().at("2026-12-15T10:05:00Z"), ">3<");
        assertThat(between(runs, "data-step=\"S-R2\"", "</tr>")).contains("not reported yet", "none recorded");
    }

    // ---- Run again ----

    @Test
    void runAgainAsksFirstWithoutConfirm() throws Exception {
        waiver("resilience.timeouts", null, null, "a false name match");
        MvcResult r = runAgain(false);
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        assertThat(body(r)).contains("Please confirm", "Run the retro again?", "calls a model only when they hold a reason",
                "action=\"" + base() + "/run\"", "name=\"confirm\" value=\"yes\"", "href=\"" + stage() + "\"");
        assertThat(anyStepIssued()).isFalse();
        verify(runner, never()).resume(anyString());
        verify(runner, never()).start(anyString(), anyBoolean());
    }

    @Test
    void runAgainWithNothingNewIsDoneAndCallsNoModel() throws Exception {
        // no signal at all
        MvcResult r = runAgain(true);
        assertThat(r.getResponse().getStatus()).isEqualTo(303);
        assertThat(r.getResponse().getHeader("Location")).isEqualTo(stage() + "?result=nothing-new");
        // a signal a reported run saw
        waiver("security.endpoint-auth", "P1-T2", "M6", "the gateway keeps the session");
        h.env.engine.store().update(F, s -> s.retroOrNew().seen.add(WAIVER_SEEN));
        r = runAgain(true);
        assertThat(r.getResponse().getHeader("Location")).isEqualTo(stage() + "?result=nothing-new");

        assertThat(anyStepIssued()).as("no agent step, so no model").isFalse();
        assertThat(h.env.state().openStep).isNull();
        assertThat(h.env.state().retro.runs).isEmpty();
        verify(runner, never()).resume(anyString());
        verify(runner, never()).start(anyString(), anyBoolean());
        assertThat(page(stage() + "?result=nothing-new")).contains("id=\"result\"",
                "Nothing new to review: no model was called.");
    }

    @Test
    void runAgainWithANewSignalHandsTheRetroStepToTheRunner() throws Exception {
        waiver("resilience.timeouts", null, null, "a false name match");
        MvcResult r = runAgain(true);
        assertThat(r.getResponse().getStatus()).as(body(r)).isEqualTo(303);
        assertThat(r.getResponse().getHeader("Location")).isEqualTo(stage() + "?result=agent-running");
        verify(runner).resume(F); // the runner takes the open UI step and runs the agent (the mock runs nothing)
        verify(runner, never()).start(anyString(), anyBoolean());
        FeatureState s = h.env.state();
        assertThat(s.openStep).isNotNull();
        assertThat(s.openStep.frontEnd).isEqualTo(StepEngine.FRONT_UI);
        assertThat(OpenStepView.of(s.openStep).answer().agent.name).isEqualTo("aisdlc:retro");
        assertThat(s.retro.runs).singleElement().satisfies(x -> {
            assertThat(x.newSignals).isEqualTo(1);
            assertThat(x.reportedAt).isNull();
        });
        assertThat(page(stage() + "?result=agent-running")).contains("the retro agent runs",
                "data-step=\"" + s.openStep.id + "\"", "not reported yet");

        // while that step is open, Run again is refused and points at the timeline
        r = runAgain(true);
        assertThat(r.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(r)).contains("id=\"refusal\"", "is open on the ui front end",
                "finish it or give it up on the current stage&#39;s page first");
        verify(runner).resume(F);
    }

    @Test
    void runAgainAtStage12IsTheStagesOwnStepAsRunOnTheTimeline() throws Exception {
        h.env.setStage(12);
        String html = page(stage());
        assertThat(html).contains("class=\"retro-run\"", "data-stage=\"12\"", "Last step: complete the feature");
        MvcResult r = runAgain(true);
        assertThat(r.getResponse().getStatus()).isEqualTo(303);
        assertThat(r.getResponse().getHeader("Location")).isEqualTo(stage() + "?result=stage-started");
        verify(runner).start(F, false);
        verify(runner, never()).resume(anyString());
        assertThat(anyStepIssued()).isFalse();
    }

    @Test
    void runAgainIsRefusedWhileAStepRuns() throws Exception {
        waiver("resilience.timeouts", null, null, "a false name match");
        when(runner.view(F)).thenReturn(view(RunView.Status.AGENT_RUNNING));
        MvcResult r = runAgain(true);
        assertThat(r.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(r)).contains("id=\"refusal\"", "is running; wait for it to settle, or stop it", "id=\"moving\"");
        assertThat(anyStepIssued()).isFalse();
        verify(runner, never()).resume(anyString());
        verify(runner, never()).start(anyString(), anyBoolean());
        assertThat(page(stage())).contains("id=\"moving\"", "A step is running.");
    }

    @Test
    void runAgainBeforeStage12IsRefusedWithTheJarsReason() throws Exception {
        waiver("resilience.timeouts", null, null, "a false name match");
        h.env.setStage(11);
        MvcResult r = runAgain(true);
        assertThat(r.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(r)).contains("the retro comes at stage 12, after finish");
        assertThat(anyStepIssued()).isFalse();
        verify(runner, never()).start(anyString(), anyBoolean());
    }

    @Test
    void aDirtyTreeStopsTheRetroBeforeItsAgentAndSaysWhatToDo() throws Exception {
        waiver("resilience.timeouts", null, null, "a false name match");
        stray = h.env.root.resolve("stray-" + System.nanoTime() + ".txt");
        Files.writeString(stray, "not committed");
        MvcResult r = runAgain(true);
        assertThat(r.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(r)).contains("the retro did not start: The working tree has changes outside",
                "Commit or stash them first.", "Command: git stash push --include-untracked");
        assertThat(h.env.state().openStep).isNull();
        verify(runner, never()).resume(anyString());
    }

    // ---- the templates (section 1) ----

    @Test
    void theTemplatesEscapeEverythingAndHoldNoScriptOrStyle() throws IOException {
        for (String name : List.of("templates/retro/work.html", "templates/stage/confirm.html")) {
            String text;
            try (InputStream in = getClass().getClassLoader().getResourceAsStream(name)) {
                assertThat(in).as(name).isNotNull();
                text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            assertThat(text).as(name).doesNotContain("th:utext").doesNotContain("<script").doesNotContain("style=");
            assertThat(Pattern.compile("\\son[a-z]+=").matcher(text).find()).as(name).isFalse();
            // every form posts with the confirm field, so it works without JavaScript
            int forms = text.split("<form", -1).length - 1;
            int confirms = text.split("name=\"confirm\"", -1).length - 1;
            assertThat(confirms).as(name).isGreaterThanOrEqualTo(forms);
        }
    }

    // ---- fixtures ----

    private static ReviewFindings.Finding finding(String id, String title) {
        ReviewFindings.Finding x = new ReviewFindings.Finding();
        x.id = id;
        x.round = 1;
        x.severity = ReviewFindings.NON_BLOCKING;
        x.status = ReviewFindings.OPEN;
        x.task = "P1-T2";
        x.title = title;
        return x;
    }

    private static FeatureState.RetroRun run(String step, String issued, String reported, int signals, int fresh,
                                             Integer suggestions) {
        FeatureState.RetroRun r = new FeatureState.RetroRun();
        r.step = step;
        r.issuedAt = issued;
        r.reportedAt = reported;
        r.signals = signals;
        r.newSignals = fresh;
        r.suggestions = suggestions;
        return r;
    }

    private static RetroService.Suggestion suggestion(String id, String skill, String source, String owner, String kind,
                                                      List<String> evidence, String proposed, String confidence,
                                                      boolean fromMemory) {
        RetroService.Suggestion x = new RetroService.Suggestion();
        x.id = id;
        x.skill = skill;
        x.source = source;
        x.owner = owner;
        x.kind = kind;
        x.evidence = evidence;
        x.proposed = proposed;
        x.confidence = confidence;
        x.fromMemory = fromMemory;
        x.at = "2026-12-15T10:04:00Z";
        return x;
    }
}
