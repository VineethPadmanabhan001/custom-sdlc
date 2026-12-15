package aisdlc.ui.web.review;

import aisdlc.core.FeatureState;
import aisdlc.core.Ids;
import aisdlc.core.TextFiles;
import aisdlc.engine.Engine;
import aisdlc.engine.KnowledgeLayers;
import aisdlc.engine.ReviewComments;
import aisdlc.plan.PlanCheck;
import aisdlc.plan.PlanDoc;
import aisdlc.questions.ClarificationsDoc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * Builds the {@link ReviewPage} of one of the two documents a developer reviews, for the review's own controller and for
 * the stage pages (UI redesign plan, step 3b). Reads only.
 */
public final class ReviewPages {

    /** The documents by their name in an address. */
    public static final Map<String, String> FILES = Map.of("clarifications", "clarifications.md", "plan", "plan.md");

    private ReviewPages() {
    }

    /** The document of {@code doc} ({@code clarifications} or {@code plan}) with its comments and its knowledge. */
    public static ReviewPage load(Engine engine, String repo, String feature, String doc) {
        String file = FILES.get(doc);
        FeatureState state = engine.store().read(feature);
        ReviewComments rc = new ReviewComments(engine);
        Path docFile = rc.documentFile(feature, file);
        Path commentsFile = rc.commentsFile(feature, file);
        boolean hasComments = Files.isRegularFile(commentsFile) && !TextFiles.read(commentsFile).isBlank();
        String sent = "plan".equals(doc) ? state.plan.commentsSha256 : state.clarify.commentsSha256;
        boolean alreadySent = hasComments && Ids.sha256(commentsFile).equals(sent);
        ReviewComments.Review review = rc.review(feature, file);
        return ReviewPage.of(repo, feature, doc, file, Files.isRegularFile(docFile), state, review, hasComments, alreadySent)
                .withKnowledge(knowledge(engine, feature, doc, state, review, docFile));
    }

    /**
     * The knowledge the page shows (slice 2, 8.7): the feature's matches on {@code clarifications.md}; each task's skills
     * and the {@code check plan} warnings on {@code plan.md}, when the catalogue holds a skill. Null for a feature with no
     * knowledge (the state's {@code knowledge} is null), so the page is as before. It reads only; knowledge that cannot be
     * read shows nothing.
     */
    private static ReviewKnowledge knowledge(Engine engine, String feature, String doc, FeatureState state,
                                             ReviewComments.Review review, Path docFile) {
        if (state.knowledge == null) {
            return null;
        }
        try {
            if ("clarifications".equals(doc)) {
                return ReviewKnowledge.clarifications(state, review.blocks());
            }
            if (!Files.isRegularFile(docFile)) {
                return null;
            }
            KnowledgeLayers layers = new KnowledgeLayers(engine);
            if (!layers.any()) {
                return null;
            }
            Path clarFile = engine.paths().clarificationsMd(feature);
            ClarificationsDoc clar = Files.isRegularFile(clarFile) ? ClarificationsDoc.parse(TextFiles.read(clarFile))
                    : null;
            PlanCheck.Result check = PlanCheck.check(engine.root(), feature, layers.planKnowledge(feature));
            return ReviewKnowledge.plan(state, PlanDoc.read(docFile), clar, layers, check.warnings());
        } catch (RuntimeException e) {
            return null;
        }
    }
}
