package aisdlc.probe.checks;

import aisdlc.install.CopilotCli;
import aisdlc.probe.Mode;
import aisdlc.probe.Outcome;
import aisdlc.probe.ProbeContext;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Check 2: does the CLI accept the model IDs the platform names? One {@code -p} run per tier model, plus the Opus ID
 * that may become the strong tier and a cheap contrast model for check 3. A run that exits 0 means the ID is accepted.
 * The CLI gives one message for an unknown ID and for one the plan does not allow (laptop check 2a), so a refusal is
 * reported as "not accepted", never as "does not exist".
 *
 * <p>An accepted {@code claude-opus-5.5} sets {@code models.tiers.strong}. A tier model that is not accepted fails the
 * check and sets nothing: a replacement is a person's choice, and the evidence lists the Claude IDs the CLI named.
 */
final class ModelIdsProbe extends BaseProbe {

    static final String OPUS = "claude-opus-5.5";
    static final String CONTRAST = "claude-haiku-5.5";
    static final String ACCEPTED_KEY = "models.accepted";

    ModelIdsProbe() {
        super("2", "The CLI accepts the model IDs", Mode.MODEL_CALLS, "models.tiers.strong");
    }

    static Set<String> tierModels(ProbeContext ctx) {
        Set<String> tiers = new LinkedHashSet<>();
        for (Object v : ctx.config().getMap("models.tiers").values()) {
            if (v != null && !String.valueOf(v).isBlank()) {
                tiers.add(String.valueOf(v).trim());
            }
        }
        return tiers;
    }

    private static Set<String> toRun(ProbeContext ctx) {
        Set<String> all = new LinkedHashSet<>(tierModels(ctx));
        all.add(OPUS);
        all.add(CONTRAST);
        return all;
    }

    @Override
    public int modelRuns(ProbeContext ctx) {
        return toRun(ctx).size();
    }

    @Override
    public String waitNote() {
        return "one model call per model, a few seconds each";
    }

    @Override
    public Outcome run(ProbeContext ctx) {
        CopilotCli cli = ctx.env().copilot();
        if (cli == null) {
            return Outcome.fail("the Copilot CLI was not found on the PATH (set AISDLC_COPILOT to its path)");
        }
        Path empty = ctx.scratch("scratch/empty");
        Set<String> tiers = tierModels(ctx);
        List<String> accepted = new ArrayList<>();
        List<String> refused = new ArrayList<>();
        Set<String> listed = new LinkedHashSet<>();
        String firstProblem = null;
        for (String model : toRun(ctx)) {
            CopilotRun.Result r = CopilotRun.run(ctx, cli, empty, "Reply with one word: ok", List.of("--model", model),
                    "model-" + model, Duration.ofSeconds(ctx.tuning().modelRunSeconds()), Map.of());
            if (r.ok()) {
                accepted.add(model);
            } else {
                refused.add(model);
                listed.addAll(r.claudeIds());
                if (firstProblem == null && (!r.started() || r.timedOut())) {
                    firstProblem = model + ": " + r.reason();
                }
            }
        }
        ctx.shared().put(ACCEPTED_KEY, List.copyOf(accepted));
        listed.removeAll(refused);
        String text = "accepted: " + (accepted.isEmpty() ? "none" : String.join(", ", accepted))
                + (refused.isEmpty() ? "" : "; not accepted (unknown to the CLI, or not on this plan: the CLI gives one message for both): "
                + String.join(", ", refused))
                + (!refused.isEmpty() && !listed.isEmpty() ? "; Claude IDs the CLI named: " + String.join(", ", listed) : "")
                + (firstProblem == null ? "" : "; " + firstProblem)
                + ". The runs also show that the sign-in works.";
        List<String> tierRefused = tiers.stream().filter(refused::contains).toList();
        if (!tierRefused.isEmpty()) {
            return Outcome.fail("a model the platform maps to a tier was not accepted (" + String.join(", ", tierRefused)
                    + "); nothing is set, pick the IDs from the /model list. " + text);
        }
        String strong = ctx.config().getString("models.tiers.strong");
        if (accepted.contains(OPUS) && !OPUS.equals(strong)) {
            return Outcome.pass(text + " " + OPUS + " is accepted, so the strong tier moves to it (it was " + strong + ").",
                    Outcome.setting("models.tiers.strong", OPUS));
        }
        if (!accepted.contains(OPUS)) {
            return Outcome.pass(text + " The strong tier stays " + strong + ".");
        }
        return Outcome.pass(text);
    }

}
