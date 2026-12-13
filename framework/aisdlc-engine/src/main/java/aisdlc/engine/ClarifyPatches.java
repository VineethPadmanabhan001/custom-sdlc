package aisdlc.engine;

import aisdlc.contract.DeviationPatchService;
import aisdlc.contract.DeviationPatches;
import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Stage 5's deviation patches (section 8.4, the stage-5 row; DD-22, N-9, O-1), called by {@link ClarifyStage}. The
 * griller writes {@code deviation-patches.yaml}; the jar checks every patch against the pinned contract
 * ({@code DeviationPatchService}, A-15), shows each one to the developer as an {@code ask} of type {@code patch} with the
 * plain difference, and merges an accepted one into {@code deviations.yaml} and the effective contract.
 *
 * <p>The calls, in order, within {@link ClarifyStage#decide}:
 * <ol>
 *   <li>{@link #failures}: a refused patch, a design-side deviation with no patch, a patch the developer rejected (with
 *       the reason). Non-empty means the griller runs again, as a clarify attempt, with them in {@code {{patchFailures}}}.</li>
 *   <li>Once {@code clarifications.md} passes and there are no failures: {@link #decide} gives the next patch ask; empty
 *       when every patch is accepted and {@code deviations.yaml} and the effective contract are written. Stage 5 is then
 *       {@code done}.</li>
 *   <li>{@link #afterChoice} records the developer's accept or reject of a patch ask (ClarifyStage owns the ask).</li>
 * </ol>
 * In quick mode stage 5 is only this ({@link #decideQuick}, brief {@code quick-clarify}, agreement A-1). Nothing here
 * applies when {@code contract.tests} is {@code off} (there is no effective contract then, DD-22).
 */
public class ClarifyPatches {

    /** The history event of a rejected patch ask. */
    static final String REJECTED = "patch.rejected";

    private final Engine engine;
    private final PatchWork work;

    public ClarifyPatches(Engine engine) {
        this.engine = engine;
        this.work = new PatchWork(engine);
    }

    /** Patch failures for the next clarify attempt; empty when none. */
    public List<String> failures(String feature, FeatureState s) {
        List<String> out = new ArrayList<>();
        if (!work.enabled(s)) {
            return out;
        }
        out.addAll(work.refusals(feature, s));
        out.addAll(work.missing(feature, s));
        out.addAll(rejections(s));
        return out;
    }

    /** What the developer rejected since the griller last ran in stage 5: the next run gets it as a failure. */
    private static List<String> rejections(FeatureState s) {
        List<String> out = new ArrayList<>();
        for (int i = s.history.size() - 1; i >= 0; i--) {
            FeatureState.HistoryEntry h = s.history.get(i);
            Map<String, Object> d = h.detail == null ? Map.of() : h.detail;
            if ("step.issued".equals(h.event) && "agent".equals(d.get("kind")) && "5".equals(String.valueOf(d.get("stage")))) {
                break;
            }
            if (REJECTED.equals(h.event)) {
                out.add(0, "the developer rejected the patch for " + d.get("deviation") + ": " + d.get("reason"));
            }
        }
        return out;
    }

    /** The next patch step once {@code clarifications.md} passes, or empty when stage 5 is done. */
    public Optional<Answer> decide(StepContext ctx) {
        FeatureState s = ctx.state();
        if (!work.enabled(s)) {
            return Optional.empty();
        }
        List<DeviationPatchService.Verdict> toAsk = work.toAsk(ctx.feature(), s);
        if (!toAsk.isEmpty()) {
            return Optional.of(ask(ctx, toAsk.get(0), toAsk.size()));
        }
        work.ensureEffective(ctx.feature(), s);
        return Optional.empty();
    }

    private Answer ask(StepContext ctx, DeviationPatchService.Verdict v, int left) {
        String prompt = "Accept the contract patch for deviation " + v.deviation() + "?";
        List<Answer.Choice> choices = List.of(new Answer.Choice("accept", "Accept", false),
                new Answer.Choice("reject", "Reject, and say why", true));
        return ctx.askChoice(new StepContext.ChoiceCall(Answer.ASK_PATCH, prompt, work.askDetail(v), choices,
                "Show the developer the patch for " + v.deviation() + " (" + left + " patch" + (left == 1 ? "" : "es")
                        + " to decide) and report the choice.").data("deviation", v.deviation()));
    }

    /** Stage 5 in quick mode with an API change: the griller's {@code quick-clarify} run and the patch asks. */
    public Answer decideQuick(StepContext ctx) {
        String feature = ctx.feature();
        FeatureState s = ctx.state();
        if (s.contract == null || s.contract.name == null || s.contract.name.isBlank()) {
            return ctx.stop(Answer.STOP_CHECK_FAILED, "Quick mode with an API change needs a pinned contract.",
                    "no contract is pinned", null, List.of("aisdlc contract pin <file>, then `aisdlc step` again"));
        }
        if (!work.enabled(s)) {
            return ctx.done("Contract tests are off, so no contract patches are kept: stage 5 is done. " + StepContext.nextHint(s));
        }
        List<String> failures = failures(feature, s);
        if (s.clarify.attempts == 0 || !failures.isEmpty()) {
            if (s.clarify.attempts >= ClarifyStage.ATTEMPTS) {
                return ctx.stop(Answer.STOP_CHECK_FAILED, "The deviation patches still fail after " + ClarifyStage.ATTEMPTS
                        + " attempts.", "after " + ClarifyStage.ATTEMPTS + " attempts these failures remain: "
                        + String.join("; ", failures) + ". Fix " + engine.paths().rel(engine.paths().deviationPatches(feature))
                        + " by hand, then run `aisdlc step` again.", null, List.of());
            }
            Optional<Answer> pre = ctx.checkBeforeAgent();
            if (pre.isPresent()) {
                return pre.get();
            }
            Map<String, String> v = briefValues(feature, s);
            v.put("description", s.quick == null || s.quick.description == null ? "" : s.quick.description);
            v.put("failures", s.clarify.attempts == 0 ? "(none)" : Briefs.bullets(failures));
            String brief = ctx.briefs().write("quick-clarify", feature, v);
            String agent = engine.config().getString("agents.clarify", "aisdlc:griller");
            return ctx.agent(new StepContext.AgentCall(agent, "griller", brief, "Run the " + agent + " agent on the brief: "
                    + "find the contract deviations of the quick change (attempt " + (s.clarify.attempts + 1) + " of "
                    + ClarifyStage.ATTEMPTS + ").").hideRole().onIssue((st, a) -> st.clarify.attempts++));
        }
        Optional<Answer> next = decide(ctx);
        if (next.isPresent()) {
            return next.get();
        }
        return ctx.done("Stage 5 (clarify) is done: every contract patch of the quick change is accepted. " + StepContext.nextHint(s));
    }

    /** What the quick-mode griller run left: null, or a problem text (stop invalid-result). */
    public String afterAgentQuick(StepContext ctx, OpenStepView step) {
        try {
            DeviationPatches.read(engine.paths().deviationPatches(ctx.feature()));
            return null;
        } catch (AisdlcException e) {
            return e.getMessage();
        }
    }

    /** The developer's choice on a patch ask: accept merges the patch, reject keeps the reason for the next griller run. */
    public void afterChoice(StepContext ctx, OpenStepView step, AfterReport report) {
        String deviation = step.dataString("deviation");
        if (deviation == null) {
            return;
        }
        if ("accept".equals(report.choice())) {
            work.accept(ctx.feature(), ctx.state(), step.id(), deviation);
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("deviation", deviation);
            d.put("step", step.id());
            ctx.record("patch.accepted", d);
        } else if ("reject".equals(report.choice())) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("deviation", deviation);
            d.put("reason", report.text() == null ? "" : Briefs.oneLine(report.text()));
            ctx.record(REJECTED, d);
        }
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
        List<String> out = new ArrayList<>();
        if (!work.enabled(s)) {
            return out;
        }
        out.addAll(work.missing(feature, s));
        out.addAll(work.refusals(feature, s));
        try {
            for (DeviationPatchService.Verdict v : work.toAsk(feature, s)) {
                out.add("the patch for " + v.deviation() + " is not accepted yet");
            }
        } catch (AisdlcException e) {
            // already reported by refusals()
        }
        return out;
    }
}
