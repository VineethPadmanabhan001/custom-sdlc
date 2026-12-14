package aisdlc.ui.web.review;

import aisdlc.core.AisdlcException;
import aisdlc.core.Feature;
import aisdlc.core.FeatureState;
import aisdlc.core.Ids;
import aisdlc.core.TextFiles;
import aisdlc.engine.DocBlocks;
import aisdlc.engine.Engine;
import aisdlc.engine.HumanActions;
import aisdlc.engine.KnowledgeLayers;
import aisdlc.engine.ReviewComments;
import aisdlc.plan.PlanCheck;
import aisdlc.plan.PlanDoc;
import aisdlc.questions.ClarificationsDoc;
import aisdlc.questions.NewQuestion;
import aisdlc.questions.Question;
import aisdlc.runner.RunView;
import aisdlc.runner.StageRunner;
import aisdlc.ui.NotFoundException;
import aisdlc.ui.RepoRegistry;
import aisdlc.ui.UiEngines;
import aisdlc.ui.UiRunners;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.view.RedirectView;

/**
 * The review pages with block comments and <b>Send back</b> (slice 1c, section 9.8; DD-7, DD-20):
 * {@code clarifications.md} and {@code plan.md} only.
 *
 * <table>
 *   <caption>The routes</caption>
 *   <tr><td>{@code GET .../review/{doc}}</td><td>the document as blocks, with the comments beside them</td></tr>
 *   <tr><td>{@code POST .../review/{doc}/comments}</td><td>{@code anchor}, {@code text}: {@link ReviewComments#add}</td></tr>
 *   <tr><td>{@code POST .../review/{doc}/send-back}</td><td>{@code confirm=yes}: 9.8's table</td></tr>
 *   <tr><td>{@code POST .../review/{doc}/raise}</td><td>{@code anchor}, {@code text}: a developer question, after the
 *       lock of {@code clarifications.md}</td></tr>
 * </table>
 *
 * <p>A POST that works redirects (303) to the page with {@code ?result=<code>}: {@code commented}, {@code sent-back},
 * {@code plan-revised} or {@code raised}. A POST the jar refuses ({@link AisdlcException} that is not an internal error,
 * an empty comment, an unknown anchor, a {@code {doc}} that is not one of the two) renders the page again with status 422
 * and the refusal's one line, and with the text that was typed, so nothing is lost. No refusal, comment or document text
 * is ever put in a URL. Files are written only through {@link ReviewComments}, {@code HumanActions}, the stage runner and
 * the question service.
 */
@Controller
@RequestMapping("/r/{repo}/f/{feature}/review")
public class ReviewController {

    private static final Map<String, String> FILES = Map.of("clarifications", "clarifications.md", "plan", "plan.md");

    /** The reason {@code plan revise} records for a Send back (9.8). */
    static final String REVISE_REASON = "review comments";

    private final RepoRegistry repos;
    private final UiEngines engines;
    private final UiRunners runners;

    public ReviewController(RepoRegistry repos, UiEngines engines, UiRunners runners) {
        this.repos = repos;
        this.engines = engines;
        this.runners = runners;
    }

    /** What one request works on. */
    private record Ctx(Engine engine, String repo, String feature, String doc, String file) {
        ReviewComments comments() {
            return new ReviewComments(engine);
        }
    }

    // ---- the page ----

    @GetMapping("/{doc}")
    public ModelAndView page(@PathVariable String repo, @PathVariable String feature, @PathVariable String doc,
                             @RequestParam(name = "result", required = false) String result) {
        Ctx c = ctx(repo, feature, doc);
        if (c == null) {
            throw new NotFoundException("no review page for '" + doc + "'");
        }
        ModelAndView mav = new ModelAndView("review/page");
        mav.addObject("page", load(c));
        mav.addObject("result", result);
        return mav;
    }

    // ---- comment ----

    @PostMapping("/{doc}/comments")
    public ModelAndView comment(@PathVariable String repo, @PathVariable String feature, @PathVariable String doc,
                                @RequestParam(name = "anchor", required = false, defaultValue = "") String anchor,
                                @RequestParam(name = "text", required = false, defaultValue = "") String text) {
        Ctx c = ctx(repo, feature, doc);
        if (c == null) {
            return unknownDoc(doc);
        }
        try {
            ReviewPage page = load(c);
            if (page.locked()) {
                throw AisdlcException.refused(c.file() + " is locked: a comment on it changes nothing. Use \"Raise as a "
                        + "question\" on the block instead");
            }
            c.comments().add(feature, c.file(), anchor, text);
        } catch (AisdlcException e) {
            return refused(c, e, text);
        }
        return redirect(c, "commented");
    }

