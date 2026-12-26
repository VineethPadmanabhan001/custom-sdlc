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
 *   <li>It passes, the mode is full, {@code review.plan} is on and the plan was not reviewed yet: the plan review
 *       (D-095), one reviewer run with the brief {@code plan-review}. It records its findings with {@code aisdlc review
 *       record}, in {@code reviews/plan-review.json}.</li>
 *   <li>The plan review left findings that no planner run has seen: the planner once more, with the findings as
 *       comments. Nobody reviews the plan again: the findings warn, and the developer decides at the plan's pull
 *       request.</li>
 *   <li>Otherwise {@code done}, and the state's {@code phases} follow the plan.</li>
 * </ol>
 * The exit check is {@code check plan}. The plan review never fails it: its findings are warnings.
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
        KnowledgeLayers knowledge = new KnowledgeLayers(engine);
        if (FeatureState.MODE_QUICK.equals(s.mode) && s.documents.plan.lockedAt == null && s.plan.attempts == 0) {
            // slice 2, DD-29, T-34: quick mode has no stage 1, so the dependency map is built here, before the matches
            DepsSteps.Built map = new DepsSteps(engine).buildIfDue(feature, DepsSteps.MOMENT_QUICK_PLAN);
            if (map != null && map.warning()) {
                ctx.warn(map.line());
            }
            // DD-34, D-089: one tier or two, and the note, before quick mode's technical run
            Optional<Answer> structure = new LibraryWork(engine).structure(ctx);
            if (structure.isPresent()) {
                return structure.get();
            }
        }
        if (s.documents.plan.lockedAt == null && s.plan.attempts == 0) {
            knowledge.refresh(feature, true, true); // slice 2, DD-28: the feature's matches before the planner, TRs too
            s = ctx.state();
        }
        // D-089: a library's feature started from its application's record was grilled there
        if (FeatureState.MODE_QUICK.equals(s.mode) && s.documents.plan.lockedAt == null && !LibraryWork.fromHome(s)) {
            Optional<Answer> technical = quickTechnical(ctx, s);
            if (technical.isPresent()) {
                return technical.get();
            }
        }
        if (s.plan.attempts == 0) {
            // DD-34: the library a requirement names is cloned and its linked feature started, so the planner sees it
            Optional<Answer> library = new LibraryWork(engine).startLinked(ctx);
            if (library.isPresent()) {
                return library.get();
            }
            return run(ctx, ctx.state(), List.of(), false);
        }
        PlanCheck.Result check = PlanCheck.check(engine.root(), feature, knowledge.planKnowledge(feature),
                new Links(engine).namesForPlan(feature)); // slice 2, DD-30: a Needs that names no linked feature warns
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
            return run(ctx, s, List.of(), true, false);
        }
        Optional<Answer> review = planReview(ctx, s);
        if (review.isPresent()) {
            return review.get();
        }
        ReviseRuns.syncPhases(engine, feature);
        knowledge.recordPlan(feature); // each task's skills, for the plan PR's audit report (DD-28)
        List<String> warnings = check.warningMessages();
        String reviewed = planReviewLine(feature);
        return ctx.done("Stage 6 (plan) is done: plan.md passes check plan. " + (warnings.isEmpty() ? ""
                : "It warns (" + warnings.size() + "): " + String.join("; ", warnings) + ". ")
                + (reviewed == null ? "" : reviewed + " ") + StepContext.nextHint(s));
    }

    // ---- the plan review (D-095) ----

    /** The open step's data key of the plan review's reviewer run. */
    static final String D_PLAN_REVIEW = "planReview";
    /** The open step's data key of the planner run on the plan review's findings. */
    static final String D_REVIEW_ANSWER = "planReviewAnswer";
    /** With {@link #D_REVIEW_ANSWER}: the hash of {@code plan.md} when the run was issued. */
    static final String D_PLAN_SHA = "planSha256";

    /** True when {@code review.plan} is on. A quick change has one short plan, and gets no plan review. */
    private boolean planReviewOn(FeatureState s) {
        return FeatureState.MODE_FULL.equals(s.mode) && s.documents.plan.lockedAt == null
                && !"off".equalsIgnoreCase(engine.config().getString("review.plan", "off"));
    }

    /**
     * The plan review, once per feature, after {@code check plan} passes and before the plan's pull request: one reviewer
     * run, then one planner run when it left findings. Empty when the stage goes on.
     */
    private Optional<Answer> planReview(StepContext ctx, FeatureState s) {
        if (!planReviewOn(s)) {
            return Optional.empty();
        }
        String feature = ctx.feature();
        if (s.plan.reviewedAt == null) {
            Optional<Answer> pre = ctx.checkBeforeAgent();
            if (pre.isPresent()) {
                return pre;
            }
            String brief = ctx.briefs().write("plan-review", feature, values(feature, s));
            String agent = engine.config().getString("agents.plan-review", "aisdlc:reviewer");
            StepContext.AgentCall call = new StepContext.AgentCall(agent, "reviewer", brief, "Run the " + agent + " agent on "
                    + "the brief: review " + engine.paths().rel(engine.paths().planMd(feature)) + " once, before its pull "
                    + "request (the plan review; review.plan: off turns it off).")
                    .data(ReviewStage.D_PHASE, ReviewFindings.PLAN).data(ReviewStage.D_ROUND, 1).data(D_PLAN_REVIEW, true);
            return Optional.of(ctx.agent(call));
        }
        if (s.plan.reviewSentAt == null && !planFindings(feature).findings.isEmpty()) {
            return Optional.of(run(ctx, s, List.of(), false, true));
        }
        return Optional.empty();
    }

    private ReviewFindings planFindings(String feature) {
        return ReviewFindings.read(engine.paths(), feature, ReviewFindings.PLAN);
    }

    /** One sentence on the plan review for the developer; null when the plan was not reviewed. */
    private String planReviewLine(String feature) {
        if (!Files.isRegularFile(engine.paths().planReviewJson(feature))) {
            return null;
        }
        ReviewFindings f;
        try {
            f = planFindings(feature);
        } catch (aisdlc.core.AisdlcException e) {
            return "The plan review's findings cannot be read (" + Briefs.oneLine(e.getMessage()) + ").";
        }
        if (f.rounds.isEmpty()) {
            return null;
        }
        if (f.findings.isEmpty()) {
            return "The plan review found nothing.";
        }
        long blocking = f.findings.stream().filter(ReviewFindings.Finding::isBlocking).count();
        return "The plan review raised " + f.findings.size() + " finding(s), " + blocking + " of them blocking"
                + (f.planner == null ? "" : "; the planner answered them once, and plan.md " + (f.planner.planChanged
                ? "changed" : "did not change")) + ". Nobody checked them again: read "
                + engine.paths().rel(engine.paths().planReviewMd(feature)) + " with the plan before you approve its pull "
                + "request.";
    }

    /** The reviewer run of the plan review ended (or was adopted): its round goes on record. */
    private String closePlanReview(StepContext ctx, OpenStepView step) {
        String feature = ctx.feature();
        ReviewFindings f;
        try {
            f = planFindings(feature);
        } catch (aisdlc.core.AisdlcException e) {
            return "reviews/plan-review.json cannot be read: " + e.getMessage();
        }
        String now = engine.clock().iso();
        ReviewFindings.Round r = new ReviewFindings.Round();
        r.n = 1;
        r.at = now;
        r.step = step.id();
        r.agent = step.answer().agent == null ? null : step.answer().agent.name;
        f.rounds.clear();
        f.rounds.add(r);
        f.write(engine.paths(), feature);
        long blocking = f.findings.stream().filter(ReviewFindings.Finding::isBlocking).count();
        ctx.update(st -> {
            st.plan.reviewedAt = now;
            st.record(engine.clock(), "plan.review", AttemptLoop.detail("step", step.id(), "findings", f.findings.size(),
                    "blocking", (int) blocking));
        });
        return null;
    }

    /** The planner run on the findings ended: the findings' file says so, and whether the plan changed. */
    private void closeReviewAnswer(StepContext ctx, OpenStepView step) {
        String feature = ctx.feature();
        Path plan = engine.paths().planMd(feature);
        boolean changed = !Files.isRegularFile(plan) || !Ids.sha256(plan).equals(step.dataString(D_PLAN_SHA));
        ReviewFindings f;
        try {
            f = planFindings(feature);
        } catch (aisdlc.core.AisdlcException e) {
            return; // the findings' file is damaged: the planner's run stands, and the done line says the file cannot be read
        }
        ReviewFindings.Planner p = new ReviewFindings.Planner();
        p.at = engine.clock().iso();
        p.step = step.id();
        p.agent = step.answer().agent == null ? null : step.answer().agent.name;
        p.planChanged = changed;
        f.planner = p;
        f.write(engine.paths(), feature);
        ctx.record("plan.review-answered", AttemptLoop.detail("step", step.id(), "findings", f.findings.size(),
                "planChanged", changed));
    }

    private boolean commentsChanged(String feature, FeatureState s) {
        Path c = engine.paths().planReviewComments(feature);
        if (!Files.isRegularFile(c) || TextFiles.read(c).isBlank()) {
            return false;
        }
        return !Ids.sha256(c).equals(s.plan.commentsSha256);
    }

    private Answer run(StepContext ctx, FeatureState s, List<String> failures, boolean comments) {
        return run(ctx, s, failures, comments, false);
    }

    /**
     * @param comments the run answers the developer's review comments
     * @param review   the run answers the plan review's findings (D-095); they reach the planner as comments, marked as
     *                 an agent's
     */
    private Answer run(StepContext ctx, FeatureState s, List<String> failures, boolean comments, boolean review) {
        String feature = ctx.feature();
        Optional<Answer> pre = ctx.checkBeforeAgent();
        if (pre.isPresent()) {
            return pre.get();
        }
        Path commentsFile = engine.paths().planReviewComments(feature);
        boolean hasComments = Files.isRegularFile(commentsFile) && !TextFiles.read(commentsFile).isBlank();
        String commentsText = hasComments ? TextFiles.read(commentsFile).strip() : "(none)";
        String hash = hasComments ? Ids.sha256(commentsFile) : null;
        if (review) {
            String findings = "Findings of the plan review. A reviewer agent wrote them, not the developer. Answer each as "
                    + "your agent file says under \"Answering the plan review\":\n\n" + planFindings(feature).forPlanner();
            commentsText = hasComments ? commentsText + "\n\n" + findings : findings;
        }
        boolean fresh = comments || review; // such a run counts as the first of a fresh pair
        Path planFile = engine.paths().planMd(feature);
        String planSha = review && Files.isRegularFile(planFile) ? Ids.sha256(planFile) : null;
        String now = engine.clock().iso();
        Map<String, String> v = values(feature, s);
        v.putAll(new KnowledgeBriefs(engine).planner(feature)); // slice 2, DD-28: Knowledge applied and the cards
        v.putAll(new Links(engine).planner(feature)); // slice 2, DD-30: the linked features, Needs and the last task
        v.put("reviewComments", commentsText);
        v.put("failures", Briefs.bullets(failures));
        String brief = ctx.briefs().write("plan", feature, v);
        String agent = engine.config().getString("agents.plan", "aisdlc:planner");
        int number = fresh ? 1 : s.plan.attempts + 1;
        StepContext.AgentCall call = new StepContext.AgentCall(agent, "planner", brief, "Run the " + agent + " agent on the "
                + "brief: " + (review ? "answer the plan review's findings in " : comments ? "answer the review comments in "
                : "write ") + engine.paths().rel(planFile) + " (run " + number + " of " + attempts() + ").")
                .onIssue((st, a) -> {
                    st.plan.attempts = fresh ? 1 : st.plan.attempts + 1;
                    st.plan.commentsSha256 = hash;
                    if (review) {
                        st.plan.reviewSentAt = now;
                    }
                });
        if (comments) {
            call.data(D_COMMENTS, true);
        }
        if (review) {
            call.data(D_REVIEW_ANSWER, true).data(D_PLAN_SHA, planSha);
        }
        return ctx.agent(call);
    }

    /** The open step's data key that marks a comments run. */
    static final String D_COMMENTS = "comments";

    // ---- quick mode's technical run (slice 2, DD-27, D-074, O-113) ----

    /** The open step's data key that marks the quick technical run. */
    static final String D_QUICK_TECHNICAL = "quickTechnical";

    /**
     * Quick mode has no grilling round. With a technical source (an active note, or a document of kind technical or
     * both), one griller run writes the technical requirements before the planner, and again after a technical source
     * changed; it asks nothing. Its section is checked; a failure gives one more run, then {@code stop}. Without a
     * technical source, nothing happens, so quick mode runs as before.
     *
     * <p>{@code clarifications.md} is locked from stage 6 on, also in quick mode, which passes stage 5. So the run opens it
     * for itself, as a late answer does: the guard lets this run write it, what the jar and the run write is the accepted
     * text, and an abandoned run puts it back.
     */
    private Optional<Answer> quickTechnical(StepContext ctx, FeatureState s) {
        String feature = ctx.feature();
        Tracks tracks = new Tracks(engine, feature);
        if (!tracks.hasTechnical()) {
            return Optional.empty();
        }
        FeatureState.Track t = s.grill.tracks.get(Tracks.TECHNICAL);
        boolean changed = tracks.sourcesChanged(s, Tracks.TECHNICAL);
        List<String> failures = new ArrayList<>();
        Path clar = engine.paths().clarificationsMd(feature);
        if (!changed && t != null && t.reportedAt != null) {
            if (Files.isRegularFile(clar)) {
                aisdlc.questions.ClarificationsDoc doc = aisdlc.questions.ClarificationsDoc.parse(TextFiles.read(clar));
                for (aisdlc.questions.ClarificationsCheck.Failure f : aisdlc.questions.ClarificationsCheck.technical(doc,
                        tracks.technical())) {
                    failures.add(f.message());
                }
            } else {
                failures.add("clarifications.md is missing after the technical run");
            }
            if (failures.isEmpty()) {
                return Optional.empty();
            }
            if (t.attempts >= ATTEMPTS) {
                return Optional.of(ctx.stop(Answer.STOP_CHECK_FAILED, "The technical requirements still fail their check after "
                        + ATTEMPTS + " runs.", "these failures remain: " + String.join("; ", failures) + ". Fix "
                        + engine.paths().rel(clar) + " by hand, then run `aisdlc step` again.", null, List.of()));
            }
        }
        Optional<Answer> pre = ctx.checkBeforeAgent();
        if (pre.isPresent()) {
            return pre;
        }
        if (!Files.isRegularFile(clar)) {
            TextFiles.write(clar, "# Clarifications: " + feature + "\n\n## " + aisdlc.questions.ClarificationsDoc.TECHNICAL
                    + "\n\nNone.\n");
        }
        new DocumentLocks(engine).accept(feature, DocumentLocks.CLARIFICATIONS);
        Map<String, String> v = new LinkedHashMap<>();
        v.put("description", s.quick == null || s.quick.description == null ? "" : s.quick.description);
        v.put("notes", ctx.briefs().notes(feature));
        v.put("technicalChunks", Briefs.bullets(ctx.briefs().inputChunks(feature, "technical")));
        v.putAll(new KnowledgeBriefs(engine).technical(feature)); // slice 2, DD-28: the matched skills' Questions
        v.put("depsMap", new DepsSteps(engine).briefLine()); // slice 2, DD-29: the map's path, for check 5
        v.put("failures", Briefs.bullets(failures));
        v.put("clarificationsFile", engine.paths().rel(clar));
        String brief = ctx.briefs().write("quick-technical", feature, v);
        String agent = engine.config().getString("agents.grill", "aisdlc:griller");
        String sources = tracks.sources(Tracks.TECHNICAL);
        boolean retry = !changed && t != null && t.reportedAt != null;
        StepContext.AgentCall call = new StepContext.AgentCall(agent, "griller", brief, "Run the " + agent + " agent on the "
                + "brief: write the technical requirements of the quick change in " + engine.paths().rel(clar) + ".")
                .hideRole()
                .unlocked(List.of(DocumentLocks.CLARIFICATIONS))
                .onIssue((st, a) -> {
                    FeatureState.Track x = st.grill.tracks.computeIfAbsent(Tracks.TECHNICAL, k -> new FeatureState.Track());
                    x.issuedAt = engine.clock().iso();
                    x.sources = sources;
                    x.attempts = retry ? x.attempts + 1 : 1;
                });
        call.data(D_QUICK_TECHNICAL, true).data(GrillStage.D_TRACK, Tracks.TECHNICAL);
        return Optional.of(ctx.agent(call));
    }

    /** Quick mode's structure question (D-089): the one choice this stage asks. */
    @Override
    public void afterChoice(StepContext ctx, OpenStepView step, AfterReport report) {
        if (LibraryWork.isStructureAsk(step)) {
            new LibraryWork(engine).afterStructure(ctx, step, report);
        }
    }

    /**
     * An abandoned comments run (or one whose lease ran out) clears {@code plan.commentsSha256}, so the next {@code step}
     * issues the comments run again and the UI's <b>Send back</b> works after an abandon (slice 1c B-9, lead's call;
     * WP41). Adopting keeps the hash: the run's work is kept as if it was reported.
     */
    @Override
    public void onAbandon(StepContext ctx, OpenStepView step, boolean adopt) {
        if (!adopt && step.isAgent() && "true".equals(step.dataString(D_QUICK_TECHNICAL))) {
            new DocumentLocks(engine).restore(ctx.feature(), DocumentLocks.CLARIFICATIONS);
            return;
        }
        if (step.isAgent() && "true".equals(step.dataString(D_PLAN_REVIEW))) {
            if (adopt) {
                closePlanReview(ctx, step); // the run's findings are kept, as if it had reported
            } else {
                // what the abandoned run recorded goes; the next step runs the plan review again
                try {
                    Files.deleteIfExists(engine.paths().planReviewJson(ctx.feature()));
                    Files.deleteIfExists(engine.paths().planReviewMd(ctx.feature()));
                } catch (java.io.IOException e) {
                    throw aisdlc.core.AisdlcException.internal("cannot remove the plan review's findings: " + e.getMessage(), e);
                }
            }
            return;
        }
        if (step.isAgent() && "true".equals(step.dataString(D_REVIEW_ANSWER))) {
            if (adopt) {
                closeReviewAnswer(ctx, step);
            } else {
                ctx.update(st -> st.plan.reviewSentAt = null); // the next step sends the findings to the planner again
            }
            return;
        }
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
        if ("true".equals(step.dataString(D_QUICK_TECHNICAL))) {
            new KnowledgeFlags(engine).collect(ctx.feature(), step.id()); // slice 2, spec 10.4: never left behind
            ctx.update(st -> st.grill.tracks.computeIfAbsent(Tracks.TECHNICAL, k -> new FeatureState.Track()).reportedAt =
                    engine.clock().iso());
            if (!Files.isRegularFile(engine.paths().clarificationsMd(ctx.feature()))) {
                return "clarifications.md is missing after the technical run";
            }
            new DocumentLocks(engine).accept(ctx.feature(), DocumentLocks.CLARIFICATIONS);
            return null;
        }
        if ("true".equals(step.dataString(D_PLAN_REVIEW))) {
            return closePlanReview(ctx, step);
        }
        if (!Files.isRegularFile(engine.paths().planMd(ctx.feature()))) {
            return "plan.md is missing after the planner run";
        }
        if ("true".equals(step.dataString(D_REVIEW_ANSWER))) {
            closeReviewAnswer(ctx, step);
        }
        return null;
    }

    @Override
    public List<String> exitCheck(String feature, FeatureState s) {
        // `state advance` counts the phases from the state, also when the plan was edited by hand and no step ran
        ReviseRuns.syncPhases(engine, feature);
        return exitLook(feature, s);
    }

    /** Without the phases: a draft the planner is still writing must not put its phases into the state. */
    @Override
    public List<String> exitLook(String feature, FeatureState s) {
        return new ArrayList<>(PlanCheck.check(engine.root(), feature).messages());
    }

    /**
     * The warnings of {@code check plan} (O-109): the knowledge warnings, and (slice 2, DD-30) a {@code Needs} entry that
     * is malformed or names no linked feature. Listed by {@code state advance}, never a failure.
     */
    @Override
    public List<String> exitWarnings(String feature, FeatureState s) {
        if (!Files.isRegularFile(engine.paths().planMd(feature))) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        KnowledgeLayers knowledge = new KnowledgeLayers(engine);
        boolean any = knowledge.any();
        java.util.Set<String> linked = new Links(engine).namesForPlan(feature);
        if (any || linked != null) {
            if (any) {
                knowledge.recordPlan(feature);
            }
            out.addAll(PlanCheck.check(engine.root(), feature, any ? knowledge.planKnowledge(feature) : null, linked)
                    .warningMessages());
        }
        // D-095: the plan review's findings warn and never fail the exit check
        if (Files.isRegularFile(engine.paths().planReviewJson(feature))) {
            try {
                int n = planFindings(feature).findings.size();
                if (n > 0) {
                    out.add("the plan review raised " + n + " finding(s): read "
                            + engine.paths().rel(engine.paths().planReviewMd(feature)));
                }
            } catch (aisdlc.core.AisdlcException e) {
                out.add("the plan review's findings cannot be read: " + Briefs.oneLine(e.getMessage()));
            }
        }
        return out;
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
        if (doc != null) { // slice 2 (DD-27): technical requirements are requirements too; one in another repo is not
            for (ClarificationsDoc.Item tr : doc.technical()) {
                String repo = tr.key("Repo");
                if (repo.isBlank() || repo.equalsIgnoreCase("none")) {
                    String statement = tr.key("Statement").isBlank() ? tr.title() : tr.key("Statement");
                    reqs.add(tr.id() + " (technical, " + tr.key("Status") + "): " + Briefs.oneLine(statement));
                }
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
