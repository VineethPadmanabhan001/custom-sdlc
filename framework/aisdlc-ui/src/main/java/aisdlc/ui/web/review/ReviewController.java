package aisdlc.ui.web.review;

import aisdlc.core.AisdlcException;
import aisdlc.engine.DocBlocks;
import aisdlc.engine.Engine;
import aisdlc.engine.HumanActions;
import aisdlc.engine.ReviewComments;
import aisdlc.questions.NewQuestion;
import aisdlc.questions.Question;
import aisdlc.runner.RunView;
import aisdlc.runner.StageRunner;
import aisdlc.ui.NotFoundException;
import aisdlc.ui.web.features.FeatureTargets;
import aisdlc.ui.web.stages.OldAddresses;
import aisdlc.ui.web.stages.StagePages;
import aisdlc.ui.web.stages.StageRequest;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Controller;
import org.springframework.ui.ExtendedModelMap;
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

    /** The reason {@code plan revise} records for a Send back (9.8). */
    static final String REVISE_REASON = "review comments";

    private final FeatureTargets targets;
    private final StagePages pages;

    public ReviewController(FeatureTargets targets, StagePages pages) {
        this.targets = targets;
        this.pages = pages;
    }

    /** What one request works on. */
    private record Ctx(FeatureTargets.Target target, String feature, String doc, String file) {

        ReviewComments comments() {
            return new ReviewComments(engine());
        }

        Engine engine() {
            return target.engine();
        }

        /** The stage whose page shows the document: 5 for the clarifications record, 6 for the plan. */
        int stage() {
            return "plan".equals(doc) ? 6 : 5;
        }
    }

    // ---- the page ----

    /** The old address of a review page: stage 5 or 6 shows it since the UI redesign's step 3. */
    @GetMapping("/{doc}")
    public ModelAndView page(@PathVariable String repo, @PathVariable String feature, @PathVariable String doc,
                             HttpServletRequest request) {
        Ctx c = ctx(repo, feature, doc);
        if (c == null) {
            throw new NotFoundException("no review page for '" + doc + "'");
        }
        return OldAddresses.to(c.target(), c.stage(), null, request);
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
            StageRunner runner = targets.runner(c.target());
            RunView view = runner.view(feature);
            if (view.status() != RunView.Status.IDLE || view.otherFeature() != null) {
                throw AisdlcException.refused("A step is open for this feature. Finish it or give it up on the current "
                        + "stage's page, then send the comments back");
            }
            if (!"yes".equals(confirm)) {
                return show(StageRequest.of(c.target(), c.stage()).part("review", page).part("confirming", true), 200);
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
        FeatureTargets.Target t = targets.require(repo, feature);
        String file = ReviewPages.FILES.get(doc);
        return file == null ? null : new Ctx(t, feature, doc, file);
    }

    private static ReviewPage load(Ctx c) {
        return ReviewPages.load(c.engine(), c.target().repoId(), c.feature(), c.doc());
    }

    private ModelAndView show(StageRequest r, int status) {
        ExtendedModelMap model = new ExtendedModelMap();
        ModelAndView mav = new ModelAndView(pages.show(r, model), model);
        mav.setStatus(HttpStatusCode.valueOf(status));
        return mav;
    }

    private ModelAndView redirect(Ctx c, String code) {
        RedirectView view = new RedirectView("/r/" + c.target().repoId() + "/f/" + c.feature() + "/stages/" + c.stage()
                + "?result=" + code, false, false, false);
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
        return show(StageRequest.of(c.target(), c.stage()).refusal(firstLine(e.getMessage()))
                .part("draft", typed == null || typed.isBlank() ? null : typed), 422);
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
