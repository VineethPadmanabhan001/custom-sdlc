package aisdlc.report;

import aisdlc.core.FeatureState;
import aisdlc.core.Paths;
import aisdlc.core.TextFiles;
import aisdlc.plan.PlanDoc;
import aisdlc.report.ReportData.BranchInfo;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The title and description of a pull request, ready to paste (section 6.5, DD-18, R-14):
 * {@code .aisdlc/local/pr-<feature>-<short>.md}, first line the title. A squash merge drops commit trailers, so the PR text
 * keeps the AI marker and the list of tasks with the agent that finished each. Rendered from
 * {@code templates/pr-description.md}.
 */
public final class PrDescription {

    /** The title, the description (without the title line) and the whole file text. */
    public record Rendered(String title, String description, String text) {
    }

    private final ReportEnv env;
    private String linked = "";

    public PrDescription(ReportEnv env) {
        this.env = env;
    }

    /**
     * The section a home feature's PR gets from its linked features (slice 2, DD-30): their PRs to merge and release
     * first. The engine finds them; empty (the default) for a feature with none, so the description is as before.
     */
    public PrDescription withLinked(String section) {
        this.linked = section == null ? "" : section;
        return this;
    }

    /** The file text of section 6.5: the title, a blank line, then the description. */
    public String render(String feature, String branch) {
        return parts(feature, branch).text();
    }

    /** The same, split into its parts. */
    public Rendered parts(String feature, String branch) {
        ReportData d = new ReportData(env, feature);
        BranchInfo info = d.branch(branch);
        FeatureState.Pr pr = d.prFor(branch);
        String title = title(d, info);
        Map<String, String> v = new LinkedHashMap<>();
        v.put("title", title);
        v.put("feature", feature);
        v.put("branch", branch);
        v.put("covers", covers(d, info));
        v.put("linked", linked); // slice 2, DD-30: only for a home feature with linked features
        List<String> agents = agentTasks(d, info);
        v.put("aiAssisted", aiAssisted(d, info) ? "yes" : "no");
        v.put("agentTasks", Md.bullets(agents));
        v.put("knowledge", KnowledgeReport.pr(d, info)); // slice 2, DD-28: only with knowledge
        v.put("assumptions", Sections.assumptions(d, info));
        v.put("deviations", Sections.deviations(d));
        v.put("contractTests", contractTests(d, info));
        v.put("changes", changes(d, info));
        v.put("redUntil", redUntil(d));
        v.put("stackRule", stackRule(d, info, pr));
        String text = Md.tidy(env.templates().render("pr-description.md", v));
        int nl = text.indexOf('\n');
        String description = nl < 0 ? "" : text.substring(nl + 1).strip() + "\n";
        return new Rendered(title, description, text);
    }

    /** Renders the file and writes it to {@code .aisdlc/local/pr-<feature>-<short>.md}; returns the file. */
    public Path write(String feature, String branch) {
        String text = render(feature, branch);
        Path file = env.paths().prFile(feature, Paths.shortName(branch));
        TextFiles.write(file, text);
        return file;
    }

    // ---- title and coverage ----

    private static String title(ReportData d, BranchInfo info) {
        if (info.isPlan()) {
            return oneLine("Plan: " + d.feature);
        }
        String t = d.phaseTitle(info);
        String quick = d.state.quick != null && d.state.quick.description != null ? d.state.quick.description : "";
        String what = t.isEmpty() ? quick : t;
        return oneLine(info.phaseId() + (what.isEmpty() ? "" : ": " + what) + " (" + d.feature + ")");
    }

    private static String oneLine(String s) {
        return s.replace("\r", " ").replace("\n", " ").replaceAll("\\s+", " ").strip();
    }

    private static String covers(ReportData d, BranchInfo info) {
        List<String> lines = new ArrayList<>();
        if (d.state.quick != null && d.state.quick.description != null) {
            lines.add("Quick change: " + d.state.quick.description);
        }
        if (d.plan == null) {
            lines.add("There is no plan.md.");
            return Md.bullets(lines);
        }
        if (info.isPlan()) {
            for (PlanDoc.Phase p : d.plan.phases()) {
                lines.add(p.id() + ": " + p.title() + " (" + p.tasks().size() + " tasks: "
                        + String.join(", ", p.tasks().stream().map(PlanDoc.Task::id).toList()) + ")");
            }
        } else {
            for (PlanDoc.Task t : d.tasksOf(info)) {
                lines.add(t.id() + ": " + t.title());
            }
        }
        return Md.bullets(lines);
    }

    // ---- AI marker and tasks ----

    /** True when an agent worked on what the PR holds: attempts on a phase's tasks, or a planning step for the plan PR. */
    private static boolean aiAssisted(ReportData d, BranchInfo info) {
        if (info.isPlan()) {
            return d.state.history.stream().anyMatch(h -> "step.issued".equals(h.event) && h.detail != null
                    && h.detail.get("agent") != null);
        }
        for (Map.Entry<String, FeatureState.Work> e : d.workOf(info.phaseId())) {
            FeatureState.Work w = e.getValue();
            if (!w.attempts.isEmpty() || (w.finishedBy != null && w.finishedBy.startsWith("aisdlc:"))) {
                return true;
            }
        }
        return false;
    }

