package aisdlc.ui.web.inputs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import aisdlc.ui.PageCollector;
import aisdlc.core.TextFiles;
import aisdlc.engine.GatherInputs;
import aisdlc.engine.HumanActions;
import aisdlc.engine.TestEnv;
import aisdlc.ingest.InputService;
import aisdlc.questions.NewQuestion;
import aisdlc.questions.Notes;
import aisdlc.questions.Question;
import aisdlc.runner.RunView;
import aisdlc.runner.StageRunner;
import aisdlc.ui.TestUi;
import aisdlc.ui.UiApplication;
import aisdlc.ui.UiEngines;
import aisdlc.ui.UiRunners;
import aisdlc.ui.web.questions.ScreenEnv;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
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
 * The Inputs screen (slice 2, 6.8; DD-26), as a {@code @WebMvcTest} slice over a temp repo with a mocked runner. The
 * buttons' {@link HumanActions} is a mock that calls the real one (on the repo's engine) unless a test says otherwise,
 * so the files are the jar's and each call can be checked. The one list (the design, each source, each note); each form's
 * confirmation, success and refusal (422 with the message and the typed text, escaped); every action refused while a step
 * runs; nothing written by the controller itself.
 */
@WebMvcTest(controllers = InputsController.class)
@ContextConfiguration(classes = UiApplication.class)
@Import(ScreenEnv.class)
class InputsControllerTest {

    /** The preview of the Inputs screen (UI redesign, step 0); no markup contract of its own. */
    @RegisterExtension
    static final PageCollector PAGES = new PageCollector();

    private static final String FEATURE = TestEnv.FEATURE;
    private static final String HOSTILE = "</script><script>alert(1)</script><img src=x onerror=alert(1)>";

    @Autowired
    MockMvc mvc;
    @Autowired
    ScreenEnv.Holder h;
    @Autowired
    UiEngines engines;
    @MockitoBean
    UiRunners runners;

    StageRunner runner;
    HumanActions actions;
    Path files;

    @BeforeEach
    void setUp() throws Exception {
        h.fresh();
        Path dir = h.env.featureDir();
        TestUi.deleteTree(dir.resolve("inputs"));
        TestUi.deleteTree(dir.resolve("design"));
        Files.deleteIfExists(dir.resolve("notes.md"));
        h.env.engine.store().update(FEATURE, s -> {
            s.inputs = null;
            s.ingest = null;
            s.stage = 1;
        });
        files = h.tmp.resolve("files-" + System.nanoTime());
        Files.createDirectories(files);

        runner = mock(StageRunner.class);
        when(runners.forRepo(any())).thenReturn(runner);
        when(runners.forRepoId(anyString())).thenReturn(runner);
        when(runner.view(FEATURE)).thenReturn(view(RunView.Status.IDLE));
        HumanActions real = new HumanActions(h.env.engine);
        actions = engines.perRepo(h.env.root, HumanActions.class,
                e -> mock(HumanActions.class, AdditionalAnswers.delegatesTo(real)));
        reset(actions); // stubbing and calls of the last test go; it still calls the real one
    }

    private static RunView view(RunView.Status status) {
        return new RunView(FEATURE, status, null, null, null, null, Instant.now(), null);
    }

    private String base() {
        return h.base() + "/inputs";
    }

    /** Stage 1's page, which shows the inputs. */
    private String stage() {
        return h.base() + "/stages/1";
    }

