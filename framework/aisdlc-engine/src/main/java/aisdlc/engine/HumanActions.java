package aisdlc.engine;

import aisdlc.build.PrecheckRequest;
import aisdlc.build.PrecheckResult;
import aisdlc.build.PrecheckService;
import aisdlc.build.RunObserver;
import aisdlc.contract.ContractPin;
import aisdlc.core.Config;
import aisdlc.core.FeatureState;
import aisdlc.core.LineListener;
import aisdlc.core.ProcessRunner;
import aisdlc.core.StateStore;
import aisdlc.ingest.IngestService;
import aisdlc.questions.QuestionService;
import aisdlc.vcs.AdoStub;
import aisdlc.vcs.GitCli;
import aisdlc.vcs.GitRemote;
import aisdlc.vcs.PrService;
import aisdlc.vcs.Restack;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The jar commands the UI runs from its buttons (slice 1c, O-87; spec 6.7): one method per button. Each calls the
 * service its CLI command calls, with the same arguments, and records exactly what that command records; the command
 * classes do not change. The human-only commands of the guard's list ({@code GuardRules.HUMAN_ONLY_COMMANDS}, DD-5)
 * each have a method here, and so do the other buttons that run a jar command (ingest, pin, restack).
 *
 * <p>Only a person reaches these: the UI puts each behind a confirmation, and agents have neither the UI's cookie nor a
 * command form the permission handler lets through (spec 7, 8). The repo's configuration, clock and platform home are
 * the {@link Engine}'s, as the commands' are; Maven runs through the given {@link ProcessRunner}, git through the
 * system's (a third constructor fakes git too).
 */
public final class HumanActions {

    private final StepRegistry registry;
    private final Engine engine;
    private final ProcessRunner maven;
    private final ProcessRunner git;

    /** With the commands' registry ({@link StepRegistry#standard}) and the system's processes. */
    public HumanActions(Engine engine) {
        this(StepRegistry.standard(engine), ProcessRunner.system());
    }

    /**
     * Maven through {@code maven}; git (fetch, push) through the system's processes, as the commands and the engine's PR
     * steps run it.
     *
     * @param registry the registry the UI's stage runner uses (its exit checks, check runner and owners)
     * @param maven    runs Maven for {@link #precheckForce}; tests pass a fake
     */
    public HumanActions(StepRegistry registry, ProcessRunner maven) {
        this(registry, maven, ProcessRunner.system());
    }

    /**
     * For tests that fake git too: {@code git} runs the git processes of {@link #prRecord}, {@link #prMerged} and
     * {@link #restack}.
     */
    public HumanActions(StepRegistry registry, ProcessRunner maven, ProcessRunner git) {
        this.registry = registry;
        this.engine = registry.engine();
        this.maven = maven;
        this.git = git;
    }

    public Engine engine() {
        return engine;
    }

    // ---- state advance, state skip, mode full, state accept-edit ----

    /**
     * {@code state advance [--override <reason>]}: the stage's exit check, then the next stage. A failing check returns
     * {@code failed} (nothing changes) unless {@code overrideReason} is given, which is recorded; a blocking check
     * returns {@code blocked} even then.
     *
     * @param overrideReason null for a plain advance (the UI's "Go on anyway" gives the reason)
     */
    public Lifecycle.Moved advance(String feature, String overrideReason) {
        return new Lifecycle(engine, registry).advance(feature, overrideReason);
    }

    /** {@code state skip <stage> --reason <reason>}. */
    public Lifecycle.Moved skip(String feature, int stage, String reason) {
        return new Lifecycle(engine, registry).skip(feature, stage, reason);
    }

    /** {@code mode full}: a feature started in understand mode goes on to the plan. Returns the command's line. */
    public String modeFull(String feature) {
        return new Lifecycle(engine, registry).modeFull(feature);
    }

    /** {@code state accept-edit <file> --reason <reason>} (O-4): keep a hand edit of a locked document. */
    public DocumentLocks.Accepted acceptEdit(String feature, String file, String reason) {
        return new DocumentLocks(engine).acceptEdit(feature, file, reason);
    }

