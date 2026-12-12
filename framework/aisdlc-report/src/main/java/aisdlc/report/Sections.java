package aisdlc.report;

import aisdlc.contract.DeviationsFile;
import aisdlc.contract.PatchDiff;
import aisdlc.contract.PinFile;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.plan.PlanDoc;
import aisdlc.questions.ClarificationsDoc;
import aisdlc.questions.Question;
import aisdlc.report.ReportData.BranchInfo;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** The blocks that the audit report and the PR description share: assumptions, deviations, revisions, rework. */
final class Sections {

    private static final List<String> STAKES = List.of("high", "medium", "low");

    private Sections() {
    }

    // ---- assumptions (N-21) ----

    /**
     * Every assumption of {@code clarifications.md}, blocking ones first, then by stakes, then by ID. The last column names
     * the tasks of this branch that rely on it.
     */
    static String assumptions(ReportData d, BranchInfo info) {
        if (d.clarifications == null) {
            return "None. (There is no clarifications.md" + (d.state.quick != null ? ": quick mode." : ".") + ")";
        }
        List<Row> rows = new ArrayList<>();
        Set<String> reliedOn = new LinkedHashSet<>();
        for (ClarificationsDoc.Item item : d.clarifications.items()) {
            if (item.kind() != 'A') {
                continue;
            }
            String qid = ReportData.questionId(item.key("question").isEmpty() ? item.key("questions") : item.key("question"));
            Question q = d.question(qid).orElse(null);
            boolean blocking = q != null && q.blocking;
            String stakes = !item.key("stakes").isEmpty() ? item.key("stakes").toLowerCase(Locale.ROOT)
                    : q != null && q.stakes != null ? q.stakes : "";
            String answerer = !item.key("answerer").isEmpty() ? item.key("answerer") : q != null ? q.answerer : "";
            rows.add(new Row(item.id(), blocking, stakes, item.title(), item.key("assumed"), qid, answerer,
                    questionState(q), tasksRelying(d, info, item.id())));
            reliedOn.add(item.id());
        }
        if (rows.isEmpty()) {
            return Md.NONE;
        }
        rows.sort(Comparator.comparing((Row r) -> !r.blocking)
                .thenComparingInt(r -> stakesRank(r.stakes))
                .thenComparing(r -> r.id));
        List<List<String>> out = new ArrayList<>();
        for (Row r : rows) {
            out.add(Md.row(r.id, r.blocking ? "blocking" : "no", r.stakes.isEmpty() ? null : r.stakes, r.title, r.assumed,
                    r.question, r.answerer, r.state, r.tasks));
        }
        return Md.table(List.of("ID", "Blocking", "Stakes", "Title", "Assumed", "Question", "Answerer", "Status",
                "Relied on by"), out);
    }

    private record Row(String id, boolean blocking, String stakes, String title, String assumed, String question,
                       String answerer, String state, String tasks) {
    }

    private static int stakesRank(String stakes) {
        int i = STAKES.indexOf(stakes);
        return i < 0 ? STAKES.size() : i;
    }

    private static String questionState(Question q) {
        if (q == null) {
            return "question not found";
        }
        if (q.answer != null && q.answer.vsAssumption != null) {
            return "answered, " + q.answer.vsAssumption.replace("as-assumed", "as assumed");
        }
        return q.status;
    }

    private static String tasksRelying(ReportData d, BranchInfo info, String itemId) {
        if (d.plan == null) {
            return null;
        }
        List<PlanDoc.Task> tasks = info.isPlan() ? d.plan.tasks() : d.tasksOf(info);
        List<String> ids = new ArrayList<>();
        for (PlanDoc.Task t : tasks) {
            if (t.reliesOn().contains(itemId)) {
                ids.add(t.id());
            }
        }
        return Md.list(ids);
    }

    // ---- deviations ----

    /** The deviations of the contract: every entry with its owner and side, then pinned versus effective for each active one. */
    static String deviations(ReportData d) {
        DeviationsFile file = d.deviations;
        String mode = contractMode(d);
        List<String> parts = new ArrayList<>();
        if (mode.equals("off")) {
            parts.add("Contract tests are off: there is no effective contract, so no deviation is applied.");
        }
        if (file.deviations.isEmpty()) {
            parts.add(Md.NONE);
            return Md.join(parts);
        }
        List<List<String>> rows = new ArrayList<>();
        for (Map.Entry<String, DeviationsFile.Entry> e : file.deviations.entrySet()) {
            DeviationsFile.Entry v = e.getValue();
            rows.add(Md.row(e.getKey(), v.title, v.owner, v.side, v.status, v.answer, Md.list(v.findings), v.question));
        }
        parts.add(Md.table(List.of("Deviation", "Title", "Owner", "Side", "Status", "Answer", "Findings", "Question"), rows));
        parts.addAll(diffs(d, file));
        return Md.join(parts);
    }

