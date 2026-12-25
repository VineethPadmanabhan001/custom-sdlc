package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.plan.PlanDoc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A home task's {@code Needs} (slice 2, DD-30; spec section 11): {@code Needs: util-x#P1} waits until phase 1 of linked
 * feature {@code util-x} is built; {@code Needs: util-x#released} waits until the developer says the library is released.
 *
 * <ul>
 *   <li><b>Met:</b> a {@code P<n>} need when the linked feature's state, read from its clone ({@link Links}), shows that
 *       phase's stage 8 left; any need when the developer confirmed it ({@code needs done}). A {@code #released} need,
 *       and an entry the jar cannot read, only by the developer's confirmation.</li>
 *   <li><b>Not met:</b> {@code step} answers {@code human}, action {@value #ACTION}, with what to do first. It is asked
 *       before the task's first attempt only, so a task under way is never stopped by it.</li>
 *   <li><b>{@code aisdlc needs done <task> [--reason <text>]}</b> (human-only, DD-5): records each of the task's needs
 *       not confirmed yet in {@code needs} and the history ({@value #EVENT}). Refused (exit 3) while an agent step is
 *       open; an unknown task, or one with no {@code Needs}, is exit 2.</li>
 * </ul>
 */
public final class NeedsCheck {

    /** The {@code human} action of a task that waits on a linked feature. */
    public static final String ACTION = "needs";
    /** History event of {@code needs done}. */
    public static final String EVENT = "needs.confirmed";

    private final Engine engine;

    public NeedsCheck(Engine engine) {
        this.engine = engine;
    }

    /** True when the developer confirmed this need of the task. */
    static boolean confirmed(FeatureState s, String task, PlanDoc.Need need) {
        if (s.needs == null) {
            return false;
        }
        for (FeatureState.NeedConfirmation c : s.needs) {
            if (task.equals(c.task) && need.key().equals(c.need)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The {@code human} answer of a task whose needs are not all met, or empty. Only before the task's first attempt: a
     * task with an attempt or a pending check goes on as it is.
     */
    public Optional<Answer> waiting(StepContext ctx, FeatureState s, PlanDoc.Task task) {
        List<PlanDoc.Need> needs = task.needs();
        if (needs.isEmpty()) {
            return Optional.empty();
        }
        FeatureState.Work w = s.work.get(task.id());
        if (w != null && (!w.attempts.isEmpty() || w.pendingCheck != null)) {
            return Optional.empty();
        }
        List<String> unmet = new ArrayList<>();
        Links links = null;
        for (PlanDoc.Need n : needs) {
            if (confirmed(s, task.id(), n)) {
                continue;
            }
            if (!n.valid()) {
                unmet.add("The Needs entry '" + n.text() + "' is not <linked feature>#P<n> or <linked feature>#released. "
                        + "Fix the plan with a revise run, or confirm it when it is met.");
                continue;
            }
            if (n.released()) {
                unmet.add("Release " + n.feature() + ", then confirm with aisdlc needs done " + task.id() + ".");
                continue;
            }
            if (links == null) {
                links = new Links(engine);
            }
            Optional<Links.Linked> found = links.find(ctx.feature(), n.feature());
            if (found.isPresent() && Links.phaseBuilt(found.get().state(), n.phase())) {
                continue;
            }
            String first = "Build linked feature " + n.feature() + ", phase " + n.phase() + ", first";
            unmet.add(found.isPresent()
                    ? first + " (in " + found.get().root() + "; it is at " + Links.where(found.get().state()) + " now). "
                    + "In the web UI, open it from this feature's page. In a terminal: cd " + found.get().root()
                    + ", then type /aisdlc:next there. Then run aisdlc step again here."
                    : first + ". The jar finds no linked feature " + n.feature() + " of this feature in the repos of "
                    + "repos.json. If its repo has no clone on this machine yet, clone it first: aisdlc clone <repo> "
                    + "(DD-33). Start it in its own repo: aisdlc start " + n.feature() + " --linked-to "
                    + engine.root() + "#" + ctx.feature() + ". If its clone is on another machine, confirm with aisdlc "
                    + "needs done " + task.id() + " when the phase is built.");
        }
        if (unmet.isEmpty()) {
            return Optional.empty();
        }
        String message = "Task " + task.id() + " (" + task.title() + ") waits for a linked feature. " + String.join(" ",
                unmet) + " Only the developer runs aisdlc needs done.";
        return Optional.of(ctx.human(ACTION, "aisdlc needs done " + task.id(), message));
    }

    /** What {@code needs done} did. */
    public record Confirmed(String task, List<String> needs, String reason, String message) {
    }

    /** {@code needs done <task> [--reason <text>]}: records the task's needs not confirmed yet. */
    public Confirmed confirm(String feature, String task, String reason) {
        if (task == null || task.isBlank()) {
            throw AisdlcException.usage("needs done needs the task, such as P2-T1");
        }
        String id = task.strip();
        FeatureState s = engine.store().read(feature);
        if (s.openStep != null && "agent".equals(s.openStep.kind) && !engine.clock().isExpired(s.openStep.leaseUntil)) {
            throw AisdlcException.refused("an agent step is open (" + s.openStep.id + "); needs done is the developer's "
                    + "own command (human-only). Wait until the step is reported, or end it with `aisdlc step --abandon`");
        }
        Path file = engine.paths().planMd(feature);
        PlanDoc plan = Files.isRegularFile(file) ? PlanDoc.read(file) : null;
        PlanDoc.Task t = plan == null ? null : plan.task(id).orElse(null);
        if (t == null) {
            throw AisdlcException.usage("plan.md has no task " + id);
        }
        if (t.needs().isEmpty()) {
            throw AisdlcException.usage("task " + id + " has no Needs line, so there is nothing to confirm");
        }
        String why = reason == null || reason.isBlank() ? null : reason.strip();
        List<String> added = new ArrayList<>();
        for (PlanDoc.Need n : t.needs()) {
            if (!confirmed(s, id, n) && !added.contains(n.key())) {
                added.add(n.key());
            }
        }
        if (added.isEmpty()) {
            List<String> all = t.needs().stream().map(PlanDoc.Need::key).toList();
            return new Confirmed(id, List.of(), why, "Every need of " + id + " is confirmed already (" + String.join(", ",
                    all) + "). Nothing changed.");
        }
        String now = engine.clock().iso();
        engine.store().update(feature, st -> {
            if (st.needs == null) {
                st.needs = new ArrayList<>();
            }
            for (String key : added) {
                FeatureState.NeedConfirmation c = new FeatureState.NeedConfirmation();
                c.task = id;
                c.need = key;
                c.reason = why;
                c.at = now;
                st.needs.add(c);
            }
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("task", id);
            d.put("needs", new ArrayList<>(added));
            d.put("reason", why);
            st.record(engine.clock(), EVENT, d);
        });
        return new Confirmed(id, List.copyOf(added), why, "Confirmed the needs of " + id + ": " + String.join(", ", added)
                + (why == null ? "" : " (" + why + ")") + ". The next aisdlc step can start the task.");
    }
}