    // ---- step --abandon ----

    /**
     * {@code step --abandon [--adopt]} (N-20): ends the open run at once. The UI's stage runner calls this behind the
     * banner's confirmation that the terminal session has ended. Returns the command's line.
     */
    public String abandon(String feature, boolean adopt) {
        return new StepEngine(engine, registry).abandon(feature, adopt);
    }

    // ---- questions import ----

    /**
     * {@code questions import <file>}: the answers in a returned questions file, with source {@code import}. An unknown
     * question ID refuses the whole import (exit 2) and records nothing.
     *
     * @param markdown the returned file's text (the UI limits an upload to 1 MB)
     */
    public QuestionService.Imported questionsImport(String feature, String markdown) {
        return engine.questions(feature).importAnswers(markdown);
    }

    // ---- precheck --force ----

    /**
     * {@code precheck --force}: the full Maven check of the tree again, recorded with its tree hash, as the command
     * records it: the {@code mechanical} marker while Maven runs, a pending check fulfilled when one is open for this
     * tree ({@code by: pending-check}), and the state's {@code prechecks} index. Maven's lines go to {@code listener} as
     * they come (null: none). Never holds the state lock while Maven runs.
     */
    public PrecheckService.Outcome precheckForce(String feature, LineListener listener) {
        Config cfg = engine.config();
        StateStore store = engine.store();
        FeatureState state = store.exists(feature) ? store.read(feature) : null;
        PrecheckService service = new PrecheckService(engine.root(), cfg, maven, engine.clock());
        PrecheckRequest req = PrecheckRequest.of(feature).force(true).observer(marker(store, feature, state != null));
        if (listener != null) {
            req.listener(listener);
        }
        if (state != null) {
            req.state(state);
            pendingCheck(state, service, feature).ifPresent(p -> req.by(PrecheckResult.BY_PENDING_CHECK)
                    .forAttempt(p.work(), p.attempt(), p.step()));
        }
        PrecheckService.Outcome out = service.run(req);
        PrecheckResult r = out.result();
        if (state != null && (!out.reused() || out.countedNow())) {
            store.update(feature, s -> PrecheckService.index(s, r));
        }
        return out;
    }

    /** The {@code mechanical} marker while a run goes, cleared after; best effort, as {@code precheck} sets it. */
    private RunObserver marker(StateStore store, String feature, boolean hasState) {
        if (!hasState) {
            return RunObserver.NONE;
        }
        return new RunObserver() {
            @Override
            public void started(String kind, String id, long pid) {
                try {
                    store.update(feature, s -> {
                        FeatureState.Mechanical m = new FeatureState.Mechanical();
                        m.kind = kind;
                        m.id = id;
                        m.startedAt = engine.clock().iso();
                        m.pid = pid;
                        s.mechanical = m;
                    });
                } catch (RuntimeException e) {
                    // best effort: a marker problem never stops a build
                }
            }

            @Override
            public void finished(String kind, String id) {
                try {
                    store.update(feature, s -> {
                        if (s.mechanical != null && id.equals(s.mechanical.id)) {
                            s.mechanical = null;
                        }
                    });
                } catch (RuntimeException e) {
                    // best effort
                }
            }
        };
    }

    private record Pending(String work, int attempt, String step) {
    }

    /**
     * The one open work item with a {@code pendingCheck} whose tree (when the check names it) is the current tree, as
     * {@code precheck} finds it.
     */
    private static Optional<Pending> pendingCheck(FeatureState state, PrecheckService service, String feature) {
        String found = null;
        for (Map.Entry<String, FeatureState.Work> e : state.work.entrySet()) {
            if ("open".equals(e.getValue().status) && e.getValue().pendingCheck != null) {
                if (found != null) {
                    return Optional.empty();
                }
                found = e.getKey();
            }
        }
        if (found == null) {
            return Optional.empty();
        }
        FeatureState.Work w = state.work.get(found);
        Object hash = w.pendingCheck.get("treeHash");
        if (hash != null && !String.valueOf(hash).equals(service.treeHash(feature))) {
            return Optional.empty();
        }
        FeatureState.Attempt last = w.attempts.isEmpty() ? null : w.attempts.get(w.attempts.size() - 1);
        return Optional.of(new Pending(found, last == null ? 1 : last.n, last == null ? null : last.step));
    }

