package aisdlc.engine;

import aisdlc.core.FeatureState;
import aisdlc.plan.PlanDoc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The checkbox part of {@code check state} (section 8.9; DD-5): the plan's ticks against the state's {@code work.*}
 * records. Only the jar ticks a box, so a tick with no {@code done}, {@code by-hand} or {@code partial} record was made
 * by hand, and a task that is done in the state but not ticked was un-ticked by hand. A task that a split replaced
 * ({@code Superseded by}) needs no tick.
 *
 * <p>{@code CheckCommand.State} calls {@link #problems} and adds the lines to its report.
 */
public final class CheckboxCheck {

    private static final Pattern TASK_ID = Pattern.compile("^P\\d+-T\\d+$");
    private static final List<String> FINISHED = List.of("done", "by-hand", "partial");

    private final Engine engine;

    public CheckboxCheck(Engine engine) {
        this.engine = engine;
    }

    /**
     * The ticked tasks the jar did not tick (A5): no {@code done}, {@code by-hand} or {@code partial} record in the state.
     * Each entry is {@code <task> (<why>)}.
     */
    static List<String> unrecordedTicks(PlanDoc plan, FeatureState s) {
        List<String> out = new ArrayList<>();
        for (PlanDoc.Task t : plan.tasks()) {
            FeatureState.Work w = s.work.get(t.id());
            if (t.ticked() && (w == null || !FINISHED.contains(w.status))) {
                out.add(t.id() + " (" + (w == null ? "no record in the state" : "its status is " + w.status) + ")");
            }
        }
        return out;
    }

    /** The mismatches, one line each; empty when the ticks and the state agree (or there is no plan yet). */
    public List<String> problems(String feature) {
        List<String> out = new ArrayList<>();
        Path planFile = engine.paths().planMd(feature);
        if (!engine.store().exists(feature) || !Files.isRegularFile(planFile)) {
            return out;
        }
        FeatureState s = engine.store().read(feature);
        PlanDoc plan = PlanDoc.read(planFile);
        for (PlanDoc.Task t : plan.tasks()) {
            FeatureState.Work w = s.work.get(t.id());
            boolean recorded = w != null && FINISHED.contains(w.status);
            if (t.ticked() && !recorded) {
                out.add("task " + t.id() + " is ticked in plan.md, but the state has no done, by-hand or partial record "
                        + "for it (" + (w == null ? "no record at all" : "its status is " + w.status) + "); only the jar ticks");
            } else if (!t.ticked() && recorded) {
                out.add("task " + t.id() + " is " + w.status + " in the state, but its box in plan.md is not ticked");
            }
        }
        for (var e : s.work.entrySet()) {
            if (TASK_ID.matcher(e.getKey()).matches() && FINISHED.contains(e.getValue().status)
                    && plan.task(e.getKey()).isEmpty()) {
                out.add("task " + e.getKey() + " is " + e.getValue().status + " in the state, but plan.md has no such task");
            }
        }
        return out;
    }
}
