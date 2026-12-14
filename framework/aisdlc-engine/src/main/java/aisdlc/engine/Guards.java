package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.guard.GuardForm;
import aisdlc.guard.GuardInstaller;
import aisdlc.guard.GuardState;
import java.nio.file.Files;
import java.util.List;

/** The engine's side of the guards (DD-23): install them, and keep {@code guard.json} in step with the driver run. */
final class Guards {

    private final Engine engine;

    Guards(Engine engine) {
        this.engine = engine;
    }

    /** Installs the hook in the form {@code guards.form} names and writes a {@code guard.json} with no run. */
    void install() {
        GuardForm form = GuardForm.parse(engine.config().getString("guards.form", "java"));
        new GuardInstaller(engine.locations(), engine.jar()).install(engine.root(), form);
        if (!GuardState.read(engine.root()).present()) {
            write(null, null);
        }
    }

    /** Writes {@code guard.json}: the run (or none) and, during an agent step, which agent works. */
    void write(FeatureState.Run run, GuardState.AgentStep agentStep) {
        List<String> web = engine.config().getStringList("guards.webTools");
        GuardState.Run r = run == null ? null : new GuardState.Run(run.id, run.leaseUntil, agentStep);
        GuardState.write(engine.root(), r, web);
    }

    /**
     * Ends run {@code endedRunId} (null: the feature had none) in {@code guard.json} (A2). The file holds one run, so
     * "no run" is written only when it holds the run that ended, or a run that no feature holds live any more. Another
     * feature's live run stays, and so does its agent step. A file that cannot be read stays (fail closed) while another
     * feature has a live run.
     */
    void release(String endedRunId) {
        GuardState current = GuardState.read(engine.root());
        if (current.present() && heldByAnother(current, endedRunId)) {
            return;
        }
        write(null, null);
    }

    private boolean heldByAnother(GuardState current, String endedRunId) {
        if (!current.unreadable() && current.run() == null) {
            return false;
        }
        String held = current.unreadable() ? null : current.run().id();
        if (held != null && held.equals(endedRunId)) {
            return false;
        }
        for (String f : engine.store().list()) {
            FeatureState s;
            try {
                s = engine.store().read(f);
            } catch (AisdlcException e) {
                return true; // a state that cannot be read may hold the run: keep the guards
            }
            if (s.run == null || s.run.id == null || s.run.id.equals(endedRunId)
                    || engine.clock().isExpired(s.run.leaseUntil)) {
                continue;
            }
            if (held == null || held.equals(s.run.id)) {
                return true;
            }
        }
        return false;
    }

    /** Removes the hook and {@code guard.json} when no open feature is left in the repo. */
    boolean removeIfNoOpenFeature() {
        if (!engine.openFeatures().isEmpty()) {
            return false;
        }
        new GuardInstaller(engine.locations(), engine.jar()).remove(engine.root());
        try {
            Files.deleteIfExists(GuardState.file(engine.root()));
        } catch (java.io.IOException e) {
            throw AisdlcException.internal("cannot remove guard.json: " + e.getMessage(), e);
        }
        return true;
    }
}
