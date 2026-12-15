package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.Paths;
import aisdlc.core.ProcessRunner;
import aisdlc.core.Trailers;
import aisdlc.report.AuditReport;
import aisdlc.report.PrDescription;
import aisdlc.report.ReportEnv;
import aisdlc.vcs.AdoStub;
import aisdlc.vcs.PushFailedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The mechanical steps that prepare a pull request (spec section 8.7; DD-18, N-3, O-3), shared by stage 7
 * ({@link PlanPrStage}), stage 10 ({@link PhasePrStage}) and {@code aisdlc pr open}:
 * <ol>
 *   <li><b>Pending documents</b> in the feature folder and the contract folder are committed as
 *       {@code <feature>: documents}. When {@code documents.pendingAgents} is not empty (a griller or planner step was
 *       reported since the last documents commit), the commit carries the AI trailers with one {@code AI-Agent:} line per
 *       agent and {@code AI-Task: docs}, and the list is cleared; otherwise it has no trailer (O-51).</li>
 *   <li><b>The audit report</b> {@code reports/<short>.md} is rendered and committed as
 *       {@code <feature>: audit report <short>}, with no trailer: the jar wrote it.</li>
 *   <li><b>Push:</b> {@code git push -u <branches.remote> <branch>} through the ADO stub. A failure is a
 *       {@link PushFailedException}; the stages answer {@code stop} {@code infrastructure} with git's message. For the plan
 *       PR the lock of {@code plan.md} starts here (O-3), on the version just pushed.</li>
 *   <li><b>The PR file</b> {@code .aisdlc/local/pr-<feature>-<short>.md} (title, then the description) and the link to
 *       the host's "create pull request" page; no link when the remote is not ADO (O-41). The {@code prs[]} entry is
 *       recorded with {@code preparedAt} and {@code headCommit}.</li>
 * </ol>
 * The caller then answers {@code human} {@code open-pr} ({@link #openPrHuman}).
 *
 * <p><b>Repeating.</b> A PR prepared before whose branch has not moved and has no pending document is not prepared again:
 * the same prepared PR is handed over. When the branch moved (a commit after the preparation, before the number was
 * recorded), the steps run again and the entry gets the new head; {@code preparedAt} stays, so the hand time is measured
 * from the first preparation. A PR whose number is recorded is never prepared again here: its {@code headCommit} is the
 * line from which rework is counted (N-3).
 *
 * <p><b>Quick mode</b> (DD-24, O-6): the one PR is the phase PR of P1, from the plan branch into {@code branches.base}.
 * The state's P1 entry then names the plan branch as its branch and {@code branches.base} as its base, so the reports,
 * {@code pr record} and the fix path find it like any phase.
 */
public final class PrSteps {

    public static final String KIND_PLAN = "plan";
    public static final String KIND_PHASE = "phase";

    /** Which PR: the plan PR, or the PR of one phase; its source branch and its target. */
    public record Target(String kind, String phase, String branch, String target) {

        /** The last segment of the branch: {@code plan}, {@code p1}. */
        public String shortName() {
            return Paths.shortName(branch);
        }
    }

    /**
     * A prepared PR.
     *
     * @param pr              the {@code prs[]} entry as recorded
     * @param title           the PR's title
     * @param descriptionFile the PR file, relative to the repo root
     * @param link            the "create pull request" link, or null when the remote is not ADO
     * @param byHand          when there is no link: which branches to pick by hand; else null
     * @param again           true when nothing was done because the PR was prepared before and nothing moved
     * @param commits         the commits this call made (documents, audit report), oldest first
     */
    public record Prepared(FeatureState.Pr pr, String title, String descriptionFile, String link, String byHand, boolean again,
                           List<String> commits) {
    }

    /**
     * The PR cannot be prepared until the developer acts: {@code action} is a {@code human.action} value
     * ({@code commit-or-stash}, {@code switch-branch}), {@code command} what to run. Exit 3 from a command.
     */
    public static final class NotReady extends AisdlcException {

        private static final long serialVersionUID = 1L;

        private final String action;
        private final String command;

        NotReady(String action, String command, String message) {
            super(REFUSED, message);
            this.action = action;
            this.command = command;
        }

        public String action() {
            return action;
        }

        public String command() {
            return command;
        }
    }

    private final Engine engine;
    private final ProcessRunner runner;

    public PrSteps(Engine engine) {
        this(engine, ProcessRunner.system());
    }

    /** With another process runner for git's network calls (push). */
    public PrSteps(Engine engine, ProcessRunner runner) {
        this.engine = engine;
        this.runner = runner;
    }

    // ---- which PR ----

    /** The plan PR: from the plan branch into {@code branches.base}. Refused in quick mode, which has none. */
    public Target planTarget(FeatureState s) {
        if (FeatureState.MODE_QUICK.equals(s.mode)) {
            throw AisdlcException.usage("quick mode has no plan PR: its one PR is the phase PR (pr open --kind phase)");
        }
        String plan = s.branches.get("plan");
        if (plan == null || plan.isBlank()) {
            throw AisdlcException.refused("the plan branch of " + s.feature + " is not recorded in its state");
        }
        return new Target(KIND_PLAN, null, plan, base());
    }

    /**
     * The PR of phase {@code n}: from the phase's branch into the branch below it (its recorded base: the plan branch for
     * P1, the phase below for the others, or the branch it was moved onto by {@code restack --onto}). Quick mode: from
     * the plan branch into {@code branches.base}.
     */
    public Target phaseTarget(FeatureState s, int n) {
        String id = "P" + Math.max(1, n);
        if (FeatureState.MODE_QUICK.equals(s.mode)) {
            String plan = s.branches.get("plan");
            if (plan == null || plan.isBlank()) {
                throw AisdlcException.refused("the plan branch of " + s.feature + " is not recorded in its state");
            }
            FeatureState.Phase p = s.phaseById(id);
            String target = p != null && p.base != null && !p.base.isBlank() && !p.base.equals(plan) ? p.base : base();
            return new Target(KIND_PHASE, id, plan, target);
        }
        FeatureState.Phase p = s.phaseById(id);
        String prefix = engine.config().getString("branches.prefix", "aisdlc");
        String branch = p != null && p.branch != null && !p.branch.isBlank() ? p.branch : Paths.phaseBranch(prefix, s.feature, n);
        String target;
        if (p != null && p.base != null && !p.base.isBlank()) {
            target = p.base;
        } else if (n <= 1) {
            target = s.branches.get("plan");
        } else {
            target = Paths.phaseBranch(prefix, s.feature, n - 1);
        }
        return new Target(KIND_PHASE, id, branch, target);
    }

    private String base() {
        return engine.config().getString("branches.base", "main");
    }

    /** The last {@code prs[]} entry of a branch, or null. */
    public static FeatureState.Pr prOf(FeatureState s, String branch) {
        FeatureState.Pr found = null;
        for (FeatureState.Pr p : s.prs) {
            if (branch != null && branch.equals(p.branch)) {
                found = p;
            }
        }
        return found;
    }

    // ---- preparing ----

    /**
     * Runs the steps of section 8.7 for {@code t}. Throws {@link NotReady} when the branch is not checked out or the
     * tree has changes outside the feature and contract folders, and {@link PushFailedException} when git cannot push.
     */
    public Prepared prepare(String feature, Target t) {
        Git git = engine.git();
        FeatureState s = engine.store().read(feature);
        if (!git.branchExists(t.branch())) {
            throw AisdlcException.refused("the branch " + t.branch() + " does not exist; there is nothing to open a PR from");
        }
        String current = git.currentBranch();
        if (!t.branch().equals(current)) {
            throw new NotReady("switch-branch", "git switch " + t.branch(), "You are on branch " + current + ", but the PR of "
                    + label(t) + " is prepared on " + t.branch() + ". Switch first.");
        }
        String featureRel = engine.featureRel(feature);
        List<String> outside = git.changesOutside(List.of(featureRel, Paths.CONTRACT_REL + "/"));
        if (!outside.isEmpty()) {
            String shown = String.join(", ", outside.subList(0, Math.min(5, outside.size())))
                    + (outside.size() > 5 ? " and " + (outside.size() - 5) + " more" : "");
            throw new NotReady("commit-or-stash", "git stash push --include-untracked   (or: git add -A && git commit -m \"<message>\")",
                    "The working tree has changes outside " + featureRel + " (" + shown + "). A PR holds only commits: "
                    + "commit or stash them first.");
        }
        FeatureState.Pr existing = prOf(s, t.branch());
        if (existing != null && existing.number != null) {
            return handOver(feature, t, existing, true, List.of());
        }
        if (KIND_PHASE.equals(t.kind()) && FeatureState.MODE_QUICK.equals(s.mode)) {
            recordQuickPhase(feature, t);
        }
        boolean pendingDocs = !documentChanges(feature).isEmpty();
        if (existing != null && existing.preparedAt != null && !pendingDocs && git.headCommit() != null
                && git.headCommit().equals(existing.headCommit) && Files.isRegularFile(prFile(feature, t))) {
            return handOver(feature, t, existing, true, List.of());
        }
        List<String> commits = new ArrayList<>();
        String docs = commitDocuments(feature);
        if (docs != null) {
            commits.add(docs);
        }
        String report = commitReport(feature, t, docs != null);
        if (report != null) {
            commits.add(report);
        }
        push(feature, t);
        if (KIND_PLAN.equals(t.kind())) {
            lockPlan(feature);
        }
        return record(feature, t, existing, commits);
    }

    /** Hands over a prepared PR again: refreshes nothing, answers with its record. */
    private Prepared handOver(String feature, Target t, FeatureState.Pr pr, boolean again, List<String> commits) {
        Path file = prFile(feature, t);
        String title = Files.isRegularFile(file) ? firstLine(aisdlc.core.TextFiles.read(file)) : null;
        if (title == null) {
            title = new PrDescription(reportEnv()).parts(feature, t.branch()).title();
        }
        String link = pr.link;
        return new Prepared(pr, title, engine.paths().rel(file), link, link == null ? AdoStub.forFeature(engine.root(),
                runner, engine.config(), feature).byHandText(t.branch(), pr.target == null ? t.target() : pr.target) : null,
                again, commits);
    }

    // ---- 1. documents ----

    /** The changed paths in the feature folder and the contract folder. */
    private List<String> documentChanges(String feature) {
        List<String> out = new ArrayList<>();
        String featureRel = engine.featureRel(feature);
        for (Git.StatusEntry e : engine.git().statusEntries()) {
            if (e.path().startsWith(featureRel) || e.path().startsWith(Paths.CONTRACT_REL + "/")) {
                out.add(e.path());
            }
        }
        return out;
    }

    /**
     * Commits the pending documents (section 8.7, step 1), with the trailers of the agents that wrote them. Returns the
     * commit, or null when nothing was pending. The pending agents are cleared either way: what they wrote is committed.
     */
    public String commitDocuments(String feature) {
        Git git = engine.git();
        FeatureState s = engine.store().read(feature);
        List<String> agents = new ArrayList<>(s.documents.pendingAgents);
        List<String> paths = new ArrayList<>();
        for (String rel : List.of(engine.featureRel(feature).replaceAll("/$", ""), Paths.CONTRACT_REL)) {
            boolean tracked = !git.exec("ls-files", "--", rel).out().isBlank();
            if (tracked || Files.exists(engine.root().resolve(rel))) {
                paths.add(rel);
            }
        }
        String sha = null;
        if (!paths.isEmpty()) {
            List<String> add = new ArrayList<>(List.of("add", "-A", "--"));
            add.addAll(paths);
            git.run(add.toArray(new String[0]));
            if (git.exec("diff", "--cached", "--quiet").exitCode() != 0) {
                String message = feature + ": documents";
                if (!agents.isEmpty()) {
                    message = Trailers.docs(agents, TaskCommits.jarVersion()).appendTo(message);
                }
                sha = git.commit(message);
            }
        }
        String commit = sha;
        if (commit != null || !agents.isEmpty()) {
            engine.store().update(feature, st -> {
                st.documents.pendingAgents.clear();
                if (commit != null) {
                    st.record(engine.clock(), "documents.committed", AttemptLoop.detail("commit", commit, "agents", agents));
                }
            });
        }
        return sha;
    }

    // ---- 2. the audit report ----

    /**
     * Renders {@code reports/<short>.md} and commits it as {@code <feature>: audit report <short>}, without a trailer.
     * When the last commit is already this branch's audit report and no documents were committed before it in this call,
     * the report is kept as it is (a repeated call after a cut-off makes no second report commit). Returns the commit,
     * or null when none was made.
     */
    private String commitReport(String feature, Target t, boolean docsCommitted) {
        Git git = engine.git();
        String subject = feature + ": audit report " + t.shortName();
        Git.Result last = git.exec("log", "-1", "--format=%s", "HEAD");
        if (!docsCommitted && last.exitCode() == 0 && last.out().strip().equals(subject)) {
            return null;
        }
        Path file = new AuditReport(reportEnv()).write(feature, t.branch());
        String rel = engine.paths().rel(file);
        git.run("add", "--", rel);
        if (git.exec("diff", "--cached", "--quiet").exitCode() == 0) {
            return null;
        }
        String sha = git.commit(subject);
        engine.store().update(feature, st -> st.record(engine.clock(), "report.committed",
                AttemptLoop.detail("branch", t.branch(), "file", rel, "commit", sha)));
        return sha;
    }

    // ---- 3. push ----

    private void push(String feature, Target t) {
        stub(feature).push(t.branch());
        engine.store().update(feature, st -> st.record(engine.clock(), "branch.pushed",
                AttemptLoop.detail("branch", t.branch(), "commit", engine.git().headCommit())));
    }

    /** The lock of {@code plan.md} starts at the plan PR's push (O-3), on the version that was pushed. */
    private void lockPlan(String feature) {
        FeatureState s = engine.store().read(feature);
        if (s.documents.plan.lockedAt != null) {
            return;
        }
        String rel = engine.paths().rel(engine.paths().planMd(feature));
        Git.Result r = engine.git().exec("rev-parse", "--verify", "-q", "HEAD:" + rel);
        String blob = r.exitCode() == 0 && !r.out().isBlank() ? r.out().trim() : null;
        if (blob == null) {
            return;
        }
        String at = engine.clock().iso();
        engine.store().update(feature, st -> {
            if (st.documents.plan.lockedAt != null) {
                return;
            }
            st.documents.plan.acceptedBlob = blob;
            st.documents.plan.lockedAt = at;
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("docs", List.of(DocumentLocks.PLAN));
            d.put("at", "plan PR push");
            st.record(engine.clock(), DocumentLocks.LOCKED_EVENT, d);
        });
    }

    // ---- 4. the PR file and the record ----

    private Prepared record(String feature, Target t, FeatureState.Pr existing, List<String> commits) {
        AdoStub stub = stub(feature);
        String link = stub.createPrLink(t.branch(), t.target()).orElse(null);
        Path file = engine.paths().prFile(feature, t.shortName());
        String head = engine.git().headCommit();
        String now = engine.clock().iso();
        String rel = engine.paths().rel(file);
        // the file first: the description reads the PR below from the state, and this PR's target from its base
        // slice 2, DD-30: a home feature's phase PR names the linked features' PRs to merge and release first
        PrDescription.Rendered text = new PrDescription(reportEnv())
                .withLinked(new Links(engine).prSection(feature, KIND_PLAN.equals(t.kind()))).parts(feature, t.branch());
        aisdlc.core.TextFiles.write(file, text.text());
        FeatureState written = engine.store().update(feature, st -> {
            FeatureState.Pr pr = prOf(st, t.branch());
            boolean added = false;
            if (pr == null || pr.number != null) {
                pr = new FeatureState.Pr();
                pr.kind = t.kind();
                pr.phase = t.phase();
                pr.branch = t.branch();
                pr.preparedAt = now;
                st.prs.add(pr);
                added = true;
            }
            pr.target = t.target();
            pr.headCommit = head;
            pr.file = rel;
            pr.link = link;
            if (pr.preparedAt == null) {
                pr.preparedAt = now;
            }
            Map<String, Object> d = AttemptLoop.detail("kind", t.kind(), "phase", t.phase(), "branch", t.branch(), "target",
                    t.target(), "headCommit", head, "again", !added);
            st.record(engine.clock(), "pr.prepared", d);
        });
        FeatureState.Pr pr = prOf(written, t.branch());
        return new Prepared(pr, text.title(), rel, link, link == null ? stub.byHandText(t.branch(), t.target()) : null,
                false, commits);
    }

    /** Quick mode: P1's entry names the plan branch and the base branch, so the PR is found like any phase's. */
    private void recordQuickPhase(String feature, Target t) {
        FeatureState s = engine.store().read(feature);
        FeatureState.Phase p = s.phaseById(t.phase());
        if (p != null && t.branch().equals(p.branch) && p.base != null) {
            return;
        }
        Git.Result mb = engine.git().exec("merge-base", t.target(), t.branch());
        String baseCommit = mb.exitCode() == 0 && !mb.out().isBlank() ? mb.out().trim() : null;
        String at = engine.clock().iso();
        engine.store().update(feature, st -> {
            FeatureState.Phase x = st.phaseById(t.phase());
            if (x == null) {
                x = new FeatureState.Phase();
                x.id = t.phase();
                st.phases.add(x);
            }
            x.branch = t.branch();
            if (x.base == null) {
                x.base = t.target();
            }
            if (x.baseCommit == null) {
                x.baseCommit = baseCommit;
            }
            if (x.createdAt == null) {
                x.createdAt = at;
            }
        });
    }

    // ---- the human answer ----

    /**
     * The {@code human} {@code open-pr} answer for a prepared PR (A-4): {@code human.pr} carries the branch, the target,
     * the link (null when the remote is not ADO), the title and the description file.
     */
    public Answer openPrHuman(StepContext ctx, Target t, Prepared p) {
        Answer.Human h = new Answer.Human();
        h.action = "open-pr";
        h.command = recordCommand(ctx.state(), t) + ctx.featureFlag();
        h.pr = new Answer.Pr();
        h.pr.branch = t.branch();
        h.pr.target = p.pr() != null && p.pr().target != null ? p.pr().target : t.target();
        h.pr.link = p.link();
        h.pr.title = p.title();
        h.pr.descriptionFile = p.descriptionFile();
        return ctx.human(h, openPrMessage(t, p, h.command));
    }

    /** {@code aisdlc pr record <number>}, with {@code --branch} when the stage would not pick this branch by itself. */
    public static String recordCommand(FeatureState s, Target t) {
        boolean defaultPick = (KIND_PLAN.equals(t.kind()) && s.stage == 7)
                || (KIND_PHASE.equals(t.kind()) && s.stage == 10 && t.phase().equals("P" + Math.max(1, s.phase)));
        return "aisdlc pr record <number>" + (defaultPick ? "" : " --branch " + t.branch());
    }

    /** The developer's steps in ADO (DD-18), one paragraph. */
    public static String openPrMessage(Target t, Prepared p, String command) {
        String target = p.pr() != null && p.pr().target != null ? p.pr().target : t.target();
        StringBuilder sb = new StringBuilder();
        sb.append("The PR of ").append(label(t)).append(" is prepared: ").append(t.branch()).append(" is pushed, and its ")
                .append("title and description are in ").append(p.descriptionFile()).append(". Open it in ADO: ");
        if (p.link() != null) {
            sb.append("1. open ").append(p.link()).append("; ");
        } else {
            sb.append("1. ").append(p.byHand()).append(" ");
        }
        sb.append("2. paste the title (").append(p.title()).append(") and the description; 3. create the PR; 4. record its ")
                .append("number: ").append(command).append(". Its target is ").append(target).append(KIND_PLAN.equals(t.kind())
                        ? ", the base branch." : ", the branch below it. Never complete a PR into a phase branch (DD-10).")
                .append(" Agents never merge.");
        return sb.toString();
    }

    private static String label(Target t) {
        return KIND_PLAN.equals(t.kind()) ? "the plan" : "phase " + t.phase();
    }

    // ---- shared ----

    /** The environment of the report classes, with this engine's root, locations and clock. */
    public ReportEnv reportEnv() {
        return new ReportEnv(engine.root(), engine.locations(), engine.clock(), ProcessRunner.system(), TaskCommits.jarVersion());
    }

    /** The ADO stub of the feature (A-14). */
    public AdoStub stub(String feature) {
        return AdoStub.forFeature(engine.root(), runner, engine.config(), feature);
    }

    private Path prFile(String feature, Target t) {
        return engine.paths().prFile(feature, t.shortName());
    }

    private static String firstLine(String text) {
        if (text == null) {
            return null;
        }
        String t = text.replace("\r\n", "\n");
        int nl = t.indexOf('\n');
        String line = (nl < 0 ? t : t.substring(0, nl)).strip();
        return line.isEmpty() ? null : line;
    }

    /** The PR of the phase or the plan, when one is recorded with a number. */
    static Optional<Integer> numberOf(FeatureState s, String branch) {
        FeatureState.Pr pr = prOf(s, branch);
        return pr == null || pr.number == null ? Optional.empty() : Optional.of(pr.number);
    }
}
