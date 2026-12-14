package aisdlc.engine;

import aisdlc.core.FeatureState;
import aisdlc.core.Ids;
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
 *
 * <p><b>Review comments</b> (slice 1c, O-78; spec 6.6). Before that loop: when {@code reviews/clarifications.md} holds
 * comments whose SHA-256 differs from {@code clarify.commentsSha256}, the griller runs again on brief {@code clarify}
 * with the comments in {@code {{reviewComments}}}, and the hash is stored when the step is issued. The comments run is
 * not counted in {@code clarify.attempts}, like 1b's plan comments (O-39). Every other clarify run carries the comments
 * too and stores their hash, so comments a run already had do not run the griller again. An empty comments file counts
 * as none, as for the plan.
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
        if (s.documents.clarifications.lockedAt == null) {
            new KnowledgeLayers(engine).refresh(feature, false, false); // slice 2, DD-28: a match a late input makes
        }
        Map<String, Object> sync = GrillStage.pendingStaleSync(s);
        if (sync != null && s.documents.clarifications.lockedAt == null) {
            // a re-ingest changed chunks: the contract check again, then one griller run on them (A13)
            GrillStage.recheckContract(ctx, engine, feature);
            return run(ctx, s, check(feature), patches.failures(feature, s), false, sync);
        }
        ClarificationsCheck.Result check = check(feature);
        List<String> patchFailures = patches.failures(feature, s);
        if (s.documents.clarifications.lockedAt == null && commentsChanged(feature, s)) {
            return run(ctx, s, check, patchFailures, true);
        }
        if (passes(check) && patchFailures.isEmpty()) {
            Optional<Answer> next = patches.decide(ctx);
            if (next.isPresent()) {
                return next.get();
            }
            List<String> warnings = warnings(check);
            return ctx.done("Stage 5 (clarify) is done: clarifications.md passes its check. " + (warnings.isEmpty() ? ""
                    : "Warning: " + String.join("; ", warnings) + ". ") + StepContext.nextHint(s));
        }
        List<String> all = new ArrayList<>(check.messages());
        all.addAll(patchFailures);
        if (s.clarify.attempts >= ATTEMPTS) {
            return ctx.stop(Answer.STOP_CHECK_FAILED, "clarifications.md still fails its check after " + ATTEMPTS + " attempts.",
                    "after " + ATTEMPTS + " attempts these failures remain: " + String.join("; ", all) + ". Fix "
                            + ctx.featureRel() + "clarifications.md by hand, then run `aisdlc step` again.", null, List.of());
        }
        return run(ctx, s, check, patchFailures, false);
    }

    /** True when {@code reviews/clarifications.md} holds comments the griller was not given yet (O-78). */
    private boolean commentsChanged(String feature, FeatureState s) {
        Path c = engine.paths().clarificationsReviewComments(feature);
        if (!Files.isRegularFile(c) || TextFiles.read(c).isBlank()) {
            return false;
        }
        return !Ids.sha256(c).equals(s.clarify.commentsSha256);
    }

    /**
     * A griller run on brief {@code clarify}: an attempt of 1a's loop, or ({@code comments}) the run for changed review
     * comments, which is not counted. Both carry the comments and store their hash when issued.
     */
    private Answer run(StepContext ctx, FeatureState s, ClarificationsCheck.Result check, List<String> patchFailures,
                       boolean comments) {
        return run(ctx, s, check, patchFailures, comments, null);
    }

    /**
     * As above; with {@code sync} (a re-ingest that changed chunks, A13) the run is not counted either, and its failures
     * name the changed chunks and the check's failures, so the griller updates the record for them.
     */
    private Answer run(StepContext ctx, FeatureState s, ClarificationsCheck.Result check, List<String> patchFailures,
                       boolean comments, Map<String, Object> sync) {
        String feature = ctx.feature();
        Optional<Answer> pre = ctx.checkBeforeAgent();
        if (pre.isPresent()) {
            return pre.get();
        }
        Path clar = engine.paths().clarificationsMd(feature);
        if (!Files.isRegularFile(clar)) {
            String template = engine.templates().read("clarifications.md");
            KnowledgeLayers knowledge = new KnowledgeLayers(engine);
            if (knowledge.technicalSources(feature, true).any()) {
                // slice 2 (DD-27): the technical section only for a feature with a technical source, so the record of a
                // feature without one starts exactly as before
                template = template.stripTrailing() + "\n" + engine.templates().read("clarifications-technical.md");
            }
            if (!knowledge.recordSkills(ctx.state()).isEmpty()) {
                // slice 2 (DD-28): ## Knowledge applied, only for a feature with matches
                template = template.stripTrailing() + "\n\n" + engine.templates().read("clarifications-knowledge.md");
            }
            TextFiles.write(clar, template.replace("# Clarifications: <feature>", "# Clarifications: " + feature));
        }
        String agent = engine.config().getString("agents.clarify", "aisdlc:griller");
        // the check's failures go to a griller that wrote the record before: after an attempt, or after a comments run
        boolean ranBefore = s.clarify.attempts > 0 || s.clarify.commentsSha256 != null;
        List<String> failures = ranBefore ? check.messages() : List.of();
        if (sync != null) {
            failures = new ArrayList<>();
            failures.add("the design was ingested again, and these chunks changed or went away: "
                    + GrillStage.changedChunks(sync).lines().filter(l -> l.startsWith("- ")).map(l -> l.substring(2))
                    .collect(java.util.stream.Collectors.joining(", "))
                    + ". Read them again, and update the items that rely on them.");
            failures.addAll(check.messages());
        }
        Map<String, String> extra = patches.briefValues(feature, s);
        extra.putAll(ctx.briefs().technicalRecord(feature)); // slice 2: the technical requirements (DD-27)
        if (ranBefore && !patchFailures.isEmpty()) {
            extra.put("patchFailures", Briefs.bullets(patchFailures));
        }
        Path commentsFile = engine.paths().clarificationsReviewComments(feature);
        boolean hasComments = Files.isRegularFile(commentsFile) && !TextFiles.read(commentsFile).isBlank();
        String hash = hasComments ? Ids.sha256(commentsFile) : null;
        extra.put("reviewComments", hasComments ? TextFiles.read(commentsFile).strip() : "(none)");
        String brief = ctx.briefs().write1a("clarify", feature, s.grill.round, failures, extra);
        String message = comments
                ? "Run the " + agent + " agent on the brief: answer the review comments in "
                        + engine.paths().rel(commentsFile) + " by editing " + ctx.featureRel()
                        + "clarifications.md (not counted as an attempt)."
                : "Run the " + agent + " agent on the brief: write " + ctx.featureRel() + "clarifications.md (attempt "
                        + (s.clarify.attempts + 1) + " of " + ATTEMPTS + ").";
        StepContext.AgentCall call = new StepContext.AgentCall(agent, "griller", brief, message)
                .hideRole()
                .onIssue((st, a) -> {
                    if (!comments && sync == null) {
                        st.clarify.attempts++;
                    }
                    st.clarify.commentsSha256 = hash;
                });
        if (comments) {
            call.reason(COMMENTS_REASON).data(D_COMMENTS, true);
        }
        if (sync != null) {
            call.reason("The design changed after a re-ingest").data(GrillStage.D_STALE, String.valueOf(sync.get("ingestedAt")));
        }
        return ctx.agent(call);
    }

    /** The reason of a comments run, in its agent answer. */
    static final String COMMENTS_REASON = "Review comments on the clarifications";
    /** The open step's data key that marks a comments run. */
    static final String D_COMMENTS = "comments";

    /**
     * An abandoned comments run (or one whose lease ran out) clears {@code clarify.commentsSha256}, so the next
     * {@code step} issues the comments run again and the UI's <b>Send back</b> works after an abandon (slice 1c B-9,
     * lead's call; WP41). Adopting keeps the hash: the run's work is kept as if it was reported.
     */
    @Override
    public void onAbandon(StepContext ctx, OpenStepView step, boolean adopt) {
        if (adopt || !step.isAgent() || !isCommentsRun(step)) {
            return;
        }
        ctx.update(st -> {
            if (st.clarify.commentsSha256 != null) {
                st.record(engine.clock(), "comments.hash-cleared", AttemptLoop.detail("document", "clarifications.md",
                        "step", step.id()));
                st.clarify.commentsSha256 = null;
            }
        });
    }

    /** Marked when issued; a step issued before the mark existed is known by its reason. */
    private static boolean isCommentsRun(OpenStepView step) {
        if ("true".equals(step.dataString(D_COMMENTS))) {
            return true;
        }
        return step.answer().agent != null && COMMENTS_REASON.equals(step.answer().agent.reason);
    }

    @Override
    public String afterAgent(StepContext ctx, OpenStepView step, AfterReport report) {
        if (FeatureState.MODE_QUICK.equals(ctx.state().mode)) {
            return patches.afterAgentQuick(ctx, step);
        }
        GrillStage.recordStaleRun(ctx, step);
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
            ClarificationsCheck.Result r = check(feature);
            for (ClarificationsCheck.Failure f : r.failures()) {
                if (!UNLISTED.equals(f.code())) {
                    out.add(f.message());
                }
            }
        }
        out.addAll(patches.exitCheck(feature, s));
        return out;
    }

    /** A matched skill the record leaves out (DD-28): it warns; {@code state advance} lists it with no override. */
    @Override
    public List<String> exitWarnings(String feature, FeatureState s) {
        return FeatureState.MODE_QUICK.equals(s.mode) ? List.of() : warnings(check(feature));
    }

    // ---- the check, with the knowledge the jar matched (slice 2, DD-28) ----

    /** The code of a matched skill that {@code ## Knowledge applied} leaves out. */
    static final String UNLISTED = "knowledge-unlisted";

    /** {@code check clarifications} with the technical track's sources and the skills the jar matched before stage 5. */
    ClarificationsCheck.Result check(String feature) {
        return ClarificationsCheck.check(engine.root(), feature, new KnowledgeLayers(engine).technicalSources(feature, true));
    }

    /** True when the check has no failure but {@code knowledge-unlisted}, which only warns. */
    static boolean passes(ClarificationsCheck.Result r) {
        return r.failures().stream().allMatch(f -> UNLISTED.equals(f.code()));
    }

    static List<String> warnings(ClarificationsCheck.Result r) {
        return r.failures().stream().filter(f -> UNLISTED.equals(f.code())).map(ClarificationsCheck.Failure::message).toList();
    }
}
