package aisdlc.plan;

import aisdlc.core.Paths;
import aisdlc.questions.ClarificationsDoc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** {@code aisdlc check plan}, the stage 6 exit check (section 6.1 of the 1b spec). */
public final class PlanCheck {

    /** The failure codes, in the order they are reported. */
    public static final List<String> CODES = List.of("structure", "phase-numbering", "task-key", "task-duplicate", "files",
            "requirement-uncovered", "requirement-unknown", "relies-unknown", "deviation-unhandled", "deviation-no-task",
            "contract-setup-first", "operation-uncovered", "tests-missing", "tests-name", "phase-size", "quick-one-phase",
            "tick-unrecorded");

    /** The work statuses of a task the jar finished, and so ticked (done, by hand, partly by hand). */
    private static final List<String> FINISHED = List.of("done", "by-hand", "partial");

    /** One failure. {@code code} is stable text for tools; {@code item} is the task, phase or ID it is about (may be empty). */
    public record Failure(String code, String item, String message) {
    }

    /**
     * The result; the check passes when there are no failures. {@code warnings} (slice 2, O-109) only warn: they never
     * start a planner retry, never fail a revise run, and need no override.
     */
    public record Result(List<Failure> failures, List<Failure> warnings) {
        public Result(List<Failure> failures) {
            this(failures, List.of());
        }

        public boolean ok() {
            return failures.isEmpty();
        }

