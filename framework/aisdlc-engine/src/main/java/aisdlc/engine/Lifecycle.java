package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Moving a feature through its life: {@code state advance|skip}, {@code mode full} and {@code close} (DD-5, DD-8,
 * DD-24; spec section 8.11).
 *
 * <ul>
 *   <li>Stages 8, 9 and 10 run once per phase: from 10, {@code advance} goes to the next phase's stage 8
 *       ({@code phase} + 1), or to stage 11 after the last phase. From 11 to stage 12, the retro (slice 2, DD-32); from
 *       12 the feature is complete: stage 13, and {@code completedAt} is set (O-21, O-114). Mode understand is complete
 *       after stage 5, as in slice 1a; its retro runs on request only (O-115).</li>
 *   <li>{@code state skip} of stage 8, 9 or 10 applies to the current phase only (O-46). The phase is recorded in the
 *       skip's {@code phase} and in the history entry's {@code phase} (A-20; a skip of an older state names it as a
 *       {@code P<n>: } prefix of its reason, which is still honoured).</li>
 *   <li>The gates of D-022 are a hook point here ({@link #gateOpen}); every gate reads open.</li>
 *   <li>A stage whose handler is still a stub of a later package can be neither left nor skipped.</li>
 * </ul>
 */
public final class Lifecycle {

    private static final Pattern PHASE_PREFIX = Pattern.compile("^P(\\d+): ");

    /**
     * The outcome of {@code state advance} or {@code state skip}. {@code status}: advanced, failed or blocked.
     * {@code warnings} are what the exit check only warns about (slice 2, O-109): listed, never a failure.
     */
    public record Moved(String feature, String status, int from, int to, List<String> failures, boolean overridden,
                        boolean complete, String handStep, List<String> warnings) {

        /** With no warnings: the form before slice 2's step 3. */
        public Moved(String feature, String status, int from, int to, List<String> failures, boolean overridden,
                     boolean complete, String handStep) {
            this(feature, status, from, to, failures, overridden, complete, handStep, List.of());
        }

        public Moved {
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }

        public boolean ok() {
            return "advanced".equals(status);
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("feature", feature);
            m.put("status", status);
            m.put("from", from);
            m.put("to", to);
            m.put("failures", failures);
            m.put("overridden", overridden);
            m.put("complete", complete);
            if (handStep != null) {
                m.put("handStep", handStep);
            }
            if (!warnings.isEmpty()) {
                m.put("warnings", warnings);
            }
            return m;
        }
    }

    private final Engine engine;
    private final StepRegistry registry;
    private final Guards guards;

    public Lifecycle(Engine engine) {
        this(engine, StepRegistry.standard(engine));
    }

    public Lifecycle(Engine engine, StepRegistry registry) {
        this.engine = engine;
        this.registry = registry;
        this.guards = new Guards(engine);
    }

    /**
     * Runs the exit check of the current stage and moves to the next. A failing check stops it unless {@code override}
     * gives a reason (recorded); a check made blocking in configuration stops it even then.
     */
    public Moved advance(String feature, String override) {
        FeatureState s = engine.store().read(feature);
        refuseWhenNotMovable(feature, s);
        int from = s.stage;
        List<String> failures = new ExitChecks(registry).run(feature, s, from);
        List<String> warnings = new ExitChecks(registry).warnings(feature, s, from);
        boolean overridden = false;
        if (!failures.isEmpty()) {
            String key = Stages.checkKey(from);
            boolean blocking = key != null && engine.config().getBool("checks." + key + ".blocking", false);
            if (from == Stages.PHASE_FIRST && engine.config().getBool("checks.coverage.blocking", false)
                    && failures.stream().anyMatch(BuildStage::isCoverageFailure)) {
                blocking = true; // O-35: coverage gaps block only with checks.coverage.blocking, and then even an override
            }
            if (blocking) {
                return new Moved(feature, "blocked", from, from, failures, false, false, null, warnings);
            }
            if (override == null) {
                return new Moved(feature, "failed", from, from, failures, false, false, null, warnings);
            }
            if (override.isBlank()) {
                throw AisdlcException.usage("--override needs a reason");
            }
            overridden = true;
        }
        boolean ov = overridden;
        List<String> fl = failures;
        int phase = s.phase;
        String[] ended = new String[1];
        String openId = s.openStep == null ? null : s.openStep.id;
        FeatureState done = engine.store().update(feature, st -> {
            // the check ran on the read above: refuse when the stage or the open step changed since (A23)
            String nowOpen = st.openStep == null ? null : st.openStep.id;
            if (st.stage != from || st.phase != phase || !java.util.Objects.equals(openId, nowOpen)) {
                throw AisdlcException.refused("feature " + feature + " changed while the exit check of stage " + from
                        + " ran (now stage " + st.stage + (nowOpen == null ? "" : ", step " + nowOpen + " open")
                        + "); nothing was moved. Run state advance again.");
            }
            ended[0] = st.run == null ? null : st.run.id;
            if (ov) {
                st.overrides.add(new FeatureState.Override(from, ExitChecks.name(from) + ": " + String.join("; ", fl),
                        override, engine.clock().iso()));
            }
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("from", from);
            if (Stages.isPhaseStage(from)) {
                d.put("phase", "P" + Math.max(1, phase));
            }
            d.put("overridden", ov);
            if (!warnings.isEmpty()) {
                d.put("warnings", warnings);
            }
            st.record(engine.clock(), "state.advance", d);
            moveOn(st);
        });
        Moved m = finish(feature, from, done, failures, overridden, ended[0]);
        return new Moved(m.feature(), m.status(), m.from(), m.to(), m.failures(), m.overridden(), m.complete(), m.handStep(),
                warnings);
    }

    /**
     * Skips a stage with a recorded reason. A stage ahead of the current one is passed when it is reached; stages 8 to
     * 10 are skipped for the current phase only (O-46).
     */
    public Moved skip(String feature, int stage, String reason) {
        if (reason == null || reason.isBlank()) {
            throw AisdlcException.usage("state skip needs --reason <why>");
        }
        FeatureState s = engine.store().read(feature);
        refuseWhenNotMovable(feature, s);
        if (stage < 0 || stage > Stages.LAST) {
            throw AisdlcException.usage("stage must be 0 to " + Stages.LAST + ", not " + stage);
        }
        if (registry.isStub(stage)) {
            throw AisdlcException.refused("stage " + stage + " (" + Stages.name(stage) + ") is built in slice 1b, in a later "
                    + "package; it cannot be skipped yet");
        }
        if (stage < s.stage) {
            throw AisdlcException.usage("stage " + stage + " is behind the current stage " + s.stage);
        }
        int from = s.stage;
        int phase = Math.max(1, s.phase);
        boolean perPhase = Stages.isPhaseStage(stage) && !FeatureState.MODE_UNDERSTAND.equals(s.mode);
        String skipPhase = perPhase ? "P" + phase : null;
        String[] ended = new String[1];
        FeatureState done = engine.store().update(feature, st -> {
            ended[0] = st.stage == stage && st.run != null ? st.run.id : null;
            st.skipped.add(new FeatureState.Skip(stage, skipPhase, reason, engine.clock().iso()));
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("stage", stage);
            d.put("reason", reason);
            if (perPhase) {
                d.put("phase", "P" + phase);
            }
            st.record(engine.clock(), "state.skip", d);
            if (stage == st.stage) {
                moveOn(st);
            }
        });
        return finish(feature, from, done, List.of(), false, ended[0]);
    }

    private void refuseWhenNotMovable(String feature, FeatureState s) {
        if (Engine.isComplete(s)) {
            if (FeatureState.MODE_UNDERSTAND.equals(s.mode)) {
                throw AisdlcException.refused("feature " + feature + " is complete (mode understand). "
                        + "To go on to the plan, a human runs: aisdlc mode full");
            }
            throw AisdlcException.refused("feature " + feature + " is complete" + (s.completedAt == null ? ""
                    : " (since " + s.completedAt + ")") + "; its PRs are followed with aisdlc pr status");
        }
        if (registry.isStub(s.stage)) {
            throw AisdlcException.refused("stage " + s.stage + " (" + Stages.name(s.stage) + ") is built in slice 1b, in a "
                    + "later package");
        }
        if (s.openStep != null && !engine.clock().isExpired(s.openStep.leaseUntil)) {
            throw AisdlcException.refused("a step is open (" + s.openStep.kind + " " + s.openStep.id
                    + "); report it with `aisdlc step --after`, or a human ends it with `aisdlc step --abandon`");
        }
    }

    /**
     * Moves to the next stage that is not skipped, and ends the driver run. Mode understand: stage 6 is complete.
     * Modes full and quick: stages 8 to 10 repeat per phase, 11 leads to the retro (12), and leaving 12 completes the
     * feature (stage 13).
     */
    private void moveOn(FeatureState st) {
        int before = st.stage;
        forward(st);
        while (st.stage <= Stages.LAST && !(understand(st) && st.stage > Stages.LAST_UNDERSTAND) && isSkipped(st, st.stage)) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("stage", st.stage);
            if (Stages.isPhaseStage(st.stage)) {
                d.put("phase", "P" + st.phase);
            }
            st.record(engine.clock(), "stage.skipped", d);
            forward(st);
        }
        if (understand(st) && st.stage > Stages.LAST_UNDERSTAND) {
            st.stage = Stages.LAST_UNDERSTAND + 1;
        }
        st.openStep = null;
        st.run = null;
        if (Engine.isComplete(st) && before != st.stage) {
            if (!understand(st)) {
                st.completedAt = engine.clock().iso();
            }
            st.record(engine.clock(), "feature.complete", new LinkedHashMap<>());
        }
    }

    /** One stage forward, with the phase rules. */
    private static void forward(FeatureState st) {
        if (understand(st)) {
            st.stage++;
            return;
        }
        if (st.stage == Stages.PHASE_LAST) {
            if (st.phase < phaseCount(st)) {
                st.phase++;
                st.stage = Stages.PHASE_FIRST;
            } else {
                st.stage = Stages.FINISH;
            }
        } else if (st.stage >= Stages.LAST) {
            st.stage = Stages.COMPLETE;
        } else {
            st.stage++;
        }
        if (st.stage == Stages.PHASE_FIRST && st.phase < 1) {
            st.phase = 1;
        }
    }

    /** The number of phases: those of the plan in the state; at least 1. */
    static int phaseCount(FeatureState st) {
        return Math.max(1, st.phases.size());
    }

    private static boolean understand(FeatureState st) {
        return FeatureState.MODE_UNDERSTAND.equals(st.mode);
    }

    /**
     * True when the stage is skipped; stages 8 to 10 only for the current phase (a skip recorded with another phase
     * does not apply, one without a phase applies to every phase).
     */
    static boolean isSkipped(FeatureState st, int stage) {
        for (FeatureState.Skip k : st.skipped) {
            if (k.stage != stage) {
                continue;
            }
            if (!Stages.isPhaseStage(stage) || understand(st)) {
                return true;
            }
            if (k.phase != null) {
                if (k.phase.equals("P" + Math.max(1, st.phase))) {
                    return true;
                }
                continue;
            }
            // a skip written before Skip.phase existed: the phase is a "P<n>: " prefix of the reason
            Matcher m = PHASE_PREFIX.matcher(k.reason == null ? "" : k.reason);
            if (!m.find() || Integer.parseInt(m.group(1)) == Math.max(1, st.phase)) {
                return true;
            }
        }
        return false;
    }

    /** The gates of D-022: built after the pilot. Every gate reads open. */
    static boolean gateOpen(FeatureState s, int from, int to) {
        return true;
    }

    private Moved finish(String feature, int from, FeatureState done, List<String> failures, boolean overridden,
                         String endedRun) {
        boolean complete = Engine.isComplete(done);
        String hand = null;
        guards.release(endedRun);
        if (complete) {
            hand = handStep(feature, done);
            guards.removeIfNoOpenFeature();
        }
        return new Moved(feature, "advanced", from, done.stage, failures, overridden, complete, hand);
    }

    private String handStep(String feature, FeatureState s) {
        if (!understand(s)) {
            return "The feature is complete. Its state is kept: `aisdlc pr status` follows the PRs, `aisdlc pr merged` "
                    + "records a merge, and `aisdlc report --measures` builds the measures (`--export <file>` keeps them). "
                    + "`/aisdlc:retro` (aisdlc retro) runs the retro again when new evidence comes, such as review comments "
                    + "on the PRs; it calls the model only for a signal the last run did not see.";
        }
        String f = engine.featureRel(feature);
        return "The feature is complete (mode understand). An optional spec PR is opened by hand: push the branch "
                + s.branches.get("plan") + " (git push -u origin " + s.branches.get("plan") + ") and open a pull request "
                + "in ADO that holds " + f + "clarifications.md, " + f + "findings.md and " + f + "questions.md. "
                + "To go on to the plan later, a human runs: aisdlc mode full. The retro runs on request: /aisdlc:retro.";
    }

    // ---- mode ----

    /** {@code mode full}: continues a feature started in understand mode, without starting again. */
    public String modeFull(String feature) {
        FeatureState s = engine.store().read(feature);
        if (FeatureState.MODE_FULL.equals(s.mode)) {
            return "Feature " + feature + " is in mode full already.";
        }
        if (FeatureState.MODE_QUICK.equals(s.mode)) {
            throw AisdlcException.refused("feature " + feature + " is in mode quick; mode full continues a feature started in "
                    + "mode understand");
        }
        boolean wasComplete = Engine.isComplete(s);
        engine.store().update(feature, st -> {
            st.mode = FeatureState.MODE_FULL;
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("from", FeatureState.MODE_UNDERSTAND);
            st.record(engine.clock(), "mode.full", d);
        });
        if (wasComplete) {
            guards.install();
        }
        return "Feature " + feature + " is now in mode full (stage " + s.stage + ").";
    }

    // ---- close ----

    /**
     * Ends a dropped feature without a report. Its state moves to {@code .aisdlc/local/closed/<feature>.json}; the
     * feature folder and the branch stay. The repo's guards are removed when no open feature is left.
     */
    public String close(String feature) {
        FeatureState s = engine.store().read(feature);
        Path archive = engine.paths().localDir().resolve("closed").resolve(feature + ".json");
        engine.store().locked(() -> {
            try {
                TextFiles.write(archive, Json.pretty(s) + "\n");
                Files.deleteIfExists(engine.paths().stateFile(feature));
                Files.deleteIfExists(engine.paths().hashFile(feature));
            } catch (IOException e) {
                throw AisdlcException.internal("cannot close " + feature + ": " + e.getMessage(), e);
            }
            return null;
        });
        List<String> notes = new ArrayList<>();
        notes.add("Closed feature " + feature + ". Its state is kept in " + engine.paths().rel(archive) + ".");
        notes.add("The folder " + engine.featureRel(feature) + " and the branch " + s.branches.get("plan") + " stay.");
        if (s.run != null) {
            guards.release(s.run.id);
        }
        notes.add(guards.removeIfNoOpenFeature() ? "No open feature is left, so the repo's guards were removed."
                : "Other features are open, so the repo's guards stay.");
        return String.join("\n", notes);
    }
}
