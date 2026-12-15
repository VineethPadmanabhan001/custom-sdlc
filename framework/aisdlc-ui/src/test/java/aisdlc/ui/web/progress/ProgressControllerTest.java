package aisdlc.ui.web.progress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import aisdlc.ui.PageCollector;
import aisdlc.core.AisdlcException;
import aisdlc.core.TextFiles;
import aisdlc.engine.HumanActions;
import aisdlc.engine.TestEnv;
import aisdlc.runner.RunView;
import aisdlc.runner.StageRunner;
import aisdlc.ui.UiApplication;
import aisdlc.ui.UiRunners;
import aisdlc.ui.web.questions.ScreenEnv;
import java.time.Instant;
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
 * The progress screen (9.9; WP35) over a temp repo whose state, {@code plan.md} and findings are fixture data, with a mocked
 * runner and mocked jar commands for the two buttons.
 */
@WebMvcTest(controllers = ProgressController.class)
@ContextConfiguration(classes = UiApplication.class)
@Import(ScreenEnv.class)
class ProgressControllerTest {

    /** The preview of the Progress screen (UI redesign, step 0); no markup contract of its own. */
    @RegisterExtension
    static final PageCollector PAGES = new PageCollector();

    private static final String FEATURE = TestEnv.FEATURE;

    @Autowired
    MockMvc mvc;
    @Autowired
    ScreenEnv.Holder h;
    @MockitoBean
    UiRunners runners;
    @MockitoBean
    ProgressActions actions;

    StageRunner runner;
    HumanActions human;

    @BeforeEach
    void setUp() throws Exception {
        h.fresh();
        h.env.engine.store().update(FEATURE, ProgressFixture::fill);
        TextFiles.write(h.env.engine.paths().planMd(FEATURE), ProgressFixture.planText());
        ProgressFixture.findings().write(h.env.engine.paths(), FEATURE);
        runner = mock(StageRunner.class);
        human = mock(HumanActions.class);
        when(runners.forRepo(any())).thenReturn(runner);
        when(runner.view(FEATURE)).thenReturn(view(RunView.Status.IDLE));
        when(actions.forRepo(runner)).thenReturn(human);
    }

    private static RunView view(RunView.Status status) {
        return new RunView(FEATURE, status, null, null, null, "a reason", Instant.now(), null);
    }

