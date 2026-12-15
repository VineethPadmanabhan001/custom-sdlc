package aisdlc.ui.web.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import aisdlc.core.FeatureState;
import aisdlc.engine.HumanActions;
import aisdlc.engine.KnowledgeWaivers;
import aisdlc.engine.ReviewFindings;
import aisdlc.runner.RunView;
import aisdlc.runner.StageRunner;
import aisdlc.ui.UiApplication;
import aisdlc.ui.UiEngines;
import aisdlc.ui.UiRunners;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.AdditionalAnswers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * <b>Waive</b> (slice 2, 8.7; DD-28, D-073), {@code POST .../knowledge/waive}, as a {@code @WebMvcTest} slice over the
 * knowledge world with a mocked runner. The buttons' {@link HumanActions} is a mock that calls the real one (on the repo's
 * engine), so the waiver is the jar's and each call can be checked. A waiver for the feature, for a task, and for one rule
 * (which closes the finding); the confirmation page; each refusal (422 with the message and the reason as typed, escaped);
 * refused while a step runs; nothing written by the controller itself.
 */
@WebMvcTest(controllers = KnowledgeController.class)
@ContextConfiguration(classes = UiApplication.class)
@Import(KnowledgeEnv.class)
class KnowledgeWaiveTest {

    private static final String F = KnowledgeEnv.F;

    /** The preview of the confirmation (UI redesign; the "waive a team rule" mock-up). */
    @org.junit.jupiter.api.extension.RegisterExtension
    static final aisdlc.ui.PageCollector PAGES = new aisdlc.ui.PageCollector();

    @Autowired
    MockMvc mvc;
    @Autowired
    KnowledgeEnv.World w;
    @Autowired
    UiEngines engines;
    @MockitoBean
    UiRunners runners;

    StageRunner runner;
    HumanActions actions;

    @BeforeEach
    void setUp() throws Exception {
        w.full(8);
        runner = mock(StageRunner.class);
        when(runners.forRepo(any())).thenReturn(runner);
        when(runners.forRepoId(anyString())).thenReturn(runner);
        when(runner.view(F)).thenReturn(view(RunView.Status.IDLE));
        HumanActions real = new HumanActions(w.env.engine);
        actions = engines.perRepo(w.env.root, HumanActions.class,
                e -> mock(HumanActions.class, AdditionalAnswers.delegatesTo(real)));
        reset(actions); // stubbing and calls of the last test go; it still calls the real one
    }

    private static RunView view(RunView.Status status) {
        return new RunView(F, status, null, null, null, null, Instant.now(), null);
    }

    private MockHttpServletRequestBuilder waive(String id, String reason) {
        MockHttpServletRequestBuilder b = post(w.base() + "/knowledge/waive");
        if (id != null) {
            b.param("id", id);
        }
        if (reason != null) {
            b.param("reason", reason);
        }
        return b;
    }

    private MvcResult send(MockHttpServletRequestBuilder b) throws Exception {
        return mvc.perform(b).andReturn();
    }

