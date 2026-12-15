package aisdlc.engine;

import aisdlc.core.FeatureState;
import aisdlc.core.ProcessRunner;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The {@code install} step of a linked feature (slice 2, DD-30; spec section 11): when a phase's tasks are all done and
 * the tree's last precheck is green, {@code step} runs the Maven wrapper's {@code install -DskipTests} once for that
 * phase, so the home feature builds against the snapshot in the local Maven repository. The precheck itself stays
 * {@code verify}. It is a local install into the developer's own Maven repository, never a deploy.
 *
 * <ul>
 *   <li>A mechanical step: the {@code mechanical} marker (kind {@value #KIND}) is set while Maven runs, so a second
 *       {@code step} is refused ({@link MechanicalStep}), and cleared after.</li>
 *   <li>Recorded as {@value #EVENT} with the phase and the outcome. A failure has the cause {@code infrastructure}
 *       (DD-4) and only warns: the stage goes on, and the answer says how to run it by hand. It is not tried again.</li>
 *   <li>A feature that is not linked never runs it. Tests replace Maven through {@link Engine#useInstaller}.</li>
 * </ul>
 */
public final class InstallStep {

    /** Maven's arguments: batch mode, quiet, install without running the tests again. */
    public static final List<String> ARGS = List.of("-B", "-q", "install", "-DskipTests");
    /** The command as the answers name it. */
    public static final String COMMAND = "mvnw -B -q install -DskipTests";
    /** History event of the step, whatever its outcome. */
    public static final String EVENT = "install.ran";
    /** The {@code mechanical} marker's kind while Maven runs. */
    public static final String KIND = "install";
    /** The cause a failed install is recorded with (DD-4): never counted, never a stop. */
    public static final String CAUSE = CheckRunner.INFRASTRUCTURE;

    private static final String GREEN = "green";

    private final Engine engine;

    public InstallStep(Engine engine) {
        this.engine = engine;
    }

    /** What one run gave: a line for the answer, and whether it is a warning. */
    public record Ran(boolean ok, String line) {
    }

    /** True when the history records {@value #EVENT} for this phase. */
    static boolean ranFor(FeatureState s, String phaseId) {
        return s.history.stream().anyMatch(h -> EVENT.equals(h.event) && h.detail != null
                && phaseId.equals(h.detail.get("phase")));
    }

    /**
     * At the end of phase {@code phaseId}'s stage 8 in a linked feature: runs the install when it has not run for the
     * phase and the tree's last precheck is green. Empty for a feature that is not linked, and when it ran before.
     */
    public Optional<Ran> afterPhase(StepContext ctx, String phaseId) {
        FeatureState s = ctx.state();
        if (s.link == null || ranFor(s, phaseId)) {
            return Optional.empty();
        }
        if (!lastPrecheckGreen(ctx, s, phaseId)) {
            return Optional.of(new Ran(false, "The local install of phase " + phaseId + " (" + COMMAND + ") waits for a "
                    + "green precheck of the tree: run aisdlc precheck, then aisdlc step, before the home feature "
                    + s.link.homeFeature + " builds on it."));
        }
        long pid = ProcessHandle.current().pid();
        boolean ours = mark(ctx.feature(), pid);
        ProcessRunner.Result r = null;
        String error = null;
        try {
            r = engine.installer().install(engine.root(), engine.config());
        } catch (RuntimeException e) {
            error = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
        } finally {
            if (ours) {
                unmark(ctx.feature(), pid);
            }
        }
        boolean ok = r != null && r.ok();
        String why = ok ? null : error != null ? error : failure(r);
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("phase", phaseId);
        d.put("outcome", ok ? "installed" : "failed");
        d.put("command", COMMAND);
        if (r != null) {
            d.put("exitCode", r.exitCode());
        }
        if (!ok) {
            d.put("cause", CAUSE);
            d.put("failure", why);
        }
        ctx.record(EVENT, d);
        if (ok) {
            return Optional.of(new Ran(true, "The library of phase " + phaseId + " is installed in the local Maven "
                    + "repository (" + COMMAND + "). The home feature " + s.link.homeFeature + " can build against it."));
        }
        return Optional.of(new Ran(false, "The local install of phase " + phaseId + " failed (" + why + "). The workflow "
                + "goes on; run " + COMMAND + " in this repo by hand before the home feature " + s.link.homeFeature
                + " builds on it."));
    }

    /**
     * The last precheck is green: a result on the tree as it is now decides (accepted items count); else the newest entry
     * of the state's precheck index (every real precheck is there); else the newest attempt of the phase's work that ran
     * a precheck. A task's commit changes the tree's hash (the plan's tick), so the green precheck of the phase's last
     * task is usually found in the index.
     */
    private boolean lastPrecheckGreen(StepContext ctx, FeatureState s, String phaseId) {
        if (ctx.registry().checkRunner() instanceof TaskCommits.Prechecks p) {
            try {
                Optional<CheckRunner.CheckResult> c = p.latestOnTree(ctx.feature(), ctx.trees().hash(ctx.feature()));
                if (c.isPresent()) {
                    return TaskCommits.acceptable(c.get(), s);
                }
            } catch (RuntimeException e) {
                // the state below decides
            }
        }
        if (!s.prechecks.isEmpty()) {
            return GREEN.equals(s.prechecks.get(s.prechecks.size() - 1).result);
        }
        String last = null;
        for (FeatureState.Work w : s.work.values()) {
            if (!phaseId.equals(w.phase)) {
                continue;
            }
            for (FeatureState.Attempt a : w.attempts) {
                if (a.precheck != null) {
                    last = a.result;
                }
            }
        }
        return GREEN.equals(last);
    }

    private static String failure(ProcessRunner.Result r) {
        if (r == null) {
            return "no result";
        }
        if (r.notStarted()) {
            return "Maven did not start: " + r.startError();
        }
        if (r.timedOut()) {
            return "Maven did not finish in time";
        }
        String last = "";
        for (String line : r.outLines()) {
            if (!line.isBlank()) {
                last = line.strip();
            }
        }
        if (last.length() > 200) {
            last = last.substring(0, 197) + "...";
        }
        return "exit code " + r.exitCode() + (last.isEmpty() ? "" : ": " + last);
    }

    /** Sets the marker unless another is set; true when this call set it. Best effort: a marker never stops the install. */
    private boolean mark(String feature, long pid) {
        boolean[] ours = {false};
        try {
            engine.store().update(feature, st -> {
                if (st.mechanical == null) {
                    FeatureState.Mechanical m = new FeatureState.Mechanical();
                    m.kind = KIND;
                    m.startedAt = engine.clock().iso();
                    m.pid = pid;
                    st.mechanical = m;
                    ours[0] = true;
                }
            });
        } catch (RuntimeException e) {
            return false;
        }
        return ours[0];
    }

    private void unmark(String feature, long pid) {
        try {
            engine.store().update(feature, st -> {
                if (st.mechanical != null && st.mechanical.pid == pid && KIND.equals(st.mechanical.kind)) {
                    st.mechanical = null;
                }
            });
        } catch (RuntimeException e) {
            // best effort: MechanicalStep clears a marker this process left
        }
    }
}
