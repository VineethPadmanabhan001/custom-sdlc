package aisdlc.ui.web.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import aisdlc.ui.PageCollector;
import aisdlc.core.FeatureState;
import aisdlc.engine.Lifecycle;
import aisdlc.engine.PrSteps;
import aisdlc.report.PrDescription;
import aisdlc.runner.RunView;
import aisdlc.runner.StageRunner;
import aisdlc.ui.UiApplication;
import aisdlc.ui.UiRunners;
import aisdlc.ui.web.pr.PrActions;
import aisdlc.ui.web.pr.PrController;
import aisdlc.ui.web.progress.ProgressActions;
import aisdlc.ui.web.progress.ProgressController;
import aisdlc.ui.web.review.ReviewController;
import aisdlc.ui.web.sessions.TerminalSessions;
import aisdlc.ui.web.timeline.PrecheckJobs;
import aisdlc.ui.web.timeline.TimelineController;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The knowledge on the screens (slice 2, 8.7; DD-28), as a {@code @WebMvcTest} slice over the knowledge world (a team kit
 * with the five sample microskills) with a mocked runner:
 * <ul>
 *   <li>{@code clarifications.md}: each skill of {@code knowledge.applied} with its source and where it matched, beside
 *       the record's line, or apart when the record does not list it; <b>Waive</b> for the whole feature; "waived";</li>
 *   <li>{@code plan.md}: each task's skills and where each came from (rule, planner, requires), as
 *       {@code knowledge matches} computes them; the {@code check plan} warnings with their codes; <b>Waive</b> for one
 *       task; the waivers that cover a task;</li>
 *   <li>Progress: each task's skills with their origin, its gaps, the findings that cite a rule with <b>Waive this
 *       rule</b>, "changed since the build";</li>
 *   <li>the PR panel: the prepared description lists the skills, the waivers, the gaps and the sources' commits;</li>
 *   <li>the timeline: the badge "new knowledge since the clarifications", and the warnings of <b>Next</b> after its
 *       redirect;</li>
 *   <li>a feature with no knowledge ({@code knowledge} null): every page as before, although the catalogue is there.</li>
 * </ul>
 */
@WebMvcTest(controllers = {ReviewController.class, ProgressController.class, TimelineController.class,
        PrController.class})
@ContextConfiguration(classes = UiApplication.class)
@Import({KnowledgeEnv.class, TerminalSessions.class, PrecheckJobs.class, PrActions.class})
class KnowledgeScreensTest {

    /** The preview of the knowledge parts of the review pages and Progress (UI redesign, step 0); no markup contract of its own. */
    @RegisterExtension
    static final PageCollector PAGES = new PageCollector();

    private static final String F = KnowledgeEnv.F;
    private static final String PLAN_BRANCH = "aisdlc/" + F + "/plan";

    @Autowired
    MockMvc mvc;
    @Autowired
    KnowledgeEnv.World w;
    @MockitoBean
    UiRunners runners;
    @MockitoBean
    ProgressActions progressActions;

    StageRunner runner;

    @BeforeEach
    void setUp() {
        runner = mock(StageRunner.class);
        when(runners.forRepo(any())).thenReturn(runner);
        when(runners.forRepoId(anyString())).thenReturn(runner);
        when(runner.view(F)).thenReturn(new RunView(F, RunView.Status.IDLE, null, null, null, null, Instant.now(), null));
    }