    private static List<String> diffs(ReportData d, DeviationsFile file) {
        List<String> out = new ArrayList<>();
        PinFile pin;
        try {
            pin = PinFile.read(d.paths.pinFile());
        } catch (RuntimeException e) {
            pin = null;
        }
        if (pin == null || pin.file == null) {
            out.add("No contract is pinned, so there is no pinned-versus-effective difference to show.");
            return out;
        }
        Path pinnedFile = d.paths.contractDir().resolve(pin.file);
        Path effectiveFile = d.paths.effectiveContract(pin.name());
        if (!Files.isRegularFile(pinnedFile) || !Files.isRegularFile(effectiveFile)) {
            out.add("The effective contract has not been written yet (aisdlc contract effective).");
            return out;
        }
        JsonNode pinned = Json.readYamlTree(pinnedFile);
        JsonNode effective = Json.readYamlTree(effectiveFile);
        for (Map.Entry<String, DeviationsFile.Entry> e : file.active()) {
            DeviationsFile.Entry v = e.getValue();
            String text = PatchDiff.render(pinned, effective, e.getKey(), v.locations, v.opsNode());
            out.add("```text\n" + text.stripTrailing() + "\n```");
        }
        return out;
    }

    static String contractMode(ReportData d) {
        return aisdlc.contract.EffectiveContract.modeOf(d.config);
    }

    // ---- plan revisions ----

    /** One revision as the reports show it. */
    record Rev(String id, String kind, String by, String reason, String question, String task, String at,
               List<String> added, List<String> changed, List<String> superseded) {

        boolean touches(String phasePrefix) {
            if (task != null && task.startsWith(phasePrefix)) {
                return true;
            }
            for (List<String> l : List.of(added, changed, superseded)) {
                for (String t : l) {
                    if (t.startsWith(phasePrefix)) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    /** The state's revisions, plus any entry the plan's log has that the state lost (a rebuilt state). */
    static List<Rev> revisions(ReportData d) {
        Map<String, Rev> byId = new LinkedHashMap<>();
        if (d.plan != null) {
            for (PlanDoc.LogEntry l : d.plan.revisionLog()) {
                byId.put(l.id(), new Rev(l.id(), l.kind(), null, l.reason(), null, l.askedBy(), l.date(), l.added(),
                        l.changed(), l.superseded()));
            }
        }
        for (FeatureState.Revision r : d.state.plan.revisions) {
            Rev old = byId.get(r.id);
            byId.put(r.id, new Rev(r.id, r.kind, r.by, r.reason, r.question, r.task, r.at,
                    r.added.isEmpty() && old != null ? old.added() : r.added,
                    r.changed.isEmpty() && old != null ? old.changed() : r.changed,
                    r.superseded.isEmpty() && old != null ? old.superseded() : r.superseded));
        }
        return new ArrayList<>(byId.values());
    }

    static String revisionTable(List<Rev> revs) {
        List<List<String>> rows = new ArrayList<>();
        for (Rev r : revs) {
            rows.add(Md.row(r.id, r.kind, r.by, r.at, r.reason, r.question, r.task, Md.list(r.added), Md.list(r.changed),
                    Md.list(r.superseded)));
        }
        return Md.table(List.of("Revision", "Kind", "By", "At", "Reason", "Question", "Task", "Added", "Changed",
                "Superseded"), rows);
    }

    /** True when a revision was made after {@code since}; when {@code since} is null, nothing is. */
    static boolean after(Rev r, Instant since) {
        Instant at = ReportData.instant(r.at());
        if (since == null) {
            return false;
        }
        return at != null ? at.isAfter(since) : false;
    }

    // ---- rework ----

    /** Commits after the PR opened and the phase-fix work: the audit report's section 10. */
    static String rework(ReportData d, BranchInfo info, FeatureState.Pr pr) {
        List<String> parts = new ArrayList<>();
        List<List<String>> fixRows = new ArrayList<>();
        if (!info.isPlan()) {
            for (Map.Entry<String, FeatureState.Work> e : d.workOf(info.phaseId())) {
                if ("phase-fix".equals(e.getValue().kind)) {
                    FeatureState.Work w = e.getValue();
                    fixRows.add(Md.row(e.getKey(), w.status, w.attempts.size(), Md.shortSha(w.commit)));
                }
            }
        }
        if (!fixRows.isEmpty()) {
            parts.add(Md.part("Fixes from PR review", Md.table(List.of("Work", "Status", "Attempts", "Commit"), fixRows)));
        }
        CommitStats.Result r = commitsAfterOpen(d, info, pr, null);
        if (r.problem() != null) {
            if (pr != null) {
                parts.add("Commits after the PR opened could not be counted: " + r.problem() + ".");
            }
        } else if (!r.commits().isEmpty()) {
            List<List<String>> rows = new ArrayList<>();
            for (CommitStats.Commit c : r.commits()) {
                rows.add(Md.row(Md.shortSha(c.sha()), c.subject(), c.agent() ? "agent" : "human", c.lines()));
            }
            parts.add(Md.part("Commits after the PR opened", Md.table(List.of("Commit", "Subject", "By", "Lines"), rows)));
        }
        return parts.isEmpty() ? Md.NONE : Md.join(parts);
    }

    /** Counts the commits on a branch after its PR was prepared; no PR (or no branch) gives a problem text. */
    static CommitStats.Result commitsAfterOpen(ReportData d, BranchInfo info, FeatureState.Pr pr, String until) {
        if (pr == null) {
            return CommitStats.Result.unavailable("no PR is prepared for " + info.branch());
        }
        String tip = d.tip(info.branch()).orElse(null);
        return CommitStats.since(d.env.runner(), d.env.root(), tip, pr.headCommit, until);
    }
}
