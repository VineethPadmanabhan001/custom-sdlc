package aisdlc.engine;

import aisdlc.core.FeatureState;
import aisdlc.plan.PlanDoc;
import aisdlc.report.AuditSummary;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Stage 11, finish (spec section 8.4; design section 2 stage 11, N-3, O-21). Nothing new is committed: each PR already
 * carries its audit report.
 *
 * <ul>
 *   <li>Every PR the feature needs has a number (the plan PR in full mode, unless stage 7 was skipped; one per phase):
 *       {@code done}, with the audit summary of {@code aisdlc report}; the message names {@code aisdlc report --measures}.
 *       Leaving the stage ({@code state advance}) goes to stage 12, the retro (slice 2, DD-32); leaving that one completes
 *       the feature: stage 13 and {@code completedAt} (O-21, O-114).</li>
 *   <li>Otherwise {@code human} {@code run-command}: for a PR prepared but not recorded, {@code pr record}; for one never
 *       prepared, {@code pr open}.</li>
 * </ul>
 * <b>Exit check:</b> every phase (and in full mode the plan) has a PR number.
 */
public final class FinishStage implements StageHandler {

    private final Engine engine;

    public FinishStage(Engine engine) {
        this.engine = engine;
    }

    @Override
    public int stage() {
        return Stages.FINISH;
    }

    @Override
    public Answer decide(StepContext ctx) {
        FeatureState s = ctx.state();
        List<Missing> missing = missing(ctx.feature(), s);
        if (missing.isEmpty()) {
            PrSteps steps = new PrSteps(engine);
            AuditSummary summary = new AuditSummary(steps.reportEnv());
            String text = summary.toText(summary.summarize(ctx.feature())).strip();
            return ctx.done("Every PR of " + ctx.feature() + " has a number. Run `aisdlc report --measures` for the pilot "
                    + "measures (`--export <file>` keeps them); they work at any time, also after the merges. "
                    + ctx.nextHint() + "\n\n" + text);
        }
        List<String> commands = new ArrayList<>();
        List<String> what = new ArrayList<>();
        for (Missing m : missing) {
            commands.add(m.command() + ctx.featureFlag());
            what.add(m.text());
        }
        return ctx.human("run-command", String.join("\n", commands), "The feature cannot finish yet: " + String.join("; ", what)
                + ". Run the command" + (commands.size() > 1 ? "s" : "") + " shown, then type /aisdlc:next again.");
    }

    @Override
    public List<String> exitCheck(String feature, FeatureState s) {
        List<String> out = new ArrayList<>();
        for (Missing m : missing(feature, s)) {
            out.add(m.text());
        }
        return out;
    }

    /** One PR without a number: what to say, and the command that fixes it. */
    private record Missing(String text, String command) {
    }

    private List<Missing> missing(String feature, FeatureState s) {
        List<Missing> out = new ArrayList<>();
        PrSteps steps = new PrSteps(engine);
        boolean quick = FeatureState.MODE_QUICK.equals(s.mode);
        boolean planSkipped = s.skipped.stream().anyMatch(k -> k.stage == 7);
        if (!quick && !planSkipped) {
            PrSteps.Target t = steps.planTarget(s);
            check(out, s, t, "the plan PR", "aisdlc pr open --kind plan");
        }
        int phases = quick ? 1 : phaseCount(feature, s);
        for (int n = 1; n <= phases; n++) {
            PrSteps.Target t = steps.phaseTarget(s, n);
            check(out, s, t, "the PR of phase " + t.phase(), "aisdlc pr open --kind phase --phase "
                    + t.phase().toLowerCase(Locale.ROOT));
        }
        return out;
    }

    private static void check(List<Missing> out, FeatureState s, PrSteps.Target t, String what, String open) {
        FeatureState.Pr pr = PrSteps.prOf(s, t.branch());
        if (pr == null) {
            out.add(new Missing(what + " (" + t.branch() + ") is not prepared", open));
        } else if (pr.number == null) {
            out.add(new Missing(what + " (" + t.branch() + ") has no recorded number",
                    "aisdlc pr record <number> --branch " + t.branch()));
        }
    }

    /** The phases: those of the state, else those of the plan; at least one. */
    private int phaseCount(String feature, FeatureState s) {
        int n = s.phases.size();
        Path plan = engine.paths().planMd(feature);
        if (Files.isRegularFile(plan)) {
            n = Math.max(n, PlanDoc.read(plan).phases().size());
        }
        return Math.max(1, n);
    }
}
