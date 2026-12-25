package aisdlc.ui.web.timeline;

import static aisdlc.ui.TestUi.signedInGet;
import static aisdlc.ui.TestUi.signedInPost;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.questions.Notes;
import aisdlc.engine.Answer;
import aisdlc.engine.BuildFakes;
import aisdlc.engine.DepsSteps;
import aisdlc.engine.FakeDeps;
import aisdlc.engine.GatherInputs;
import aisdlc.engine.IngestStage;
import aisdlc.engine.NeedsCheck;
import aisdlc.engine.StepEngine;
import aisdlc.engine.TestEnv;
import aisdlc.runner.RunView;
import aisdlc.ui.PageCollector;
import aisdlc.ui.TestUi;
import aisdlc.ui.UiApplication;
import aisdlc.ui.UiRunners;
import aisdlc.ui.security.ServerPort;
import aisdlc.ui.security.SessionCookies;
import aisdlc.ui.web.features.WebFixture;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * The timeline (9.4; WP34's proof): the stage rows and their badges from a fixture state; <b>Next</b> with failing
 * checks shows them, and <b>Go on anyway</b> records the override with its reason; a blocking check refuses; each
 * {@code human.action} shows its control; the stop options call {@code HumanActions}; {@code HELD_ELSEWHERE} shows
 * <b>Watch it</b> and <b>Abandon it</b>; the decision panel posts to WP35's endpoint; agent text comes out escaped.
 */
@SpringBootTest(classes = {UiApplication.class, WebFixture.Config.class, TimelineViews.class},
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class TimelineTest {

    static final String F = TestEnv.FEATURE;

    /** The preview, and the markup contract of the timeline and of every page in the layout (UI redesign, step 0). */
    @RegisterExtension
    static final PageCollector PAGES = new PageCollector("timeline", "feature", "any");

    @Autowired
    MockMvc mvc;
    @Autowired
    ServerPort port;
    @Autowired
    SessionCookies cookies;
    @Autowired
    TestUi.Fixture fixture;
    @Autowired
    UiRunners runners;

    @TempDir
    Path tmp;

    private String cookie;
    private TestEnv env;
    private String repo;
    private String base;

    @BeforeEach
    void setUp() throws Exception {
        cookie = cookies.issue();
        WebFixture.install(fixture.home);
        env = new TestEnv(tmp, true);
        env.start("full");
        WebFixture.listRepos(fixture.home, env.root);
        repo = WebFixture.id(env.root);
        base = "/r/" + repo + "/f/" + F;
    }

    @AfterEach
    void tearDown() {
        WebFixture.listRepos(fixture.home);
        TimelineViews.next = null;
    }

    private String page(String path) throws Exception {
        return PAGES.keep(path, mvc.perform(signedInGet(path, port.get(), cookie)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString());
    }

    private MockHttpServletRequestBuilder post(String path) {
        return signedInPost(path, port.get(), cookie);
    }

    private String shown(RunView view) throws Exception {
        TimelineViews.next = view;
        return page(base + "/test-timeline");
    }

    // ---- rows and badges ----

    @Test
    void eachStageOfTheModeHasARowWithItsStatusAndBadges() throws Exception {
        env.engine.store().update(F, s -> {
            s.stage = 8;
            s.phase = 1;
            s.skipped.add(new FeatureState.Skip(1, "no design document", "2026-12-13T10:01:00Z"));
            s.overrides.add(new FeatureState.Override(3, "contract: 2 operations differ", "the API team agreed",
                    "2026-12-13T10:02:00Z"));
            s.contract = new FeatureState.ContractRef();
            s.contract.redUntil = new FeatureState.RedUntil();
            s.contract.redUntil.task = "P1-T2";
            s.fix = new FeatureState.Fix();
            s.fix.phase = "P1";
            s.fix.n = 1;
        });
        String html = page(base + "/");
        assertThat(item(html, 1)).contains("Skipped");
        assertThat(item(html, 3)).contains("aria-label=\"Done\"");
        assertThat(item(html, 8)).contains("aria-label=\"Current stage\"", "8 Build", "Phase 1", "aria-current=\"page\"");
        assertThat(item(html, 11)).contains("aria-label=\"Not started\"");
        assertThat(item(html, 12)).contains("12 Retro");
        assertThat(html).doesNotContain("href=\"" + base + "/stages/13\"").doesNotContain("href=\"" + base + "/stages/0\"");
        // what a stage carries stands on its own page
        assertThat(html).contains("red until P1-T2", "fix open: P1 (fix 1)");
        assertThat(page(base + "/stages/1")).contains("This stage was skipped.", "skipped: no design document");
        assertThat(page(base + "/stages/3")).contains("override: contract: 2 operations differ; reason: the API team agreed "
                + "(2026-12-13T10:02:00Z)");
        // an address without the trailing slash works too
        assertThat(page(base)).contains("id=\"current\"");
    }

    @Test
    void aStageThatIsNotTheCurrentOneOffersNoButtonOfTheRun() throws Exception {
        env.setStage(6);
        String now = page(base + "/");
        assertThat(now).contains("data-stage=\"6\"", "data-complete=\"no\"", "Stage 6 of 12", "id=\"next\"",
                "class=\"main-run\"");
        String before = page(base + "/stages/2");
        assertThat(before).contains("You are looking at a finished stage.", "The workflow is now at stage 6, Plan.",
                "Nothing here can be changed.", "href=\"" + base + "/\"", "Stage 2 of 12").doesNotContain("id=\"current\"")
                .doesNotContain("class=\"main-run\"").doesNotContain("id=\"next\"").doesNotContain("class=\"skip\"");
        assertThat(item(before, 2)).contains("aria-current=\"page\"");
        assertThat(item(before, 6)).doesNotContain("aria-current").contains("aria-label=\"Current stage\"");
        // a stage that still takes something says so instead
        assertThat(page(base + "/stages/1")).contains("You can still add an input or a note.");
        assertThat(page(base + "/stages/4")).contains("You can still record an answer.");
        // one that has not started can be skipped ahead of time
        String later = page(base + "/stages/9");
        assertThat(later).contains("This stage has not started yet.", "class=\"skip-form\"", "name=\"stage\" value=\"9\"");
        // and there is no page for a stage the workflow does not have
        mvc.perform(signedInGet(base + "/stages/0", port.get(), cookie)).andExpect(status().isNotFound());
        mvc.perform(signedInGet(base + "/stages/13", port.get(), cookie)).andExpect(status().isNotFound());
    }

    @Test
    void aFeatureThatWasJustStartedShowsStageOne() throws Exception {
        String html = page(base + "/");
        assertThat(env.state().stage).isZero();
        assertThat(html).contains("Stage 1 of 12", "Gather inputs", "data-stage=\"1\"", "id=\"current\"");
        // a workflow that skips stage 1 (a quick change) starts at the first stage it has
        env.engine.store().update(F, s -> s.skipped.add(new FeatureState.Skip(1, "quick mode", "2026-12-13T10:01:00Z")));
        html = page(base + "/");
        assertThat(html).contains("Stage 2 of 12", "data-stage=\"2\"");
        assertThat(item(html, 2)).contains("aria-label=\"Current stage\"");
        assertThat(item(html, 1)).contains("Skipped");
    }

    @Test
    void eachPhaseHasItsOwnPageOfThePhaseStages() throws Exception {
        env.engine.store().update(F, s -> {
            s.stage = 9;
            s.phase = 2;
            for (int n = 1; n <= 3; n++) {
                FeatureState.Phase p = new FeatureState.Phase();
                p.id = "P" + n;
                p.title = n == 1 ? "Status endpoint" : "History " + n;
                p.branch = "aisdlc/order-status/p" + n;
                s.phases.add(p);
            }
        });
        assertThat(page(base + "/")).contains("Code review, phase 2: History 2", "data-stage=\"9\"", ">Phase 1<", ">Phase 3<");
        // phase 1 is over, on every stage of the phase
        assertThat(page(base + "/stages/10?phase=P1")).contains("Phase pull request, phase 1: Status endpoint",
                "You are looking at a finished stage.", "The workflow is now at stage 9, Code review, phase 2.");
        // phase 3 is still to come, and cannot be skipped from here (the engine skips for the current phase only)
        assertThat(page(base + "/stages/8?phase=P3")).contains("Build, phase 3: History 3", "This stage has not started yet.")
                .doesNotContain("class=\"skip-form\"");
        // anything else shows the current phase
        assertThat(page(base + "/stages/8?phase=%3Cb%3E")).contains("Build, phase 2: History 2").doesNotContain("<b>");
        // from stage 10 the workflow goes on to the next phase, and from the last phase to the report
        env.engine.store().update(F, s -> s.stage = 10);
        assertThat(page(base + "/")).contains("Next: 8 Build, phase 3", "Continue to phase 3");
        env.engine.store().update(F, s -> s.phase = 3);
        assertThat(page(base + "/")).contains("Next: 11 Finish and report", "Continue to stage 11");
    }

    /** Stage 3's work area (mock-up 15): both sides of each difference, as {@code findings.json} holds them. */
    @Test
    void stageThreeShowsEachDifferenceWithBothSides() throws Exception {
        assertThat(page(base + "/stages/3")).contains("It has not run yet.");
        env.ingest();
        env.pin();
        env.checkContract();
        env.setStage(4);
        aisdlc.contract.FindingsFile f = aisdlc.contract.FindingsFile.read(env.engine.paths().findingsJson(F));
        String html = page(base + "/stages/3");
        assertThat(html).contains(">" + f.findings.size() + " differences<", "The design says", "The contract says");
        for (aisdlc.contract.Finding x : f.findings) {
            assertThat(html).as(x.id).contains("id=\"" + x.id + "\"");
        }
    }

    /** Stage 11's work area (mock-up 17), and its export: the same measures as {@code aisdlc report --measures}. */
    @Test
    void stageElevenShowsTheMeasuresAndExportsThem() throws Exception {
        env.setStage(11);
        assertThat(page(base + "/")).contains("Where the time went", "Waiting for people to review and merge",
                "What happened along the way", "Questions asked", "href=\"" + base + "/measures.json\"");
        org.springframework.mock.web.MockHttpServletResponse r = mvc.perform(signedInGet(base + "/measures.json", port.get(),
                cookie)).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(r.getHeader("Content-Disposition")).contains("attachment", "measures-order-status.json");
        assertThat(aisdlc.core.Json.parse(r.getContentAsString()).path("feature").asText()).isEqualTo(F);
    }

    @Test
    void theOldAddressesLeadToTheStagesThatShowTheirWork() throws Exception {
        Map<String, String> to = Map.of("/inputs", "/stages/1", "/questions?track=technical", "/stages/4?track=technical",
                "/review/clarifications", "/stages/5", "/review/plan", "/stages/6", "/progress", "/stages/8",
                "/retro?result=nothing-new", "/stages/12?result=nothing-new",
                "/inputs?result=%3Cscript%3E", "/stages/1");
        for (Map.Entry<String, String> e : to.entrySet()) {
            mvc.perform(signedInGet(base + e.getKey(), port.get(), cookie))
                    .andExpect(status().isFound()).andExpect(header().string("Location", base + e.getValue()));
        }
    }

    @Test
    void aCompleteFeatureHasEveryStageDoneAndShowsItsLastOne() throws Exception {
        env.setStage(aisdlc.engine.Stages.COMPLETE);
        String html = page(base + "/");
        assertThat(html).contains("This feature is complete.", "data-complete=\"yes\"", "Stage 12 of 12")
                .doesNotContain("class=\"main-next\"").doesNotContain("class=\"skip-form\"");
        for (int n = 1; n <= 12; n++) {
            assertThat(item(html, n)).as("stage " + n).contains("aria-label=\"Done\"");
        }
    }

    @Test
    void understandModeHasStagesOneToFiveAndOffersTheFullWorkflowAtItsEnd() throws Exception {
        env.engine.store().update(F, s -> {
            s.mode = FeatureState.MODE_UNDERSTAND;
            s.stage = 6;
        });
        String html = page(base + "/");
        assertThat(html).contains("Stage 5 of 5", "data-complete=\"yes\"").doesNotContain(base + "/stages/6");
        assertThat(html).contains("Continue into the full workflow", "action=\"" + base + "/human/mode-full\"");
        // its retro runs on request once it is complete, and has no stage of its own
        assertThat(html).contains("class=\"retro-run\"");
        assertThat(html).doesNotContain("class=\"main-next\"");
        mvc.perform(post(base + "/human/mode-full").param("confirm", "yes"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", base + "/?result=mode-full"));
        assertThat(env.state().mode).isEqualTo(FeatureState.MODE_FULL);
    }

    // ---- Next (9.4, DD-8, O-87) ----

    @Test
    void nextWithFailingChecksShowsThemAndGoingOnRecordsTheReason() throws Exception {
        env.setStage(1); // no input, and the inputs not said to be complete: the exit checks fail
        String html = PAGES.keep("POST " + base + "/next", mvc.perform(post(base + "/next").param("confirm", "yes"))
                .andExpect(status().is(422)).andReturn().getResponse().getContentAsString());
        assertThat(html).contains("id=\"next-failures\"", "These checks failed", "The feature has no input: ",
                "The developer has not said the inputs are complete", "Go on anyway",
                "name=\"override\" value=\"yes\"", "The checks of stage 1 (Gather inputs) failed.");
        assertThat(env.state().stage).isEqualTo(1);

        // Go on anyway needs a reason
        mvc.perform(post(base + "/next").param("override", "yes").param("reason", " ").param("confirm", "yes"))
                .andExpect(status().is(422));
        mvc.perform(post(base + "/next").param("override", "yes").param("reason", "the design comes later")
                        .param("confirm", "yes"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", base + "/?result=overridden"));
        FeatureState s = env.state();
        assertThat(s.stage).isEqualTo(2);
        assertThat(s.overrides).hasSize(1);
        assertThat(s.overrides.get(0).reason).isEqualTo("the design comes later");
        assertThat(s.overrides.get(0).stage).isEqualTo(1);
        // the next stage's run started at once (O-87): stage 2 asks for the contract pin, a path field and a button
        RunView v = runners.forRepo(env.root).awaitSettled(F, WebFixture.WAIT);
        assertThat(v.answerKind()).isEqualTo(Answer.HUMAN);
        assertThat(page(base + "/?result=overridden")).contains("past the failing checks", "class=\"human-pin\"",
                "name=\"path\"");
    }

    @Test
    void aBlockingCheckRefusesEvenWithAReason() throws Exception {
        env.config("checks:\n  ingest:\n    blocking: true\n");
        env.setStage(1);
        String html = mvc.perform(post(base + "/next").param("override", "yes").param("reason", "go on")
                        .param("confirm", "yes"))
                .andExpect(status().is(422)).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("A check that blocks has failed", "your team made a blocking one",
                "The feature has no input: ", "The developer has not said the inputs are complete");
        assertThat(html).doesNotContain("class=\"override-form\"");
        assertThat(env.state().stage).isEqualTo(1);
        assertThat(env.state().overrides).isEmpty();
    }

    /** The user, 2026-12-15: nothing told a developer who left stage 4 that the questioning agent never ran. */
    @Test
    void leavingStageFourBeforeTheQuestioningAgentRanWarnsAndNeverBlocks() throws Exception {
        env.ingest();
        env.setStage(4);
        // before: beside the button, which works
        assertThat(page(base + "/")).contains("id=\"next-warning\"", "The questioning agent has not run yet",
                "Continue to stage 5");
        mvc.perform(post(base + "/next").param("confirm", "yes")).andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", base + "/?result=advanced"));
        runners.forRepo(env.root).awaitSettled(F, WebFixture.WAIT);
        assertThat(env.state().stage).isEqualTo(5);
        assertThat(env.state().overrides).as("a warning asks for no reason").isEmpty();
        // after: once on the next stage's page, and for good on stage 4's own
        assertThat(page(base + "/?result=advanced")).contains("You moved on with 1 warning.",
                "the questioning agent (griller) has not run");
        assertThat(page(base + "/stages/4")).contains("left before the questioning agent ran");
    }

    @Test
    void stageFourSaysNothingOnceTheQuestioningAgentRanEvenWithoutAQuestion() throws Exception {
        env.ingest();
        env.engine.store().update(F, s -> {
            s.stage = 4;
            s.record(env.clock, "grill.round.completed", new java.util.LinkedHashMap<>(Map.of("round", 1, "questionsAdded", 0)));
        });
        assertThat(page(base + "/")).contains("Continue to stage 5").doesNotContain("id=\"next-warning\"");
        env.setStage(6);
        assertThat(page(base + "/stages/4")).doesNotContain("left before the questioning agent ran");
        // a workflow that skips the stage has nothing to warn about
        env.engine.store().update(F, s -> {
            s.history.clear();
            s.skipped.add(new FeatureState.Skip(4, "quick mode", "2026-12-13T10:01:00Z"));
        });
        assertThat(page(base + "/stages/4")).contains("This stage was skipped.")
                .doesNotContain("left before the questioning agent ran");
    }

    @Test
    void withoutJavaScriptAHumanOnlyButtonAsksForConfirmationFirst() throws Exception {
        env.setStage(1);
        String html = PAGES.keep(base + "/next", mvc.perform(post(base + "/next").param("override", "yes")
                .param("reason", "later")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(html).contains("Please confirm", "action=\"" + base + "/next\"", "name=\"confirm\" value=\"yes\"",
                "name=\"override\" value=\"yes\"", "name=\"reason\" value=\"later\"");
        assertThat(env.state().stage).isEqualTo(1);
        // the page's own buttons carry data-confirm and an empty confirm field, which app.js sets
        assertThat(page(base + "/")).contains("class=\"main-next\"",
                "data-confirm=\"Move to the next stage? The checks of this stage run first.\"");
    }

    @Test
    void skipNeedsAReasonAndRecordsIt() throws Exception {
        mvc.perform(post(base + "/skip").param("stage", "3").param("reason", "").param("confirm", "yes"))
                .andExpect(status().is(422));
        mvc.perform(post(base + "/skip").param("stage", "3").param("reason", "no contract change").param("confirm", "yes"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", base + "/?result=skipped"));
        assertThat(env.state().skipped).extracting(k -> k.stage + ":" + k.reason).containsExactly("3:no contract change");
    }

    // ---- the human actions and stop options (6.7) ----

    @Test
    void eachHumanActionShowsItsControl() throws Exception {
        Map<String, List<String>> expected = Map.ofEntries(
                Map.entry("advance", List.of("class=\"primary next highlighted\"")),
                Map.entry("gather-inputs|aisdlc input done", List.of("class=\"human-input-done\"",
                        "action=\"" + base + "/human/input-done\"", ">Inputs are complete<",
                        "class=\"input-design\"", "action=\"" + base + "/inputs/design\"", "name=\"path\"")),
                Map.entry("run-command|aisdlc ingest <path-to-design.docx>", List.of("class=\"human-ingest\"",
                        "action=\"" + base + "/human/ingest\"", "name=\"path\"")),
                Map.entry("run-command|aisdlc contract pin <path-to-contract.yaml>", List.of("class=\"human-pin\"",
                        "action=\"" + base + "/human/pin\"", "name=\"name\"")),
                Map.entry("run-command|aisdlc questions answer GQ-001", List.of("id=\"human-command\"",
                        "data-copy=\"#human-command\"", "aisdlc questions answer GQ-001", "class=\"main-run\"")),
                Map.entry("export-questions", List.of("qa-link", "href=\"" + base + "/stages/4\"")),
                Map.entry("commit-or-stash|git stash push --include-untracked", List.of("id=\"human-command\"",
                        "class=\"main-check-again\"", "action=\"" + base + "/check-again\"")),
                Map.entry("switch-branch|git switch aisdlc/order-status/plan", List.of("class=\"main-check-again\"",
                        "git switch aisdlc/order-status/plan")),
                Map.entry("switch-back|git switch main", List.of("class=\"main-check-again\"")),
                // DD-33: a paused restack with a conflict in a file only aisdlc writes; settle it by hand, then check again
                Map.entry("resolve-conflict|aisdlc conflict status", List.of("class=\"main-check-again\"",
                        "action=\"" + base + "/check-again\"", "aisdlc conflict status")),
                Map.entry("open-pr", List.of("pr-link", "href=\"" + base + "/pr\"")),
                Map.entry("retarget", List.of("pr-link")),
                Map.entry("restack|aisdlc restack --onto main", List.of("class=\"human-restack\"",
                        "name=\"onto\" value=\"main\"", "Move the phase onto main")),
                Map.entry("run-precheck|aisdlc precheck", List.of("class=\"human-precheck\"", "Run the full check",
                        "action=\"" + base + "/human/precheck\"")),
                // slice 2, DD-30: a task waits for a linked feature; Confirm is needs done
                Map.entry("needs|aisdlc needs done P1-T1", List.of("class=\"human-needs\"",
                        "action=\"" + base + "/human/needs-done\"", "name=\"task\" value=\"P1-T1\"", "name=\"reason\"",
                        ">Confirm it is ready<", "class=\"main-run\"")));
        env.setStage(1);
        List<String> actions = new java.util.ArrayList<>(Answer.HUMAN_ACTIONS);
        assertThat(actions).as("slice 2's stage 1 is listed").contains(IngestStage.ACTION);
        assertThat(actions).as("slice 2's linked features are listed").contains(NeedsCheck.ACTION);
        for (String action : actions) {
            List<String> keys = expected.keySet().stream().filter(k -> k.equals(action) || k.startsWith(action + "|"))
                    .toList();
            assertThat(keys).as("a case for " + action).isNotEmpty();
            for (String key : keys) {
                String[] parts = key.split("\\|", 2);
                String html = shown(TimelineViews.idle(F, TimelineViews.human(parts[0], parts.length > 1 ? parts[1] : null)));
                assertThat(html).as(key).contains("data-action=\"" + parts[0] + "\"");
                // where the card has its own words and forms, the engine's text for a terminal is left out
                boolean own = List.of("advance", "gather-inputs", "export-questions", "open-pr").contains(parts[0])
                        || key.contains("aisdlc ingest") || key.contains("aisdlc contract pin");
                assertThat(html.contains("Do this: " + parts[0])).as(key).isEqualTo(!own);
                assertThat(html).as(key).contains(expected.get(key).toArray(new String[0]));
            }
        }
    }

    // ---- stage 1, Gather inputs (slice 2, 6.8) ----

    @Test
    void stageOneIsGatherInputsAndItsBoxListsTheInputsSoFar() throws Exception {
        env.setStage(1);
        Answer gather = TimelineViews.human(IngestStage.ACTION, "aisdlc input done");
        String html = shown(TimelineViews.idle(F, gather));
        assertThat(html).contains("Stage 1 of 12", "1 Gather inputs", "No design document yet.", "No other document yet.",
                "No note yet.", "Add what the agents should read, then say the inputs are complete.");

        env.ingest();
        new GatherInputs(env.engine).noteAdd(F, "Put the lookup in the shared <b>library</b>.\nSecond line.", Notes.UI);
        html = shown(TimelineViews.idle(F, gather));
        assertThat(html).contains("order-status-api-design.docx", "id=\"DN-001\"",
                "Put the lookup in the shared &lt;b&gt;library&lt;/b&gt;.").doesNotContain("<b>library");
        assertThat(html).doesNotContain("No note yet.").doesNotContain("No design document yet.");
        // after a restart the last answer is gone, and the stage offers the same
        assertThat(page(base + "/")).contains("class=\"human-input-done\"", "class=\"main-run\"");
    }

    @Test
    void inputsCompleteSaysSoThroughHumanActionsAndARefusalIsShown() throws Exception {
        env.setStage(1);
        // without JavaScript, a confirmation page first
        String confirm = mvc.perform(post(base + "/human/input-done")).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString();
        assertThat(confirm).contains("Please confirm", "Say the inputs are complete?",
                "action=\"" + base + "/human/input-done\"", "name=\"confirm\" value=\"yes\"");
        assertThat(env.state().inputs == null || env.state().inputs.doneAt == null).isTrue();

        // no input yet: the jar refuses, and the timeline shows why (422)
        String refused = mvc.perform(post(base + "/human/input-done").param("confirm", "yes"))
                .andExpect(status().is(422)).andReturn().getResponse().getContentAsString();
        assertThat(refused).contains("class=\"result refusal\"", "add an input first");
        assertThat(env.state().inputs == null || env.state().inputs.doneAt == null).isTrue();

        // with a note, it records inputs.doneAt
        new GatherInputs(env.engine).noteAdd(F, "Use the shared library.", Notes.UI);
        mvc.perform(post(base + "/human/input-done").param("confirm", "yes"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", base + "/?result=inputs-done"));
        assertThat(env.state().inputs.doneAt).isNotNull();
        assertThat(page(base + "/?result=inputs-done")).contains("The inputs are marked complete.");
        // the box no longer offers the button
        String box = shown(TimelineViews.idle(F, TimelineViews.human(IngestStage.ACTION, "aisdlc input done")));
        assertThat(box).contains("The inputs are complete. Continue to end this stage.", "class=\"main-run\"")
                .doesNotContain("class=\"human-input-done\"");
        // a second press changes nothing, and says so
        mvc.perform(post(base + "/human/input-done").param("confirm", "yes"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", base + "/?result=inputs-unchanged"));

        // Continue: stage 1 answers done, and Next is the main button
        mvc.perform(post(base + "/run")).andExpect(status().is3xxRedirection());
        RunView v = runners.forRepo(env.root).awaitSettled(F, WebFixture.WAIT);
        assertThat(v.answerKind()).isEqualTo(Answer.DONE);
        assertThat(v.answer().message).contains("Stage 1 (gather inputs) is done: 1 source(s).");
        assertThat(page(base + "/")).contains("class=\"primary next highlighted\"");
    }

    // ---- slice 2, DD-30 (WP66): Confirm on a needs answer ----

    @Test
    void confirmOnANeedsAnswerRunsNeedsDoneThroughHumanActions() throws Exception {
        String path = base + "/human/needs-done";
        // without JavaScript, a confirmation page first; nothing is recorded
        String confirm = mvc.perform(post(path).param("task", "P1-T1").param("reason", "util-x 1.0.0 is released"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(confirm).contains("Please confirm", "Confirm that the needs of P1-T1 are met?", "util-x 1.0.0 is released",
                "action=\"" + path + "\"", "name=\"task\" value=\"P1-T1\"",
                "name=\"reason\" value=\"util-x 1.0.0 is released\"", "name=\"confirm\" value=\"yes\"");
        assertThat(env.state().needs).isEmpty();

        // no task, or no such task in the plan: refused on the timeline (422)
        assertThat(mvc.perform(post(path).param("confirm", "yes")).andExpect(status().is(422)).andReturn().getResponse()
                .getContentAsString()).contains("class=\"result refusal\"", "name the task whose needs are met");
        assertThat(mvc.perform(post(path).param("task", "P1-T1").param("confirm", "yes")).andExpect(status().is(422))
                .andReturn().getResponse().getContentAsString()).contains("plan.md has no task P1-T1");

        // P1-T1 waits for the release of linked feature util-x
        TextFiles.write(env.featureDir().resolve("plan.md"), BuildFakes.plan(false).replace(
                "  - Tests: OrderStatusContractTest, StatusDerivationTest#shipped\n",
                "  - Tests: OrderStatusContractTest, StatusDerivationTest#shipped\n  - Needs: util-x#released\n"));
        // an agent step is open: needs done is the developer's own, never while an agent works
        env.engine.store().update(F, s -> {
            FeatureState.OpenStep os = new FeatureState.OpenStep();
            os.id = "S-agent";
            os.kind = "agent";
            os.frontEnd = "cli";
            os.issuedAt = "2026-12-13T10:00:00Z";
            os.leaseUntil = "2999-01-01T00:00:00Z";
            s.openStep = os;
        });
        assertThat(mvc.perform(post(path).param("task", "P1-T1").param("confirm", "yes")).andExpect(status().is(422))
                .andReturn().getResponse().getContentAsString()).contains("human-only");
        env.engine.store().update(F, s -> s.openStep = null);
        assertThat(env.state().needs).isEmpty();

        mvc.perform(post(path).param("task", "P1-T1").param("reason", "util-x 1.0.0 is released").param("confirm", "yes"))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", base + "/?result=needs-confirmed"));
        assertThat(env.state().needs).singleElement().satisfies(c -> {
            assertThat(c.task).isEqualTo("P1-T1");
            assertThat(c.need).isEqualTo("util-x#released");
            assertThat(c.reason).isEqualTo("util-x 1.0.0 is released");
        });
        assertThat(page(base + "/?result=needs-confirmed")).contains("The needs of the task are confirmed.");
        // a second press changes nothing, and says so
        mvc.perform(post(path).param("task", "P1-T1").param("confirm", "yes"))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", base + "/?result=needs-unchanged"));
        assertThat(env.state().needs).hasSize(1);
        // the box of a needs answer shows the message and Confirm
        String box = shown(TimelineViews.idle(F, TimelineViews.human(NeedsCheck.ACTION, "aisdlc needs done P1-T1")));
        assertThat(box).contains("data-action=\"needs\"", "Do this: needs", "class=\"human-needs\"", ">Confirm it is ready<",
                "data-confirm=\"Confirm that the needs of this task are met? The confirmation is recorded.\"");
    }

    /** A task that waits for another repo's feature shows where that feature is, and leads to it (mock-up 24). */
    @Test
    void aNeedsAnswerShowsWhereTheLinkedFeatureIs() throws Exception {
        TestEnv other = new TestEnv(Files.createDirectories(tmp.resolve("other")), true);
        other.start("full");
        other.engine.store().update(F, s -> {
            s.link = new FeatureState.Link();
            s.link.homeRepo = env.root.toString();
            s.link.homeRepoId = aisdlc.engine.Links.repoId(env.root);
            s.link.homeFeature = F;
            s.stage = 10;
            s.phase = 1;
        });
        WebFixture.listRepos(fixture.home, env.root, other.root);
        env.setStage(8);
        String html = shown(TimelineViews.idle(F, TimelineViews.human(NeedsCheck.ACTION, "aisdlc needs done P1-T1")));
        assertThat(html).contains("Task P1-T1 waits for a linked feature.", "Stage 10, Phase pull request, phase 1",
                "href=\"/r/" + WebFixture.id(other.root) + "/f/" + F + "/\"", other.root.toString());
    }

    @Test
    void stageThreeShowsTheBadgeWhenTheFeatureHasNoDesign() throws Exception {
        env.setStage(4);
        assertThat(page(base + "/stages/3")).contains("badge-no-design");
        env.ingest();
        assertThat(page(base + "/stages/3")).doesNotContain("badge-no-design");
        // at stage 1 nothing is known yet
        env.setStage(1);
        Files.delete(env.engine.paths().designManifest(F));
        assertThat(page(base + "/stages/3")).doesNotContain("badge-no-design");
    }

    /** Slice 2, DD-29 (spec 9.5; WP62): the badge "dependency map not built", with the fake map builder of the engine. */
    @Test
    void theTimelineShowsTheBadgeWhileTheDependencyMapIsNotBuilt() throws Exception {
        env.setStage(1);
        env.ingest();
        env.inputDone();
        assertThat(page(base + "/")).as("no deps.internalGroups: no badge").doesNotContain("deps-map-badge");
        env.internalGroups();
        assertThat(page(base + "/")).contains("id=\"deps-map-badge\"", "Dependency map not built");
        env.deps.mode = FakeDeps.Mode.FAILED;
        new DepsSteps(env.engine).buildIfDue(F, DepsSteps.MOMENT_GATHER_INPUTS);
        assertThat(page(base + "/")).as("a failed map").contains("Dependency map not built");
        env.deps.mode = FakeDeps.Mode.BUILT;
        TextFiles.write(env.root.resolve("pom.xml"), FakeDeps.SERVICE_POM.replace("1.2.0", "1.3.0"));
        new DepsSteps(env.engine).buildIfDue(F, DepsSteps.MOMENT_GATHER_INPUTS);
        assertThat(page(base + "/")).as("a built map").doesNotContain("deps-map-badge");
    }

    @Test
    void eachGrillingRoundShowsWhichTracksRan() throws Exception {
        env.engine.store().update(F, s -> {
            s.stage = 5;
            s.record(env.clock, "grill.round.completed", new java.util.LinkedHashMap<>(Map.of("round", 1)));
            java.util.Map<String, Object> d = new java.util.LinkedHashMap<>();
            d.put("round", 2);
            d.put("tracks", List.of("functional", "technical"));
            s.record(env.clock, "grill.round.completed", d);
        });
        env.ingest();
        assertThat(page(base + "/stages/4")).contains("round 1: functional", "round 2: functional and technical");
    }

    @Test
    void stopOptionsAreButtonsThatCallHumanActions() throws Exception {
        TextFiles.write(env.featureDir().resolve("plan.md"), BuildFakes.plan(false));
        env.setStage(8);
        Answer stop = new Answer();
        stop.kind = Answer.STOP;
        stop.id = "S-7";
        stop.message = "Work P1-T1 needs the developer: 4 attempts failed.";
        stop.reason = "P1-T1 failed 4 counted attempts.\nIt gets no more attempts.";
        stop.stop = new Answer.Stop(Answer.STOP_ATTEMPTS_EXHAUSTED, "P1-T1", List.of(
                "aisdlc plan revise --split P1-T1", "aisdlc task done P1-T1 --by-hand",
                "aisdlc state accept-edit docs/aisdlc/order-status/plan.md --reason \"<why>\"",
                "aisdlc state advance --override \"<reason>\"  (the findings stay on record)",
                "aisdlc task reset P1-T1", "fix the findings by hand"));
        String html = shown(TimelineViews.idle(F, stop));
        assertThat(html).contains("Work P1-T1 needs the developer", "It gets no more attempts.",
                "The agents could not finish P1-T1.", "Stopped, needs you");
        assertThat(html).contains("class=\"option-split\"", "action=\"" + base + "/human/split\"",
                "name=\"task\" value=\"P1-T1\"", "Split P1-T1");
        assertThat(html).contains("class=\"option-task-done\"", "Mark P1-T1 done by hand");
        assertThat(html).contains("class=\"option-accept-edit\"", "name=\"file\" value=\"docs/aisdlc/order-status/plan.md\"");
        assertThat(html).contains("class=\"option-override\"", "Go on anyway");
        assertThat(html).contains("aisdlc task reset P1-T1</pre>", "data-copy=\"#option-4\"", "fix the findings by hand");
        assertThat(html).contains("class=\"main-run\"", ">Continue<");

        // Split goes through HumanActions.planSplit: a revise run is requested for the task
        mvc.perform(post(base + "/human/split").param("task", "P1-T1").param("reason", "too big").param("confirm", "yes"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", base + "/?result=split"));
        FeatureState s = env.state();
        assertThat(s.plan.pendingRevise).isNotNull();
        assertThat(s.plan.pendingRevise.kind).isEqualTo("split");
        assertThat(s.plan.pendingRevise.task).isEqualTo("P1-T1");
        assertThat(s.plan.pendingRevise.reason).isEqualTo("too big");

        // Done by hand goes through HumanActions.taskDoneByHand, whose refusal shows with status 422
        String refused = mvc.perform(post(base + "/human/task-done").param("task", "P9-T9").param("confirm", "yes"))
                .andExpect(status().is(422)).andReturn().getResponse().getContentAsString();
        assertThat(refused).contains("class=\"result refusal\"", "P9-T9");
        // a button that does not exist, and a split without a reason
        mvc.perform(post(base + "/human/delete-everything").param("confirm", "yes")).andExpect(status().is(422));
        mvc.perform(post(base + "/human/split").param("task", "P1-T1").param("confirm", "yes")).andExpect(status().is(422));
    }

    @Test
    void theDecisionPanelPostsEachChoiceToTheDecisionsEndpointAndEscapesTheDetail() throws Exception {
        Answer ask = new Answer();
        ask.kind = Answer.ASK;
        ask.id = "S-3";
        ask.ask = new Answer.Ask();
        ask.ask.type = Answer.ASK_PATCH;
        ask.ask.prompt = "Accept the patch of D-001?";
        ask.ask.detail = "- old\n+ new </script><script>alert(1)</script>";
        ask.ask.choices = List.of(new Answer.Choice("accept", "Accept", false),
                new Answer.Choice("reject", "Reject, with a reason", true));
        String html = shown(TimelineViews.of(F, RunView.Status.WAITING_FOR_DEVELOPER, ask, null, null));
        assertThat(html).contains("id=\"decision\"", "Accept the patch of D-001?",
                "+ new &lt;/script&gt;&lt;script&gt;alert(1)&lt;/script&gt;").doesNotContain("<script>alert");
        String action = "action=\"" + base + "/decisions/S-3\"";
        assertThat(html.split(java.util.regex.Pattern.quote(action), -1)).hasSize(3);
        String accept = form(html, "name=\"choice\" value=\"accept\"");
        String reject = form(html, "name=\"choice\" value=\"reject\"");
        assertThat(accept).doesNotContain("name=\"text\"");
        assertThat(reject).contains("name=\"text\"", "required");
    }

    @Test
    void aQuestionTheRunWaitsForLinksToTheQuestions() throws Exception {
        Answer ask = new Answer();
        ask.kind = Answer.ASK;
        ask.id = "S-2";
        ask.ask = new Answer.Ask();
        ask.ask.questionId = "GQ-001";
        ask.ask.question = "Which <b>name</b> does the API use?";
        String html = shown(TimelineViews.of(F, RunView.Status.WAITING_FOR_DEVELOPER, ask, null, null));
        assertThat(html).contains("GQ-001", "Which &lt;b&gt;name&lt;/b&gt; does the API use?",
                "href=\"" + base + "/stages/4#GQ-001\"", "Answer <strong>GQ-001</strong>");
    }

    @Test
    void anAgentAtWorkLinksToTheLivePanelWithStopAgent() throws Exception {
        Answer agent = new Answer();
        agent.kind = Answer.AGENT;
        agent.id = "S-1";
        String html = shown(TimelineViews.of(F, RunView.Status.AGENT_RUNNING, agent, "aisdlc:griller", null));
        assertThat(html).contains("The griller agent is working.", "href=\"" + base + "/live\"",
                "action=\"" + base + "/stop-agent\"", "data-stream=\"" + base + "/live/stream\"");
        assertThat(html).doesNotContain("class=\"main-run\"");
        html = shown(TimelineViews.of(F, RunView.Status.ENGINE_PROBLEM, agent, "aisdlc:griller", "the turn ended with an error"));
        assertThat(html).contains("The turn ended with an error", "class=\"main-retry\"", "class=\"abandon\"");
        html = shown(TimelineViews.of(F, RunView.Status.NEEDS_RESUME, agent, "aisdlc:griller", "step S-1 is open"));
        assertThat(html).contains("class=\"main-resume\"", "class=\"abandon\"")
                .as("no agent works, so the page opens no stream of the run").doesNotContain("data-stream=");
    }

    // ---- the CLI holds the run (6.3) ----

    @Test
    void heldElsewhereShowsWatchItAndAbandonIt() throws Exception {
        env.ingest();
        env.pin();
        env.checkContract();
        env.setStage(4);
        Answer griller = env.steps.step(F, StepEngine.FRONT_CLI, false);
        assertThat(griller.kind).isEqualTo(Answer.AGENT);
        // a live terminal session of this repo, for Watch it
        Path copilot = tmp.resolve("copilot");
        Path session = Files.createDirectories(copilot.resolve("session-state").resolve("cli-session-1"));
        TextFiles.write(session.resolve("workspace.yaml"), "id: cli-session-1\ncwd: '" + env.root + "'\n");
        TextFiles.write(session.resolve("events.jsonl"), "");
        TextFiles.write(session.resolve("inuse.4242.lock"), "");
        TextFiles.write(env.root.resolve(".aisdlc/config.yaml"), "watch:\n  copilotHome: '" + copilot + "'\n");

        String html = page(base + "/");
        assertThat(html).contains("data-status=\"HELD_ELSEWHERE\"", "A terminal session is running this feature.", "The open step is S-");
        assertThat(html).contains("Watch the terminal session", "href=\"/r/" + repo + "/sessions/cli-session-1\"");
        assertThat(html).contains("class=\"abandon-it ", "End the terminal's run", "name=\"adopt\" value=\"yes\"",
                "Do this only once that terminal session has ended");
        assertThat(html).doesNotContain("class=\"main-run\"");

        mvc.perform(post(base + "/abandon").param("confirm", "yes"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", base + "/?result=abandoned"));
        FeatureState s = env.state();
        assertThat(s.openStep).isNull();
        assertThat(s.run).isNull();
        assertThat(page(base + "/?result=abandoned")).contains("The open step was given up.", "class=\"main-run\"");
    }

    @Test
    void unknownFeaturesAndReposAre404AndResultCodesAreFixedSentences() throws Exception {
        mvc.perform(signedInGet("/r/" + repo + "/f/no-such-feature/", port.get(), cookie)).andExpect(status().isNotFound());
        mvc.perform(signedInGet("/r/000000000000/f/" + F + "/", port.get(), cookie)).andExpect(status().isNotFound());
        String html = page(base + "/?result=%3Cscript%3Ealert(1)%3C/script%3E");
        assertThat(html).doesNotContain("alert(1)");
        assertThat(page(base + "/?result=skipped")).contains("The stage was skipped.");
    }

    /** The stage's line in the stage list. */
    private static String item(String html, int n) {
        int at = html.indexOf("/stages/" + n + "\"");
        assertThat(at).as("the line of stage " + n).isPositive();
        int from = html.lastIndexOf("<a ", at);
        return html.substring(from, html.indexOf("</a>", at));
    }

    private static String form(String html, String marker) {
        int at = html.indexOf(marker);
        assertThat(at).as(marker).isPositive();
        return html.substring(html.lastIndexOf("<form", at), html.indexOf("</form>", at));
    }
}