    private String page() throws Exception {
        return PAGES.keep(h.base() + "/stages/8", mvc.perform(get(h.base() + "/stages/8")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    @Test
    void thePageShowsTheFixtureData() throws Exception {
        String html = page();
        assertThat(html).contains("P1", "Contract tests and the order lookup", "aisdlc/order-status/p1", "#7", "open",
                "1 blocking and 2 other findings open", "1 of 2 done");
        assertThat(html).contains("Status of a known order", "3 of 4", "1 more did not count", "PC-0005", "infrastructure",
                "by the builder agent", "Fixes after the code review");
        assertThat(html).contains("The tests stay red until P1-T2", "the effective contract changed after a late answer");
        assertThat(html).contains("A fix for review comments is open on phase 1", "It returns to aisdlc/order-status/p2");
        assertThat(html).contains("The last full check", "PC-0005");
        assertThat(html).contains("Other work", "X-stray");
        assertThat(html).doesNotContain("id=\"plan-problem\"").doesNotContain(">Resume<");
    }

    @Test
    void thePageHasTheButtonsOnlyWhereTheyApply() throws Exception {
        String html = page();
        // Done by hand: P1-T2 (open task), not P1-T1 (done), not P1-review (not a task)
        assertThat(html).contains("action=\"" + h.base() + "/progress/tasks/P1-T2/done-by-hand\"")
                .doesNotContain("/progress/tasks/P1-T1/").doesNotContain("/progress/tasks/P1-review/");
        // the check again: the current phase only
        assertThat(html).containsOnlyOnce("action=\"" + h.base() + "/progress/precheck\"");
        assertThat(html).contains("data-confirm=");
    }

    @Test
    void resumeIsInYourTurnWhenTheRunNeedsIt() throws Exception {
        when(runner.view(FEATURE)).thenReturn(view(RunView.Status.NEEDS_RESUME));
        String html = page();
        assertThat(html).contains("action=\"" + h.base() + "/resume\"").contains(">Resume<");
    }

    @Test
    void theTasksOfAMissingPlanStillShowFromTheState() throws Exception {
        java.nio.file.Files.delete(h.env.engine.paths().planMd(FEATURE));
        String html = page();
        assertThat(html).contains("id=\"plan-problem\"", "P1-T1", "P1-T2");
    }

    @Test
    void thePageWritesNothing() throws Exception {
        String state = aisdlc.core.Json.compact(h.env.state());
        page();
        assertThat(aisdlc.core.Json.compact(h.env.state())).isEqualTo(state);
        verify(human, never()).precheckForce(anyString(), any());
    }

    // ---- the check again ----

    @Test
    void theCheckAgainAsksFirstWithoutConfirm() throws Exception {
        String html = mvc.perform(post(h.base() + "/progress/precheck")).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        assertThat(html).contains("Run the full check again?", "name=\"confirm\" value=\"yes\"")
                .contains("action=\"" + h.base() + "/progress/precheck\"");
        verify(human, never()).precheckForce(anyString(), any());
    }

    @Test
    void theCheckAgainRunsPrecheckForceAndGoesBackWithAResultCode() throws Exception {
        mvc.perform(post(h.base() + "/progress/precheck").param("confirm", "yes")).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(h.base() + "/stages/8?result=prechecked"));
        verify(human).precheckForce(FEATURE, null);
        assertThat(mvc.perform(get(h.base() + "/stages/8?result=prechecked")).andReturn().getResponse().getContentAsString())
                .contains("The full check ran again.");
    }

    @Test
    void theCheckAgainIsRefusedWhileAnAgentRunsAndWhenTheJarRefuses() throws Exception {
        when(runner.view(FEATURE)).thenReturn(view(RunView.Status.AGENT_RUNNING));
        String html = mvc.perform(post(h.base() + "/progress/precheck").param("confirm", "yes")).andExpect(status().is(422))
                .andReturn().getResponse().getContentAsString();
        assertThat(html).contains("id=\"refusal\"", "A step is running.");

        when(runner.view(FEATURE)).thenReturn(view(RunView.Status.IDLE));
        doThrow(AisdlcException.refused("another feature's step is open\nline two")).when(human).precheckForce(FEATURE, null);
        html = mvc.perform(post(h.base() + "/progress/precheck").param("confirm", "yes")).andExpect(status().is(422))
                .andReturn().getResponse().getContentAsString();
        assertThat(html).contains("another feature&#39;s step is open line two");
    }

    // ---- done by hand ----

    @Test
    void doneByHandAsksFirstThenRecordsTheTask() throws Exception {
        String url = h.base() + "/progress/tasks/P1-T2/done-by-hand";
        String ask = mvc.perform(post(url)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(ask).contains("Record P1-T2 as done by you?", "action=\"" + url + "\"");
        verify(human, never()).taskDoneByHand(anyString(), anyString());

        mvc.perform(post(url).param("confirm", "yes")).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(h.base() + "/stages/8?result=task-done"));
        verify(human).taskDoneByHand(FEATURE, "P1-T2");
    }

    @Test
    void doneByHandRefusesABadTaskIdAndWhatTheJarRefuses() throws Exception {
        mvc.perform(post(h.base() + "/progress/tasks/..%2Fx/done-by-hand").param("confirm", "yes"))
                .andExpect(status().is4xxClientError());
        mvc.perform(post(h.base() + "/progress/tasks/%3Cb%3E/done-by-hand").param("confirm", "yes")).andExpect(status().is(422));
        doThrow(AisdlcException.refused("the tree has no green precheck")).when(human).taskDoneByHand(FEATURE, "P1-T2");
        String html = mvc.perform(post(h.base() + "/progress/tasks/P1-T2/done-by-hand").param("confirm", "yes"))
                .andExpect(status().is(422)).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("the tree has no green precheck");
    }

    @Test
    void anUnknownRepoOrFeatureIs404() throws Exception {
        mvc.perform(get("/r/000000000000/f/" + FEATURE + "/progress")).andExpect(status().isNotFound());
        mvc.perform(get("/r/" + h.repoId + "/f/not-started/progress")).andExpect(status().isNotFound());
        mvc.perform(post("/r/" + h.repoId + "/f/not-started/progress/precheck").param("confirm", "yes"))
                .andExpect(status().isNotFound());
    }
}