    // ---- send back (9.8's table) ----

    @PostMapping("/{doc}/send-back")
    public ModelAndView sendBack(@PathVariable String repo, @PathVariable String feature, @PathVariable String doc,
                                 @RequestParam(name = "confirm", required = false) String confirm) {
        Ctx c = ctx(repo, feature, doc);
        if (c == null) {
            return unknownDoc(doc);
        }
        ReviewPage page = load(c);
        try {
            String refusal = sendBackRefusal(c, page);
            if (refusal != null) {
                throw AisdlcException.refused(refusal);
            }
            StageRunner runner = runners.forRepoId(repo);
            RunView view = runner.view(feature);
            if (view.status() != RunView.Status.IDLE || view.otherFeature() != null) {
                throw AisdlcException.refused("A run is open for this feature (" + view.status().name().toLowerCase()
                        .replace('_', ' ') + "). Finish or abandon it on the timeline, then send the comments back");
            }
            if (!"yes".equals(confirm)) {
                ModelAndView mav = new ModelAndView("review/page");
                mav.addObject("page", page);
                mav.addObject("confirming", true);
                return mav;
            }
            if (page.revise()) {
                new HumanActions(c.engine()).planRevise(feature, REVISE_REASON);
            }
            runner.start(feature, false);
        } catch (AisdlcException e) {
            return refused(c, e, null);
        }
        return redirect(c, page.revise() ? "plan-revised" : "sent-back");
    }

    private static String sendBackRefusal(Ctx c, ReviewPage page) {
        if (!page.exists()) {
            return c.file() + " does not exist yet; there is nothing to send back";
        }
        if (page.notYet()) {
            return c.file() + " is not at its review stage yet (the feature is at stage " + page.stage() + ")";
        }
        if (page.locked()) {
            return c.file() + " is locked since stage 6: it cannot be sent back (O-78). Use \"Raise as a question\" on a "
                    + "block instead";
        }
        if (!page.hasComments()) {
            return "There are no comments to send back; comment on a block first";
        }
        if (page.alreadySent()) {
            return "These comments were sent back already; add a new comment first";
        }
        return null;
    }

    // ---- raise as a question (after the lock of clarifications.md) ----

    @PostMapping("/{doc}/raise")
    public ModelAndView raise(@PathVariable String repo, @PathVariable String feature, @PathVariable String doc,
                              @RequestParam(name = "anchor", required = false, defaultValue = "") String anchor,
                              @RequestParam(name = "text", required = false, defaultValue = "") String text) {
        Ctx c = ctx(repo, feature, doc);
        if (c == null) {
            return unknownDoc(doc);
        }
        try {
            ReviewPage page = load(c);
            if (!"clarifications".equals(doc)) {
                throw AisdlcException.usage("Raise as a question is for clarifications.md; the plan's comments go back "
                        + "with Send back");
            }
            if (!page.exists()) {
                throw AisdlcException.usage(c.file() + " does not exist yet; there is nothing to raise");
            }
            if (!page.locked()) {
                throw AisdlcException.refused(c.file() + " is not locked yet: comment on the block and use Send back");
            }
            String body = text.strip();
            if (body.isEmpty()) {
                throw AisdlcException.usage("the question is empty");
            }
            DocBlocks.Block block = DocBlocks.find(c.comments().blocks(feature, c.file()), anchor).orElseThrow(() ->
                    AisdlcException.usage("no block '" + anchor + "' in " + c.file()
                            + "; the document may have changed: open the review page again"));
            String why = "Raised from the review of clarifications.md, on " + block.anchor()
                    + (block.excerpt().isEmpty() ? "" : ": " + block.excerpt());
            c.engine().questions(feature).add(List.of(new NewQuestion(body, why,
                    "Answer it here. A change to the locked clarifications opens the griller run DD-20 allows.",
                    Question.DEVELOPER, false, "medium", null, null)));
        } catch (AisdlcException e) {
            return refused(c, e, text);
        }
        return redirect(c, "raised");
    }

    // ---- helpers ----

