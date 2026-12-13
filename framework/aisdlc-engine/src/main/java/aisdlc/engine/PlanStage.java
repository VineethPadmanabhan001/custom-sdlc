package aisdlc.engine;

import aisdlc.core.FeatureState;
import aisdlc.core.Ids;
import aisdlc.core.TextFiles;
import aisdlc.plan.ContractOperations;
import aisdlc.plan.PlanCheck;
import aisdlc.plan.PlanInputs;
import aisdlc.questions.ClarificationsDoc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Stage 6, plan (section 8.4): the planner writes {@code plan.md} while {@code check plan} fails, at most
 * {@value #ATTEMPTS} runs, then {@code stop} {@code check-failed}; before the plan is locked, a change in
 * {@code reviews/plan.md} runs the planner again with the comments (DD-7, O-39).
 *
 * <ol>
 *   <li>{@link #prepare} copies {@code templates/plan.md} to {@code plan.md} when it is missing, with the feature name
 *       in the title (agreements A-2, A-10), in every mode.</li>
 *   <li>The planner has not run yet ({@code plan.attempts} is 0): {@code agent} planner, brief {@code plan}.</li>
 *   <li>{@code check plan} fails and fewer than {@value #ATTEMPTS} runs were made: the planner again, with the failures.</li>
 *   <li>It still fails: {@code stop} {@code check-failed}.</li>
 *   <li>It passes, the plan is not locked, and the hash of {@code reviews/plan.md} differs from the one last given to a
 *       planner run: the planner again, with the comments. That run counts as the first of a fresh pair.</li>
 *   <li>Otherwise {@code done}, and the state's {@code phases} follow the plan.</li>
 * </ol>
 * The exit check is {@code check plan}.
 */
public final class PlanStage implements StageHandler {

    /** Planner runs before the stage stops, like clarify ({@code plan.attempts} in the configuration). */
    static final int ATTEMPTS = 2;

    private final Engine engine;

    public PlanStage(Engine engine) {
        this.engine = engine;
    }

    @Override
    public int stage() {
        return 6;
    }

    @Override
    public void prepare(StepContext ctx) {
        Path plan = engine.paths().planMd(ctx.feature());
        if (ctx.copyTemplateIfMissing("plan.md", plan, Map.of())) {
            String text = TextFiles.read(plan);
            TextFiles.write(plan, text.replace("# Plan: <feature>", "# Plan: " + ctx.feature()));
        }
    }

    private int attempts() {
        return Math.max(1, engine.config().getInt("plan.attempts", ATTEMPTS));
    }

    @Override
    public Answer decide(StepContext ctx) {
        String feature = ctx.feature();
        FeatureState s = ctx.state();
        if (s.plan.attempts == 0) {
            return run(ctx, s, List.of(), false);
        }
        PlanCheck.Result check = PlanCheck.check(engine.root(), feature);
        if (!check.ok()) {
            if (s.plan.attempts >= attempts()) {
                return ctx.stop(Answer.STOP_CHECK_FAILED, "plan.md still fails check plan after " + attempts() + " planner runs.",
                        "after " + attempts() + " runs these failures remain: " + String.join("; ", check.messages())
                                + ". Fix " + engine.paths().rel(engine.paths().planMd(feature)) + " by hand, then run `aisdlc step` again.",
                        null, List.of());
            }
            return run(ctx, s, check.messages(), false);
        }
        if (s.documents.plan.lockedAt == null && commentsChanged(feature, s)) {
            return run(ctx, s, List.of(), true);
        }
        ReviseRuns.syncPhases(engine, feature);
        return ctx.done("Stage 6 (plan) is done: plan.md passes check plan. " + StepContext.nextHint(s));
    }

    private boolean commentsChanged(String feature, FeatureState s) {
        Path c = engine.paths().planReviewComments(feature);
        if (!Files.isRegularFile(c) || TextFiles.read(c).isBlank()) {
            return false;
        }
        return !Ids.sha256(c).equals(s.plan.commentsSha256);
    }

    private Answer run(StepContext ctx, FeatureState s, List<String> failures, boolean comments) {
        String feature = ctx.feature();
        Optional<Answer> pre = ctx.checkBeforeAgent();
        if (pre.isPresent()) {
            return pre.get();
        }
        Path commentsFile = engine.paths().planReviewComments(feature);
        boolean hasComments = Files.isRegularFile(commentsFile) && !TextFiles.read(commentsFile).isBlank();
        String commentsText = hasComments ? TextFiles.read(commentsFile).strip() : "(none)";
        String hash = hasComments ? Ids.sha256(commentsFile) : null;
        Map<String, String> v = values(feature, s);
        v.put("reviewComments", commentsText);
        v.put("failures", Briefs.bullets(failures));
        String brief = ctx.briefs().write("plan", feature, v);
        String agent = engine.config().getString("agents.plan", "aisdlc:planner");
        int number = comments ? 1 : s.plan.attempts + 1;
        StepContext.AgentCall call = new StepContext.AgentCall(agent, "planner", brief, "Run the " + agent + " agent on the "
                + "brief: " + (comments ? "answer the review comments in " : "write ")
                + engine.paths().rel(engine.paths().planMd(feature)) + " (run " + number + " of " + attempts() + ").")
                .onIssue((st, a) -> {
                    st.plan.attempts = comments ? 1 : st.plan.attempts + 1;
                    st.plan.commentsSha256 = hash;
                });
        if (comments) {
            call.data(D_COMMENTS, true);
        }
        return ctx.agent(call);
    }

    /** The open step's data key that marks a comments run. */
    static final String D_COMMENTS = "comments";

    /**
     * An abandoned comments run (or one whose lease ran out) clears {@code plan.commentsSha256}, so the next {@code step}
     * issues the comments run again and the UI's <b>Send back</b> works after an abandon (slice 1c B-9, lead's call;
     * WP41). Adopting keeps the hash: the run's work is kept as if it was reported.
     */
    @Override
    public void onAbandon(StepContext ctx, OpenStepView step, boolean adopt) {
        if (adopt || !step.isAgent() || !"true".equals(step.dataString(D_COMMENTS))) {
            return;
        }
        ctx.update(st -> {
            if (st.plan.commentsSha256 != null) {
                st.record(engine.clock(), "comments.hash-cleared", AttemptLoop.detail("document", "plan.md", "step",
                        step.id()));
                st.plan.commentsSha256 = null;
            }
        });
    }

    /** The planner has no check of its own here: {@link #decide} runs {@code check plan} at the next step. */
    @Override
    public String afterAgent(StepContext ctx, OpenStepView step, AfterReport report) {
        if (!Files.isRegularFile(engine.paths().planMd(ctx.feature()))) {
            return "plan.md is missing after the planner run";
        }
        return null;
    }

    @Override
    public List<String> exitCheck(String feature, FeatureState s) {
        // `state advance` counts the phases from the state, also when the plan was edited by hand and no step ran
        ReviseRuns.syncPhases(engine, feature);
        return new ArrayList<>(PlanCheck.check(engine.root(), feature).messages());
    }

    // ---- the plan brief's placeholders (section 8.12) ----

    private Map<String, String> values(String feature, FeatureState s) {
        boolean quick = FeatureState.MODE_QUICK.equals(s.mode);
        PlanInputs in = PlanInputs.gather(engine.root(), feature);
        ClarificationsDoc doc = in.clarifications();
        Map<String, String> v = new LinkedHashMap<>();
        v.put("mode", s.mode);
        v.put("description", quick && s.quick != null && s.quick.description != null ? s.quick.description : "");
        Path clar = engine.paths().clarificationsMd(feature);
        v.put("clarifications", Files.isRegularFile(clar) ? TextFiles.read(clar).strip() : "(none)");
        List<String> reqs = new ArrayList<>();
        if (quick) {
            reqs.add("QR-01: " + (s.quick == null ? "the described change" : s.quick.description));
        } else if (doc != null) {
            for (ClarificationsDoc.Requirement r : doc.requirements()) {
                reqs.add(r.id() + ": " + Briefs.oneLine(r.text()));
            }
        }
        v.put("requirements", Briefs.bullets(reqs));
        List<String> devs = new ArrayList<>();
        List<String> assumptions = new ArrayList<>();
        if (doc != null) {
            for (ClarificationsDoc.Item i : doc.items()) {
                if (i.kind() == 'D') {
                    devs.add(i.id() + " (Side: " + i.key("side") + ", Owner: " + i.key("owner") + "): " + Briefs.oneLine(i.title()));
                } else if (i.kind() == 'A') {
                    assumptions.add(i.id() + " (" + i.key("question") + ", stakes " + i.key("stakes") + "): "
                            + Briefs.oneLine(i.key("assumed")));
                }
            }
        }
        v.put("deviations", Briefs.bullets(devs));
        v.put("assumptions", Briefs.bullets(assumptions));
        List<String> ops = new ArrayList<>();
        if (in.operations() != null) {
            for (ContractOperations.Operation o : in.operations()) {
                ops.add(o.label());
            }
        }
        v.put("operations", Briefs.bullets(ops));
        v.put("contractTests", in.contractTests());
        boolean setupNeeded = in.contractTestsOn() && in.contractName() != null && !in.setupPresent();
        v.put("contractSetupNeeded", setupNeeded ? "yes" : "no");
        v.put("phaseMaxTasks", String.valueOf(in.maxTasks()));
        v.put("planFile", engine.paths().rel(engine.paths().planMd(feature)));
        return v;
    }
}
