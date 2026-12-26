package aisdlc.report;

import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.plan.PlanDoc;
import aisdlc.report.ReportData.BranchInfo;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The audit report of one branch, {@code reports/<short>.md} (N-3, D-042, section 6.6): attempts, escalations, overrides,
 * plan revisions, assumptions, deviations, the requirement-to-test map for QA, the review and the rework after the PR opened.
 * It is rendered from {@code templates/audit-report.md} and written by the jar, so it carries no AI trailer.
 */
public final class AuditReport {

    private final ReportEnv env;

    public AuditReport(ReportEnv env) {
        this.env = env;
    }

    /** The Markdown of section 6.6 for one branch of the feature (the plan branch, or a phase branch). */
    public String render(String feature, String branch) {
        ReportData d = new ReportData(env, feature);
        BranchInfo info = d.branch(branch);
        FeatureState.Pr pr = d.prFor(branch);
        Map<String, String> v = new LinkedHashMap<>();
        v.put("feature", feature);
        v.put("shortName", info.shortName());
        v.put("branch", branch);
        v.put("base", info.base());
        v.put("covers", covers(d, info));
        v.put("mode", d.state.mode);
        v.put("contractTests", Sections.contractMode(d));
        v.put("frameworkVersion", env.frameworkVersion());
        v.put("teamKitCommit", d.teamKitCommit());
        v.put("generatedAt", d.generatedAt);
        v.put("tasks", tasks(d, info));
        v.put("attempts", attempts(d, info));
        v.put("overrides", overrides(d));
        v.put("revisions", revisions(d, info));
        v.put("assumptions", Sections.assumptions(d, info));
        v.put("deviations", Sections.deviations(d));
        v.put("requirementMap", RequirementMap.render(d, info));
        v.put("review", review(d, info));
        v.put("rework", Sections.rework(d, info, pr));
        String knowledge = KnowledgeReport.audit(d, info, 11); // slice 2, DD-28: only with knowledge
        v.put("knowledge", knowledge);
        v.put("rebuilt", rebuilt(d, knowledge.isEmpty() ? 11 : 12));
        return Md.tidy(env.templates().render("audit-report.md", v));
    }

    /** Renders the report and writes it to {@code reports/<short>.md}; returns the file. The caller commits it. */
    public Path write(String feature, String branch) {
        String text = render(feature, branch);
        Path file = env.paths().auditReport(feature, aisdlc.core.Paths.shortName(branch));
        TextFiles.write(file, text);
        return file;
    }

    /** The path of the report of a branch: {@code docs/aisdlc/<feature>/reports/<short>.md}. */
    public Path file(String feature, String branch) {
        return env.paths().auditReport(feature, aisdlc.core.Paths.shortName(branch));
    }

    // ---- 1. header ----

    private static String covers(ReportData d, BranchInfo info) {
        if (info.isPlan()) {
            return "the plan (all phases)";
        }
        String title = d.phaseTitle(info);
        return "phase " + info.phaseId() + (title.isEmpty() ? "" : ": " + title);
    }

    // ---- 2. tasks ----

    private static String tasks(ReportData d, BranchInfo info) {
        if (d.plan == null) {
            return "There is no plan.md.";
        }
        List<List<String>> rows = new ArrayList<>();
        if (info.isPlan()) {
            for (PlanDoc.Phase p : d.plan.phases()) {
                List<String> ids = new ArrayList<>();
                p.tasks().forEach(t -> ids.add(t.id()));
                rows.add(Md.row(p.id(), p.title(), p.tasks().size(), Md.list(ids)));
            }
            return "The plan holds these phases; the tasks are built in the phase branches.\n\n"
                    + Md.table(List.of("Phase", "Title", "Tasks", "Task IDs"), rows);
        }
        for (PlanDoc.Task t : d.tasksOf(info)) {
            FeatureState.Work w = d.state.work.get(t.id());
            String finished = finishedBy(t, w);
            String attempts = w == null ? "0" : String.valueOf(w.attempts.size());
            rows.add(Md.row(t.id(), t.title(), finished, attempts, escalated(d, w) ? "yes" : "no",
                    w == null ? null : Md.shortSha(w.commit)));
        }
        return Md.table(List.of("Task", "Title", "Finished by", "Attempts", "Escalated", "Commit"), rows);
    }