    private String page() throws Exception {
        return PAGES.keep(stage(), mvc.perform(get(stage())).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
    }

    private MvcResult send(MockHttpServletRequestBuilder req) throws Exception {
        return mvc.perform(req).andReturn();
    }

    private static String body(MvcResult r) throws Exception {
        return r.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private Path md(String name, String text) {
        Path p = files.resolve(name);
        TextFiles.write(p, text);
        return p;
    }

    private GatherInputs inputs() {
        return new GatherInputs(h.env.engine);
    }

    private void assertConfirmation(MvcResult r, String action, String... fields) throws Exception {
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        String html = body(r);
        assertThat(html).contains("Please confirm", "action=\"" + base() + "/" + action + "\"",
                "name=\"confirm\" value=\"yes\"");
        assertThat(html).contains(fields);
    }

    // ---- the list ----

    @Test
    void theListShowsTheDesignEachSourceAndEachNote() throws Exception {
        h.env.ingest();
        Path spec = md("interface.md", "# Interface\n\nThe call takes an id.\n\n## Errors\n\nIt answers 404.\n");
        inputs().addFiles(FEATURE, List.of(spec.toString()), "technical", null, h.env.root);
        Path gone = md("old-notes.txt", "Some text.\n");
        inputs().addFiles(FEATURE, List.of(gone.toString()), "functional", null, h.env.root);
        Files.delete(gone);
        TextFiles.write(spec, "# Interface\n\nThe call takes a key.\n");
        String long1 = "Line one " + HOSTILE + "\nLine two\nLine three\nLine four, not in the first lines";
        String dn1 = inputs().noteAdd(FEATURE, long1, Notes.UI).id();
        String dn2 = inputs().noteAdd(FEATURE, "A wrong note.", Notes.UI).id();
        inputs().noteWithdraw(FEATURE, dn2, "the team said no");

        String html = page();

        String design = between(html, "id=\"design\"", "</tr>");
        assertThat(design).contains("order-status-api-design.docx", ">Design<").containsPattern(">\\d+ sections, \\d+ tables?")
                .as("the start of its fingerprint").containsPattern("class=\"mono\">[0-9a-f]{7}<");
        String source = between(html, "id=\"source-interface\"", "</tr>");
        assertThat(source).contains(">interface<", ">Text<", ">Technical<", spec.toString(), ">2 sections<",
                "changed since it was added", "action=\"" + base() + "/remove\"", "name=\"name\" value=\"interface\"",
                "data-confirm=");
        assertThat(between(html, "id=\"source-old-notes\"", "</tr>")).contains(">Functional<", ">Text<",
                "no longer at its path");

        String note1 = between(html, "id=\"" + dn1 + "\"", "</article>");
        assertThat(note1).contains("developer, in the UI", "Line three", "The whole note",
                "Line four, not in the first lines", "action=\"" + base() + "/withdraw\"",
                "name=\"id\" value=\"" + dn1 + "\"", "name=\"reason\"").doesNotContain(">Withdrawn<");
        assertThat(between(note1, "class=\"note-text\"", "</div>")).doesNotContain("Line four");
        String note2 = between(html, "id=\"" + dn2 + "\"", "</article>");
        assertThat(note2).contains(">Withdrawn<", "the team said no").doesNotContain("/withdraw\"");

        // escaped, and the forms are there
        assertThat(html).contains("&lt;/script&gt;&lt;script&gt;alert(1)&lt;/script&gt;")
                .doesNotContain("<script>alert").doesNotContain("<img src=x");
        assertThat(html).contains("action=\"" + base() + "/design\"", "action=\"" + base() + "/add\"",
                "action=\"" + base() + "/url\"", "action=\"" + base() + "/note\"");
        assertThat(between(html, "action=\"" + base() + "/add\"", "</form>"))
                .contains("<option value=\"both\" selected=\"selected\">Functional and technical</option>", "name=\"name\"");
        // stage 1, not yet said complete: the button is in "Your turn"
        assertThat(between(html, "id=\"current\"", "</section>")).contains("action=\"" + h.base() + "/human/input-done\"",
                "Inputs are complete");
    }

    @Test
    void anEmptyFeatureSaysSoAndAfterInputDoneTheButtonGoes() throws Exception {
        String html = page();
        assertThat(html).contains("No design document yet.", "No other document yet.", "No note yet.", "class=\"human-input-done\"");
        inputs().noteAdd(FEATURE, "Use the shared pool.", Notes.UI);
        inputs().done(FEATURE);
        html = page();
        assertThat(html).contains("Start this stage.").doesNotContain("class=\"human-input-done\"");
    }

    @Test
    void anUnknownFeatureIs404AndAnUnknownResultCodeIsIgnored() throws Exception {
        mvc.perform(get("/r/" + h.repoId + "/f/no-such-feature/inputs")).andExpect(status().isNotFound());
        mvc.perform(get("/r/000000000000/f/" + FEATURE + "/inputs")).andExpect(status().isNotFound());
        assertThat(body(send(get(stage()).param("result", "<b>x</b>")))).doesNotContain("<b>x</b>")
                .doesNotContain("&lt;b&gt;x");
        assertThat(body(send(get(stage()).param("result", "note-added")))).contains("The note was added.");
    }

    // ---- the design's path ----

    @Test
    void theDesignsPathIngestsTheDesignAfterAConfirmation() throws Exception {
        Path docx = h.env.resource("order-status-api-design.docx");
        MvcResult ask = send(post(base() + "/design").param("path", "\"" + docx + "\""));
        assertConfirmation(ask, "design", "name=\"path\" value=\"" + docx + "\"");
        assertThat(h.env.engine.paths().designManifest(FEATURE)).doesNotExist();

        mvc.perform(post(base() + "/design").param("path", "\"" + docx + "\"").param("confirm", "yes"))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", stage() + "?result=design-ingested"));
        verify(actions).ingest(FEATURE, docx);
        assertThat(h.env.engine.paths().designManifest(FEATURE)).isRegularFile();
        assertThat(h.env.state().ingest.source).isEqualTo("order-status-api-design.docx");
        assertThat(body(send(get(stage()).param("result", "design-ingested")))).contains("The design was read in.");
    }

    @Test
    void theDesignsPathIsRefusedWhenEmptyOrMissing() throws Exception {
        MvcResult empty = send(post(base() + "/design").param("path", "  ").param("confirm", "yes"));
        assertThat(empty.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(empty)).contains("give the path of the design (.docx) on this machine");

        // a path this machine cannot have (on Windows) or a file that is not there: refused, the text escaped
        String missing = files + java.io.File.separator + "no-such-" + HOSTILE + ".docx";
        MvcResult r = send(post(base() + "/design").param("path", missing).param("confirm", "yes"));
        assertThat(r.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(r)).contains("id=\"refusal\"").doesNotContain("<script>alert").doesNotContain("<img src=x");
        assertThat(between(body(r), "id=\"design-path\"", ">")).contains("no-such-&lt;/script&gt;");
        assertThat(h.env.engine.paths().designManifest(FEATURE)).doesNotExist();
    }

    // ---- Add a file or folder ----

    @Test
    void addAFolderAsksFirstThenShowsWhatWasAddedAndWhatWasSkipped() throws Exception {
        Path folder = Files.createDirectories(files.resolve("agreements"));
        TextFiles.write(folder.resolve("limits.md"), "# Limits\n\nAt most 10 calls a second.\n");
        TextFiles.write(folder.resolve("glossary.txt"), "Order: what the customer buys.\n");
        Files.writeString(folder.resolve("old.doc"), "not a docx");

        MvcResult ask = send(post(base() + "/add").param("path", "  \"" + folder + "\"  ").param("kind", "technical"));
        assertConfirmation(ask, "add", "name=\"path\" value=\"" + folder + "\"", "name=\"kind\" value=\"technical\"");
        assertThat(inputs().list(FEATURE)).isEmpty();

        MvcResult r = send(post(base() + "/add").param("path", folder.toString()).param("kind", "technical")
                .param("confirm", "yes"));
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        String html = body(r);
        String report = between(html, "id=\"add-report\"", "</section>");
        assertThat(report).contains("glossary (txt)", "limits (md)", "Skipped 1:", "old.doc",
                "save it as");
        assertThat(html).contains("Added 2 documents, and skipped 1. Below is why.");
        verify(actions).inputAdd(FEATURE, List.of(folder.toString()), "technical", null);
        assertThat(inputs().list(FEATURE)).extracting(s -> s.name() + ":" + s.kind())
                .containsExactlyInAnyOrder("glossary:technical", "limits:technical");
    }

    @Test
    void addTakesOnePathPerLineAndARelativePathIsReadFromTheRepo() throws Exception {
        TextFiles.write(h.env.root.resolve("specs").resolve("api.md"), "# API\n\nThe calls.\n");
        Path other = md("extra.md", "# Extra\n\nMore.\n");
        String typed = "'specs/api.md'\r\n\r\n" + other + "\r\n";
        MvcResult r = send(post(base() + "/add").param("path", typed).param("kind", "both").param("confirm", "yes"));
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        verify(actions).inputAdd(FEATURE, List.of(h.env.root.resolve("specs/api.md").toAbsolutePath().normalize()
                .toString(), other.toString()), "both", null);
        assertThat(inputs().list(FEATURE)).extracting(s -> s.name() + ":" + s.origin().repoPath)
                .containsExactlyInAnyOrder("api:specs/api.md", "extra:null");
    }

    @Test
    void addWithANameAddsOneFileUnderThatName() throws Exception {
        Path f = md("IA-12.md", "# Agreement\n\nThe terms.\n");
        send(post(base() + "/add").param("path", f.toString()).param("kind", "").param("name", "interface-agreement")
                .param("confirm", "yes"));
        verify(actions).inputAdd(FEATURE, List.of(f.toString()), InputService.DEFAULT_KIND, "interface-agreement");
        assertThat(inputs().list(FEATURE)).extracting(s -> s.name() + ":" + s.kind())
                .containsExactly("interface-agreement:both");
    }

    @Test
    void addRefusesNoPathAKindItDoesNotKnowAndAMissingFileWithTheTypedTextKept() throws Exception {
        MvcResult none = send(post(base() + "/add").param("path", " \r\n ").param("confirm", "yes"));
        assertThat(none.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(none)).contains("give the path of a file or folder on this machine");

        MvcResult kind = send(post(base() + "/add").param("path", "x.md").param("kind", "both-and-more")
                .param("confirm", "yes"));
        assertThat(kind.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(kind)).contains("choose the kind: functional, technical or both");

        String typed = files + java.io.File.separator + "missing-" + HOSTILE + ".md";
        MvcResult missing = send(post(base() + "/add").param("path", typed).param("kind", "functional")
                .param("confirm", "yes"));
        assertThat(missing.getResponse().getStatus()).isEqualTo(422);
        String html = body(missing);
        assertThat(between(html, "id=\"refusal\"", "</p>")).contains("no such file or folder");
        // the typed path stays in its field, escaped; the kind stays chosen
        assertThat(between(html, "id=\"add-path\"", "</textarea>")).contains("missing-&lt;/script&gt;");
        assertThat(between(html, "id=\"add-kind\"", "</select>"))
                .contains("<option value=\"functional\" selected=\"selected\">");
        assertThat(html).doesNotContain("<script>alert");
        assertThat(inputs().list(FEATURE)).isEmpty();
    }

    // ---- Add a URL ----

    @Test
    void aUrlIsFetchedThroughTheJarAfterAConfirmation() throws Exception {
        String url = "https://docs.example.org/guide/limits";
        MvcResult ask = send(post(base() + "/url").param("url", " " + url + " ").param("kind", "functional"));
        assertConfirmation(ask, "url", "name=\"url\" value=\"" + url + "\"", "name=\"kind\" value=\"functional\"",
                "Only a page on the documentation allow list is fetched.");

        doReturn(new InputService.Added("docs-example-org-limits", "functional", "url", url, 1, false, List.of(),
                List.of(), 0)).when(actions).inputAddUrl(FEATURE, url, "functional", null);
        mvc.perform(post(base() + "/url").param("url", url).param("kind", "functional").param("confirm", "yes"))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", stage() + "?result=url-added"));
        verify(actions).inputAddUrl(FEATURE, url, "functional", null);
    }

    @Test
    void aUrlOffTheAllowListOrAnAdoPageIsRefusedWithWhatToDoInstead() throws Exception {
        MvcResult notUrl = send(post(base() + "/url").param("url", "C:\\work\\page.html").param("confirm", "yes"));
        assertThat(notUrl.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(notUrl)).contains("give the page&#39;s address, starting with https://");

        MvcResult ado = send(post(base() + "/url").param("url", "https://dev.azure.com/org/project/_wiki/x")
                .param("kind", "both").param("confirm", "yes"));
        assertThat(ado.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(ado)).contains("an ADO page is not fetched", "https://dev.azure.com/org/project/_wiki/x");

        MvcResult off = send(post(base() + "/url").param("url", "https://attacker.example/" + HOSTILE)
                .param("kind", "both").param("confirm", "yes"));
        assertThat(off.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(off)).contains("Only pages on the documentation allow list are fetched")
                .doesNotContain("<script>alert");
        assertThat(inputs().list(FEATURE)).isEmpty();
    }

    // ---- Add a note ----

    @Test
    void aNoteGoesToTheJarExactlyAsTypedWithTheUiAsItsSource() throws Exception {
        String typed = "Put the lookup in a utility project.\r\nIt has its own <naming> rules.\r\n";
        MvcResult ask = send(post(base() + "/note").param("text", typed));
        assertConfirmation(ask, "note", "It has its own &lt;naming&gt; rules.", "name=\"text\"");
        assertThat(h.env.engine.paths().notesMd(FEATURE)).doesNotExist();

        mvc.perform(post(base() + "/note").param("text", typed).param("confirm", "yes"))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", stage() + "?result=note-added"));
        verify(actions).noteAdd(FEATURE, typed);
        Notes.Note n = inputs().notes(FEATURE).all().get(0);
        assertThat(n.source()).isEqualTo(Notes.UI);
        assertThat(n.text()).isEqualTo("Put the lookup in a utility project.\nIt has its own <naming> rules.");
        assertThat(TextFiles.read(h.env.engine.paths().notesMd(FEATURE))).contains("- Source: developer, in the UI");
    }

    @Test
    void anEmptyNoteIsRefused() throws Exception {
        MvcResult r = send(post(base() + "/note").param("text", " \r\n ").param("confirm", "yes"));
        assertThat(r.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(r)).contains("the note is empty");
        verifyNoInteractions(actions);
    }

    // ---- Remove and Withdraw ----

    @Test
    void removeTakesASourceBackAndItsQuestionsBecomeStale() throws Exception {
        Path spec = md("limits.md", "# Limits\n\nAt most 10 calls a second.\n");
        inputs().addFiles(FEATURE, List.of(spec.toString()), "technical", null, h.env.root);
        String chunk = inputs().list(FEATURE).get(0).chunks().get(0).id(); // qualified: limits/<slug>
        String q = h.env.questions().add(List.of(new NewQuestion("Is 10 a hard limit?", "why", "rec", Question.DEVELOPER,
                false, "medium", List.of(chunk), null, null, Question.TECHNICAL))).get(0).id;

        assertConfirmation(send(post(base() + "/remove").param("name", "limits")), "remove",
                "name=\"name\" value=\"limits\"", "Remove the document limits?");
        mvc.perform(post(base() + "/remove").param("name", "limits").param("confirm", "yes"))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", stage() + "?result=removed"));
        verify(actions).inputRemove(FEATURE, "limits");
        assertThat(inputs().list(FEATURE)).isEmpty();
        assertThat(h.env.get(q).status).isEqualTo("stale");

        MvcResult unknown = send(post(base() + "/remove").param("name", "no-such-source").param("confirm", "yes"));
        assertThat(unknown.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(unknown)).contains("no-such-source");
        assertThat(send(post(base() + "/remove").param("name", " ").param("confirm", "yes")).getResponse().getStatus())
                .isEqualTo(422);
    }

    @Test
    void withdrawNeedsAReasonAndMarksTheNoteWithdrawn() throws Exception {
        String id = inputs().noteAdd(FEATURE, "Use the shared pool.", Notes.UI).id();

        MvcResult noReason = send(post(base() + "/withdraw").param("id", id).param("reason", " ").param("confirm", "yes"));
        assertThat(noReason.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(noReason)).contains("withdrawing a note needs a reason");

        assertConfirmation(send(post(base() + "/withdraw").param("id", id).param("reason", "the team said no")),
                "withdraw", "name=\"id\" value=\"" + id + "\"", "name=\"reason\" value=\"the team said no\"");
        mvc.perform(post(base() + "/withdraw").param("id", id).param("reason", "the team said no").param("confirm", "yes"))
                .andExpect(status().isSeeOther())
                .andExpect(header().string("Location", stage() + "?result=withdrawn"));
        verify(actions).noteWithdraw(FEATURE, id, "the team said no");
        Notes.Note n = inputs().notes(FEATURE).get(id).orElseThrow();
        assertThat(n.active()).isFalse();
        assertThat(n.reason()).isEqualTo("the team said no");

        // a second withdraw is the jar's refusal, shown with the reason typed
        MvcResult again = send(post(base() + "/withdraw").param("id", id).param("reason", "again " + HOSTILE)
                .param("confirm", "yes"));
        assertThat(again.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(again)).contains("was withdrawn already").doesNotContain("<script>alert");
    }

    // ---- while a step runs (B-14) ----

    @Test
    void everyActionIsRefusedWhileTheRunMoves() throws Exception {
        Path spec = md("limits.md", "# Limits\n\nText.\n");
        String id = inputs().noteAdd(FEATURE, "A note.", Notes.UI).id();
        inputs().addFiles(FEATURE, List.of(spec.toString()), "both", null, h.env.root);
        reset(actions);
        when(runner.view(FEATURE)).thenReturn(view(RunView.Status.AGENT_RUNNING));

        List<MockHttpServletRequestBuilder> posts = List.of(
                post(base() + "/design").param("path", h.env.resource("order-status-api-design.docx").toString()),
                post(base() + "/add").param("path", spec.toString()).param("kind", "both"),
                post(base() + "/url").param("url", "https://docs.example.org/x").param("kind", "both"),
                post(base() + "/note").param("text", "Another note."),
                post(base() + "/remove").param("name", "limits"),
                post(base() + "/withdraw").param("id", id).param("reason", "no longer true"));
        for (MockHttpServletRequestBuilder p : posts) {
            MvcResult r = send(p.param("confirm", "yes"));
            assertThat(r.getResponse().getStatus()).isEqualTo(422);
            assertThat(body(r)).contains("is running; wait for it to settle, or stop it", "A step is running.")
                    .as("a form that would be refused is not offered").doesNotContain("class=\"input-add\"");
        }
        verifyNoInteractions(actions);
        assertThat(page()).contains("id=\"moving\"");
    }

    // ---- the templates (slice 1c, section 1) ----

    @Test
    void theTemplatesEscapeEverythingAndHoldNoScriptOrStyle() throws IOException {
        for (String name : List.of("templates/inputs/work.html", "templates/stage/confirm.html")) {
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

    private static String between(String s, String from, String to) {
        int a = s.indexOf(from);
        assertThat(a).as("'" + from + "' in the page").isGreaterThanOrEqualTo(0);
        int b = s.indexOf(to, a + from.length());
        return s.substring(a, b < 0 ? s.length() : b);
    }
}
