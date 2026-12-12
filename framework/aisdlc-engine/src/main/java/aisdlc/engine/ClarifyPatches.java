package aisdlc.engine;

import aisdlc.core.FeatureState;
import aisdlc.core.Paths;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Stage 5's deviation patches (section 8.4, the stage-5 row; DD-22, O-1), called by {@link ClarifyStage}. A stub until
 * WP18 replaces this file: it finds no patch failure and nothing to ask, so stage 5 behaves as in slice 1a, and it
 * fills the clarify brief's 1b placeholders with plain values. Keep the class name, the public constructor taking the
 * {@link Engine}, and these methods.
 *
 * <p>The calls, in order, within {@link ClarifyStage#decide}:
 * <ol>
 *   <li>{@link #failures}: patch failures (a refused patch, a rejected one with its reason). Non-empty means the
 *       griller runs again, as a clarify attempt, with them in {@code {{patchFailures}}}.</li>
 *   <li>Once {@code clarifications.md} passes and there are no failures: {@link #decide} for the next patch step
 *       ({@code ctx.askChoice} of type {@code patch}); empty when every patch is accepted and {@code deviations.yaml}
 *       and the effective contract are written. Stage 5 is then {@code done}.</li>
 *   <li>{@link #afterChoice} records the developer's accept or reject of a patch ask (ClarifyStage owns the ask).</li>
 * </ol>
 * In quick mode stage 5 is only this ({@link #decideQuick}, brief {@code quick-clarify}).
 */
public class ClarifyPatches {

    private final Engine engine;

    public ClarifyPatches(Engine engine) {
        this.engine = engine;
    }

    /** Patch failures for the next clarify attempt; empty when none. */
    public List<String> failures(String feature, FeatureState s) {
        return List.of();
    }

    /** The next patch step once {@code clarifications.md} passes, or empty when stage 5 is done. */
    public Optional<Answer> decide(StepContext ctx) {
        return Optional.empty();
    }

    /** Stage 5 in quick mode with an API change: the griller's {@code quick-clarify} run and the patch asks. */
    public Answer decideQuick(StepContext ctx) {
        return ctx.stop("Stage 5 in quick mode is built in slice 1b, in a later package (WP18).", "built in slice 1b");
    }

    /** What the quick-mode griller run left: null, or a problem text (stop invalid-result). */
    public String afterAgentQuick(StepContext ctx, OpenStepView step) {
        return null;
    }

    /** The developer's choice on a patch ask. */
    public void afterChoice(StepContext ctx, OpenStepView step, AfterReport report) {
    }

    /**
     * The clarify brief's placeholders of slice 1b: {@code contractTests}, {@code contractFile}, {@code patchesFile},
     * {@code patchFailures}.
     */
    public Map<String, String> briefValues(String feature, FeatureState s) {
        Map<String, String> v = new LinkedHashMap<>();
        String tests = engine.config().getString("contract.tests", "on");
        v.put("contractTests", tests);
        String name = s.contract == null || s.contract.name == null ? null : s.contract.name;
        v.put("contractFile", name == null ? "(no contract is pinned)" : Paths.CONTRACT_REL + "/" + name + ".yaml");
        v.put("patchesFile", engine.paths().rel(engine.paths().deviationPatches(feature)));
        v.put("patchFailures", "(none)");
        return v;
    }

    /** What stage 5's exit check adds: every design-side deviation has a patch that applies and is accepted. */
    public List<String> exitCheck(String feature, FeatureState s) {
        return List.of();
    }
}
