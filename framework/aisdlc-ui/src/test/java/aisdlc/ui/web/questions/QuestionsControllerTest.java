package aisdlc.ui.web.questions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import aisdlc.ui.PageCollector;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.engine.Answer;
import aisdlc.engine.TestEnv;
import aisdlc.questions.NewQuestion;
import aisdlc.questions.Question;
import aisdlc.questions.QuestionService;
import aisdlc.runner.RunView;
import aisdlc.runner.StageRunner;
import aisdlc.ui.UiApplication;
import aisdlc.ui.UiRunners;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The grilling Q&amp;A screen (9.6; WP35), as a {@code @WebMvcTest} slice over a temp repo, with a mocked runner: an answer is
 * recorded as typed with the UI as its source; accept sets {@code assumption}; {@code answerFor} needs a name; the runner's
 * {@code answered} is called only for the open ask; export downloads the file and sets {@code exportedAt}; import reports
 * each list and refuses unknown IDs with nothing recorded; text from a question comes out escaped.
 */
@WebMvcTest(controllers = QuestionsController.class)
@ContextConfiguration(classes = UiApplication.class)
@Import(ScreenEnv.class)
class QuestionsControllerTest {

    /** The preview, and the markup contract of the Q&amp;A screen (UI redesign, step 0). */
    @RegisterExtension
    static final PageCollector PAGES = new PageCollector("questions");

    private static final String FEATURE = TestEnv.FEATURE;
    private static final String HOSTILE = "Is </script><script>alert(1)</script> allowed? <img src=x onerror=alert(1)>";

    @Autowired
    MockMvc mvc;
    @Autowired
    ScreenEnv.Holder h;
    @MockitoBean
    UiRunners runners;

    StageRunner runner;
    QuestionService questions;

    @BeforeEach
    void setUp() throws Exception {
        h.fresh();
        questions = h.env.questions();
        runner = mock(StageRunner.class);
        when(runners.forRepo(any())).thenReturn(runner);
        when(runner.view(FEATURE)).thenReturn(idle());
    }

    private RunView idle() {
        return new RunView(FEATURE, RunView.Status.IDLE, null, null, null, null, Instant.now(), null);
    }

    /** The run waits for the question {@code qid}: an {@code ask} without a type, step S-ASK. */
    private RunView waitingFor(String qid) {
        Answer a = new Answer();
        a.kind = Answer.ASK;
        a.id = "S-ASK";
        a.feature = FEATURE;
        a.ask = new Answer.Ask();
        a.ask.questionId = qid;
        return new RunView(FEATURE, RunView.Status.WAITING_FOR_DEVELOPER, a, null, null, null, Instant.now(), null);
    }

    private String add(String text, String answerer, boolean blocking, String stakes) {
        return questions.add(List.of(TestEnv.q(text, answerer, blocking, stakes))).get(0).id;
    }

