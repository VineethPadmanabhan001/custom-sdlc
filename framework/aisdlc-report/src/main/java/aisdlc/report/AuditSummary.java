package aisdlc.report;

import aisdlc.core.FeatureState;
import aisdlc.plan.PlanDoc;
import aisdlc.report.ReportData.BranchInfo;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** {@code aisdlc report}: a short audit summary of every branch of the feature. It writes no file. */
public final class AuditSummary {

    private final ReportEnv env;

    public AuditSummary(ReportEnv env) {
        this.env = env;
    }

    /** One branch's line. */
    public record BranchSummary(String branch, String kind, String phase, int tasksDone, int tasksTotal, int attempts,
                                int failedAttempts, int escalations, int reviewRounds, int findingsOpen, int findingsTotal,
                                Integer prNumber, String prState, String reportFile, boolean reportExists) {
    }

    public record Summary(String feature, String mode, int stage, boolean complete, List<BranchSummary> branches) {

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("feature", feature);
            m.put("mode", mode);
            m.put("stage", stage);
            m.put("complete", complete);
            List<Map<String, Object>> list = new ArrayList<>();
            for (BranchSummary b : branches) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("branch", b.branch());
                o.put("kind", b.kind());
                o.put("phase", b.phase());
                o.put("tasksDone", b.tasksDone());
                o.put("tasksTotal", b.tasksTotal());
                o.put("attempts", b.attempts());
                o.put("failedAttempts", b.failedAttempts());
                o.put("escalations", b.escalations());
                o.put("reviewRounds", b.reviewRounds());
                o.put("findingsOpen", b.findingsOpen());
                o.put("findingsTotal", b.findingsTotal());
                o.put("prNumber", b.prNumber());
                o.put("prState", b.prState());
                o.put("report", b.reportFile());
                o.put("reportExists", b.reportExists());
                list.add(o);
            }
            m.put("branches", list);
            return m;
        }
    }

    public Summary summarize(String feature) {
        ReportData d = new ReportData(env, feature);
        List<BranchSummary> out = new ArrayList<>();
        for (String branch : d.branchNames()) {
            out.add(one(d, branch));
        }
        boolean complete = d.state.completedAt != null;
        return new Summary(feature, d.state.mode, d.state.stage, complete, out);
    }

    private BranchSummary one(ReportData d, String branch) {
        BranchInfo info = d.branch(branch);
        FeatureState.Pr pr = d.prFor(branch);
        int done = 0;
        int total = 0;
        int attempts = 0;
        int failed = 0;
        int escalations = 0;
        int rounds = 0;
        int open = 0;
        int findings = 0;
        if (!info.isPlan()) {
            if (d.plan != null) {
                for (PlanDoc.Task t : d.tasksOf(info)) {
                    if (t.isSuperseded()) {
                        continue;
                    }
                    total++;
                    FeatureState.Work w = d.state.work.get(t.id());
                    if (t.ticked() || (w != null && List.of("done", "by-hand", "partial").contains(w.status))) {
                        done++;
                    }
                }
            }
            String escalation = d.escalationAgent();
            for (Map.Entry<String, FeatureState.Work> e : d.workOf(info.phaseId())) {
                FeatureState.Work w = e.getValue();
                attempts += w.attempts.size();
                for (FeatureState.Attempt a : w.attempts) {
                    if (a.counted && !"green".equals(a.result)) {
                        failed++;
                    }
                }
                if (w.attempts.stream().anyMatch(a -> escalation.equals(a.agent))) {
                    escalations++;
                }
            }
            rounds = info.phase() == null || info.phase().review == null ? 0 : info.phase().review.rounds;
            JsonNode review = d.reviewFile(info.number());
            if (review != null) {
                for (JsonNode f : review.path("findings")) {
                    findings++;
                    if ("open".equals(ReportData.text(f, "status"))) {
                        open++;
                    }
                }
            }
        }
        String file = d.paths.rel(d.paths.auditReport(d.feature, info.shortName()));
        boolean exists = Files.isRegularFile(d.paths.auditReport(d.feature, info.shortName()));
        return new BranchSummary(branch, info.isPlan() ? "plan" : "phase", info.phaseId(), done, total, attempts, failed,
                escalations, rounds, open, findings, pr == null ? null : pr.number, prState(pr), file, exists);
    }

    private static String prState(FeatureState.Pr pr) {
        if (pr == null) {
            return "none";
        }
        if ("abandoned".equals(pr.outcome)) {
            return "abandoned";
        }
        if (pr.merged != null) {
            return "merged";
        }
        return pr.number == null ? "prepared" : "open";
    }

    public String toText(Summary s) {
        StringBuilder sb = new StringBuilder();
        sb.append("Audit summary for ").append(s.feature()).append(" (mode ").append(s.mode()).append(", stage ")
                .append(s.stage()).append(s.complete() ? ", complete" : "").append(")\n");
        if (s.branches().isEmpty()) {
            sb.append("No branch has a PR yet.\n");
        }
        for (BranchSummary b : s.branches()) {
            sb.append(b.branch()).append(": ");
            if ("plan".equals(b.kind())) {
                sb.append("plan");
            } else {
                sb.append(b.phase()).append(", tasks ").append(b.tasksDone()).append('/').append(b.tasksTotal())
                        .append(", attempts ").append(b.attempts()).append(" (").append(b.failedAttempts())
                        .append(" failed), escalations ").append(b.escalations()).append(", review rounds ")
                        .append(b.reviewRounds()).append(", findings ").append(b.findingsTotal()).append(" (")
                        .append(b.findingsOpen()).append(" open)");
            }
            sb.append("; PR ").append(b.prNumber() == null ? "" : "#" + b.prNumber() + " ").append(b.prState())
                    .append("; report ").append(b.reportFile()).append(b.reportExists() ? "" : " (not written yet)")
                    .append('\n');
        }
        return sb.toString();
    }
}
