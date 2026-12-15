package aisdlc.ui.web.progress;

import aisdlc.core.FeatureState;
import aisdlc.engine.Engine;
import aisdlc.engine.ReviewFindings;
import aisdlc.plan.PlanDoc;
import aisdlc.runner.RunView;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Function;

/**
 * Builds the {@link ProgressPage} of a feature: the phases with their tasks, for stage 8's page (UI redesign plan, step
 * 3b). Reads only.
 */
public final class ProgressPages {

    private ProgressPages() {
    }

    public static ProgressPage build(Engine engine, String repoId, String feature, RunView view) {
        PlanDoc plan = null;
        String planProblem = null;
        Path planFile = engine.paths().planMd(feature);
        if (!Files.isRegularFile(planFile)) {
            planProblem = "There is no plan.md yet, so tasks show only what the state knows of them.";
        } else {
            try {
                plan = PlanDoc.read(planFile);
            } catch (RuntimeException e) {
                planProblem = "plan.md cannot be read, so tasks show only what the state knows of them.";
            }
        }
        int perAgent = 2;
        String escalation = "aisdlc:builder-opus";
        try {
            perAgent = engine.config().getInt("build.attemptsPerAgent", 2);
            escalation = engine.config().getString("agents.build-escalation", escalation);
        } catch (RuntimeException e) {
            // the defaults of the engine stay
        }
        FeatureState state = engine.state(feature);
        Function<String, ReviewFindings> findings = phase -> findings(engine, feature, phase);
        return ProgressPage.of(repoId, state, plan, planProblem, findings, perAgent, escalation, view, null, null)
                .withKnowledge(state, findings);
    }

    private static ReviewFindings findings(Engine engine, String feature, String phaseId) {
        try {
            return ReviewFindings.read(engine.paths(), feature, phaseId);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
