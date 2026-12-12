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

/** Moving a feature through its life: {@code state advance|skip}, {@code mode full} and {@code close} (DD-5, DD-8, DD-24). */
public final class Lifecycle {

    /** The outcome of {@code state advance} or {@code state skip}. {@code status}: advanced, failed or blocked. */
    public record Moved(String feature, String status, int from, int to, List<String> failures, boolean overridden,
                        boolean complete, String handStep) {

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
            return m;
        }
    }

    private final Engine engine;
    private final Guards guards;

    public Lifecycle(Engine engine) {
        this.engine = engine;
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
        List<String> failures = new ExitChecks(engine).run(feature, s, from);
        boolean overridden = false;
        if (!failures.isEmpty()) {
            String key = Stages.checkKey(from);
            boolean blocking = key != null && engine.config().getBool("checks." + key + ".blocking", false);
            if (blocking) {
                return new Moved(feature, "blocked", from, from, failures, false, false, null);
            }
            if (override == null) {
                return new Moved(feature, "failed", from, from, failures, false, false, null);
            }
            if (override.isBlank()) {
                throw AisdlcException.usage("--override needs a reason");
            }
            overridden = true;
        }
        boolean ov = overridden;
        List<String> fl = failures;
        FeatureState done = engine.store().update(feature, st -> {
            if (ov) {
                st.overrides.add(new FeatureState.Override(from, ExitChecks.name(from) + ": " + String.join("; ", fl),
                        override, engine.clock().iso()));
            }
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("from", from);
            d.put("overridden", ov);
            st.record(engine.clock(), "state.advance", d);
            moveOn(st);
        });
        return finish(feature, from, done, failures, overridden);
    }

    /** Skips a stage with a recorded reason. A stage ahead of the current one is passed when it is reached. */
    public Moved skip(String feature, int stage, String reason) {
        if (reason == null || reason.isBlank()) {
            throw AisdlcException.usage("state skip needs --reason <why>");
        }
        FeatureState s = engine.store().read(feature);
        refuseWhenNotMovable(feature, s);
        if (stage < 0) {
            throw AisdlcException.usage("stage must be 0 or more");
        }
        if (stage > Stages.LAST_BUILT) {
            throw AisdlcException.refused("stage " + stage + " is built in slice 1b");
        }
        if (stage < s.stage) {
            throw AisdlcException.usage("stage " + stage + " is behind the current stage " + s.stage);
        }
        int from = s.stage;
        FeatureState done = engine.store().update(feature, st -> {
            st.skipped.add(new FeatureState.Skip(stage, reason, engine.clock().iso()));
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("stage", stage);
            d.put("reason", reason);
            st.record(engine.clock(), "state.skip", d);
            if (stage == st.stage) {
                moveOn(st);
            }
        });
        return finish(feature, from, done, List.of(), false);
    }

    private void refuseWhenNotMovable(String feature, FeatureState s) {
        if (Engine.isComplete(s)) {
            throw AisdlcException.refused("feature " + feature + " is complete (mode understand). "
                    + "To go on to the plan, a human runs: aisdlc mode full");
        }
        if (s.stage > Stages.LAST_BUILT) {
            throw AisdlcException.refused("stage " + s.stage + " is built in slice 1b");
        }
        if (s.openStep != null && !engine.clock().isExpired(s.openStep.leaseUntil)) {
            throw AisdlcException.refused("a step is open (" + s.openStep.kind + " " + s.openStep.id
                    + "); report it with `aisdlc step --after`, or a human ends it with `aisdlc step --abandon`");
        }
    }

    /** Moves to the next stage that is not skipped, and ends the driver run. Stage 6 or more in mode understand: complete. */
    private void moveOn(FeatureState st) {
        int next = st.stage + 1;
        while (next <= Stages.LAST_BUILT && isSkipped(st, next)) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("stage", next);
            st.record(engine.clock(), "stage.skipped", d);
            next++;
        }
        st.stage = next;
        st.openStep = null;
        st.run = null;
        if (st.stage > Stages.LAST_BUILT && FeatureState.MODE_UNDERSTAND.equals(st.mode)) {
            st.record(engine.clock(), "feature.complete", new LinkedHashMap<>());
        }
    }

    private static boolean isSkipped(FeatureState st, int stage) {
        for (FeatureState.Skip k : st.skipped) {
            if (k.stage == stage) {
                return true;
            }
        }
        return false;
    }

    private Moved finish(String feature, int from, FeatureState done, List<String> failures, boolean overridden) {
        boolean complete = Engine.isComplete(done);
        String hand = null;
        guards.write(null, null);
        if (complete) {
            hand = handStep(feature, done);
            guards.removeIfNoOpenFeature();
        }
        return new Moved(feature, "advanced", from, done.stage, failures, overridden, complete, hand);
    }

    private String handStep(String feature, FeatureState s) {
        String f = engine.featureRel(feature);
        return "The feature is complete (mode understand). An optional spec PR is opened by hand: push the branch "
                + s.branches.get("plan") + " (git push -u origin " + s.branches.get("plan") + ") and open a pull request "
                + "in ADO that holds " + f + "clarifications.md, " + f + "findings.md and " + f + "questions.md. "
                + "To go on to the plan later, a human runs: aisdlc mode full";
    }

    // ---- mode ----

    /** {@code mode full}: continues a feature started in understand mode, without starting again. */
    public String modeFull(String feature) {
        FeatureState s = engine.store().read(feature);
        if (FeatureState.MODE_FULL.equals(s.mode)) {
            return "Feature " + feature + " is in mode full already.";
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
        return "Feature " + feature + " is now in mode full (stage " + s.stage + "). "
                + (s.stage > Stages.LAST_BUILT ? "The plan and later stages are built in slice 1b." : "");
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
            guards.write(null, null);
        }
        notes.add(guards.removeIfNoOpenFeature() ? "No open feature is left, so the repo's guards were removed."
                : "Other features are open, so the repo's guards stay.");
        return String.join("\n", notes);
    }
}