    private static List<String> agentTasks(ReportData d, BranchInfo info) {
        List<String> lines = new ArrayList<>();
        if (info.isPlan()) {
            Set<String> agents = new LinkedHashSet<>();
            for (FeatureState.HistoryEntry h : d.state.history) {
                if ("step.issued".equals(h.event) && h.detail != null && h.detail.get("agent") != null) {
                    agents.add(String.valueOf(h.detail.get("agent")));
                }
            }
            for (String a : agents) {
                lines.add("Documents written with " + a);
            }
            return lines;
        }
        for (PlanDoc.Task t : d.tasksOf(info)) {
            FeatureState.Work w = d.state.work.get(t.id());
            lines.add(t.id() + ": " + t.title() + ": " + finisher(w, t));
        }
        for (Map.Entry<String, FeatureState.Work> e : d.workOf(info.phaseId())) {
            String kind = e.getValue().kind;
            if (!"task".equals(kind) && !"contract-setup".equals(kind)) {
                lines.add(e.getKey() + " (" + kind + "): " + finisher(e.getValue(), null));
            }
        }
        return lines;
    }

    private static String finisher(FeatureState.Work w, PlanDoc.Task t) {
        if (w == null) {
            return t != null && t.isSuperseded() ? "superseded" : "not finished";
        }
        String who = w.finishedBy != null && !w.finishedBy.isBlank() ? w.finishedBy
                : "by-hand".equals(w.status) ? "developer" : "partial".equals(w.status) ? "partial" : null;
        if (who == null) {
            return "not finished";
        }
        String model = null;
        for (FeatureState.Attempt a : w.attempts) {
            if ("green".equals(a.result) && who.equals(a.agent)) {
                model = a.model;
            }
        }
        if ("partial".equals(who)) {
            return "partial (an agent started it, a person finished it by hand)";
        }
        if ("developer".equals(who)) {
            return "developer, by hand";
        }
        return model == null ? who : who + " (" + model + ")";
    }

    // ---- contract tests ----

    private static String contractTests(ReportData d, BranchInfo info) {
        String mode = Sections.contractMode(d);
        List<String> lines = new ArrayList<>();
        lines.add("Mode: " + mode);
        if (mode.equals("off")) {
            lines.add("Contract tests are off for this feature.");
            return Md.bullets(lines);
        }
        if (info.isPlan()) {
            lines.add("The plan PR holds no code, so no contract test has run.");
            return Md.bullets(lines);
        }
        JsonNode pre = d.lastGreenPrecheck(info.branch());
        if (pre == null) {
            lines.add("No green precheck is recorded for this branch yet.");
            return Md.bullets(lines);
        }
        JsonNode c = pre.path("contract");
        lines.add("Validated calls: " + c.path("calls").asInt(0) + " (precheck " + ReportData.text(pre, "id") + ")");
        lines.add("Operations with no contract test: " + names(c.path("uncoveredOperations")));
        lines.add("Responses with no contract test: " + names(c.path("uncoveredResponses")));
        JsonNode violations = c.path("violations");
        if (mode.equals("report")) {
            if (violations.isArray() && !violations.isEmpty()) {
                lines.add("Violations of the effective contract (report mode): " + violations.size());
                for (JsonNode v : violations) {
                    lines.add("  - " + ReportData.text(v, "operation") + " " + ReportData.text(v, "status") + ": "
                            + ReportData.text(v, "message"));
                }
            } else {
                lines.add("Violations of the effective contract (report mode): none");
            }
        }
        return String.join("\n", lines.stream().map(l -> l.startsWith("  - ") ? l : "- " + l).toList());
    }

    private static String names(JsonNode array) {
        if (!array.isArray() || array.isEmpty()) {
            return "none";
        }
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.asText()));
        return String.join("; ", out);
    }

    // ---- changes since the PR below, red until, stack rule ----

    private static String changes(ReportData d, BranchInfo info) {
        FeatureState.Pr below = d.prBelow(info);
        Instant since = below == null ? null : ReportData.instant(below.preparedAt);
        if (since == null) {
            return Md.NONE;
        }
        List<Sections.Rev> mine = new ArrayList<>();
        for (Sections.Rev r : Sections.revisions(d)) {
            if (Sections.after(r, since)) {
                mine.add(r);
            }
        }
        if (mine.isEmpty()) {
            return Md.NONE;
        }
        return "Since the PR below was prepared (" + below.preparedAt + "):\n\n" + Sections.revisionTable(mine);
    }

    private static String redUntil(ReportData d) {
        FeatureState.ContractRef c = d.state.contract;
        if (c == null || c.redUntil == null || c.redUntil.task == null) {
            return Md.NONE;
        }
        String since = c.redUntil.since == null ? "" : " since " + c.redUntil.since;
        String reason = c.redUntil.reason == null ? "" : " (" + c.redUntil.reason + ")";
        return "Red until " + c.redUntil.task + ": the contract tests are expected to fail until that task is done"
                + since + reason + ".";
    }

    private static String stackRule(ReportData d, BranchInfo info, FeatureState.Pr pr) {
        String target = pr != null && pr.target != null && !pr.target.isBlank() ? pr.target : info.base();
        if (info.isPlan()) {
            return "Target branch: `" + target + "`. This is the plan PR. The phase PRs are stacked on it.";
        }
        return "Target branch: `" + target + "`, the branch below this one in the stack. Never complete this PR into a phase "
                + "branch: wait for the PR below to merge, then run `aisdlc restack --onto <target>` and retarget this PR.";
    }
}
