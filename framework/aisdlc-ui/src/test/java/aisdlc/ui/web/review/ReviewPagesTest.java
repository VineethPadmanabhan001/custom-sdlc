package aisdlc.ui.web.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import aisdlc.ui.PageCollector;
import aisdlc.core.Ids;
import aisdlc.core.TextFiles;
import aisdlc.engine.DocBlocks;
import aisdlc.engine.HandOff;
import aisdlc.questions.Question;
import aisdlc.ui.RepoRegistry;
import aisdlc.ui.UiApplication;
import aisdlc.ui.UiContext;
import aisdlc.ui.UiEngines;
import aisdlc.ui.UiRunners;
import aisdlc.ui.web.features.FeatureTargets;
import aisdlc.ui.web.stages.StageController;
import aisdlc.ui.web.stages.StagePages;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The review pages (slice 1c, section 9.8; WP36) on a temp repo with the sample story, the runner's fake engine and fake
 * agents: blocks and anchors on the sample's {@code clarifications.md} and {@code plan.md}; a comment appends the exact
 * text; <b>Send back</b> in each row of 9.8's table leads to the right next step; after the lock, <b>Raise as a
 * question</b> adds a developer question; document text and comments come out escaped (13.2, "Escaping"). Each test has
 * its own repo: the context is rebuilt after each one.
 */