    private static String body(MvcResult r) throws Exception {
        return r.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private FeatureState.Knowledge knowledge() {
        return w.state().knowledge;
    }

    // ---- the confirmation (B-12) ----

    @Test
    void withoutConfirmTheServerAsksFirstWithTheSameFieldsAndRecordsNothing() throws Exception {
        MvcResult r = send(waive("resilience.timeouts", "no back-end call here").param("task", "P1-T2")
                .param("back", "plan"));
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        String html = PAGES.keep(w.base() + "/knowledge/waive", body(r));
        assertThat(html).contains("Please confirm", "Waive resilience.timeouts for task P1-T2?",
                "action=\"" + w.base() + "/knowledge/waive\"", "name=\"id\" value=\"resilience.timeouts\"",
                "name=\"task\" value=\"P1-T2\"", "name=\"back\" value=\"plan\"", "name=\"confirm\" value=\"yes\"",
                "name=\"reason\" rows=\"3\" required>no back-end call here</textarea>",
                "href=\"" + w.base() + "/stages/6\"", "Back to Plan, without waiving", "What it covers", "Owner");
        assertThat(html).doesNotContain("name=\"rule\"").doesNotContain("id=\"refusal\"");
        assertThat(knowledge().waivers).isEmpty();
        verify(actions, never()).knowledgeWaive(anyString(), anyString(), anyString(), any(), any());

        // a rule waiver says it closes the findings that cite the rule
        String rule = body(send(waive("security.endpoint-auth", "the gateway checks it").param("task", "P1-T2")
                .param("rule", "M2").param("back", "progress")));
        assertThat(rule).contains("Waive rule M2 of security.endpoint-auth for task P1-T2?", "The rule", "Owner",
                "The open review findings that cite this rule are closed", "name=\"rule\" value=\"M2\"");
        // and a feature waiver names the whole feature
        assertThat(body(send(waive("integration.carrier-gateway", "a false match").param("back", "clarifications"))))
                .contains("Waive integration.carrier-gateway for the whole feature?");
    }

    // ---- the three scopes ----

    @Test
    void aFeatureWaiverFromTheClarificationsPageIsRecordedAndGoesBackThere() throws Exception {
        mvc.perform(waive("integration.carrier-gateway", "  the design names another gateway ").param("back",
                        "clarifications").param("confirm", "yes"))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", w.base() + "/stages/5?result=waived"));
        verify(actions).knowledgeWaive(F, "integration.carrier-gateway", "the design names another gateway", null, null);
        FeatureState.Waiver waiver = knowledge().waivers.get(0);
        assertThat(waiver.id).isEqualTo("integration.carrier-gateway");
        assertThat(waiver.task).isNull();
        assertThat(waiver.rule).isNull();
        assertThat(waiver.reason).isEqualTo("the design names another gateway");
        assertThat(w.state().history).anyMatch(h -> KnowledgeWaivers.EVENT.equals(h.event));
    }

    @Test
    void aTaskWaiverFromThePlanPageIsRecordedForThatTask() throws Exception {
        mvc.perform(waive("resilience.timeouts", "no back-end call in this task").param("task", "P1-T2")
                        .param("back", "plan").param("confirm", "yes"))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", w.base() + "/stages/6?result=waived"));
        assertThat(knowledge().waivers).extracting(x -> x.id + " " + x.task + " " + x.rule)
                .containsExactly("resilience.timeouts P1-T2 null");
    }

    @Test
    void aRuleWaiverFromProgressClosesTheFindingThatCitesIt() throws Exception {
        mvc.perform(waive("security.endpoint-auth", "the gateway denies by default").param("task", "P1-T2")
                        .param("rule", "M2").param("back", "progress").param("confirm", "yes"))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", w.base() + "/stages/8?result=waived"));
        verify(actions).knowledgeWaive(F, "security.endpoint-auth", "the gateway denies by default", "P1-T2", "M2");
        assertThat(knowledge().waivers).extracting(x -> x.id + " " + x.task + " " + x.rule)
                .containsExactly("security.endpoint-auth P1-T2 M2");
        ReviewFindings f = ReviewFindings.read(w.env.engine.paths(), F, "P1");
        assertThat(f.findings).extracting(x -> x.id + " " + x.status).containsExactly("F-1 resolved", "F-2 open",
                "F-3 open", "F-4 resolved");
    }

    @Test
    void aBackValueThatIsNotOneOfTheThreePagesGoesToProgress() throws Exception {
        mvc.perform(waive("resilience.timeouts", "not here").param("task", "P1-T2").param("back", "https://example.org/")
                        .param("confirm", "yes"))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", w.base() + "/stages/8?result=waived"));
        mvc.perform(waive("resilience.timeouts", "not here either").param("task", "P1-T1").param("confirm", "yes"))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", w.base() + "/stages/8?result=waived"));
    }

    // ---- refusals: 422 with the page, the message and what was typed ----

    @Test
    void anEmptyReasonOrNoSkillIsRefusedBeforeAnything() throws Exception {
        MvcResult r = send(waive("resilience.timeouts", "   ").param("task", "P1-T2").param("back", "plan")
                .param("confirm", "yes"));
        assertThat(r.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(r)).contains("id=\"refusal\"", "a waiver needs a reason: it is recorded with the waiver",
                "name=\"id\" value=\"resilience.timeouts\"", "name=\"task\" value=\"P1-T2\"", "name=\"back\" value=\"plan\"");
        r = send(waive(null, "a reason").param("confirm", "yes"));
        assertThat(r.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(r)).contains("name the skill to waive");
        // without confirm too: nothing to confirm
        assertThat(send(waive("resilience.timeouts", "")).getResponse().getStatus()).isEqualTo(422);
        verify(actions, never()).knowledgeWaive(anyString(), anyString(), anyString(), any(), any());
        assertThat(knowledge().waivers).isEmpty();
    }

    @Test
    void anUnknownSkillTaskOrRuleIsTheJarsRefusalWithTheTextAsTyped() throws Exception {
        MvcResult r = send(waive("nothing.here", "a reason " + KnowledgeEnv.HOSTILE).param("confirm", "yes"));
        assertThat(r.getResponse().getStatus()).isEqualTo(422);
        String html = body(r);
        assertThat(html).contains("no skill nothing.here is in the knowledge catalogue");
        assertThat(html).contains("required>a reason &lt;/script&gt;&lt;script&gt;alert(1)&lt;/script&gt;&lt;img src=x "
                + "onerror=alert(1)&gt;</textarea>");
        assertThat(html).doesNotContain("<script>alert(1)").doesNotContain("<img src=x");

        r = send(waive(KnowledgeEnv.HOSTILE, "a reason").param("confirm", "yes"));
        assertThat(r.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(r)).contains("is not a microskill ID").doesNotContain("<img src=x").doesNotContain("<script>alert");

        r = send(waive("resilience.timeouts", "a reason").param("task", "P9-T9").param("confirm", "yes"));
        assertThat(r.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(r)).contains("--task P9-T9: plan.md has no such task");

        r = send(waive("security.endpoint-auth", "a reason").param("task", "P1-T2").param("rule", "M99")
                .param("confirm", "yes"));
        assertThat(r.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(r)).contains("security.endpoint-auth has no rule M99");
        assertThat(knowledge().waivers).isEmpty();
    }

    @Test
    void anOpenAgentStepIsTheJarsRefusal() throws Exception {
        w.env.engine.store().update(F, s -> {
            s.openStep = new FeatureState.OpenStep();
            s.openStep.id = "S-0042";
            s.openStep.kind = "agent";
            s.openStep.leaseUntil = "2099-01-01T00:00:00Z";
        });
        MvcResult r = send(waive("resilience.timeouts", "a reason").param("task", "P1-T2").param("confirm", "yes"));
        assertThat(r.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(r)).contains("an agent step is open (S-0042)", "human-only");
        verify(actions).knowledgeWaive(F, "resilience.timeouts", "a reason", "P1-T2", null);
        assertThat(knowledge().waivers).isEmpty();
    }

    @Test
    void whileAStepRunsTheWaiverIsRefusedAndTheJarIsNotCalled() throws Exception {
        when(runner.view(F)).thenReturn(view(RunView.Status.AGENT_RUNNING));
        MvcResult r = send(waive("resilience.timeouts", "a reason").param("task", "P1-T2").param("confirm", "yes"));
        assertThat(r.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(r)).contains("a step of order-status is running");
        verify(actions, never()).knowledgeWaive(anyString(), anyString(), anyString(), any(), any());
        assertThat(knowledge().waivers).isEmpty();
    }

    @Test
    void anUnknownRepoOrFeatureIs404() throws Exception {
        mvc.perform(post("/r/000000000000/f/" + F + "/knowledge/waive").param("id", "resilience.timeouts")
                .param("reason", "x").param("confirm", "yes")).andExpect(status().isNotFound());
        mvc.perform(post("/r/" + w.repoId + "/f/not-started/knowledge/waive").param("id", "resilience.timeouts")
                .param("reason", "x").param("confirm", "yes")).andExpect(status().isNotFound());
    }
}