    /** The request's repo, feature and document, or null for a document name that is not one of the two. */
    private Ctx ctx(String repo, String feature, String doc) {
        RepoRegistry.Repo r = repos.require(repo);
        if (!Feature.isValid(feature)) {
            throw new NotFoundException("no feature '" + feature + "'");
        }
        Engine engine = engines.forRepo(r.root());
        if (!engine.store().exists(feature)) {
            throw new NotFoundException("no feature '" + feature + "' in repo " + repo);
        }
        String file = FILES.get(doc);
        return file == null ? null : new Ctx(engine, repo, feature, doc, file);
    }

    private ReviewPage load(Ctx c) {
        FeatureState state = c.engine().store().read(c.feature());
        ReviewComments rc = c.comments();
        Path docFile = rc.documentFile(c.feature(), c.file());
        Path commentsFile = rc.commentsFile(c.feature(), c.file());
        boolean hasComments = Files.isRegularFile(commentsFile) && !TextFiles.read(commentsFile).isBlank();
        String sent = "plan".equals(c.doc()) ? state.plan.commentsSha256 : state.clarify.commentsSha256;
        boolean alreadySent = hasComments && Ids.sha256(commentsFile).equals(sent);
        ReviewComments.Review review = rc.review(c.feature(), c.file());
        return ReviewPage.of(c.repo(), c.feature(), c.doc(), c.file(), Files.isRegularFile(docFile), state, review,
                hasComments, alreadySent).withKnowledge(knowledge(c, state, review, docFile));
    }

    /**
     * The knowledge the page shows (slice 2, 8.7): the feature's matches on {@code clarifications.md}; each task's skills
     * and the {@code check plan} warnings on {@code plan.md}, when the catalogue holds a skill. Null for a feature with no
     * knowledge (the state's {@code knowledge} is null), so the page is as before. It reads only; knowledge that cannot be
     * read shows nothing.
     */
    private static ReviewKnowledge knowledge(Ctx c, FeatureState state, ReviewComments.Review review, Path docFile) {
        if (state.knowledge == null) {
            return null;
        }
        try {
            if ("clarifications".equals(c.doc())) {
                return ReviewKnowledge.clarifications(state, review.blocks());
            }
            if (!Files.isRegularFile(docFile)) {
                return null;
            }
            KnowledgeLayers layers = new KnowledgeLayers(c.engine());
            if (!layers.any()) {
                return null;
            }
            Path clarFile = c.engine().paths().clarificationsMd(c.feature());
            ClarificationsDoc clar = Files.isRegularFile(clarFile) ? ClarificationsDoc.parse(TextFiles.read(clarFile))
                    : null;
            PlanCheck.Result check = PlanCheck.check(c.engine().root(), c.feature(), layers.planKnowledge(c.feature()));
            return ReviewKnowledge.plan(state, PlanDoc.read(docFile), clar, layers, check.warnings());
        } catch (RuntimeException e) {
            return null;
        }
    }

    private ModelAndView redirect(Ctx c, String code) {
        RedirectView view = new RedirectView("/r/" + c.repo() + "/f/" + c.feature() + "/review/" + c.doc() + "?result="
                + code, false, false, false);
        view.setStatusCode(HttpStatus.SEE_OTHER);
        return new ModelAndView(view);
    }

    /**
     * A refusal: the same page, status 422, with the refusal's one line (escaped by the template) and the text that was
     * typed. An internal error (exit 4) is not a refusal and goes to the error page.
     */
    private ModelAndView refused(Ctx c, AisdlcException e, String typed) {
        if (e.exitCode() == AisdlcException.INTERNAL) {
            throw e;
        }
        ModelAndView mav = new ModelAndView("review/page");
        mav.addObject("page", load(c));
        mav.addObject("error", firstLine(e.getMessage()));
        mav.addObject("draft", typed == null || typed.isBlank() ? null : typed);
        mav.setStatus(HttpStatusCode.valueOf(422));
        return mav;
    }

    private static ModelAndView unknownDoc(String doc) {
        ModelAndView mav = new ModelAndView("review/refused");
        mav.addObject("error", "review comments are for clarifications.md and plan.md only");
        mav.setStatus(HttpStatusCode.valueOf(422));
        return mav;
    }

    private static String firstLine(String message) {
        String m = message == null ? "The request was refused" : message.strip();
        int nl = m.indexOf('\n');
        return nl < 0 ? m : m.substring(0, nl).strip();
    }
}
