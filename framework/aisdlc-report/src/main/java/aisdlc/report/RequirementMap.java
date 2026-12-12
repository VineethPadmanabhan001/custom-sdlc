package aisdlc.report;

import aisdlc.plan.PlanDoc;
import aisdlc.questions.ClarificationsDoc;
import aisdlc.report.ReportData.BranchInfo;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The requirement-to-test map for QA (section 6.6, item 8): each requirement, the tasks that build it, their tests, and the
 * status of each test in the branch's last green precheck.
 */
final class RequirementMap {

    private RequirementMap() {
    }

    static String render(ReportData d, BranchInfo info) {
        if (d.plan == null) {
            return "There is no plan.md, so there is no map.";
        }
        Map<String, String> requirements = requirements(d);
        if (requirements.isEmpty()) {
            return Md.NONE;
        }
        JsonNode precheck = info.isPlan() ? null : d.lastGreenPrecheck(info.branch());
        Results results = precheck == null ? null : Results.of(precheck);
        List<List<String>> rows = new ArrayList<>();
        for (Map.Entry<String, String> req : requirements.entrySet()) {
            String id = req.getKey();
            List<PlanDoc.Task> tasks = new ArrayList<>();
            for (PlanDoc.Task t : d.plan.tasks()) {
                if (t.requirements().contains(id) && !t.isSuperseded()) {
                    tasks.add(t);
                }
            }
            String text = req.getValue();
            String label = text == null || text.isBlank() ? id : id + ": " + text;
            if (tasks.isEmpty()) {
                rows.add(Md.row(label, null, null, notPlanned(d, id)));
                continue;
            }
            List<String> taskIds = tasks.stream().map(PlanDoc.Task::id).toList();
            Set<String> tests = new LinkedHashSet<>();
            for (PlanDoc.Task t : tasks) {
                for (String test : t.tests()) {
                    if (!test.equalsIgnoreCase("none")) {
                        tests.add(test);
                    }
                }
            }
            if (tests.isEmpty()) {
                rows.add(Md.row(label, String.join(", ", taskIds), null, "no test named"));
                continue;
            }
            for (String test : tests) {
                rows.add(Md.row(label, String.join(", ", taskIds), test, status(info, results, test)));
            }
        }
        String note = precheck == null
                ? (info.isPlan() ? "No build has run on the plan branch, so no test has a status yet.\n\n"
                        : "No green precheck is recorded for this branch yet, so no test has a status.\n\n")
                : "Test status is from the last green precheck of this branch (" + ReportData.text(precheck, "id") + ").\n\n";
        return note + Md.table(List.of("Requirement", "Tasks", "Test", "Status"), rows);
    }

    private static String notPlanned(ReportData d, String id) {
        for (PlanDoc.DeferredRow r : d.plan.deferred()) {
            if (r.item().equals(id)) {
                return r.status() + (r.reason().isBlank() ? "" : ": " + r.reason());
            }
        }
        return "no task builds it";
    }

    private static String status(BranchInfo info, Results results, String test) {
        if (results == null) {
            return info.isPlan() ? "not built yet" : "no green precheck";
        }
        int passed = results.count(results.passed, test);
        int failed = results.count(results.failed, test);
        int skipped = results.count(results.skipped, test);
        int missing = results.count(results.missing, test);
        if (failed > 0) {
            return "failed (" + failed + ")";
        }
        if (skipped > 0) {
            return "skipped (" + skipped + ")" + (passed > 0 ? ", passed (" + passed + ")" : "");
        }
        if (passed > 0) {
            return "passed (" + passed + ")";
        }
        if (missing > 0) {
            return "missing from the run";
        }
        return "not run";
    }

    /** The requirements of the feature with their text; in quick mode the single QR-01. */
    private static Map<String, String> requirements(ReportData d) {
        Map<String, String> out = new LinkedHashMap<>();
        ClarificationsDoc c = d.clarifications;
        if (c != null) {
            for (ClarificationsDoc.Requirement r : c.requirements()) {
                out.put(r.id(), r.text());
            }
        }
        if (d.state.quick != null) {
            out.putIfAbsent("QR-01", d.state.quick.description);
        }
        for (PlanDoc.Task t : d.plan.tasks()) {
            for (String r : t.requirements()) {
                if (!r.equalsIgnoreCase("none")) {
                    out.putIfAbsent(r, null);
                }
            }
        }
        return out;
    }

    /** The test IDs of a precheck result, in the form {@code pkg.Class#method}. */
    private static final class Results {
        final List<String> passed = new ArrayList<>();
        final List<String> failed = new ArrayList<>();
        final List<String> skipped = new ArrayList<>();
        final List<String> missing = new ArrayList<>();

        static Results of(JsonNode precheck) {
            Results r = new Results();
            JsonNode tests = precheck.path("tests");
            for (JsonNode n : tests.path("passed")) {
                r.passed.add(idOf(n));
            }
            for (JsonNode n : tests.path("failedTests")) {
                r.failed.add(idOf(n));
            }
            for (JsonNode n : tests.path("skippedTests")) {
                r.skipped.add(idOf(n));
            }
            for (JsonNode n : tests.path("missingTests")) {
                r.missing.add(idOf(n));
            }
            return r;
        }

        private static String idOf(JsonNode n) {
            return n.isTextual() ? n.asText() : n.path("id").asText("");
        }

        /** How many of the IDs a selector (a class, or {@code Class#method}) names. */
        int count(List<String> ids, String selector) {
            int n = 0;
            for (String id : ids) {
                if (matches(selector, id)) {
                    n++;
                }
            }
            return n;
        }

        static boolean matches(String selector, String id) {
            String sel = selector.strip();
            if (sel.contains("#")) {
                return id.equals(sel) || id.endsWith("." + sel);
            }
            String cls = id.contains("#") ? id.substring(0, id.indexOf('#')) : id;
            return cls.equals(sel) || cls.endsWith("." + sel);
        }
    }

    /** Kept for the test of the matching rule. */
    static boolean matches(String selector, String id) {
        return Results.matches(selector, id);
    }

}