@WebMvcTest(controllers = ReviewController.class)
@ContextConfiguration(classes = UiApplication.class)
@Import(ReviewPagesTest.Beans.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class ReviewPagesTest {

    /** The preview, and the markup contract of the review pages (UI redesign, step 0). */
    @RegisterExtension
    static final PageCollector PAGES = new PageCollector("review");

    private static final String HOSTILE_IMG = "<img src=x onerror=alert(1)>";
    private static final String HOSTILE_SCRIPT = "</script><script>alert(1)</script>";
    private static final Pattern STAMP = Pattern.compile("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d(?:\\.\\d+)?Z");

    /** The beans a screen slice needs: the UI's context on the world's repo, and the world's own runner. */
    @TestConfiguration(proxyBeanMethods = false)
    @Import({FeatureTargets.class, StagePages.class, StageController.class})
    static class Beans {

        @Bean(destroyMethod = "close")
        ReviewWorld world() {
            return new ReviewWorld();
        }

        @Bean
        UiContext uiContext(ReviewWorld world) {
            return world.context;
        }

        @Bean
        RepoRegistry repoRegistry(UiContext context) {
            return new RepoRegistry(context);
        }

        @Bean
        UiEngines uiEngines(UiContext context) {
            return new UiEngines(context);
        }

        @Bean
        UiRunners uiRunners(ReviewWorld world) {
            UiRunners runners = mock(UiRunners.class);
            when(runners.forRepo(any())).thenReturn(world.h.runner());
            return runners;
        }
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    ReviewWorld w;

    private String page(String docOrUrl) throws Exception {
        String url = docOrUrl.startsWith("/") ? docOrUrl : w.base() + ("plan".equals(docOrUrl) ? "/stages/6" : "/stages/5");
        return PAGES.keep(url, mvc.perform(get(url)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private MvcResult comment(String doc, String anchor, String text) throws Exception {
        return mvc.perform(post(w.base() + "/review/" + doc + "/comments").param("anchor", anchor).param("text", text))
                .andReturn();
    }

    private MvcResult sendBack(String doc, boolean confirm) throws Exception {
        var req = post(w.base() + "/review/" + doc + "/send-back");
        if (confirm) {
            req.param("confirm", "yes");
        }
        return mvc.perform(req).andReturn();
    }

    private MvcResult raise(String doc, String anchor, String text) throws Exception {
        return mvc.perform(post(w.base() + "/review/" + doc + "/raise").param("anchor", anchor).param("text", text))
                .andReturn();
    }

    private static String body(MvcResult r) throws Exception {
        return r.getResponse().getContentAsString();
    }

    private static String location(MvcResult r) {
        return r.getResponse().getHeader("Location");
    }

    // ---- blocks and anchors ----

    @Test
    void theSamplesClarificationsShowAsBlocksWithTheirAnchors() throws Exception {
        w.toStage(5);
        List<DocBlocks.Block> blocks = DocBlocks.read(w.h.env.featureDir().resolve("clarifications.md"));
        String html = page("clarifications");

        // every block of the document, each with its anchor
        assertThat(blocks).isNotEmpty();
        for (DocBlocks.Block b : blocks) {
            assertThat(html).as(b.anchor()).contains("data-anchor=\"" + b.anchor() + "\"");
        }
        // the sample's items are anchored by their IDs
        assertThat(html).contains("data-anchor=\"C-001\"", "data-anchor=\"D-001\"", "data-anchor=\"D-005\"",
                "data-anchor=\"FR-01\"");
        // other blocks are <heading-slug>#<n>
        assertThat(blocks).anySatisfy(b -> assertThat(b.anchor()).matches("[a-z0-9-]+#\\d+"));
        // headings and list items are told apart, and the text is the document's own, not HTML made from Markdown
        assertThat(html).containsPattern("class=\"rblock heading level-2\"[^>]*data-kind=\"heading\"");
        assertThat(html).contains("- Findings: F-001", "- Owner: API designers");
        String document = html.substring(html.indexOf("id=\"document\""), html.indexOf("id=\"next\""));
        assertThat(document).doesNotContain("<h2 class=\"rblock", "<ul", "<strong>", "<em>");
        // the document is stage 5's; there are no comments yet, so nothing can be sent back
        assertThat(html).contains("Stage 5 of 12", "Read it line by line.").doesNotContain("id=\"send-back\"");
        // a result code the page does not know shows nothing
        assertThat(page(w.base() + "/stages/5?result=<b>evil</b>")).doesNotContain("evil");
    }

    @Test
    void aTechnicalRequirementOfTheRecordIsABlockLikeAnyOtherItem() throws Exception {
        // slice 2, 6.4 and 6.8: the record's technical section, as the clarify run writes it
        w.toStage(5);
        Path file = w.h.env.featureDir().resolve("clarifications.md");
        TextFiles.write(file, TextFiles.read(file) + "\n## Technical requirements\n\n"
                + "### TR-01: The lookup lives in the shared library\n"
                + "- Statement: The order lookup is a function of the shared <b>library</b>.\n"
                + "- Source: DN-001\n- Status: agreed\n");
        DocBlocks.Block tr = DocBlocks.read(file).stream().filter(b -> b.text().startsWith("TR-01:")).findFirst()
                .orElseThrow();
        assertThat(tr.anchor()).as("a TR is anchored by its ID, as an FR is").isEqualTo("TR-01");
        String html = page("clarifications");
        assertThat(html).contains("data-anchor=\"" + tr.anchor() + "\"",
                ">TR-01: The lookup lives in the shared library<",
                "- Statement: The order lookup is a function of the shared &lt;b&gt;library&lt;/b&gt;.");
        // a comment on it is kept like any other
        MvcResult done = comment("clarifications", tr.anchor(), "Which version of the library?");
        assertThat(done.getResponse().getStatus()).isEqualTo(303);
        assertThat(TextFiles.read(w.reviews("clarifications"))).startsWith("### On " + tr.anchor() + ": ")
                .endsWith("Which version of the library?\n");
    }

    @Test
    void theFixturePlanShowsItsPhasesTasksAndTableRowsAsBlocks() throws Exception {
        w.toStage(6);
        String html = page("plan");
        assertThat(html).contains("data-anchor=\"P1\"", "data-anchor=\"P1-T1\"", "data-anchor=\"P1-T2\"",
                "data-anchor=\"P2\"", "data-anchor=\"P2-T1\"");
        // a task with its keys is one block, shown as it is in the file
        Matcher task = Pattern.compile("data-anchor=\"P1-T2\".*?<div class=\"block-text\">(.*?)</div>", Pattern.DOTALL)
                .matcher(html);
        assertThat(task.find()).isTrue();
        assertThat(task.group(1)).contains("- [ ] P1-T2: Status of a known order", "  - Relies on: C-001, D-001, D-002, D-005",
                "  - Tests: OrderStatusContractTest, StatusDerivationTest#shippedAndDelivered");
        // the deviations table: one block per row, anchored by its first cell
        assertThat(html).contains("data-kind=\"table-row\"");
        assertThat(html).contains("D-001 | design | Build orderId; contract tests validate against the effective contract | P1-T2");
        assertThat(html).contains("<span class=\"badge\">Not done</span>");
    }

    // ---- a comment appends the exact text ----

    @Test
    void aCommentAppendsTheExactTextAndShowsBesideItsBlock() throws Exception {
        w.toStage(5);
        DocBlocks.Block d1 = DocBlocks.find(DocBlocks.read(w.h.env.featureDir().resolve("clarifications.md")), "D-001")
                .orElseThrow();

        MvcResult done = comment("clarifications", "D-001", "Is orderId right?\r\nSecond <b>line</b>\r\n\r\n");
        assertThat(done.getResponse().getStatus()).isEqualTo(303);
        // no comment or document text in the URL
        assertThat(location(done)).isEqualTo(w.base() + "/stages/5?result=commented");

        String file = TextFiles.read(w.reviews("clarifications"));
        Matcher at = STAMP.matcher(file);
        assertThat(at.find()).isTrue();
        assertThat(file).isEqualTo("### On D-001: " + d1.excerpt() + "\n- At: " + at.group() + "\n\n"
                + "Is orderId right?\nSecond <b>line</b>\n");

        // a second comment is appended after a blank line; the first stays as it was
        comment("clarifications", "D-005", "customerReference: mandatory for every order?");
        String two = TextFiles.read(w.reviews("clarifications"));
        assertThat(two).startsWith(file + "\n### On D-005: ");
        assertThat(two).endsWith("\n\ncustomerReference: mandatory for every order?\n");

        // beside the block, escaped
        String html = page(w.base() + "/stages/5?result=commented");
        assertThat(html).contains("Your comment was added.");
        int block = html.indexOf("data-anchor=\"D-001\"");
        int next = html.indexOf("data-anchor=\"", block + 10);
        assertThat(html.substring(block, next)).contains("Is orderId right?\nSecond &lt;b&gt;line&lt;/b&gt;")
                .contains("1 comment");
        assertThat(html).doesNotContain("<b>line</b>");
    }

    @Test
    void aCommentThatMatchesNoBlockIsListedAtTheEnd() throws Exception {
        w.toStage(5);
        Files.createDirectories(w.reviews("clarifications").getParent());
        TextFiles.write(w.reviews("clarifications"), "Written by hand: check the tone.\n\n"
                + "### On D-099: a block that is gone\n- At: 2026-12-13T10:00:00Z\n\nThe old comment.\n");
        String html = page("clarifications");
        assertThat(html).contains("Comments on lines that are gone", "Written by hand: check the tone.", "The old comment.",
                "On <span class=\"mono\">D-099</span>");
    }

    // ---- escaping (13.2) ----

    @Test
    void documentTextAndCommentsComeOutEscaped() throws Exception {
        w.toStage(5);
        Path doc = w.h.env.featureDir().resolve("clarifications.md");
        TextFiles.write(doc, TextFiles.read(doc) + "\n" + HOSTILE_IMG + "\n\n- " + HOSTILE_SCRIPT + "\n");
        List<DocBlocks.Block> blocks = DocBlocks.read(doc);
        DocBlocks.Block img = blocks.stream().filter(b -> b.text().contains("<img")).findFirst().orElseThrow();
        DocBlocks.Block script = blocks.stream().filter(b -> b.text().contains("</script>")).findFirst().orElseThrow();

        assertThat(comment("clarifications", img.anchor(), HOSTILE_IMG + " in the document").getResponse().getStatus())
                .isEqualTo(303);
        assertThat(comment("clarifications", script.anchor(), HOSTILE_SCRIPT + "\n" + HOSTILE_IMG).getResponse().getStatus())
                .isEqualTo(303);

        String html = page("clarifications");
        assertThat(html).contains("&lt;img src=x onerror=alert(1)&gt;", "&lt;/script&gt;&lt;script&gt;alert(1)&lt;/script&gt;");
        assertThat(html).doesNotContain("<img").doesNotContain("<script>alert").doesNotContain("</script><script>");
        // the only scripts are the two files of the layout and the screen
        assertThat(Pattern.compile("<script\\b").matcher(html).results().count()).isEqualTo(2);

        // a refusal shows what was typed, escaped too
        MvcResult refused = comment("clarifications", "no-such-block", HOSTILE_IMG);
        assertThat(refused.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(refused)).contains("&lt;img src=x onerror=alert(1)&gt;").doesNotContain("<img");
    }

    // ---- refusals: 422 with the page, nothing in a URL ----

    @Test
    void refusalsRenderThePageWithStatus422AndChangeNothing() throws Exception {
        w.toStage(5);
        MvcResult empty = comment("clarifications", "D-001", "  \r\n ");
        assertThat(empty.getResponse().getStatus()).isEqualTo(422);
        assertThat(empty.getResponse().getHeader("Location")).isNull();
        assertThat(body(empty)).contains("id=\"refusal\"", "the comment is empty").contains("data-anchor=\"D-001\"");

        MvcResult unknown = comment("clarifications", "X-999", "text");
        assertThat(unknown.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(unknown)).contains("no block &#39;X-999&#39; in clarifications.md");
        assertThat(body(unknown)).contains("<pre id=\"draft\">text</pre>");

        assertThat(w.reviews("clarifications")).doesNotExist();

        // a document that is not one of the two
        MvcResult other = mvc.perform(post(w.base() + "/review/state/comments").param("anchor", "x").param("text", "y"))
                .andReturn();
        assertThat(other.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(other)).contains("clarifications.md and plan.md only");
        assertThat(mvc.perform(post(w.base() + "/review/..%2Fstate/send-back")).andReturn().getResponse().getStatus())
                .isGreaterThanOrEqualTo(400);
        mvc.perform(get(w.base() + "/review/state")).andExpect(status().isNotFound());
        mvc.perform(get("/r/" + w.repoId() + "/f/no-such-feature/review/plan")).andExpect(status().isNotFound());
        mvc.perform(get("/r/000000000000/f/order-status/review/plan")).andExpect(status().isNotFound());
    }

    // ---- Send back: 9.8's table, row by row ----

    @Test
    void sendBackOnClarificationsAtStageFiveRunsTheGrillerOnTheComments() throws Exception {
        w.toStage(5);
        String agent = "aisdlc:griller";
        long before = w.sessionsOf(agent);

        // no comments yet: nothing to send
        MvcResult none = sendBack("clarifications", true);
        assertThat(none.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(none)).contains("There are no comments to send back");

        comment("clarifications", "D-001", "Is orderId right?");
        String html = page("clarifications");
        assertThat(html).contains("You have comments that are not sent yet.", "The griller agent runs again on them.")
                .contains("data-confirm=\"Send the comments back").contains(">Send the comments back</button>");

        // without the confirmation (no JavaScript) the page asks; nothing runs
        MvcResult asks = sendBack("clarifications", false);
        assertThat(asks.getResponse().getStatus()).isEqualTo(200);
        assertThat(body(asks)).contains("Yes, send them back", "name=\"confirm\" value=\"yes\"");
        assertThat(w.sessionsOf(agent)).isEqualTo(before);

        MvcResult sent = sendBack("clarifications", true);
        assertThat(sent.getResponse().getStatus()).isEqualTo(303);
        assertThat(location(sent)).isEqualTo(w.base() + "/stages/5?result=sent-back");
        w.h.settle();

        // the griller ran again, on a brief that holds the comment; its hash is stored, and no attempt was counted
        assertThat(w.sessionsOf(agent)).isEqualTo(before + 1);
        assertThat(w.h.env.state().clarify.commentsSha256).isEqualTo(Ids.sha256(w.reviews("clarifications")));
        String prompt = w.h.copilot().lastSession().prompts().get(0);
        assertThat(TextFiles.read(w.h.env.root.resolve(HandOff.briefOf(prompt)))).contains("Is orderId right?");

        // the page links the run, and the same comments cannot be sent twice
        String after = page(w.base() + "/stages/5?result=sent-back");
        assertThat(after).contains("The comments were sent back, and the run started.")
                .contains("href=\"" + w.base() + "/live\"").contains("sent back already");
        assertThat(after).doesNotContain(">Send the comments back</button>");
        MvcResult again = sendBack("clarifications", true);
        assertThat(again.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(again)).contains("sent back already");
        assertThat(w.sessionsOf(agent)).isEqualTo(before + 1);
    }

    @Test
    void sendBackOnThePlanBeforeItsLockRunsThePlannerOnTheComments() throws Exception {
        w.toStage(6);
        String agent = "aisdlc:planner";
        long before = w.sessionsOf(agent);
        comment("plan", "P1-T2", "Split this task: the status derivation is a task of its own.");

        MvcResult sent = sendBack("plan", true);
        assertThat(sent.getResponse().getStatus()).isEqualTo(303);
        assertThat(location(sent)).isEqualTo(w.base() + "/stages/6?result=sent-back");
        w.h.settle();

        assertThat(w.sessionsOf(agent)).isEqualTo(before + 1);
        assertThat(w.h.env.state().plan.commentsSha256).isEqualTo(Ids.sha256(w.reviews("plan")));
        assertThat(w.h.env.state().plan.pendingRevise).isNull();
        String prompt = w.h.copilot().lastSession().prompts().get(0);
        assertThat(TextFiles.read(w.h.env.root.resolve(HandOff.briefOf(prompt)))).contains("Split this task");
    }

    @Test
    void sendBackOnTheLockedPlanOpensARevisionThenRunsTheStep() throws Exception {
        w.toStage(7);
        String agent = "aisdlc:planner";
        long before = w.sessionsOf(agent);
        assertThat(w.h.env.state().plan.revisions).isEmpty();
        comment("plan", "P2-T1", "Search should come before the amounts.");
        assertThat(page("plan")).contains("The plan is locked, so this opens a recorded plan revision");

        MvcResult sent = sendBack("plan", true);
        assertThat(sent.getResponse().getStatus()).isEqualTo(303);
        assertThat(location(sent)).isEqualTo(w.base() + "/stages/6?result=plan-revised");
        w.h.settle();

        // plan revise ran (its reason is the fixed one), and the next step ran the planner for it
        assertThat(w.h.env.state().plan.revisions).hasSize(1);
        assertThat(w.h.env.state().plan.revisions.get(0).reason).isEqualTo("review comments");
        assertThat(w.sessionsOf(agent)).isEqualTo(before + 1);
        assertThat(w.h.env.state().plan.commentsSha256).isEqualTo(Ids.sha256(w.reviews("plan")));
    }

    @Test
    void aRefusedPlanReviseIsShownAndStartsNoRun() throws Exception {
        w.toStage(7);
        String agent = "aisdlc:planner";
        long before = w.sessionsOf(agent);
        // no reviews/plan.md at all
        assertThat(sendBack("plan", true).getResponse().getStatus()).isEqualTo(422);
        // a revision is already waiting for its run: plan revise refuses
        comment("plan", "P1", "A comment");
        w.h.actions.planRevise("order-status", "by hand");
        MvcResult refused = sendBack("plan", true);
        assertThat(refused.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(refused)).contains("id=\"refusal\"");
        assertThat(w.sessionsOf(agent)).isEqualTo(before);
    }

    @Test
    void afterTheLockClarificationsTakeNoSendBackAndOfferRaiseAsAQuestion() throws Exception {
        w.toStage(6);
        String agent = "aisdlc:griller";
        long before = w.sessionsOf(agent);
        String html = page("clarifications");
        assertThat(html).contains("It is locked since stage 6, so it cannot be sent back.", "Raise as a question");
        assertThat(html).doesNotContain(">Send the comments back</button>").doesNotContain("/comments\"")
                .contains("/review/clarifications/raise\"");

        // Send back and plain comments are refused, with the reason
        MvcResult sb = sendBack("clarifications", true);
        assertThat(sb.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(sb)).contains("is locked since stage 6").contains("Raise as a question");
        MvcResult c = comment("clarifications", "D-001", "a note");
        assertThat(c.getResponse().getStatus()).isEqualTo(422);
        assertThat(w.reviews("clarifications")).doesNotExist();
        assertThat(w.sessionsOf(agent)).isEqualTo(before);

        // Raise as a question: a developer question, through QuestionService
        int questions = w.h.env.questions().all().size();
        MvcResult raised = raise("clarifications", "D-001", "Why is NEW kept when the design drops it?");
        assertThat(raised.getResponse().getStatus()).isEqualTo(303);
        assertThat(location(raised)).isEqualTo(w.base() + "/stages/5?result=raised");
        List<Question> all = w.h.env.questions().all();
        assertThat(all).hasSize(questions + 1);
        Question q = all.get(all.size() - 1);
        assertThat(q.question).isEqualTo("Why is NEW kept when the design drops it?");
        assertThat(q.answerer).isEqualTo(Question.DEVELOPER);
        assertThat(q.status).isEqualTo(Question.OPEN);
        assertThat(q.why).startsWith("Raised from the review of clarifications.md, on D-001: ");
        assertThat(w.reviews("clarifications")).doesNotExist();
        assertThat(page(w.base() + "/stages/5?result=raised")).contains("Your comment became a question for you.")
                .contains("href=\"" + w.base() + "/stages/4\"");

        // refusals
        assertThat(raise("clarifications", "D-001", "   ").getResponse().getStatus()).isEqualTo(422);
        assertThat(raise("clarifications", "X-999", "text").getResponse().getStatus()).isEqualTo(422);
        assertThat(raise("plan", "P1", "text").getResponse().getStatus()).isEqualTo(422);
        assertThat(w.h.env.questions().all()).hasSize(questions + 1);
    }

    @Test
    void raiseAsAQuestionIsRefusedBeforeTheLock() throws Exception {
        w.toStage(5);
        MvcResult r = raise("clarifications", "D-001", "a question");
        assertThat(r.getResponse().getStatus()).isEqualTo(422);
        assertThat(body(r)).contains("is not locked yet");
    }

    @Test
    void sendBackIsRefusedWhileARunIsOpen() throws Exception {
        w.toStage(5);
        comment("clarifications", "D-001", "Is orderId right?");
        // the fake engine holds the next step's agent turn open, so the runner is busy
        var gate = new java.util.concurrent.CountDownLatch(1);
        w.h.copilot().agent("aisdlc:griller", turn -> {
            try {
                gate.await(30, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        try {
            w.h.runner().start("order-status", false);
            w.h.runner().await("order-status", v -> v.status() == aisdlc.runner.RunView.Status.AGENT_RUNNING,
                    java.time.Duration.ofSeconds(30));
            comment("clarifications", "D-002", "A new comment, while the run takes the first");
            MvcResult r = sendBack("clarifications", true);
            assertThat(r.getResponse().getStatus()).isEqualTo(422);
            assertThat(body(r)).contains("A step is open for this feature.");
        } finally {
            gate.countDown();
            w.h.settle();
        }
    }

    @Test
    void theStageListLeadsToTheTwoDocuments() throws Exception {
        w.toStage(5);
        String html = page("clarifications");
        mvc.perform(get(w.base() + "/stages/6")).andExpect(status().isOk())
                .andExpect(header().string("Content-Type", org.hamcrest.Matchers.startsWith("text/html")));
        assertThat(html).contains("href=\"" + w.base() + "/stages/5\"", "href=\"" + w.base() + "/stages/6\"");
    }
}