    private static String finishedBy(PlanDoc.Task t, FeatureState.Work w) {
        if (t.isSuperseded()) {
            return "superseded by " + String.join(", ", t.supersededBy());
        }
        if (w != null && w.finishedBy != null && !w.finishedBy.isBlank()) {
            return w.finishedBy;
        }
        if (w != null && "by-hand".equals(w.status)) {
            return "developer";
        }
        if (w != null && "partial".equals(w.status)) {
            return "partial";
        }
        if (!t.finishedBy().isEmpty()) {
            return t.finishedBy();
        }
        return t.ticked() ? "(ticked, not recorded)" : "not finished";
    }

    private static boolean escalated(ReportData d, FeatureState.Work w) {
        if (w == null) {
            return false;
        }
        String agent = d.escalationAgent();
        return w.attempts.stream().anyMatch(a -> agent.equals(a.agent)) || agent.equals(w.finishedBy);
    }

    // ---- 3. attempts and escalations ----

    private static String attempts(ReportData d, BranchInfo info) {
        if (info.isPlan()) {
            return planSteps(d);
        }
        List<List<String>> rows = new ArrayList<>();
        List<String> escalations = new ArrayList<>();
        String escalation = d.escalationAgent();
        for (Map.Entry<String, FeatureState.Work> e : d.workOf(info.phaseId())) {
            FeatureState.Work w = e.getValue();
            boolean moved = false;
            for (FeatureState.Attempt a : w.attempts) {
                String model = a.reportedModel == null ? a.model : a.reportedModel + " (reported; configured " + a.model + ")";
                rows.add(Md.row(e.getKey(), w.kind, a.n, a.agent, model, a.result, a.counted ? "yes" : "no",
                        a.precheck, a.summary));
                if (!moved && escalation.equals(a.agent) && a.n > 1) {
                    escalations.add(e.getKey() + " moved to " + a.agent + " at attempt " + a.n);
                    moved = true;
                }
            }
        }
        String table = Md.table(List.of("Work", "Kind", "Attempt", "Agent", "Model", "Result", "Counted", "Precheck",
                "Summary"), rows);
        return table + "\n\n**Escalations:** " + (escalations.isEmpty() ? "none." : String.join("; ", escalations) + ".");
    }

    /** The agent steps of the planning stages, from the history: the plan branch has no attempts of its own. */
    private static String planSteps(ReportData d) {
        Map<String, FeatureState.HistoryEntry> issued = new LinkedHashMap<>();
        Map<String, String> reported = new LinkedHashMap<>();
        for (FeatureState.HistoryEntry h : d.state.history) {
            Object id = h.detail == null ? null : h.detail.get("id");
            if (id == null) {
                continue;
            }
            if ("step.issued".equals(h.event) && h.detail.get("agent") != null
                    && h.detail.get("stage") instanceof Number n && n.intValue() <= 7) {
                issued.put(String.valueOf(id), h);
            } else if ("step.reported".equals(h.event)) {
                reported.put(String.valueOf(id), h.at);
            }
        }
        List<List<String>> rows = new ArrayList<>();
        for (Map.Entry<String, FeatureState.HistoryEntry> e : issued.entrySet()) {
            Object stage = e.getValue().detail.get("stage");
            rows.add(Md.row(e.getKey(), e.getValue().detail.get("agent"), stage, e.getValue().at,
                    reported.get(e.getKey())));
        }
        String table = Md.table(List.of("Step", "Agent", "Stage", "Issued", "Reported"), rows);
        return table + "\n\nPlanner runs counted for the plan stage: " + d.state.plan.attempts + ".";
    }

    // ---- 4. overrides, skipped stages, accepted skips ----

    private static String overrides(ReportData d) {
        List<List<String>> skipped = new ArrayList<>();
        for (FeatureState.Skip s : d.state.skipped) {
            skipped.add(Md.row(s.phase == null ? String.valueOf(s.stage) : s.stage + " (" + s.phase + ")", s.reason, s.at));
        }
        List<List<String>> overrides = new ArrayList<>();
        for (FeatureState.Override o : d.state.overrides) {
            overrides.add(Md.row(o.stage, o.check, o.reason, o.at));
        }
        List<List<String>> accepted = new ArrayList<>();
        for (FeatureState.AcceptedSkip a : d.state.acceptedSkips) {
            accepted.add(Md.row(a.test, a.reason, a.at, a.step));
        }
        return Md.join(List.of(
                Md.part("Skipped stages", Md.table(List.of("Stage", "Reason", "At"), skipped)),
                Md.part("Overrides", Md.table(List.of("Stage", "Check", "Reason", "At"), overrides)),
                Md.part("Accepted skipped tests", Md.table(List.of("Test", "Reason", "At", "Step"), accepted))));
    }

