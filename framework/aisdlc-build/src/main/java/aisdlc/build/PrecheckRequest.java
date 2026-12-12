package aisdlc.build;

import aisdlc.core.FeatureState;
import aisdlc.core.LineListener;
import java.util.List;

/**
 * What {@link PrecheckService#run} needs to know about one precheck. Build it with {@link #of} and the setters; each
 * setter returns the request.
 *
 * <p>Counting (spec 9.5): the result counts only when {@code by} is {@link PrecheckResult#BY_STEP} (the step loop, after a
 * reported agent attempt) or {@link PrecheckResult#BY_PENDING_CHECK} (a person fulfilling a pending check, 9.7). Anything
 * else is recorded with {@code counted: false}.
 */
public final class PrecheckRequest {

    final String feature;
    String by = PrecheckResult.BY_COMMAND;
    String work;
    Integer attempt;
    String step;
    String startCommit;
    boolean force;
    LineListener listener;
    List<FeatureState.AcceptedSkip> acceptedSkips = List.of();
    String contractName;
    String expectedEffectiveSha256;
    RunObserver observer = RunObserver.NONE;

    private PrecheckRequest(String feature) {
        this.feature = feature;
    }

    public static PrecheckRequest of(String feature) {
        return new PrecheckRequest(feature);
    }

    /** {@code step}, {@code command} (the default) or {@code pending-check}. */
    public PrecheckRequest by(String by) {
        this.by = by;
        return this;
    }

    /** The work item and attempt this check is for (a counted run), and the open step's ID. */
    public PrecheckRequest forAttempt(String work, int attempt, String step) {
        this.work = work;
        this.attempt = attempt;
        this.step = step;
        return this;
    }

    /** The commit the work started on: the base for the POM checks (spec 9.4). Default: HEAD. */
    public PrecheckRequest startCommit(String commit) {
        this.startCommit = commit;
        return this;
    }

    /** Run again on an unchanged tree; the result then replaces the earlier one for that hash (human only, DD-4). */
    public PrecheckRequest force(boolean force) {
        this.force = force;
        return this;
    }

    /** Receives every Maven output line while it runs. */
    public PrecheckRequest listener(LineListener listener) {
        this.listener = listener;
        return this;
    }

    public PrecheckRequest acceptedSkips(List<FeatureState.AcceptedSkip> accepted) {
        this.acceptedSkips = accepted == null ? List.of() : accepted;
        return this;
    }

    /** The contract's name and the hash the state holds for its effective file (a different hash gives a warning, 10.4). */
    public PrecheckRequest contract(String name, String effectiveSha256) {
        this.contractName = name;
        this.expectedEffectiveSha256 = effectiveSha256;
        return this;
    }

    public PrecheckRequest observer(RunObserver observer) {
        this.observer = observer == null ? RunObserver.NONE : observer;
        return this;
    }

    /** Takes the accepted skips and the contract from the state. */
    public PrecheckRequest state(FeatureState s) {
        this.acceptedSkips = s.acceptedSkips == null ? List.of() : List.copyOf(s.acceptedSkips);
        if (s.contract != null) {
            this.contractName = s.contract.name;
            this.expectedEffectiveSha256 = s.contract.effectiveSha256;
        }
        return this;
    }

    public String feature() {
        return feature;
    }

    /** True when the result of this request counts as an attempt. */
    public boolean counted() {
        return PrecheckResult.BY_STEP.equals(by) || PrecheckResult.BY_PENDING_CHECK.equals(by);
    }
}