    // ---- task done --by-hand ----

    /**
     * {@code task done <task> --by-hand} (DD-24): the developer did the task. It needs a green precheck on the tree; it
     * ticks the task and commits it, with no AI trailer, or {@code AI-Assisted: partial} after agent attempts.
     */
    public TaskCommits.Done taskDoneByHand(String feature, String task) {
        return new TaskCommits(registry).byHand(feature, task);
    }

    // ---- plan revise ----

    /**
     * {@code plan revise [--reason <reason>]} (DD-20): a revise run for the review comments in {@code reviews/plan.md};
     * the next {@code step} runs the planner. Returns the revision's ID.
     *
     * @param reason recorded in the revision log; null for the default, which names the comments
     */
    public String planRevise(String feature, String reason) {
        return new ReviseRuns(engine).requestComments(feature, reason);
    }

    /**
     * {@code plan revise --split <task> [--reason <reason>]}: a revise run that replaces one open task that is too big.
     * Returns the revision's ID.
     */
    public String planSplit(String feature, String task, String reason) {
        return new ReviseRuns(engine).requestSplit(feature, task, reason);
    }

    // ---- pr record, pr merged ----

    /**
     * {@code pr record <n> [--branch <b>] [--retargeted]} (DD-18): the number of the PR the developer opened, or that its
     * last prepared retarget was done.
     *
     * @param branch null for the current stage's branch
     */
    public FeatureState.Pr prRecord(String feature, int number, String branch, boolean retargeted) {
        return prs(feature).record(feature, number, branch, retargeted);
    }

    /** {@code pr merged <n> [--outcome as-is|minor|major|abandoned]}: the PR was merged, and the reviewers' verdict. */
    public FeatureState.Pr prMerged(String feature, int number, String outcome) {
        return prs(feature).merged(feature, number, outcome);
    }

    private PrService prs(String feature) {
        AdoStub stub = AdoStub.forFeature(engine.root(), git, engine.config(), feature).withoutFetch();
        return new PrService(engine.store(), stub, engine.git());
    }

    // ---- the other buttons that run a jar command (6.7, "Other human actions") ----

    /**
     * {@code ingest <docx>} (stage 1; O-91: a path on this machine, no upload): the design into the feature folder, then
     * findings and questions that point to a changed or removed chunk marked stale, for every feature of the repo.
     */
    public IngestService.Result ingest(String feature, Path docx) {
        IngestService.Result r = new IngestService(engine.root(), engine.clock()).ingest(docx.toAbsolutePath().normalize(),
                feature);
        for (String f : engine.store().list()) {
            new StaleSync(engine).sync(f);
        }
        return r;
    }

    /**
     * {@code contract pin <file> [--name <name>]} (stage 2; O-91).
     *
     * @param name null for the file's base name
     */
    public ContractPin.Result contractPin(String feature, Path file, String name) {
        return new ContractPin(engine.root(), engine.clock(), engine.config()).pin(file.toAbsolutePath().normalize(), name,
                feature);
    }

    /**
     * {@code restack [--onto <target>]} (DD-10; 1b 11.5): rebases the phases above a changed phase, or moves the lowest
     * open phase onto {@code onto} after the PR below merged; pushes with lease.
     *
     * @param onto null for a plain restack
     */
    public Restack.Result restack(String feature, String onto) {
        Restack r = ConflictPath.restack(engine, feature, git);
        return onto == null ? r.restack(feature) : r.restackOnto(feature, onto);
    }

    /**
     * {@code sync} (DD-33, design section 16.2): fetches the base branch ({@code branches.base}), rebases the lowest open
     * phase onto it, and the phases above follow. A conflict pauses for help, as a restack does.
     */
    public Restack.Result sync(String feature) {
        return ConflictPath.restack(engine, feature, git).sync(feature, engine.config().getString("branches.base", "main"));
    }

