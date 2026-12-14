package aisdlc.report;

import aisdlc.core.FeatureState;
import aisdlc.plan.PlanDoc;
import aisdlc.report.ReportData.BranchInfo;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The knowledge part of the audit report and of the PR description (slice 2, DD-28; design 14.4.4 and 14.4.7): the
 * skills each task's brief carried and where each came from (a rule, the planner, or {@code requires}), the waivers with
 * their reasons, the knowledge gaps, the skills changed between a task's build and its review (T-12), and each source's
 * commit. Read from the state only. Empty for a feature with no knowledge, so its reports are as before.
 */
final class KnowledgeReport {

    private KnowledgeReport() {
    }

    /** The tasks this branch covers: every live task of the plan for the plan branch, the phase's tasks otherwise. */
    private static List<String> taskIds(ReportData d, BranchInfo info) {
        List<String> out = new ArrayList<>();
        if (d.plan == null) {
            return out;
        }
        List<PlanDoc.Task> tasks = info.isPlan() ? d.plan.tasks() : d.tasksOf(info);
        for (PlanDoc.Task t : tasks) {
            if (!t.isSuperseded() && !out.contains(t.id())) {
                out.add(t.id());
            }
        }
        return out;
    }

    private static String from(FeatureState.BriefSkill b, FeatureState.TaskKnowledge tk) {
        if ("rule".equals(b.origin)) {
            for (FeatureState.Match m : tk.rules) {
                if (b.id.equals(m.id)) {
                    return "rule: " + m.where;
                }
            }
            return "rule";
        }
        return "planner".equals(b.origin) ? "planner (Uses)" : "requires";
    }

    private static String commit(String c) {
        return c == null || c.isBlank() ? "no commit" : c;
    }

    /** {@code ## 11. Knowledge} of the audit report; empty without knowledge. */
    static String audit(ReportData d, BranchInfo info, int number) {
        FeatureState.Knowledge k = d.state.knowledge;
        if (k == null) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        List<String> tasks = taskIds(d, info);
        List<List<String>> rows = new ArrayList<>();
        Map<String, String> buildCommits = new LinkedHashMap<>();
        for (String t : tasks) {
            FeatureState.TaskKnowledge tk = k.tasks.get(t);
            if (tk == null) {
                continue;
            }
            for (FeatureState.BriefSkill b : tk.brief) {
                rows.add(Md.row(t, b.id, b.source, from(b, tk), commit(tk.commits.get(b.source))));
            }
            tk.commits.forEach(buildCommits::putIfAbsent);
        }
        parts.add((info.isPlan() ? "The skills each task's brief will carry, and where each comes from (a rule, the "
                + "planner, or requires):" : "The skills each task's brief carried, and where each came from (a rule, the "
                + "planner, or requires):") + "\n\n" + Md.table(List.of("Task", "Skill", "Source", "From", "Commit"), rows));
        List<List<String>> applied = new ArrayList<>();
        for (FeatureState.Applied a : k.applied) {
            applied.add(Md.row(a.id, a.source, a.matchedBy, a.where, a.drift == null ? null
                    : a.drift.artifact + " at " + a.drift.version + " (skill for major " + a.drift.major + ")",
                    k.newSinceClarifications.contains(a.id) ? "yes" : "no"));
        }
        parts.add(Md.part("Feature matches", Md.table(List.of("Skill", "Source", "Matched by", "Where", "Version drift",
                "After the clarifications"), applied)));
        List<List<String>> waivers = new ArrayList<>();
        for (FeatureState.Waiver w : k.waivers) {
            if (info.isPlan() || w.task == null || tasks.contains(w.task)) {
                waivers.add(Md.row(w.id, w.task == null ? "the feature" : w.task, w.rule == null ? "the whole skill" : w.rule,
                        w.reason, w.at));
            }
        }
        parts.add(Md.part("Waivers", Md.table(List.of("Skill", "Task", "Rule", "Reason", "At"), waivers)));
        List<List<String>> gaps = new ArrayList<>();
        for (FeatureState.Gap g : k.gaps) {
            if (info.isPlan() || tasks.contains(g.task)) {
                gaps.add(Md.row(g.task, g.id, g.source, g.where, g.at));
            }
        }
        parts.add(Md.part("Knowledge gaps", Md.table(List.of("Task", "Skill", "Source", "Where", "At"), gaps)));
        Map<String, String> reviewCommits = new LinkedHashMap<>();
        if (!info.isPlan()) {
            FeatureState.ReviewKnowledge rk = k.reviews.get(info.phaseId());
            if (rk != null) {
                reviewCommits.putAll(rk.commits);
                String changed = rk.changed.isEmpty() ? "No skill changed between the build and the review."
                        : "Changed since the build (the review checked the new text): " + String.join(", ", rk.changed) + ".";
                parts.add(Md.part("Review", "Review round " + rk.round + " carried " + rk.skills.size() + " skill(s). "
                        + changed));
            }
        }
        Set<String> sources = new LinkedHashSet<>(buildCommits.keySet());
        sources.addAll(reviewCommits.keySet());
        List<List<String>> commits = new ArrayList<>();
        for (String s : sources) {
            commits.add(Md.row(s, buildCommits.containsKey(s) ? commit(buildCommits.get(s)) : null,
                    reviewCommits.containsKey(s) ? commit(reviewCommits.get(s)) : null));
        }
        parts.add(Md.part("Source commits", Md.table(List.of("Source", info.isPlan() ? "At the plan" : "At the build",
                "At the review"), commits)));
        return "## " + number + ". Knowledge\n\n" + Md.join(parts);
    }