    // ---- 5. revisions ----

    private static String revisions(ReportData d, BranchInfo info) {
        List<Sections.Rev> all = Sections.revisions(d);
        List<Sections.Rev> mine = new ArrayList<>();
        for (Sections.Rev r : all) {
            if (info.isPlan() || r.touches(info.phaseId() + "-")) {
                mine.add(r);
            }
        }
        return Sections.revisionTable(mine);
    }

    // ---- 9. review ----

    private static String review(ReportData d, BranchInfo info) {
        if (info.isPlan()) {
            return planReview(d);
        }
        JsonNode file = d.reviewFile(info.number());
        FeatureState.PhaseReview pr = info.phase() == null ? null : info.phase().review;
        if (file == null) {
            return "No findings file for " + info.phaseId() + ". Review rounds recorded in the state: "
                    + (pr == null ? 0 : pr.rounds) + ".";
        }
        int rounds = file.path("rounds").size();
        List<List<String>> rows = new ArrayList<>();
        int blocking = 0;
        int nonBlocking = 0;
        for (JsonNode f : file.path("findings")) {
            String sev = ReportData.text(f, "severity");
            if ("blocking".equals(sev)) {
                blocking++;
            } else {
                nonBlocking++;
            }
            rows.add(Md.row(ReportData.text(f, "id"), sev, ReportData.text(f, "round"), ReportData.text(f, "title"),
                    ReportData.text(f, "task"), ReportData.text(f, "status"), resolution(f)));
        }
        String summary = "Rounds: " + rounds + ". Findings: " + (blocking + nonBlocking) + " (" + blocking + " blocking, "
                + nonBlocking + " non-blocking).";
        return summary + "\n\n" + Md.table(List.of("Finding", "Severity", "Round", "Title", "Task", "Status", "Resolution"),
                rows);
    }

    /** The plan review (D-095) in the plan's report: its findings, and what the planner did with them. */
    private static String planReview(ReportData d) {
        JsonNode file = d.planReviewFile();
        if (file == null || file.path("rounds").isEmpty()) {
            return "The plan was not reviewed by an agent (the plan review did not run: `review.plan` is off, or the mode "
                    + "has none). The code review works on the phase branches.";
        }
        List<List<String>> rows = new ArrayList<>();
        int blocking = 0;
        for (JsonNode f : file.path("findings")) {
            String sev = ReportData.text(f, "severity");
            if ("blocking".equals(sev)) {
                blocking++;
            }
            rows.add(Md.row(ReportData.text(f, "id"), sev, ReportData.text(f, "title"), ReportData.text(f, "task")));
        }
        JsonNode planner = file.path("planner");
        String answered = rows.isEmpty() ? "" : planner.isObject()
                ? " The planner answered them once (step " + ReportData.text(planner, "step") + "); plan.md "
                + (planner.path("planChanged").asBoolean() ? "changed" : "did not change")
                + ". Nobody checked the findings again: the approver of this pull request reads the plan against them."
                : " The planner has not answered them.";
        String summary = "The plan review ran once, before this pull request. Findings: " + rows.size() + " (" + blocking
                + " blocking)." + answered + " The code review works on the phase branches.";
        return rows.isEmpty() ? summary : summary + "\n\n" + Md.table(List.of("Finding", "Severity", "Title", "Task"), rows);
    }

    private static String resolution(JsonNode finding) {
        JsonNode history = finding.path("history");
        if (!history.isArray() || history.isEmpty()) {
            return "open".equals(ReportData.text(finding, "status")) ? "not resolved yet" : null;
        }
        JsonNode last = history.get(history.size() - 1);
        StringBuilder sb = new StringBuilder();
        sb.append(ReportData.text(last, "status") == null ? "" : ReportData.text(last, "status"));
        if (ReportData.text(last, "by") != null) {
            sb.append(" by ").append(ReportData.text(last, "by"));
        }
        if (ReportData.text(last, "round") != null) {
            sb.append(" in round ").append(ReportData.text(last, "round"));
        }
        if (ReportData.text(last, "note") != null) {
            sb.append(": ").append(ReportData.text(last, "note"));
        }
        return sb.toString().strip();
    }

    // ---- 11. rebuilt ----

    private static String rebuilt(ReportData d, int number) {
        if (d.state.rebuiltAt == null) {
            return "";
        }
        return "## " + number + ". State rebuilt\n\nThe state was rebuilt: attempt counts and timestamps before "
                + d.state.rebuiltAt + " are lost.";
    }

}
