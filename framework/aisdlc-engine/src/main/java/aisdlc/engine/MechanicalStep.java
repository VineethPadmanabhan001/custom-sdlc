package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Section 8.3, item 1: a mechanical step (a precheck the step loop runs) is under way. While its process is alive,
 * {@code step} is refused (exit 3). A dead process, or this very process, leaves a stale marker, which is cleared.
 */
public final class MechanicalStep implements StepInterceptor {

    private final Engine engine;

    public MechanicalStep(Engine engine) {
        this.engine = engine;
    }

    @Override
    public Optional<Answer> before(StepContext ctx) {
        FeatureState s = ctx.state();
        FeatureState.Mechanical m = s.mechanical;
        if (m == null) {
            return Optional.empty();
        }
        if (alive(m.pid)) {
            throw AisdlcException.refused("a " + (m.kind == null ? "precheck" : m.kind) + " has been running since "
                    + m.startedAt + " (process " + m.pid + "). Wait for it to end, then run `aisdlc step` again.");
        }
        ctx.update(st -> {
            if (st.mechanical != null && st.mechanical.pid == m.pid) {
                Map<String, Object> d = new LinkedHashMap<>();
                d.put("kind", m.kind);
                d.put("pid", m.pid);
                d.put("startedAt", m.startedAt);
                st.record(engine.clock(), "mechanical.cleared", d);
                st.mechanical = null;
            }
        });
        return Optional.empty();
    }

    /** True when another process with this ID is running. */
    static boolean alive(long pid) {
        if (pid <= 0 || pid == ProcessHandle.current().pid()) {
            return false;
        }
        return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
    }
}
