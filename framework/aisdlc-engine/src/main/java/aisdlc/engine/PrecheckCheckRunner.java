package aisdlc.engine;

import aisdlc.build.BuildStore;
import aisdlc.build.PrecheckRequest;
import aisdlc.build.PrecheckResult;
import aisdlc.build.PrecheckService;
import aisdlc.build.RunObserver;
import aisdlc.core.FeatureState;
import aisdlc.core.ProcessRunner;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The {@link CheckRunner} the commands use: the precheck of {@code aisdlc-build} (spec section 9, A-16). The
 * {@link StepRegistry#standard} builds it by this name.
 *
 * <ul>
 *   <li><b>Counting.</b> A request that counts runs as {@code by: step} for its work and attempt; any other request (the
 *       contract-setup check, a report-mode violations attempt) as {@code by: command}, recorded {@code counted: false}
 *       (section 9.5).</li>
 *   <li><b>Reuse.</b> {@link PrecheckService} returns the earlier result for the same tree hash, command and contract
 *       mode, without running Maven; an uncounted result run by hand is claimed by the attempt once (section 9.2).</li>
 *   <li><b>{@code precheck.inStep: false}</b> (section 9.7, O-27): with no result for the tree yet, it answers
 *       {@link CheckRunner#PENDING} and runs nothing; the developer's {@code aisdlc precheck} fulfils the pending check.</li>
 *   <li><b>The state.</b> It never holds the state lock while Maven runs. Two short writes only, both asked by A-16: the
 *       {@code mechanical} marker gets the Maven process's ID once Maven starts (so a second {@code step} is refused
 *       while Maven lives, even if this process was cut off), and the result goes into the {@code prechecks} index
 *       ({@link PrecheckService#index}) after a new or newly claimed run. The attempt's own fields are the loop's.</li>
 *   <li><b>Accepted items.</b> {@link #find} and {@link #latestOnTree} re-read {@code acceptedSkips}: a result that was
 *       red only for skipped, missing or test-configuration items, all accepted since, is green again (section 8.5,
 *       item 5).</li>
 * </ul>
 */
public final class PrecheckCheckRunner implements CheckRunner, TaskCommits.Prechecks {

    private final Engine engine;
    private final ProcessRunner runner;

    public PrecheckCheckRunner(Engine engine) {
        this(engine, ProcessRunner.system());
    }

    /** With another process runner (tests pass a fake Maven). */
    public PrecheckCheckRunner(Engine engine, ProcessRunner runner) {
        this.engine = engine;
        this.runner = runner;
    }

    private PrecheckService service() {
        return new PrecheckService(engine.root(), engine.config(), runner, engine.clock());
    }

    @Override
    public CheckResult run(CheckRequest request) {
        String feature = request.feature();
        FeatureState s = engine.store().read(feature);
        PrecheckService svc = service();
        if (!engine.config().getBool("precheck.inStep", true)) {
            String hash = request.treeHash() != null ? request.treeHash() : svc.treeHash(feature);
            Optional<PrecheckResult> on = svc.findOnTree(feature, hash);
            if (on.isEmpty() || on.get().infrastructure()) {
                return CheckResult.pending();
            }
        }
        PrecheckRequest req = PrecheckRequest.of(feature).state(s)
                .by(request.counted() ? PrecheckResult.BY_STEP : PrecheckResult.BY_COMMAND)
                .observer(marker(feature));
        if (request.startCommit() != null) {
            req.startCommit(request.startCommit());
        }
        if (request.workId() != null && request.attempt() >= 1) {
            req.forAttempt(request.workId(), request.attempt(), request.stepId());
        }
        PrecheckService.Outcome out = svc.run(req);
        PrecheckResult r = out.result();
        if (!out.reused() || out.countedNow()) {
            engine.store().update(feature, st -> PrecheckService.index(st, r));
        }
        return convert(r, out.reused());
    }

    @Override
    public Optional<CheckResult> find(String feature, String precheckId) {
        if (precheckId == null) {
            return Optional.empty();
        }
        Optional<PrecheckResult> r = new BuildStore(engine.paths()).precheck(feature, precheckId);
        return r.map(x -> convert(accepted(feature, x), false));
    }

    @Override
    public Optional<CheckResult> latestOnTree(String feature, String treeHash) {
        return service().findOnTree(feature, treeHash).map(x -> convert(accepted(feature, x), false));
    }

    @Override
    public List<TaskCommits.Violation> violations(String feature, String precheckId) {
        List<TaskCommits.Violation> out = new ArrayList<>();
        Optional<PrecheckResult> r = precheckId == null ? Optional.empty()
                : new BuildStore(engine.paths()).precheck(feature, precheckId);
        if (r.isPresent() && r.get().contract != null && r.get().contract.violations != null) {
            for (PrecheckResult.Violation v : r.get().contract.violations) {
                out.add(new TaskCommits.Violation(v.operation, v.status, v.test, v.message));
            }
        }
        return out;
    }

    /** A result red only for unaccepted items, with the accepted skips of now applied (written back when it changes). */
    private PrecheckResult accepted(String feature, PrecheckResult r) {
        if (!r.redOnlyForAcceptance() || !engine.store().exists(feature)) {
            return r;
        }
        List<FeatureState.AcceptedSkip> accepted = engine.store().read(feature).acceptedSkips;
        return service().applyAcceptances(feature, r.id, accepted);
    }

    /** The engine's view of a result file. */
    static CheckResult convert(PrecheckResult r, boolean reused) {
        CheckResult c;
        if (r.redOnlyForAcceptance()) {
            List<Unaccepted> items = new ArrayList<>();
            for (String id : r.failure.items) {
                String kind = r.tests.skippedTests.contains(id) ? "skipped"
                        : r.tests.missingTests.contains(id) ? "missing" : "test-config";
                items.add(new Unaccepted(kind, id));
            }
            c = items.isEmpty()
                    ? new CheckResult(r.id, r.result, r.treeHash, false, r.kind(), r.failure.summary, r.failure.excerpt,
                            List.of(), false)
                    : CheckResult.unaccepted(r.id, r.treeHash, items);
        } else {
            c = new CheckResult(r.id, r.result, r.treeHash, false, r.kind(),
                    r.failure == null ? (r.green() ? "green" : r.result) : r.failure.summary,
                    r.failure == null ? null : r.failure.excerpt, List.of(), false);
        }
        // the task-tests check (WP41) reads them: a result file always has the list, possibly empty
        c = c.withPassed(r.tests == null || r.tests.passed == null ? List.of() : r.tests.passed);
        return reused ? c.asReused() : c;
    }

    /**
     * Points the {@code mechanical} marker at the Maven process while it runs (A-16). A marker the caller set (the
     * attempt loop, the build stage) is left for the caller to clear; one set here is cleared here.
     */
    private RunObserver marker(String feature) {
        boolean[] ours = {false};
        return new RunObserver() {
            @Override
            public void started(String kind, String id, long pid) {
                try {
                    engine.store().update(feature, st -> {
                        if (st.mechanical == null) {
                            st.mechanical = new FeatureState.Mechanical();
                            st.mechanical.startedAt = engine.clock().iso();
                            ours[0] = true;
                        }
                        st.mechanical.kind = kind;
                        st.mechanical.id = id;
                        st.mechanical.pid = pid;
                    });
                } catch (RuntimeException e) {
                    // best effort: the marker never stops a build
                }
            }

            @Override
            public void finished(String kind, String id) {
                if (!ours[0]) {
                    return;
                }
                try {
                    engine.store().update(feature, st -> {
                        if (st.mechanical != null && id.equals(st.mechanical.id)) {
                            st.mechanical = null;
                        }
                    });
                } catch (RuntimeException e) {
                    // best effort
                }
            }
        };
    }
}