        public List<String> warningMessages() {
            List<String> out = new ArrayList<>();
            for (Failure f : warnings) {
                out.add(f.message());
            }
            return out;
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

    private static final Pattern RELIES = Pattern.compile("^[CDAX]-\\d+$");
    /** A test class (simple or qualified, nested with {@code $}) with an optional {@code #method} or {@code #method()}. */
    private static final Pattern TEST_NAME = Pattern.compile(
            "^[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)*(#[A-Za-z_$][A-Za-z0-9_$]*(\\(\\))?)?$");
    private static final String QUICK_REQUIREMENT = "QR-01";

    private PlanCheck() {
    }

    /** Reads the feature's files and checks its {@code plan.md}. */
    public static Result check(Path repoRoot, String feature) {
        Paths paths = new Paths(repoRoot);
        Path file = paths.planMd(feature);
        if (!Files.isRegularFile(file)) {
            return new Result(List.of(new Failure("structure", "plan.md", "plan.md does not exist in the feature folder")));
        }
        PlanDoc plan = PlanDoc.read(file);
        Result r = check(plan, PlanInputs.gather(repoRoot, feature));
        List<Failure> ticks = unrecordedTicks(plan, repoRoot, feature);
        if (ticks.isEmpty()) {
            return r;
        }
        List<Failure> all = new ArrayList<>(r.failures());
        all.addAll(ticks);
        return new Result(all);
    }

    /**
     * Ticks the jar did not make (A5, DD-5): a ticked task whose {@code work.<id>.status} in the state is not done, by
     * hand or partial. Only the jar ticks a task, when it commits it.
     */
    static List<Failure> unrecordedTicks(PlanDoc plan, Path repoRoot, String feature) {
        aisdlc.core.StateStore store = new aisdlc.core.StateStore(repoRoot);
        aisdlc.core.FeatureState state = store.exists(feature) ? store.read(feature) : null;
        List<Failure> out = new ArrayList<>();
        for (PlanDoc.Task t : plan.tasks()) {
            if (!t.ticked()) {
                continue;
            }
            aisdlc.core.FeatureState.Work w = state == null ? null : state.work.get(t.id());
            if (w == null || !FINISHED.contains(w.status)) {
                out.add(new Failure("tick-unrecorded", t.id(), "task " + t.id() + " is ticked, but the state records no "
                        + "done, by-hand or partial work for it (" + (w == null ? "no record" : "its status is " + w.status)
                        + "); only the jar ticks a task, when it commits it. Remove the tick"));
            }
        }
        return out;
    }

    public static Result check(String planText, PlanInputs in) {
        return check(PlanDoc.parse(planText), in);
    }

    public static Result check(PlanDoc plan, PlanInputs in) {
        return check(plan, in, null);
    }

    /**
     * As {@link #check(PlanDoc, PlanInputs)}, with the names of the feature's linked features (slice 2, DD-30): a
     * {@code Needs} entry that names none of them warns ({@code needs-unknown}). {@code linked} null: the linked features
     * are not known, so only the form of each entry is checked ({@code needs-form}).
     */
    public static Result check(PlanDoc plan, PlanInputs in, Set<String> linked) {
        List<Failure> out = new ArrayList<>();
        structure(plan, in, out);
        numbering(plan, out);
        keys(plan, out);
        duplicates(plan, out);
        files(plan, out);
        List<PlanDoc.Task> live = plan.tasks().stream().filter(t -> !t.isSuperseded()).toList();
        requirements(plan, in, live, out);
        relies(plan, in, out);
        deviations(plan, in, live, out);
        contractSetupFirst(plan, in, out);
        operations(in, live, out);
        testsMissing(live, out);
        testsName(live, out);
        phaseSize(plan, in, out);
        if (in.quick() && plan.phases().size() > 1) {
            out.add(new Failure("quick-one-phase", "", "quick mode allows one phase; the plan has " + plan.phases().size()));
        }
        List<Failure> warnings = new ArrayList<>(in.knowledge() == null ? List.of() : knowledge(plan, in, live));
        warnings.addAll(needs(live, linked));
        return new Result(out, warnings);
    }

    /**
     * Reads the feature's files and checks its {@code plan.md}, with the knowledge warnings (slice 2, DD-28; O-109).
     * {@code knowledge} null: as {@link #check(Path, String)}.
     */
    public static Result check(Path repoRoot, String feature, PlanKnowledge knowledge) {
        return check(repoRoot, feature, knowledge, null);
    }

    /**
     * As {@link #check(Path, String, PlanKnowledge)}, with the names of the feature's linked features (slice 2, DD-30;
     * null when they are not known): a {@code Needs} entry that names none of them warns.
     */
    public static Result check(Path repoRoot, String feature, PlanKnowledge knowledge, Set<String> linked) {
        Paths paths = new Paths(repoRoot);
        Path file = paths.planMd(feature);
        if (!Files.isRegularFile(file)) {
            return check(repoRoot, feature);
        }
        PlanDoc plan = PlanDoc.read(file);
        Result r = check(plan, PlanInputs.gather(repoRoot, feature).withKnowledge(knowledge), linked);
        List<Failure> ticks = unrecordedTicks(plan, repoRoot, feature);
        if (ticks.isEmpty()) {
            return r;
        }
        List<Failure> all = new ArrayList<>(r.failures());
        all.addAll(ticks);
        return new Result(all, r.warnings());
    }

    // ---- knowledge (slice 2, DD-28): warnings only ----

    /** The warning codes, in the order they are reported. */
    public static final List<String> WARNING_CODES = List.of("uses-missing-match", "uses-unknown", "applied-unused");

    private static List<Failure> knowledge(PlanDoc plan, PlanInputs in, List<PlanDoc.Task> live) {
        PlanKnowledge k = in.knowledge();
        List<Failure> out = new ArrayList<>();
        Set<String> used = new LinkedHashSet<>();
        for (PlanDoc.Task t : live) {
            List<String> rules = k.rules().apply(t);
            Set<String> uses = new LinkedHashSet<>();
            for (String id : t.uses()) {
                String r = k.resolve().apply(id);
                uses.add(r);
                if (!k.known().contains(id) && !k.known().contains(r)) {
                    out.add(new Failure("uses-unknown", t.id(), "task " + t.id() + " uses " + id
                            + ", which is not in the knowledge catalogue (aisdlc knowledge find <words> finds an ID)"));
                }
            }
            for (String rule : rules) {
                if (!uses.contains(rule) && !k.waived().test(rule, t.id()) && !k.waived().test(rule, null)) {
                    out.add(new Failure("uses-missing-match", t.id(), "task " + t.id() + " matches " + rule
                            + " by a rule, but its Uses does not name it (the jar adds it to the brief anyway)"));
                }
            }
            Set<String> mine = new LinkedHashSet<>(uses);
            mine.addAll(rules);
            for (String id : k.chain().apply(mine)) {
                if (!k.waived().test(id, t.id())) {
                    used.add(id);
                }
            }
        }
        List<String> applied = in.clarifications() != null && in.clarifications().sections().contains(ClarificationsDoc.KNOWLEDGE)
                ? in.clarifications().knowledgeApplied() : k.applied();
        Set<String> reported = new HashSet<>();
        for (String id : applied) {
            String r = k.resolve().apply(id);
            if (!used.contains(r) && !used.contains(id) && !k.waived().test(id, null) && !k.waived().test(r, null)
                    && !k.chained().contains(id) && !k.chained().contains(r) && reported.add(r)) {
                out.add(new Failure("applied-unused", id, "skill " + id + " is in '## Knowledge applied', but no task uses "
                        + "it and nobody waived it (name it in a task's Uses, or the developer waives it)"));
            }
        }
        return out;
    }

    // ---- linked features (slice 2, DD-30): warnings only ----

    /** The warning codes of the {@code Needs} key, in the order they are reported. */
    public static final List<String> NEEDS_WARNING_CODES = List.of("needs-form", "needs-unknown");

    /**
     * {@code needs-form}: an entry that is not {@code <linked feature>#P<n>} or {@code <linked feature>#released};
     * {@code needs-unknown}: an entry whose feature is not among {@code linked} (only when {@code linked} is known).
     */
    static List<Failure> needs(List<PlanDoc.Task> live, Set<String> linked) {
        List<Failure> out = new ArrayList<>();
        for (PlanDoc.Task t : live) {
            for (PlanDoc.Need n : t.needs()) {
                if (!n.valid()) {
                    out.add(new Failure("needs-form", t.id(), "task " + t.id() + " has the Needs entry '" + n.text()
                            + "', which is not <linked feature>#P<n> or <linked feature>#released"));
                } else if (linked != null && !linked.contains(n.feature())) {
                    out.add(new Failure("needs-unknown", t.id(), "task " + t.id() + " needs " + n.key() + ", but this "
                            + "feature has no known linked feature " + n.feature() + " (start it in its own repo with "
                            + "aisdlc start " + n.feature() + " --linked-to <this repo>#<this feature>, or the developer "
                            + "confirms the need with aisdlc needs done " + t.id() + ")"));
                }
            }
        }
        return out;
    }

    // ---- structure ----

    private static void structure(PlanDoc plan, PlanInputs in, List<Failure> out) {
        if (plan.title() == null) {
            out.add(new Failure("structure", "title", "the title line '# Plan: <feature>' is missing"));
        } else if (plan.title().isBlank() || plan.title().contains("<feature>")) {
            out.add(new Failure("structure", "title", "the title '# Plan:' has no feature name"));
        }
        for (String s : PlanDoc.SECTIONS) {
            if (!plan.hasSection(s)) {
                out.add(new Failure("structure", s, "the section '## " + s + "' is missing"));
            }
        }
        if (plan.hasSection("Approach") && !plan.hasChosen()) {
            out.add(new Failure("structure", "Approach", "'## Approach' has no 'Chosen:' line"));
        }
        for (String s : List.of("Approach", "Deviations", "Risks", "Deferred and waived")) {
            if (plan.sectionLines(s).stream().anyMatch(l -> l.contains("EXAMPLE, replace"))) {
                out.add(new Failure("structure", s, "'## " + s + "' still has the template's example; replace it"));
            }
        }
        if (plan.hasSection("Phases") && plan.phases().isEmpty()) {
            out.add(new Failure("structure", "Phases", "'## Phases' has no phase ('### P1: <title>')"));
        }
        for (PlanDoc.Phase p : plan.phases()) {
            if (p.title().toUpperCase(Locale.ROOT).startsWith("EXAMPLE")) {
                out.add(new Failure("structure", p.id(), "phase " + p.id() + " is still the template's example; replace it"));
            }
            if (p.tasks().isEmpty()) {
                out.add(new Failure("structure", p.id(), "phase " + p.id() + " has no task"));
            }
        }
        for (PlanDoc.Task t : plan.tasks()) {
            if (t.title().toUpperCase(Locale.ROOT).startsWith("EXAMPLE")) {
                out.add(new Failure("structure", t.id(), "task " + t.id() + " is still the template's example; replace it"));
            }
        }
        if (in.clarifications() == null && !in.quick()) {
            out.add(new Failure("structure", "clarifications.md", "clarifications.md does not exist; the plan cannot be checked against it"));
        }
    }

    private static void numbering(PlanDoc plan, List<Failure> out) {
        int expected = 1;
        for (PlanDoc.Phase p : plan.phases()) {
            if (p.number() != expected) {
                out.add(new Failure("phase-numbering", p.id(), "phases must be numbered 1, 2, 3 in order; found " + p.id()
                        + " where P" + expected + " belongs"));
            }
            expected = p.number() + 1;
        }
        for (String h : plan.badPhaseHeadings()) {
            out.add(new Failure("phase-numbering", h, "'### " + h + "' under '## Phases' is not a phase heading ('### P<n>: <title>')"));
        }
        for (String line : plan.strayTaskLines()) {
            out.add(new Failure("phase-numbering", line, "a task line sits outside any phase: " + line));
        }
        for (PlanDoc.Task t : plan.tasks()) {
            if (t.idPhase() < 0) {
                out.add(new Failure("phase-numbering", t.id(), "task ID '" + t.id() + "' is not of the form P<n>-T<m>"));
            } else if (t.idPhase() != t.phase()) {
                out.add(new Failure("phase-numbering", t.id(), "task " + t.id() + " sits in phase P" + t.phase()
                        + " but its ID names P" + t.idPhase()));
            }
        }
    }

    private static void keys(PlanDoc plan, List<Failure> out) {
        for (PlanDoc.Task t : plan.tasks()) {
            for (String k : List.of("Files", "Requirements", "Relies on", "Tests")) {
                if (!t.hasKey(k) || t.key(k).isBlank()) {
                    out.add(new Failure("task-key", t.id(), "task " + t.id() + " has no '" + k + "' line"
                            + ("Files".equals(k) ? "" : " (write 'none' if there is nothing)")));
                }
            }
            if (t.hasKey("Kind") && !PlanDoc.KINDS.contains(t.kind())) {
                out.add(new Failure("task-key", t.id(), "task " + t.id() + " has Kind '" + t.key("Kind")
                        + "'; it must be code, contract-setup or scaffold"));
            }
        }
    }

    private static void duplicates(PlanDoc plan, List<Failure> out) {
        Set<String> seen = new HashSet<>();
        Set<String> reported = new HashSet<>();
        for (PlanDoc.Task t : plan.tasks()) {
            if (!seen.add(t.id()) && reported.add(t.id())) {
                out.add(new Failure("task-duplicate", t.id(), "task ID " + t.id() + " is used more than once"));
            }
        }
    }

    private static void files(PlanDoc plan, List<Failure> out) {
        for (PlanDoc.Task t : plan.tasks()) {
            if (!t.hasKey("Files")) {
                continue;
            }
            List<String> files = t.files();
            if (files.isEmpty()) {
                out.add(new Failure("files", t.id(), "task " + t.id() + " has an empty Files line"));
            }
            for (String f : files) {
                String problem = filesProblem(f);
                if (problem != null) {
                    out.add(new Failure("files", t.id(), "task " + t.id() + ": Files entry '" + f + "' " + problem));
                }
            }
        }
    }

    /** Null when the path or glob is fine. */
    static String filesProblem(String f) {
        if (f.contains("\\")) {
            return "uses a backslash; write forward slashes";
        }
        if (f.startsWith("/") || f.matches("^[A-Za-z]:.*") || f.startsWith("~")) {
            return "is absolute; use a path relative to the repo root";
        }
        for (String seg : f.split("/")) {
            if (seg.equals("..")) {
                return "has '..'";
            }
        }
        String n = f;
        while (n.startsWith("./")) {
            n = n.substring(2);
        }
        if (n.equals("docs/aisdlc") || n.startsWith("docs/aisdlc/") || n.equals(".aisdlc") || n.startsWith(".aisdlc/")) {
            return "is under docs/aisdlc/ or .aisdlc/, which a task never edits";
        }
        return null;
    }

    // ---- coverage ----

    private static Set<String> deferredIds(PlanDoc plan) {
        Set<String> out = new HashSet<>();
        for (PlanDoc.DeferredRow r : plan.deferred()) {
            if (r.isDeferredOrWaived()) {
                out.add(r.item());
            }
        }
        return out;
    }

    private static void requirements(PlanDoc plan, PlanInputs in, List<PlanDoc.Task> live, List<Failure> out) {
        Set<String> known = new LinkedHashSet<>();
        Set<String> elsewhere = new HashSet<>();
        if (in.clarifications() != null) {
            for (ClarificationsDoc.Requirement r : in.clarifications().requirements()) {
                known.add(r.id());
            }
            // slice 2 (DD-27): technical requirements are covered as FRs are; one with a Repo belongs to a linked
            // feature in that repo (DD-30) and is not this plan's to cover
            for (ClarificationsDoc.Item tr : in.clarifications().technical()) {
                if (tr.key("Repo").isBlank() || tr.key("Repo").equalsIgnoreCase("none")) {
                    known.add(tr.id());
                } else {
                    elsewhere.add(tr.id());
                }
            }
        }
        if (in.quick()) {
            known.add(QUICK_REQUIREMENT);
        }
        Set<String> named = new HashSet<>();
        Set<String> reported = new HashSet<>();
        for (PlanDoc.Task t : plan.tasks()) {
            for (String r : t.requirements()) {
                if (!known.contains(r) && !elsewhere.contains(r)) {
                    if (reported.add(t.id() + "/" + r)) {
                        out.add(new Failure("requirement-unknown", t.id(), "task " + t.id() + " names requirement " + r
                                + ", which clarifications.md does not have"));
                    }
                }
            }
        }
        for (PlanDoc.Task t : live) {
            named.addAll(t.requirements());
        }
        Set<String> deferred = deferredIds(plan);
        for (String r : known) {
            if (!named.contains(r) && !deferred.contains(r)) {
                out.add(new Failure("requirement-uncovered", r, "requirement " + r
                        + " is named by no task and is not in '## Deferred and waived'"));
            }
        }
    }

    private static void relies(PlanDoc plan, PlanInputs in, List<Failure> out) {
        Set<String> items = new HashSet<>();
        if (in.clarifications() != null) {
            for (ClarificationsDoc.Item i : in.clarifications().items()) {
                items.add(i.id());
            }
        }
        Set<String> reported = new HashSet<>();
        for (PlanDoc.Task t : plan.tasks()) {
            for (String r : t.reliesOn()) {
                if (!(RELIES.matcher(r).matches() && items.contains(r)) && reported.add(t.id() + "/" + r)) {
                    out.add(new Failure("relies-unknown", t.id(), "task " + t.id() + " relies on " + r
                            + ", which clarifications.md does not have"));
                }
            }
        }
    }

    private static void deviations(PlanDoc plan, PlanInputs in, List<PlanDoc.Task> live, List<Failure> out) {
        if (in.clarifications() == null) {
            return;
        }
        Map<String, PlanDoc.DeviationRow> rows = new LinkedHashMap<>();
        for (PlanDoc.DeviationRow r : plan.deviations()) {
            rows.putIfAbsent(r.deviation(), r);
        }
        Set<String> relied = new HashSet<>();
        for (PlanDoc.Task t : live) {
            relied.addAll(t.reliesOn());
        }
        Set<String> deferred = deferredIds(plan);
        for (ClarificationsDoc.Item d : in.clarifications().items()) {
            if (d.kind() != 'D') {
                continue;
            }
            PlanDoc.DeviationRow row = rows.get(d.id());
            if (row == null) {
                out.add(new Failure("deviation-unhandled", d.id(), "deviation " + d.id() + " is missing from '## Deviations'"));
            } else {
                String side = d.key("Side");
                if (!side.isEmpty() && !side.equalsIgnoreCase(row.side())) {
                    out.add(new Failure("deviation-unhandled", d.id(), "deviation " + d.id() + " has Side '" + row.side()
                            + "' in the plan but '" + side + "' in clarifications.md"));
                } else if (row.handling().isBlank()) {
                    out.add(new Failure("deviation-unhandled", d.id(), "deviation " + d.id() + " has no Handling in '## Deviations'"));
                }
            }
            if (!relied.contains(d.id()) && !deferred.contains(d.id())) {
                out.add(new Failure("deviation-no-task", d.id(), "no task relies on deviation " + d.id()
                        + " (put it in a task's 'Relies on', or in '## Deferred and waived')"));
            }
        }
    }

    private static void contractSetupFirst(PlanDoc plan, PlanInputs in, List<Failure> out) {
        if (in.contractName() == null || !in.contractTestsOn() || in.setupPresent()) {
            return;
        }
        boolean ok = plan.task("P1-T1").map(PlanDoc.Task::isContractSetup).orElse(false);
        if (!ok) {
            out.add(new Failure("contract-setup-first", "P1-T1", "the service has no contract-test setup yet, so P1-T1 must be a "
                    + "task with 'Kind: contract-setup'"));
        }
    }

    private static void operations(PlanInputs in, List<PlanDoc.Task> live, List<Failure> out) {
        if (in.operations() == null) {
            return;
        }
        Set<String> names = new HashSet<>();
        for (PlanDoc.Task t : live) {
            for (String o : t.operations()) {
                names.add(ContractOperations.normalize(o));
            }
        }
        for (ContractOperations.Operation op : in.operations()) {
            if (!op.namedBy(names)) {
                out.add(new Failure("operation-uncovered", op.label(), "operation " + op.label()
                        + " is named in the 'Operations' line of no task"));
            }
        }
    }

    private static void testsMissing(List<PlanDoc.Task> live, List<Failure> out) {
        for (PlanDoc.Task t : live) {
            if (t.hasKey("Tests") && !t.key("Tests").isBlank() && t.tests().isEmpty() && "code".equals(t.kind())) {
                out.add(new Failure("tests-missing", t.id(), "task " + t.id() + " has 'Tests: none' but is a code task"));
            }
        }
    }

    /**
     * Each {@code Tests} entry is a test class name or {@code Class#method}, exactly as Surefire will report it: the jar
     * matches the entries against the tests that passed before it ticks a task, so "OmsClientTest (new)" could never match.
     */
    private static void testsName(List<PlanDoc.Task> live, List<Failure> out) {
        for (PlanDoc.Task t : live) {
            for (String entry : t.tests()) {
                if (!TEST_NAME.matcher(entry.trim()).matches()) {
                    out.add(new Failure("tests-name", t.id(), "task " + t.id() + " names the test '" + entry.trim()
                            + "': write a test class name or Class#method only, with nothing else in the entry"));
                }
            }
        }
    }

    private static void phaseSize(PlanDoc plan, PlanInputs in, List<Failure> out) {
        for (PlanDoc.Phase p : plan.phases()) {
            long n = p.tasks().stream().filter(t -> !t.isSuperseded()).count();
            if (n > in.maxTasks()) {
                out.add(new Failure("phase-size", p.id(), "phase " + p.id() + " has " + n + " tasks; the limit is "
                        + in.maxTasks() + " (plan.phase.maxTasks)"));
            }
        }
    }
}