    /**
     * {@code cleanup [<feature>]} (D-089, human-only): removes the scratch files aisdlc left on this machine, of one
     * feature, or of every feature of the repo when {@code feature} is null (the end of a work session). The record stays.
     */
    public Cleanup.Result cleanup(String feature) {
        Cleanup c = new Cleanup(engine);
        return c.run(feature == null ? c.planAll() : c.plan(feature));
    }

    /**
     * {@code conflict undo} (DD-33; human-only): gives up the paused restack. A question of the paused restack that is
     * open is ended first, as giving up answers it (review X3). Refused while an agent works or a precheck runs.
     */
    public Restack.Undone conflictUndo(String feature) {
        FeatureState s = engine.store().read(feature);
        if (s.conflict != null && s.openStep != null && !engine.clock().isExpired(s.openStep.leaseUntil)) {
            OpenStepView v = OpenStepView.of(s.openStep);
            if (v.isAsk() && ConflictPath.KEY.equals(v.owner())) {
                abandon(feature, false);
            }
        }
        return new ConflictPath(engine, git).undo(feature);
    }

    // ---- slice 2, stage 1: the developer's inputs (DD-26; spec 6.8). Not human-only, but the UI's buttons ----

    /** {@code input add <file|folder>... [--kind] [--name]}: paths on this machine, as the design's path field (T-27). */
    public aisdlc.ingest.InputService.AddResult inputAdd(String feature, List<String> paths, String kind, String name) {
        return new GatherInputs(engine).addFiles(feature, paths, kind, name, Path.of("").toAbsolutePath());
    }

    /** {@code input add <url>}: an allow-listed page, fetched through {@code docs web}. */
    public aisdlc.ingest.InputService.Added inputAddUrl(String feature, String url, String kind, String name) {
        return new GatherInputs(engine).addUrl(feature, url, kind, name,
                aisdlc.docs.DocsWeb.forConfig(engine.root(), engine.config(), aisdlc.core.ProcessRunner.system()));
    }

    /** {@code input remove <name>}. */
    public aisdlc.ingest.InputService.Removed inputRemove(String feature, String name) {
        return new GatherInputs(engine).remove(feature, name);
    }

    /** {@code input done}: the <b>Inputs complete</b> button (T-28). */
    public String inputDone(String feature) {
        return new GatherInputs(engine).done(feature);
    }

    /** The UI's notes box: the words go to the jar as typed, so no shell touches them (D-061); source "in the UI". */
    public aisdlc.questions.Notes.Note noteAdd(String feature, String text) {
        return new GatherInputs(engine).noteAdd(feature, text, aisdlc.questions.Notes.UI);
    }

    /** {@code note withdraw <DN-id> --reason}. */
    public aisdlc.questions.Notes.Note noteWithdraw(String feature, String id, String reason) {
        return new GatherInputs(engine).noteWithdraw(feature, id, reason);
    }

    // ---- slice 2's human-only commands (DD-5): built in their steps ----

    /**
     * {@code knowledge waive <id> --reason <text> [--task <task>] [--rule <Mn>]} (DD-28, human-only): a waiver for the
     * feature, one task, or one rule; a waiver of a rule closes the review findings that cite it (D-073). Refused while
     * an agent step is open. Returns the command's line.
     */
    public String knowledgeWaive(String feature, String id, String reason, String task, String rule) {
        return new KnowledgeWaivers(engine).waive(feature, id, reason, task, rule).message();
    }

    /**
     * {@code needs done <task> [--reason <text>]} (DD-30, human-only): the developer confirms the task's {@code Needs} (a
     * linked feature's phase is built, or its library is released). Recorded in {@code needs} and the history. Refused
     * while an agent step is open; an unknown task, or one with no {@code Needs}, is exit 2. Returns the command's line.
     *
     * @param reason null for none
     */
    public String needsDone(String feature, String task, String reason) {
        return new NeedsCheck(engine).confirm(feature, task, reason).message();
    }
}