    private String page() throws Exception {
        return PAGES.keep(h.base() + "/stages/4", mvc.perform(get(h.base() + "/stages/4")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    // ---- the page ----

    @Test
    void theOpenAskIsFirstAndMarked() throws Exception {
        String blocking = add("A blocking one?", "developer", true, "high");
        String other = add("A minor one?", "developer", false, "low");
        String open = add("The one the run waits for?", "developer", false, "low");
        when(runner.view(FEATURE)).thenReturn(waitingFor(open));

        String html = page();

        assertThat(html.indexOf("id=\"" + open + "\"")).isLessThan(html.indexOf("id=\"" + blocking + "\""));
        assertThat(html.indexOf("id=\"" + blocking + "\"")).isLessThan(html.indexOf("id=\"" + other + "\""));
        assertThat(html).containsOnlyOnce("The workflow is waiting for this answer.");
        assertThat(html).contains("Record my answer", "Accept the recommended answer");
        assertThat(html).doesNotContain("Compared with the assumption");
    }

    @Test
    void aQuestionTextComesOutEscaped() throws Exception {
        add(HOSTILE, "developer", false, "medium");
        String html = page();
        assertThat(html).contains("Is &lt;/script&gt;&lt;script&gt;alert(1)&lt;/script&gt; allowed? &lt;img src=x onerror=alert(1)&gt;");
        assertThat(html).doesNotContain("<script>alert").doesNotContain("<img src=x").doesNotContain("</script><script>");
    }

    @Test
    void theListsAreForYouForOthersAndAnswered() throws Exception {
        String dev = add("For the developer?", "developer", false, "medium");
        String ba = add("For the BA?", "ba", false, "medium");
        String api = add("For the API designer?", "api-designer", false, "medium");
        String done = add("Already answered?", "developer", false, "low");
        questions.answer(done, "Yes, as typed", null, aisdlc.questions.Answer.UI);

        String html = page();

        String forYou = between(html, "id=\"for-you\"", "id=\"for-others\"");
        String forOthers = between(html, "id=\"for-others\"", "id=\"answered\"");
        String answered = html.substring(html.indexOf("id=\"answered\""));
        assertThat(forYou).contains(dev).doesNotContain(ba).doesNotContain(done);
        assertThat(forOthers).contains(ba, api, "Not exported yet", "2 open, 0 exported, 0 answers received",
                "Export the open questions", "Record their answer");
        assertThat(answered).contains(done, "Yes, as typed", "Answered by developer", "source: developer, in the UI");
    }

    @Test
    void aLateAnswerFormAsksHowItComparesWithTheAssumption() throws Exception {
        add("Late?", "developer", false, "medium");
        h.env.setStage(7);
        String html = page();
        assertThat(html).contains("Compared with the assumption", "As assumed", "Different")
                .contains("You can still record an answer. It is a late answer");
    }

    @Test
    void anUnknownRepoOrAFeatureThatWasNotStartedIs404() throws Exception {
        mvc.perform(get("/r/000000000000/f/" + FEATURE + "/questions")).andExpect(status().isNotFound());
        mvc.perform(get("/r/" + h.repoId + "/f/not-started/questions")).andExpect(status().isNotFound());
        mvc.perform(get("/r/" + h.repoId + "/f/Not_A_Name/questions")).andExpect(status().isNotFound());
    }

    @Test
    void anUnknownResultCodeIsIgnoredAndAKnownOneShowsItsSentence() throws Exception {
        String known = mvc.perform(get(h.base() + "/stages/4?result=answered")).andReturn().getResponse().getContentAsString();
        assertThat(known).contains("Your answer is recorded.");
        String unknown = mvc.perform(get(h.base() + "/stages/4?result=%3Cb%3Ehi%3C/b%3E")).andReturn().getResponse()
                .getContentAsString();
        assertThat(unknown).doesNotContain("id=\"result\"").doesNotContain("<b>hi");
    }

    // ---- answering ----

    @Test
    void anAnswerIsRecordedAsTypedWithTheUiSource() throws Exception {
        String id = add("Which name?", "developer", false, "medium");
        String typed = "  Use  \"order-status\"  </b>\n  on two lines, as typed.  ";

        mvc.perform(post(h.base() + "/questions/" + id + "/answer").param("text", typed))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(h.base() + "/stages/4?result=answered"));

        Question q = questions.get(id).orElseThrow();
        assertThat(q.answer.text).isEqualTo(typed);
        assertThat(q.answer.by).isEqualTo("developer");
        assertThat(q.answer.source).isEqualTo(aisdlc.questions.Answer.UI).isEqualTo("developer, in the UI");
        assertThat(q.answer.vsAssumption).isNull();
        assertThat(q.status).isEqualTo(Question.OPEN);
    }

    @Test
    void aLateAnswerKeepsHowItComparesWithTheAssumption() throws Exception {
        String id = add("Late?", "developer", false, "medium");
        mvc.perform(post(h.base() + "/questions/" + id + "/answer").param("text", "No").param("vsAssumption", "different"))
                .andExpect(status().is3xxRedirection());
        assertThat(questions.get(id).orElseThrow().answer.vsAssumption).isEqualTo("different");

        String other = add("Late too?", "developer", false, "medium");
        mvc.perform(post(h.base() + "/questions/" + other + "/answer").param("text", "No").param("vsAssumption", "maybe"))
                .andExpect(status().is(422));
        assertThat(questions.get(other).orElseThrow().answer).isNull();
    }

    @Test
    void anEmptyAnswerIsRefusedWithStatus422AndTheTextStaysInItsForm() throws Exception {
        String id = add("Which name?", "developer", false, "medium");
        String html = mvc.perform(post(h.base() + "/questions/" + id + "/answer").param("text", "   "))
                .andExpect(status().is(422)).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("id=\"refusal\"", "the answer text must not be empty");
        assertThat(questions.get(id).orElseThrow().answer).isNull();
        verify(runner, never()).answered(anyString(), anyString());
    }

    @Test
    void aRefusalShowsTheTypedTextEscapedAndPutsNothingInTheAddress() throws Exception {
        String id = add("Which name?", "developer", false, "medium");
        String html = mvc.perform(post(h.base() + "/questions/" + id + "/answer").param("text", HOSTILE)
                        .param("vsAssumption", "bogus"))
                .andExpect(status().is(422))
                .andExpect(header().doesNotExist("Location")).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("must be as-assumed or different").doesNotContain("<img src=x");
        assertThat(html).contains("&lt;img src=x onerror=alert(1)&gt;");
    }

    @Test
    void anUnknownQuestionIsRefused() throws Exception {
        mvc.perform(post(h.base() + "/questions/GQ-099/answer").param("text", "x"))
                .andExpect(status().is(422));
        mvc.perform(post(h.base() + "/questions/GQ-099/accept")).andExpect(status().is(422));
    }

    @Test
    void acceptRecordsTheRecommendedAnswerAndSetsAssumption() throws Exception {
        String id = add("Which name?", "developer", true, "high");

        mvc.perform(post(h.base() + "/questions/" + id + "/accept"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(h.base() + "/stages/4?result=accepted"));

        Question q = questions.get(id).orElseThrow();
        assertThat(q.status).isEqualTo(Question.ASSUMPTION);
        assertThat(q.answer.text).isEqualTo(q.recommended);
        assertThat(q.answer.by).isEqualTo("developer");
        assertThat(q.answer.source).isEqualTo("developer, in the UI");
    }

    @Test
    void answerForNeedsTheNameOfTheAnswerer() throws Exception {
        String id = add("For the BA?", "ba", false, "medium");

        String html = mvc.perform(post(h.base() + "/questions/" + id + "/answer-for").param("text", "Thirty days")
                        .param("by", "  "))
                .andExpect(status().is(422)).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("needs the name of the person who gave it").contains("Thirty days");
        assertThat(questions.get(id).orElseThrow().answer).isNull();

        mvc.perform(post(h.base() + "/questions/" + id + "/answer-for").param("text", "Thirty days")
                        .param("by", "Priya Nair"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(h.base() + "/stages/4?result=recorded"));
        Question q = questions.get(id).orElseThrow();
        assertThat(q.answer.text).isEqualTo("Thirty days");
        assertThat(q.answer.by).isEqualTo("Priya Nair");
        assertThat(q.answer.source).isEqualTo("entered in the UI");
    }

    // ---- the runner ----

    @Test
    void theRunnersAnsweredIsCalledOnlyForTheOpenAsk() throws Exception {
        String open = add("The open ask?", "developer", false, "medium");
        String other = add("Another one?", "developer", false, "medium");
        String ba = add("For the BA?", "ba", false, "medium");
        when(runner.view(FEATURE)).thenReturn(waitingFor(open));

        mvc.perform(post(h.base() + "/questions/" + other + "/answer").param("text", "x")).andExpect(status().is3xxRedirection());
        mvc.perform(post(h.base() + "/questions/" + other + "/accept")).andExpect(status().is3xxRedirection());
        mvc.perform(post(h.base() + "/questions/" + ba + "/answer-for").param("text", "x").param("by", "Priya"))
                .andExpect(status().is3xxRedirection());
        verify(runner, never()).answered(anyString(), anyString());

        mvc.perform(post(h.base() + "/questions/" + open + "/answer").param("text", "Yes")).andExpect(status().is3xxRedirection());
        verify(runner).answered(FEATURE, "S-ASK");
    }

    @Test
    void acceptingTheOpenAskAlsoCarriesTheRunOn() throws Exception {
        String open = add("The open ask?", "developer", false, "medium");
        when(runner.view(FEATURE)).thenReturn(waitingFor(open));
        mvc.perform(post(h.base() + "/questions/" + open + "/accept")).andExpect(status().is3xxRedirection());
        verify(runner).answered(FEATURE, "S-ASK");
    }

    @Test
    void theRunnerIsLeftAloneWhenTheRunWaitsForADecisionOrNothing() throws Exception {
        String id = add("A question?", "developer", false, "medium");
        Answer decision = new Answer();
        decision.kind = Answer.ASK;
        decision.id = "S-DEC";
        decision.ask = new Answer.Ask();
        decision.ask.type = Answer.ASK_PATCH;
        decision.ask.questionId = id;
        when(runner.view(FEATURE)).thenReturn(new RunView(FEATURE, RunView.Status.WAITING_FOR_DEVELOPER, decision, null,
                null, null, Instant.now(), null));
        mvc.perform(post(h.base() + "/questions/" + id + "/answer").param("text", "x")).andExpect(status().is3xxRedirection());
        verify(runner, never()).answered(any(), any());
    }

    // ---- the decision on this page ----

    @Test
    void theOpenDecisionIsListedWithAFormToTheDecisionsEndpoint() throws Exception {
        h.env.setStage(4);
        Answer decision = new Answer();
        decision.kind = Answer.ASK;
        decision.id = "S-DEC";
        decision.ask = new Answer.Ask();
        decision.ask.type = Answer.ASK_PATCH;
        decision.ask.prompt = "Accept this patch?";
        decision.ask.detail = "- old\n+ <b>new</b>";
        decision.ask.choices = List.of(new Answer.Choice("accept", "Accept", false), new Answer.Choice("reject", "Reject", true));
        when(runner.view(FEATURE)).thenReturn(new RunView(FEATURE, RunView.Status.WAITING_FOR_DEVELOPER, decision, null,
                null, null, Instant.now(), null));

        String html = page();

        assertThat(html).contains("action=\"" + h.base() + "/decisions/S-DEC\"", "name=\"choice\"", "value=\"accept\"",
                "value=\"reject\"", "name=\"text\"", "Accept this patch?", "id=\"decision\"", "+ &lt;b&gt;new&lt;/b&gt;");
        assertThat(html).doesNotContain("<b>new</b>");
    }

    // ---- export and import ----

    @Test
    void exportDownloadsTheFileAndSetsExportedAt() throws Exception {
        String ba = add("For the BA?", "ba", false, "medium");
        add("For the developer?", "developer", false, "medium");
        assertThat(questions.get(ba).orElseThrow().exportedAt).isNull();

        var result = mvc.perform(post(h.base() + "/questions/export")).andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("attachment")))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("questions-" + FEATURE + ".md")))
                .andReturn().getResponse();

        assertThat(result.getContentType()).startsWith("text/markdown");
        String body = result.getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).contains("### " + ba, "Answered by:").doesNotContain("For the developer?");
        assertThat(questions.get(ba).orElseThrow().exportedAt).isNotNull();
        assertThat(page()).contains("1 open, 1 exported, 0 answers received");
    }

    @Test
    void exportWithNothingToExportIsRefused() throws Exception {
        add("For the developer?", "developer", false, "medium");
        mvc.perform(post(h.base() + "/questions/export")).andExpect(status().is(422));
    }

    private static MockMultipartFile file(String text) {
        return new MockMultipartFile("file", "returned.md", "text/markdown", text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void importReportsEachListAndRecordsTheAnswers() throws Exception {
        String a = add("First?", "ba", false, "medium");
        String b = add("Second?", "ba", false, "medium");
        String c = add("Third?", "api-designer", false, "medium");
        String d = add("Fourth?", "ba", false, "medium");
        String e = add("Fifth?", "ba", false, "medium");
        String returned = "# Questions\n\n"
                + "### " + a + ": First?\nAnswer: Thirty days\nAnswered by: Priya Nair\n\n"
                + "### " + b + ": Second?\nAnswer:\nAnswered by:\n\n"
                + "### " + c + ": Third?\nAnswer: A plain string\nAnswered by:\n\n"
                + "### " + d + ": Fourth?\nAnswer: Yes <b>bold</b>\nAnswered by: Omar\n";
        mvc.perform(multipart(h.base() + "/questions/import").file(file(returned))).andExpect(status().isOk());
        // the same file again: the first answer is unchanged now
        String html = mvc.perform(multipart(h.base() + "/questions/import").file(file(returned))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        String report = between(html, "id=\"import-report\"", "</article>");
        assertThat(report).contains("Imported", "Unchanged", "No answer yet", "Skipped");
        assertThat(between(html, "<dt>Unchanged</dt>", "<dt>No answer yet</dt>")).contains(a).contains(d);
        assertThat(between(html, "<dt>No answer yet</dt>", "<dt>Skipped</dt>")).contains(b);
        assertThat(between(html, "<dt>Skipped</dt>", "</dl>")).contains(c).contains("no &#39;Answered by&#39; name");
        Question qa = questions.get(a).orElseThrow();
        assertThat(qa.answer.text).isEqualTo("Thirty days");
        assertThat(qa.answer.by).isEqualTo("Priya Nair");
        assertThat(qa.answer.source).isEqualTo("import");
        assertThat(questions.get(b).orElseThrow().answer).isNull();
        assertThat(questions.get(c).orElseThrow().answer).isNull();
        assertThat(questions.get(e).orElseThrow().answer).isNull();
        assertThat(html).contains("Yes &lt;b&gt;bold&lt;/b&gt;").doesNotContain("<b>bold</b>");
        verify(runner, never()).answered(any(), any());
    }

    @Test
    void importRefusesAnUnknownIdAndRecordsNothing() throws Exception {
        String a = add("First?", "ba", false, "medium");
        String before = Files.readString(h.env.engine.paths().questionsJson(FEATURE));
        String returned = "### " + a + ": First?\nAnswer: Thirty days\nAnswered by: Priya\n\n"
                + "### GQ-099: Nobody asked\nAnswer: Whatever\nAnswered by: Priya\n";

        String html = mvc.perform(multipart(h.base() + "/questions/import").file(file(returned)))
                .andExpect(status().is(422)).andReturn().getResponse().getContentAsString();

        assertThat(html).contains("GQ-099", "Nothing was imported");
        assertThat(Files.readString(h.env.engine.paths().questionsJson(FEATURE))).isEqualTo(before);
        assertThat(questions.get(a).orElseThrow().answer).isNull();
    }

    @Test
    void importRefusesAMissingFileATooBigFileAndNonUtf8() throws Exception {
        add("First?", "ba", false, "medium");
        mvc.perform(multipart(h.base() + "/questions/import").file(new MockMultipartFile("file", "x.md", "text/markdown",
                new byte[0]))).andExpect(status().is(422));
        mvc.perform(multipart(h.base() + "/questions/import").file(new MockMultipartFile("file", "x.md", "text/markdown",
                new byte[(int) QuestionsController.MAX_UPLOAD_BYTES + 1]))).andExpect(status().is(422));
        mvc.perform(multipart(h.base() + "/questions/import").file(new MockMultipartFile("file", "x.md", "text/markdown",
                new byte[] {(byte) 0xC3, 0x28}))).andExpect(status().is(422));
        mvc.perform(multipart(h.base() + "/questions/import")).andExpect(status().is(422));
    }

    @Test
    void anAnswerChangesNothingOfTheStateButItsHistory() throws Exception {
        // the answer goes to questions.json and questions.md; the state gains one event that names it (UI redesign, step 5)
        String id = add("Which name?", "developer", false, "medium");
        FeatureState before = h.env.state();
        mvc.perform(post(h.base() + "/questions/" + id + "/answer").param("text", "x")).andExpect(status().is3xxRedirection());
        FeatureState after = h.env.state();
        assertThat(after.history).hasSize(before.history.size() + 1);
        FeatureState.HistoryEntry e = after.history.remove(after.history.size() - 1);
        assertThat(e.event).isEqualTo("question.answered");
        assertThat(e.detail).containsEntry("id", id).containsEntry("by", "developer").doesNotContainValue("x");
        after.revision = before.revision;
        after.updatedAt = before.updatedAt;
        assertThat(Json.compact(after)).isEqualTo(Json.compact(before));
    }

    // ---- slice 2: the two tracks and the tech lead (6.1, 6.8) ----

    private String addOn(String text, String answerer, String track, List<String> notes) {
        return questions.add(List.of(new NewQuestion(text, "why " + text, "recommended " + text, answerer, false,
                "medium", null, null, notes, track))).get(0).id;
    }

    private String page(String track) throws Exception {
        return PAGES.keep(h.base() + "/stages/4?track=" + track, mvc.perform(get(h.base() + "/stages/4").param("track", track))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    @Test
    void eachQuestionShowsItsTrackAndTheFilterShowsOneTrackWithPlainLinks() throws Exception {
        String fn = add("A functional one?", "developer", false, "medium");
        String tech = addOn("A technical one?", "developer", Question.TECHNICAL, null);

        String all = page();
        assertThat(between(all, "id=\"" + fn + "\"", "</article>")).contains(">Functional<");
        assertThat(between(all, "id=\"" + tech + "\"", "</article>")).contains(">Technical<");
        String filter = between(all, "id=\"track-filter\"", "</div>");
        assertThat(filter).contains("Both 2", "Functional 1", "Technical 1",
                "href=\"" + h.base() + "/stages/4\"", "href=\"" + h.base() + "/stages/4?track=functional\"",
                "href=\"" + h.base() + "/stages/4?track=technical\"", "aria-current=\"page\"");

        String technical = page("technical");
        assertThat(technical).contains("id=\"" + tech + "\"").doesNotContain("id=\"" + fn + "\"");
        assertThat(between(technical, "id=\"track-filter\"", "</div>")).containsPattern("aria-current=\"page\"[^>]*>Technical 1<");
        String functional = page("functional");
        assertThat(functional).contains("id=\"" + fn + "\"").doesNotContain("id=\"" + tech + "\"");
        // anything else shows every question, and is not echoed
        String other = page("<script>alert(1)</script>");
        assertThat(other).contains("id=\"" + fn + "\"", "id=\"" + tech + "\"").doesNotContain("alert(1)");
    }

    @Test
    void theQuestionTheRunWaitsForIsShownWhateverTheFilter() throws Exception {
        String open = add("The one the run waits for?", "developer", false, "low");
        addOn("A technical one?", "developer", Question.TECHNICAL, null);
        when(runner.view(FEATURE)).thenReturn(waitingFor(open));
        assertThat(page("technical")).contains("id=\"" + open + "\"", "The workflow is waiting for this answer.");
    }

    @Test
    void aQuestionForTheTechLeadIsAnsweredForWithTheirNameAndExported() throws Exception {
        String note = new aisdlc.engine.GatherInputs(h.env.engine).noteAdd(FEATURE, "Use the shared pool.",
                aisdlc.questions.Notes.UI).id();
        String tl = addOn("Which pool size?", Question.TECH_LEAD, Question.TECHNICAL, List.of(note));

        String html = page();
        String forOthers = between(html, "id=\"for-others\"", "id=\"answered\"");
        assertThat(forOthers).contains("For a BA, an API designer or a tech lead", tl, "for: tech-lead",
                ">Technical<", "href=\"" + h.base() + "/stages/1#" + note + "\"", "Who gave the answer (the name of the tech lead)",
                "action=\"" + h.base() + "/questions/" + tl + "/answer-for\"", "Export the open questions");

        String body = mvc.perform(post(h.base() + "/questions/export")).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).contains("### " + tl, "Which pool size?");
        assertThat(questions.get(tl).orElseThrow().exportedAt).isNotNull();

        mvc.perform(post(h.base() + "/questions/" + tl + "/answer-for").param("text", "Ten connections.")
                        .param("by", "Priya, tech lead"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(h.base() + "/stages/4?result=recorded"));
        Question q = questions.get(tl).orElseThrow();
        assertThat(q.answer.text).isEqualTo("Ten connections.");
        assertThat(q.answer.by).isEqualTo("Priya, tech lead");
        assertThat(page()).contains("0 open, 0 exported, 1 answer received");
    }

    private static String between(String s, String from, String to) {
        int a = s.indexOf(from);
        assertThat(a).as("'" + from + "' in the page").isGreaterThanOrEqualTo(0);
        int b = s.indexOf(to, a + from.length());
        return s.substring(a, b < 0 ? s.length() : b);
    }
}
