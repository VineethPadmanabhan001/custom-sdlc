package aisdlc.engine;

import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.questions.ClarificationsCheck;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Stage 5, clarify: the griller writes {@code clarifications.md} while its check fails, at most
 * {@value #ATTEMPTS} times, then {@code stop}; then the deviation patches ({@link ClarifyPatches}, WP18). In quick mode
 * the stage is the patches only ({@link ClarifyPatches#decideQuick}).
 */
public final class ClarifyStage implements StageHandler {

    /** How many times the clarifications record is tried before the engine stops. */
    static final int ATTEMPTS = 2;

    private final Engine engine;
    private final ClarifyPatches patches;

    public ClarifyStage(Engine engine) {
        this.engine = engine;
        this.patches = new ClarifyPatches(engine);
    }

    @Override
    public int stage() {
        return 5;
    }

    @Override
    public Answer decide(StepContext ctx) {
        String feature = ctx.feature();
        FeatureState s = ctx.state();
        if (FeatureState.MODE_QUICK.equals(s.mode)) {
            return patches.decideQuick(ctx);
        }
        ClarificationsCheck.Result check = ClarificationsCheck.check(engine.root(), feature);
        List<String> patchFailures = patches.failures(feature, s);
        if (check.ok() && patchFailures.isEmpty()) {
            Optional<Answer> next = patches.decide(ctx);
            if (next.isPresent()) {
                return next.get();
            }
            return ctx.done("Stage 5 (clarify) is done: clarifications.md passes its check. " + StepContext.nextHint(s));
        }
        List<String> all = new ArrayList<>(check.messages());
        all.addAll(patchFailures);
        if (s.clarify.attempts >= ATTEMPTS) {
            return ctx.stop(Answer.STOP_CHECK_FAILED, "clarifications.md still fails its check after " + ATTEMPTS + " attempts.",
                    "after " + ATTEMPTS + " attempts these failures remain: " + String.join("; ", all) + ". Fix "
                            + ctx.featureRel() + "clarifications.md by hand, then run `aisdlc step` again.", null, List.of());
        }
        Optional<Answer> pre = ctx.checkBeforeAgent();
        if (pre.isPresent()) {
            return pre.get();
        }
        Path clar = engine.paths().clarificationsMd(feature);
        if (!Files.isRegularFile(clar)) {
            String template = engine.templates().read("clarifications.md");
            TextFiles.write(clar, template.replace("# Clarifications: <feature>", "# Clarifications: " + feature));
        }
        String agent = engine.config().getString("agents.clarify", "aisdlc:griller");
        List<String> failures = s.clarify.attempts == 0 ? List.of() : check.messages();
        Map<String, String> extra = patches.briefValues(feature, s);
        if (s.clarify.attempts > 0 && !patchFailures.isEmpty()) {
            extra.put("patchFailures", Briefs.bullets(patchFailures));
        }
        String brief = ctx.briefs().write1a("clarify", feature, s.grill.round, failures, extra);
        return ctx.agent(new StepContext.AgentCall(agent, "griller", brief, "Run the " + agent + " agent on the brief: write "
                + ctx.featureRel() + "clarifications.md (attempt " + (s.clarify.attempts + 1) + " of " + ATTEMPTS + ").")
                .hideRole()
                .onIssue((st, a) -> st.clarify.attempts++));
    }

    @Override
    public String afterAgent(StepContext ctx, OpenStepView step, AfterReport report) {
        if (FeatureState.MODE_QUICK.equals(ctx.state().mode)) {
            return patches.afterAgentQuick(ctx, step);
        }
        return null;
    }

    @Override
    public void afterChoice(StepContext ctx, OpenStepView step, AfterReport report) {
        patches.afterChoice(ctx, step, report);
    }

    /** The clarifications check, plus the patches' (quick mode: the patches' only). */
    @Override
    public List<String> exitCheck(String feature, FeatureState s) {
        List<String> out = new ArrayList<>();
        if (!FeatureState.MODE_QUICK.equals(s.mode)) {
            out.addAll(ClarificationsCheck.check(engine.root(), feature).messages());
        }
        out.addAll(patches.exitCheck(feature, s));
        return out;
    }
}
