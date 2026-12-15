package aisdlc.ui.web.trail;

import aisdlc.core.FeatureState;
import aisdlc.engine.Engine;
import aisdlc.engine.ReviewComments;
import aisdlc.questions.Question;
import aisdlc.runner.ApprovalLog;
import aisdlc.runner.UsageLine;
import aisdlc.runner.UsageRecorder;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads what {@link Trail} is made of, from the feature's own records (UI redesign plan, steps 4 and 6). A record that
 * cannot be read leaves its entries out; it never stops a page. Reads only.
 */
public final class Trails {

    private Trails() {
    }

    /** Every entry of a feature, in order. */
    public static List<Trail.Entry> of(Engine engine, String repoId, String feature) {
        return of(engine, repoId, engine.store().read(feature), usage(engine, feature));
    }

    /** As the other, from a state and usage lines that were read already. */
    public static List<Trail.Entry> of(Engine engine, String repoId, FeatureState s, List<UsageLine> usage) {
        return Trail.of("/r/" + repoId + "/f/" + s.feature, s, usage, questions(engine, s.feature), comments(engine, s.feature),
                approvals(engine, s.feature));
    }

    /** The UI's usage lines; runs from a terminal have none. */
    public static List<UsageLine> usage(Engine engine, String feature) {
        try {
            return new UsageRecorder(engine.paths()).read(feature);
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    /** The permission requests of the runs from this UI; those of a terminal run are not recorded anywhere. */
    public static List<ApprovalLog.Line> approvals(Engine engine, String feature) {
        try {
            return new ApprovalLog(engine.paths()).read(feature);
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    public static List<Question> questions(Engine engine, String feature) {
        try {
            return engine.questions(feature).all();
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    /** The comments on the two reviewed documents, with their times. */
    public static List<Trail.Comment> comments(Engine engine, String feature) {
        List<Trail.Comment> out = new ArrayList<>();
        ReviewComments rc = new ReviewComments(engine);
        for (String doc : List.of("clarifications.md", "plan.md")) {
            try {
                ReviewComments.Review r = rc.review(feature, doc);
                r.byAnchor().forEach((anchor, list) -> list.forEach(c -> out.add(new Trail.Comment(doc, c.at(), c.anchor(),
                        c.text()))));
                r.unmatched().forEach(c -> out.add(new Trail.Comment(doc, c.at(), c.anchor(), c.text())));
            } catch (RuntimeException e) {
                // a document or its comments cannot be read: the trail goes on without them
            }
        }
        return out;
    }
}
