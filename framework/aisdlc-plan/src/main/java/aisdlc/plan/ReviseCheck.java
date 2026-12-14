package aisdlc.plan;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The checks on a revised {@code plan.md} (DD-20, section 8.9 of the 1b spec): what a planner revise run, or a hand edit
 * the developer accepts, may and may not change. The result also lists which tasks the run added, changed and
 * superseded, for the revision log.
 */
public final class ReviseCheck {

    /**
     * @param revisionId          the run's {@code REV-} ID; every new or changed task must carry it in {@code Revision}
     * @param allowedPhases       phase numbers that may receive new tasks; null means any (a revise run before the build)
     * @param splitTask           the task a {@code plan revise --split} names; it must be marked {@code Superseded by}; may be null
     * @param requireRevisionKey  false for an accepted hand edit, which has no {@code Revision} key (section 8.9)
     * @param requireAddedTask    a late-answer run must add at least one task
     * @param run                 a planner's revise run (A11): an unticked task may go only when it is superseded or
     *                            listed as waived or deferred in {@code ## Deferred and waived}, and a {@code check plan}
     *                            failure the run brought in fails it (one the plan had before stays a warning)
     */
    public record Options(String revisionId, Set<Integer> allowedPhases, String splitTask, boolean requireRevisionKey,
                          boolean requireAddedTask, boolean run) {

        /** Without the run's rules (an accepted hand edit). */
        public Options(String revisionId, Set<Integer> allowedPhases, String splitTask, boolean requireRevisionKey,
                       boolean requireAddedTask) {
            this(revisionId, allowedPhases, splitTask, requireRevisionKey, requireAddedTask, false);
        }

        public static Options forRun(String revisionId) {
            return new Options(revisionId, null, null, true, false, true);
        }
    }

    /** One failure; {@code code} is stable text for tools. */
    public record Failure(String code, String item, String message) {
    }

    /**
     * @param failures    problems that make the run fail (the planner gets a second attempt)
     * @param warnings    what {@code check plan} reports about the revised plan (they do not fail the run)
     * @param added       new task IDs, in file order
     * @param changed     IDs of tasks whose title, box or keys changed, excluding the ones newly superseded
     * @param superseded  IDs of tasks newly marked {@code Superseded by}
     * @param removed     IDs of unticked tasks that are gone (a run may drop one only as waived or deferred, A11; the log
     *                    does not record them)
     */
    public record Result(List<Failure> failures, List<PlanCheck.Failure> warnings, List<String> added, List<String> changed,
                         List<String> superseded, List<String> removed) {

        public boolean ok() {
            return failures.isEmpty();
        }

        public List<String> messages() {
            List<String> out = new ArrayList<>();
            for (Failure f : failures) {
                out.add(f.message());
            }
            return out;
        }

        public List<Failure> withCode(String code) {
            return failures.stream().filter(f -> f.code().equals(code)).toList();
        }
    }

    private static final Pattern REV_ID = Pattern.compile("^REV-\\d+$");

    private ReviseCheck() {
    }

    /** Where follow-up tasks may go: the current phase while building (stage 8), else the next one, which may be new (O-22). */
    public static Set<Integer> allowedPhases(int currentPhase, boolean inBuildStage) {
        return Set.of(inBuildStage ? currentPhase : currentPhase + 1);
    }

