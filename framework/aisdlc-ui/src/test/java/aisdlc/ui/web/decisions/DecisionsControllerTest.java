package aisdlc.ui.web.decisions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import aisdlc.engine.Answer;
import aisdlc.engine.TestEnv;
import aisdlc.runner.RunView;
import aisdlc.runner.StageRunner;
import aisdlc.ui.UiApplication;
import aisdlc.ui.UiRunners;
import aisdlc.ui.web.questions.ScreenEnv;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The decisions endpoint (WP35, with WP34's timeline panel): {@code choose} gets the choice and the text; a choice that
 * needs a text and has none is refused before the runner is called; a refusal is the Q&amp;A screen with status 422 and one
 * line; a success goes to the timeline with {@code ?result=decided}.
 */
@WebMvcTest(controllers = DecisionsController.class)
@ContextConfiguration(classes = UiApplication.class)
@Import(ScreenEnv.class)
class DecisionsControllerTest {

    private static final String FEATURE = TestEnv.FEATURE;
    private static final String STEP = "S-DEC";

    @Autowired
    MockMvc mvc;
    @Autowired
    ScreenEnv.Holder h;
    @MockitoBean
    UiRunners runners;

    StageRunner runner;

    @BeforeEach
    void setUp() throws Exception {
        h.fresh();
        runner = mock(StageRunner.class);
        when(runners.forRepoId(h.repoId)).thenReturn(runner);
        when(runner.view(FEATURE)).thenReturn(waitingForDecision());
    }

    private RunView waitingForDecision() {
        Answer a = new Answer();
        a.kind = Answer.ASK;
        a.id = STEP;
        a.feature = FEATURE;
        a.ask = new Answer.Ask();
        a.ask.type = Answer.ASK_PATCH;
        a.ask.prompt = "Accept the patch for D-003?";
        a.ask.detail = "+ <i>added</i>";
        a.ask.choices = List.of(new Answer.Choice("accept", "Accept", false), new Answer.Choice("reject", "Reject", true));
        return new RunView(FEATURE, RunView.Status.WAITING_FOR_DEVELOPER, a, null, null, null, Instant.now(), null);
    }

    private String url() {
        return h.base() + "/decisions/" + STEP;
    }

    @Test
    void chooseGetsTheChoiceAndTheTextAndTheBrowserGoesToTheTimeline() throws Exception {
        mvc.perform(post(url()).param("choice", "reject").param("text", "The wording is wrong, <b>sorry</b>"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(h.base() + "/?result=decided"));
        verify(runner).choose(FEATURE, STEP, "reject", "The wording is wrong, <b>sorry</b>");
    }

    @Test
    void aChoiceThatNeedsNoTextGoesThroughWithoutOne() throws Exception {
        mvc.perform(post(url()).param("choice", "accept")).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(h.base() + "/?result=decided"));
        verify(runner).choose(FEATURE, STEP, "accept", null);
    }

    @Test
    void aChoiceThatNeedsATextIsRefusedWithoutOneAndTheRunnerIsNotCalled() throws Exception {
        for (String text : new String[] {null, "", "   "}) {
            var request = post(url()).param("choice", "reject");
            if (text != null) {
                request.param("text", text);
            }
            String html = mvc.perform(request).andExpect(status().is(422)).andExpect(header().doesNotExist("Location"))
                    .andReturn().getResponse().getContentAsString();
            assertThat(html).contains("id=\"refusal\"", "needs a text");
            // the page it renders is the Q&A screen, with the open decision still in it
            assertThat(html).contains("action=\"" + url() + "\"", "Accept the patch for D-003?");
        }
        verify(runner, never()).choose(any(), any(), any(), any());
    }

    @Test
    void aChoiceThatIsNotOfferedIsRefused() throws Exception {
        mvc.perform(post(url()).param("choice", "approve-everything")).andExpect(status().is(422));
        mvc.perform(post(url())).andExpect(status().is(422));
        verify(runner, never()).choose(any(), any(), any(), any());
    }

    @Test
    void aStepThatIsNotTheOpenDecisionIsRefused() throws Exception {
        mvc.perform(post(h.base() + "/decisions/S-OTHER").param("choice", "accept")).andExpect(status().is(422));

        when(runner.view(FEATURE)).thenReturn(
                new RunView(FEATURE, RunView.Status.IDLE, null, null, null, null, Instant.now(), null));
        String html = mvc.perform(post(url()).param("choice", "accept")).andExpect(status().is(422)).andReturn().getResponse()
                .getContentAsString();
        assertThat(html).contains("not open any more");

        Answer question = new Answer();
        question.kind = Answer.ASK;
        question.id = STEP;
        question.ask = new Answer.Ask();
        question.ask.questionId = "GQ-001";
        when(runner.view(FEATURE)).thenReturn(new RunView(FEATURE, RunView.Status.WAITING_FOR_DEVELOPER, question, null, null,
                null, Instant.now(), null));
        mvc.perform(post(url()).param("choice", "accept")).andExpect(status().is(422));
        verify(runner, never()).choose(any(), any(), any(), any());
    }

    @Test
    void aRefusalShowsTheTextEscapedAndNeverPutsItInTheAddress() throws Exception {
        String html = mvc.perform(post(url()).param("choice", "<img src=x onerror=alert(1)>"))
                .andExpect(status().is(422)).andExpect(header().doesNotExist("Location")).andReturn().getResponse()
                .getContentAsString();
        assertThat(html).doesNotContain("<img src=x").contains("+ &lt;i&gt;added&lt;/i&gt;").doesNotContain("<i>added");
    }

    @Test
    void anUnknownRepoOrFeatureIs404() throws Exception {
        mvc.perform(post("/r/000000000000/f/" + FEATURE + "/decisions/" + STEP).param("choice", "accept"))
                .andExpect(status().isNotFound());
        mvc.perform(post("/r/" + h.repoId + "/f/not-started/decisions/" + STEP).param("choice", "accept"))
                .andExpect(status().isNotFound());
        mvc.perform(get(url())).andExpect(status().is(405));
    }
}
