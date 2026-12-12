package aisdlc.evals.build;

import aisdlc.evals.build.BuildResult.Check;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Writes {@code report.json} and {@code report.md} of a graded build eval. */
final class BuildReportWriter {

    private BuildReportWriter() {
    }

    static Map<String, Object> toMap(BuildResult r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("schema", 1);
        m.put("feature", r.feature());
        m.put("generatedAt", r.generatedAt());
        m.put("workspace", r.workspace());
        m.put("passed", r.passed());
        Map<String, Object> scope = new LinkedHashMap<>();
        scope.put("planPhases", r.planPhases());
        scope.put("gradedPhases", r.phases());
        scope.put("maxPhases", r.maxPhases());
        scope.put("fullRun", r.full());
        m.put("scope", scope);
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("checks", r.checks().size());
        summary.put("passed", r.passedCount());
        summary.put("failed", r.failedCount());
        m.put("summary", summary);
        List<Object> checks = new ArrayList<>();
        for (Check c : r.checks()) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("id", c.id());
            o.put("title", c.title());
            o.put("status", c.status());
            o.put("detail", c.detail());
            o.put("lines", c.lines());
            checks.add(o);
        }
        m.put("checks", checks);
        m.putAll(r.info());
        return m;
    }

    @SuppressWarnings("unchecked")
    static String toMarkdown(BuildResult r) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Build eval report: ").append(r.feature()).append("\n\n");
        sb.append("- Generated: ").append(r.generatedAt()).append('\n');
        sb.append("- Workspace: ").append(r.workspace()).append('\n');
        sb.append("- Scope: ").append(r.phases()).append(" of ").append(r.planPhases()).append(" phase(s) graded")
                .append(r.full() ? " (full run)" : " (smoke run)").append('\n');
        sb.append("- Result: **").append(r.passed() ? "GREEN" : "RED").append("** (").append(r.passedCount())
                .append(" passed, ").append(r.failedCount()).append(" failed, ")
                .append(r.checks().size() - r.passedCount() - r.failedCount()).append(" skipped)\n\n");

        sb.append("## Checks\n\n| Check | Result | Detail |\n|---|---|---|\n");
        for (Check c : r.checks()) {
            sb.append("| ").append(c.title()).append(" | ").append(c.status().toUpperCase()).append(" | ")
                    .append(cell(c.detail())).append(" |\n");
        }
        sb.append('\n');
        for (Check c : r.checks()) {
            sb.append("### ").append(c.id()).append(": ").append(c.status().toUpperCase()).append("\n\n");
            if (c.lines().isEmpty()) {
                sb.append(c.detail()).append("\n\n");
            } else {
                for (String l : c.lines()) {
                    sb.append("- ").append(l).append('\n');
                }
                sb.append('\n');
            }
        }

        Map<String, Object> totals = (Map<String, Object>) r.info().get("totals");
        sb.append("## Attempts, escalations and stops\n\n");
        if (totals != null) {
            sb.append("- Attempts: ").append(totals.get("attempts")).append(", failed (counted): ")
                    .append(totals.get("failedAttempts")).append(", by the escalation agent: ")
                    .append(totals.get("escalatedAttempts")).append('\n');
            sb.append("- Stops: ").append(totals.get("stops")).append(", tasks done by hand: ").append(totals.get("handTasks")).append('\n');
            sb.append("- Accepted skips: ").append(totals.get("acceptedSkips")).append(", overrides: ")
                    .append(totals.get("overrides")).append(", skipped stages: ").append(totals.get("skippedStages")).append("\n\n");
        }
        List<Object> work = (List<Object>) r.info().get("work");
        if (work != null && !work.isEmpty()) {
            sb.append("| Work | Kind | Status | Attempts | Failed | Escalated | Agents | Finished by |\n|---|---|---|---|---|---|---|---|\n");
            for (Object o : work) {
                Map<String, Object> w = (Map<String, Object>) o;
                sb.append("| ").append(w.get("work")).append(" | ").append(w.get("kind")).append(" | ").append(w.get("status"))
                        .append(" | ").append(w.get("attempts")).append(" | ").append(w.get("failedAttempts")).append(" | ")
                        .append(Boolean.TRUE.equals(w.get("escalated")) ? "yes" : "no").append(" | ")
                        .append(String.join(", ", (List<String>) w.get("agents"))).append(" | ").append(w.get("finishedBy")).append(" |\n");
            }
            sb.append('\n');
        } else {
            sb.append("No work records were found in the state.\n\n");
        }

        sb.append("## Review rounds\n\n");
        List<Object> review = (List<Object>) r.info().get("review");
        if (review == null || review.isEmpty()) {
            sb.append("None.\n\n");
        } else {
            sb.append("| Phase | Rounds | Blocking | Non-blocking | Open |\n|---|---|---|---|---|\n");
            for (Object o : review) {
                Map<String, Object> p = (Map<String, Object>) o;
                sb.append("| ").append(p.get("phase")).append(" | ").append(p.get("rounds")).append(" | ")
                        .append(p.get("blockingFindings")).append(" | ").append(p.get("nonBlockingFindings")).append(" | ")
                        .append(p.get("openFindings")).append(" |\n");
            }
            sb.append('\n');
        }

        sb.append("## Cost\n\n");
        Map<String, Object> cost = (Map<String, Object>) r.info().get("cost");
        if (cost == null) {
            sb.append("Not measured: no run log or usage file was given.\n");
        } else {
            sb.append("- Model runs: ").append(cost.get("runs")).append(", failed: ").append(cost.get("failedRuns")).append('\n');
            sb.append("- Premium requests: ").append(cost.get("premiumRequests") == null ? "n/a" : cost.get("premiumRequests")).append('\n');
            sb.append("- Tokens in / out: ").append(cost.get("inputTokens") == null ? "n/a" : cost.get("inputTokens")).append(" / ")
                    .append(cost.get("outputTokens") == null ? "n/a" : cost.get("outputTokens")).append("\n\n");
            List<Object> rows = (List<Object>) cost.get("rows");
            if (rows != null && !rows.isEmpty()) {
                sb.append("| Run | Skill | Exit | Seconds | Premium requests | Models |\n|---|---|---|---|---|---|\n");
                for (Object o : rows) {
                    Map<String, Object> w = (Map<String, Object>) o;
                    sb.append("| ").append(w.get("name")).append(" | ").append(nz(w.get("skill"))).append(" | ")
                            .append(nz(w.get("exitCode"))).append(" | ").append(nz(w.get("seconds"))).append(" | ")
                            .append(nz(w.get("premiumRequests"))).append(" | ")
                            .append(String.join(", ", (List<String>) w.get("models"))).append(" |\n");
                }
            }
            for (String n : (List<String>) cost.get("notes")) {
                sb.append("\nNote: ").append(n).append('\n');
            }
        }
        return sb.toString();
    }

    private static String nz(Object o) {
        return o == null ? "n/a" : o.toString();
    }

    private static String cell(String s) {
        return s.replace("|", "\\|").replace("\n", " ");
    }
}