    /** {@code ## Knowledge} of the PR description; empty without knowledge. */
    static String pr(ReportData d, BranchInfo info) {
        FeatureState.Knowledge k = d.state.knowledge;
        if (k == null) {
            return "";
        }
        List<String> tasks = taskIds(d, info);
        List<String> used = new ArrayList<>();
        Map<String, String> commits = new LinkedHashMap<>();
        for (String t : tasks) {
            FeatureState.TaskKnowledge tk = k.tasks.get(t);
            if (tk == null || tk.brief.isEmpty()) {
                continue;
            }
            List<String> skills = new ArrayList<>();
            for (FeatureState.BriefSkill b : tk.brief) {
                skills.add(b.id + " (" + b.source + ", " + ("planner".equals(b.origin) ? "planner" : b.origin) + ")");
            }
            used.add(t + ": " + String.join(", ", skills));
            tk.commits.forEach(commits::putIfAbsent);
        }
        if (!info.isPlan()) {
            FeatureState.ReviewKnowledge rk = k.reviews.get(info.phaseId());
            if (rk != null) {
                rk.commits.forEach(commits::putIfAbsent);
            }
        }
        List<String> waivers = new ArrayList<>();
        for (FeatureState.Waiver w : k.waivers) {
            if (info.isPlan() || w.task == null || tasks.contains(w.task)) {
                waivers.add(w.id + (w.rule == null ? "" : " " + w.rule) + (w.task == null ? " for the feature" : " for "
                        + w.task) + ": " + w.reason);
            }
        }
        List<String> gaps = new ArrayList<>();
        for (FeatureState.Gap g : k.gaps) {
            if (info.isPlan() || tasks.contains(g.task)) {
                gaps.add(g.task + ": " + g.id + " (" + g.source + "), " + g.where);
            }
        }
        List<String> sources = new ArrayList<>();
        commits.forEach((s, c) -> sources.add(s + " at " + commit(c)));
        List<String> parts = new ArrayList<>();
        parts.add("Skills used per task (and where each came from):\n\n" + Md.bullets(used));
        parts.add("Waivers:\n\n" + Md.bullets(waivers));
        parts.add("Knowledge gaps:\n\n" + Md.bullets(gaps));
        parts.add("Knowledge sources:\n\n" + Md.bullets(sources));
        if (!k.newSinceClarifications.isEmpty()) {
            parts.add("New knowledge since the clarifications: " + String.join(", ", k.newSinceClarifications) + ".");
        }
        return "## Knowledge\n\n" + Md.join(parts);
    }
}