    private String page(String path) throws Exception {
        return PAGES.keep(w.base() + path, mvc.perform(get(w.base() + path)).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    /** The part of a review page from the block whose text starts with {@code text} to the next block. */
    private static String block(String html, String text) {
        int at = html.indexOf(text);
        assertThat(at).as("the page shows " + text).isPositive();
        int start = html.lastIndexOf("<li id=\"b-", at);
        int end = html.indexOf("<li id=\"b-", at);
        return html.substring(start, end < 0 ? html.length() : end);
    }

    /** The part of a page from {@code marker} to its end. */
    private static String from(String html, String marker) {
        int at = html.indexOf(marker);
        assertThat(at).as("the page has " + marker).isPositive();
        return html.substring(at);
    }

    private void waive(String id, String task, String rule, String reason) {
        w.env.engine.store().update(F, s -> s.knowledge.waivers.add(KnowledgeEnv.waiver(id, task, rule, reason)));
    }

    // ---- clarifications.md ----

    @Test
    void theClarificationsPageShowsEachMatchedSkillWithItsSourceAndWhereAndAWaiveButton() throws Exception {
        w.full(6);
        String html = page("/stages/5");
        String gateway = block(html, "integration.carrier-gateway (team): alias");
        assertThat(gateway).contains("data-skill=\"integration.carrier-gateway\"",
                "Applies because: ", "alias &quot;carrier gateway&quot; in design chunk tracking", ". From: team, matched by alias.",
                "<summary>Waive</summary>", "action=\"" + w.base() + "/knowledge/waive\"", "class=\"waive-skill\"",
                "data-confirm=\"Waive this team knowledge for the whole feature?", "name=\"confirm\" value=\"\"",
                "name=\"id\" value=\"integration.carrier-gateway\"", "name=\"back\" value=\"clarifications\"",
                "name=\"reason\" required");
        assertThat(gateway).doesNotContain("name=\"task\"").doesNotContain("Waived by you");
        assertThat(block(html, "security.token-service (team): required by")).contains(
                "required by integration.carrier-gateway", ". From: team, matched by requires.",
                "name=\"id\" value=\"security.token-service\"");
        // the record does not list resilience.timeouts: it is shown apart, with its own Waive
        String unlisted = from(html, "id=\"knowledge-unlisted\"");
        assertThat(unlisted).contains("Team knowledge that fits, and the record does not list", ">resilience.timeouts<",
                "name=\"id\" value=\"resilience.timeouts\"");
        // text from the state comes out escaped
        assertThat(html).contains("&lt;/script&gt;&lt;script&gt;alert(1)&lt;/script&gt;&lt;img src=x onerror=alert(1)&gt;")
                .doesNotContain("<script>alert(1)").doesNotContain("<img src=x");
        // the comment forms are still the blocks' first details (review.js opens them)
        assertThat(gateway.indexOf("class=\"comment-box\"")).isPositive().isLessThan(gateway.indexOf("class=\"waive\""));
    }

    @Test
    void aWaivedSkillShowsItsReasonAndNoButtonAndANewSkillItsBadge() throws Exception {
        w.full(6);
        waive("integration.carrier-gateway", null, null, "the design names another gateway");
        w.env.engine.store().update(F, s -> s.knowledge.newSinceClarifications.add("resilience.timeouts"));
        String html = mvc.perform(get(w.base() + "/stages/5").param("result", "waived"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html).contains("The waiver is recorded with your reason.");
        String gateway = block(html, "integration.carrier-gateway (team): alias");
        assertThat(gateway).contains("Waived by you: the design names another gateway")
                .doesNotContain("name=\"id\" value=\"integration.carrier-gateway\"");
        assertThat(from(html, "id=\"knowledge-unlisted\"")).contains("New since the clarifications");
        // a waiver of one task or one rule is not a waiver of the feature's match
        w.full(6);
        waive("integration.carrier-gateway", "P1-T2", null, "only this task");
        assertThat(block(page("/stages/5"), "integration.carrier-gateway (team): alias"))
                .doesNotContain("Waived by you").contains("name=\"id\" value=\"integration.carrier-gateway\"");
    }

    // ---- plan.md ----

    @Test
    void thePlanPageShowsEachTasksSkillsWithWhereEachCameFromAndWaiveForTheTask() throws Exception {
        w.full(6);
        String html = page("/stages/6");
        String t2 = block(html, "P1-T2: Status of a known order");
        assertThat(t2).contains("data-task=\"P1-T2\"", "Team knowledge it must follow");
        assertThat(t2).contains("data-skill=\"security.endpoint-auth\" data-origin=\"rule\"",
                "from a rule: the task names operations (");
        assertThat(t2).contains("data-skill=\"concurrency.parallel-calls\" data-origin=\"planner\"",
                "from the planner: calls run side by side, at once");
        assertThat(t2).contains("data-skill=\"resilience.timeouts\" data-origin=\"requires\"",
                "from requires: required by concurrency.parallel-calls");
        assertThat(t2).contains("<summary>Waive for this task</summary>", "class=\"waive-task\"",
                "data-confirm=\"Waive this team knowledge for this task?", "name=\"task\" value=\"P1-T2\"",
                "name=\"back\" value=\"plan\"", "name=\"id\" value=\"security.endpoint-auth\"",
                "name=\"id\" value=\"resilience.timeouts\"");
        assertThat(block(html, "P1-T1: Generate the contract-test setup")).doesNotContain("data-task=");
        // the check plan warnings, with their codes
        String warnings = from(html, "id=\"plan-warnings\"");
        assertThat(warnings).contains("The tool checked this plan: ", "data-code=\"uses-unknown\"",
                "task P1-T2 uses not.a-skill, which is not in the knowledge catalogue",
                "data-code=\"uses-missing-match\"", "task P1-T2 matches security.endpoint-auth by a rule",
                "data-code=\"applied-unused\"", "skill integration.carrier-gateway is in");
    }

    @Test
    void aTaskWaiverTakesTheSkillOutOfTheTaskAndShowsTheWaiver() throws Exception {
        w.full(6);
        waive("resilience.timeouts", "P1-T2", null, "no back-end call in this task");
        waive("security.endpoint-auth", null, null, "a false match");
        String t2 = block(page("/stages/6"), "P1-T2: Status of a known order");
        assertThat(t2).doesNotContain("data-skill=\"resilience.timeouts\"").doesNotContain(
                "data-skill=\"security.endpoint-auth\"");
        assertThat(t2).contains("data-skill=\"concurrency.parallel-calls\"",
                "Waived: resilience.timeouts for this task: no back-end call in this task",
                "Waived: security.endpoint-auth for the whole feature: a false match");
    }

    // ---- progress ----

    @Test
    void progressShowsEachTasksSkillsGapsAndTheFindingsThatCiteARuleWithWaiveThisRule() throws Exception {
        w.full(8);
        waive("concurrency.parallel-calls", "P1-T2", "M1", "the calls are one call now");
        String html = page("/stages/8");
        String p1 = from(html, "id=\"knowledge-P1\"");
        String t2 = p1.substring(p1.indexOf("id=\"knowledge-P1-T2\""));
        assertThat(t2).contains("data-skill=\"security.endpoint-auth\" data-origin=\"rule\"", "from a rule (team)",
                "from the planner (team)", "from requires (team)");
        String auth = t2.substring(t2.indexOf("data-skill=\"security.endpoint-auth\""));
        assertThat(auth.substring(0, auth.indexOf("</li>"))).contains("changed since the build");
        String calls = t2.substring(t2.indexOf("data-skill=\"concurrency.parallel-calls\""));
        assertThat(calls.substring(0, calls.indexOf("</li>"))).doesNotContain("changed since the build");
        assertThat(t2).contains("integration.carrier-gateway (team): code token &quot;RestClient&quot; "
                + "in src/main/java/com/example/Client.java");
        assertThat(t2).contains("Waived: concurrency.parallel-calls M1: the calls are one call now");
        // F-1 cites security.endpoint-auth M2, which changed since the build
        String f1 = from(html, "id=\"finding-P1-F-1\"");
        f1 = f1.substring(0, f1.indexOf("</li>"));
        assertThat(f1).contains(">F-1<", ">Blocking<", "cites security.endpoint-auth M2", "changed since the build",
                "action=\"" + w.base() + "/knowledge/waive\"", "class=\"waive-rule\"",
                "data-confirm=\"Waive this rule? The finding is closed", "name=\"id\" value=\"security.endpoint-auth\"",
                "name=\"task\" value=\"P1-T2\"", "name=\"rule\" value=\"M2\"", "name=\"back\" value=\"progress\"",
                ">Waive this rule<");
        assertThat(f1).contains("The status endpoint allows every request &lt;/script&gt;").doesNotContain("<script>alert");
        // F-3 names no task: it is listed for the phase, and its waiver covers the whole feature
        String f3 = from(html, "id=\"finding-P1-F-3\"");
        assertThat(f3.substring(0, f3.indexOf("</li>"))).contains("cites resilience.timeouts M1",
                "name=\"rule\" value=\"M1\"").doesNotContain("name=\"task\"");
        // a finding without a rule, and a closed one, have no such button
        assertThat(html).doesNotContain("id=\"finding-P1-F-2\"").doesNotContain("id=\"finding-P1-F-4\"");
        // P2 has nothing to show
        assertThat(html).doesNotContain("id=\"knowledge-P2\"");
        String done = mvc.perform(get(w.base() + "/stages/8").param("result", "waived")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(done).contains("The waiver is recorded with your reason.");
    }

    /** Stage 9 (UI redesign, step 3): the same findings with their proof, and the rule waived from there. */
    @Test
    void theReviewStageShowsEachFindingWithItsProofAndWaiveThisRule() throws Exception {
        w.full(9);
        String html = page("/stages/9");
        String f1 = from(html, "id=\"F-1\"");
        f1 = f1.substring(0, f1.indexOf("</article>"));
        assertThat(f1).contains(">Blocking<", ">Open<", "team rule security.endpoint-auth, M2", "class=\"waive-rule\"",
                "name=\"back\" value=\"review\"").doesNotContain("<script>alert");
        // an agent works: the waiver would be refused, so it is not offered, and the page says when it is
        when(runner.view(F)).thenReturn(new RunView(F, RunView.Status.AGENT_RUNNING, null, "aisdlc:builder", null, null,
                Instant.now(), null));
        assertThat(page("/stages/9")).contains("once the agent has stopped").doesNotContain("class=\"waive-rule\"");
    }

    // ---- the PR panel: no new control, the description lists the knowledge ----

    @Test
    void thePrPanelShowsThePreparedDescriptionWithTheKnowledge() throws Exception {
        w.full(8);
        waive("resilience.timeouts", "P1-T2", null, "no back-end call in this task");
        preparePlanPr();
        String html = page("/pr");
        assertThat(html).contains("## Knowledge", "Skills used per task (and where each came from):",
                "P1-T2: security.endpoint-auth (team, rule), concurrency.parallel-calls (team, planner), resilience.timeouts "
                        + "(team, requires)", "Waivers:", "resilience.timeouts for P1-T2: no back-end call in this task",
                "Knowledge gaps:", "P1-T2: integration.carrier-gateway (team), code token", "Knowledge sources:",
                "team at no commit");
        assertThat(html).doesNotContain("/knowledge/waive");
    }

    private void preparePlanPr() {
        w.env.engine.store().update(F, s -> {
            FeatureState.Pr pr = new FeatureState.Pr();
            pr.kind = "plan";
            pr.branch = PLAN_BRANCH;
            pr.target = "main";
            pr.preparedAt = "2026-12-13T10:00:00Z";
            s.prs.add(pr);
        });
        new PrDescription(new PrSteps(w.env.engine).reportEnv()).write(F, PLAN_BRANCH);
    }

    // ---- the timeline ----

    @Test
    void theTimelineShowsTheNewKnowledgeBadgeOnTheCurrentStage() throws Exception {
        w.full(8);
        w.env.engine.store().update(F, s -> s.knowledge.newSinceClarifications.add("concurrency.parallel-calls"));
        String html = page("/");
        assertThat(from(html, "id=\"new-knowledge\"")).contains("New team knowledge since the clarifications",
                "concurrency.parallel-calls was first matched after stage 5.");
    }

    @Test
    void theWarningsOfNextShowAfterItsRedirect() throws Exception {
        w.full(6);
        List<String> warnings = List.of("task P1-T2 matches security.endpoint-auth by a rule <b>x</b>",
                "skill integration.carrier-gateway is in '## Knowledge applied', but no task uses it");
        // the runner's Next: the engine records state.advance with the warnings, and the stage is left
        when(runner.next(eq(F), isNull())).thenAnswer(inv -> {
            w.env.engine.store().update(F, s -> {
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("from", 6);
                d.put("overridden", false);
                d.put("warnings", warnings);
                s.record(w.env.engine.clock(), "state.advance", d);
                s.stage = 7;
            });
            return new Lifecycle.Moved(F, "advanced", 6, 7, List.of(), false, false, null, warnings);
        });
        mvc.perform(post(w.base() + "/next").param("confirm", "yes"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", w.base() + "/?result=advanced"));
        String html = mvc.perform(get(w.base() + "/").param("result", "advanced")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String panel = from(html, "id=\"advance-warnings\"");
        assertThat(panel).contains("You moved on with 2 warnings.",
                "task P1-T2 matches security.endpoint-auth by a rule &lt;b&gt;x&lt;/b&gt;",
                "skill integration.carrier-gateway is in &#39;## Knowledge applied&#39;, but no task uses it");
        // without the result code (a later visit) they are not shown again
        assertThat(page("/")).doesNotContain("id=\"advance-warnings\"");
    }

    @Test
    void aNextWhoseChecksFailShowsTheirWarningsToo() throws Exception {
        w.full(6);
        when(runner.next(eq(F), isNull())).thenReturn(new Lifecycle.Moved(F, "failed", 6, 6, List.of("a failure"), false,
                false, null, List.of("a warning about task P1-T2")));
        String html = mvc.perform(post(w.base() + "/next").param("confirm", "yes")).andExpect(status().is(422))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String panel = from(html, "id=\"next-failures\"");
        assertThat(panel).contains("A failure", "They also warn:", "a warning about task P1-T2");
    }

    // ---- a feature with no knowledge: every page as before ----

    @Test
    void withoutKnowledgeNoPageShowsAnyOfIt() throws Exception {
        w.plain(8);
        preparePlanPr();
        List<String> markers = List.of("/knowledge/waive", "data-skill=", "data-task=", "knowledge-unlisted",
                "plan-warnings", "id=\"knowledge-", "Waived", "New team knowledge since", "advance-warnings",
                "changed since the build", "Skills used per task", ">Waive");
        for (String path : List.of("/stages/5", "/stages/6", "/stages/8", "/stages/9", "/", "/?result=advanced",
                "/pr")) {
            String html = mvc.perform(get(w.base() + path)).andExpect(status().isOk()).andReturn().getResponse()
                    .getContentAsString(StandardCharsets.UTF_8);
            for (String m : markers) {
                assertThat(html).as(path + " shows " + m).doesNotContain(m);
            }
        }
        // the same at the review stages, before the build
        w.plain(6);
        for (String path : List.of("/stages/5", "/stages/6")) {
            String html = page(path);
            assertThat(html).doesNotContain("/knowledge/waive").doesNotContain("plan-warnings")
                    .doesNotContain("knowledge-unlisted").doesNotContain("data-task=");
        }
        assertThat(w.state().knowledge).isNull();
    }
}