    /**
     * @param inputs for the warnings ({@link PlanCheck}); null skips them
     */
    public static Result check(String acceptedText, String revisedText, Options o, PlanInputs inputs) {
        PlanDoc before = PlanDoc.parse(acceptedText);
        PlanDoc after = PlanDoc.parse(revisedText);
        List<Failure> fail = new ArrayList<>();

        Map<String, PlanDoc.Task> old = firstById(before);
        Map<String, PlanDoc.Task> now = firstById(after);

        List<String> added = new ArrayList<>();
        List<String> changed = new ArrayList<>();
        List<String> superseded = new ArrayList<>();
        List<String> removed = new ArrayList<>();

        if (o.revisionId() == null || !REV_ID.matcher(o.revisionId()).matches()) {
            fail.add(new Failure("revision-id", "", "the run's revision ID '" + o.revisionId() + "' is not of the form REV-nnn"));
        }

        // Tasks that were there before.
        for (PlanDoc.Task a : before.tasks()) {
            if (old.get(a.id()) != a) {
                continue;
            }
            PlanDoc.Task b = now.get(a.id());
            if (b == null) {
                if (a.ticked()) {
                    fail.add(new Failure("ticked-changed", a.id(), "ticked task " + a.id() + " was removed"));
                } else {
                    removed.add(a.id());
                }
                continue;
            }
            if (a.ticked() && !b.ticked()) {
                fail.add(new Failure("tick-removed", a.id(), "the tick of " + a.id() + " was removed; only the jar changes ticks"));
            } else if (!a.ticked() && b.ticked()) {
                fail.add(new Failure("tick-added", a.id(), "task " + a.id() + " was ticked; only the jar changes ticks"));
            }
            if (a.sameContent(b)) {
                continue;
            }
            if (a.ticked()) {
                if (a.ticked() == b.ticked()) {
                    fail.add(new Failure("ticked-changed", a.id(), "ticked task " + a.id() + " was edited; ticked tasks stay as they are"));
                }
                continue;
            }
            if (b.isSuperseded() && !a.isSuperseded()) {
                superseded.add(a.id());
            } else {
                changed.add(a.id());
            }
            if (!a.finishedBy().equals(b.finishedBy())) {
                fail.add(new Failure("finished-by", a.id(), "task " + a.id() + ": 'Finished by' is written by the jar only"));
            }
        }

        // New tasks.
        int maxOldPhase = before.phases().stream().mapToInt(PlanDoc.Phase::number).max().orElse(0);
        Set<Integer> oldPhases = new HashSet<>();
        before.phases().forEach(p -> oldPhases.add(p.number()));
        for (PlanDoc.Task b : after.tasks()) {
            if (now.get(b.id()) != b || old.containsKey(b.id())) {
                continue;
            }
            added.add(b.id());
            if (b.ticked()) {
                fail.add(new Failure("tick-added", b.id(), "new task " + b.id() + " is ticked; only the jar changes ticks"));
            }
            if (!b.finishedBy().isEmpty()) {
                fail.add(new Failure("finished-by", b.id(), "task " + b.id() + ": 'Finished by' is written by the jar only"));
            }
            if (o.allowedPhases() != null && !o.allowedPhases().contains(b.phase())) {
                fail.add(new Failure("phase-not-allowed", b.id(), "new task " + b.id() + " is in phase P" + b.phase()
                        + "; this run may add tasks only to " + phaseList(o.allowedPhases())));
            }
            if (!oldPhases.contains(b.phase()) && b.phase() != maxOldPhase + 1) {
                fail.add(new Failure("phase-not-allowed", b.id(), "new task " + b.id() + " is in a new phase P" + b.phase()
                        + "; a new phase must be the next one, P" + (maxOldPhase + 1)));
            }
        }
        if (o.requireAddedTask() && added.isEmpty()) {
            fail.add(new Failure("no-new-task", "", "the run must add at least one task naming " + o.revisionId()));
        }

        // The Revision key.
        if (o.requireRevisionKey()) {
            for (String id : concat(added, changed, superseded)) {
                PlanDoc.Task t = now.get(id);
                if (!Objects.equals(t.revision(), o.revisionId())) {
                    fail.add(new Failure("revision-missing", id, "task " + id + " is "
                            + (added.contains(id) ? "new" : "changed") + " but its 'Revision' line is "
                            + (t.revision().isEmpty() ? "missing" : "'" + t.revision() + "'") + "; it must be 'Revision: "
                            + o.revisionId() + "'"));
                }
            }
        }

        // Splits.
        for (String id : superseded) {
            PlanDoc.Task t = now.get(id);
            for (String target : t.supersededBy()) {
                if (!added.contains(target)) {
                    fail.add(new Failure("split-target", id, "task " + id + " is superseded by " + target
                            + ", which is not a new task of this run"));
                }
            }
        }
        if (o.splitTask() != null && !superseded.contains(o.splitTask())) {
            String why = !now.containsKey(o.splitTask()) ? "is missing from the plan" : "is not marked 'Superseded by'";
            fail.add(new Failure("split-missing", o.splitTask(), "task " + o.splitTask() + " is being split but it " + why));
        }

        // The revision log belongs to the jar.
        if (!Objects.equals(before.sectionText("Revision log"), after.sectionText("Revision log"))) {
            fail.add(new Failure("log-changed", "Revision log", "the revision log was changed; the jar writes it"));
        }

        // A run may not drop an open task (A11): it supersedes it, or lists it as waived or deferred.
        if (o.run()) {
            Set<String> waived = new HashSet<>();
            for (PlanDoc.DeferredRow r : after.deferred()) {
                if (r.isDeferredOrWaived()) {
                    waived.add(r.item());
                }
            }
            for (String id : removed) {
                if (!waived.contains(id)) {
                    fail.add(new Failure("task-removed", id, "open task " + id + " was removed; mark it 'Superseded by' "
                            + "new tasks, or list it as waived or deferred in '## Deferred and waived'"));
                }
            }
        }

        List<PlanCheck.Failure> warnings = inputs == null ? List.of() : PlanCheck.check(after, inputs).failures();
        if (o.run() && inputs != null && !warnings.isEmpty()) {
            // check plan's failures that the run brought in fail it; those the plan had before stay warnings (A11)
            Set<String> had = new HashSet<>();
            for (PlanCheck.Failure f : PlanCheck.check(before, inputs).failures()) {
                had.add(f.code() + "|" + f.item() + "|" + f.message());
            }
            for (PlanCheck.Failure f : warnings) {
                if (!had.contains(f.code() + "|" + f.item() + "|" + f.message())) {
                    fail.add(new Failure("plan-check", f.item(), "check plan: [" + f.code() + "] " + f.message()));
                }
            }
        }
        return new Result(fail, warnings, added, changed, superseded, removed);
    }

    private static Map<String, PlanDoc.Task> firstById(PlanDoc doc) {
        Map<String, PlanDoc.Task> m = new LinkedHashMap<>();
        for (PlanDoc.Task t : doc.tasks()) {
            m.putIfAbsent(t.id(), t);
        }
        return m;
    }

    @SafeVarargs
    private static List<String> concat(List<String>... lists) {
        Set<String> out = new LinkedHashSet<>();
        for (List<String> l : lists) {
            out.addAll(l);
        }
        return new ArrayList<>(out);
    }

    private static String phaseList(Set<Integer> phases) {
        List<String> names = new ArrayList<>();
        phases.stream().sorted().forEach(p -> names.add("P" + p));
        return String.join(", ", names);
    }
}
