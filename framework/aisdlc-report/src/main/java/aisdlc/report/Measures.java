package aisdlc.report;

import aisdlc.contract.FindingsFile;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.docs.DocsLog;
import aisdlc.questions.Question;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The pilot measures (D-041, N-3, section 6.7), built from the local state, the git history and the files of the feature, at
 * any time: also on a complete feature and after the merges they need. {@code report} itself fetches nothing. The result is a
 * map in the key order of the JSON of section 6.7, ready for {@link Json#pretty}.
 */
public final class Measures {

    public static final int SCHEMA = 1;
    private static final Pattern WORK_PHASE = Pattern.compile("^(P\\d+)-.*$");

    private final ReportEnv env;

    public Measures(ReportEnv env) {
        this.env = env;
    }

    /** The measures of a feature as a JSON-ready map (section 6.7). */
    public Map<String, Object> compute(String feature) {
        ReportData d = new ReportData(env, feature);
        FeatureState s = d.state;
        List<String> warnings = new ArrayList<>();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("schema", SCHEMA);
        m.put("feature", feature);
        m.put("generatedAt", d.generatedAt);
        m.put("mode", s.mode);
        m.put("contractTests", Sections.contractMode(d));
        m.put("rebuilt", s.rebuiltAt != null);
        List<Map<String, Object>> skipped = new ArrayList<>();
        for (FeatureState.Skip k : s.skipped) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("stage", k.stage);
            if (k.phase != null) {
                o.put("phase", k.phase);
            }
            o.put("reason", k.reason);
            skipped.add(o);
        }
        m.put("skippedStages", skipped);

        List<Step> steps = agentSteps(s);
        List<Map<String, Object>> prs = new ArrayList<>();
        long handSeconds = 0;
        long waitSeconds = 0;
        List<FeatureState.Pr> ordered = new ArrayList<>(s.prs);
        for (int i = 0; i < ordered.size(); i++) {
            FeatureState.Pr pr = ordered.get(i);
            long hand = handSeconds(pr);
            long wait = waitSeconds(pr);
            handSeconds += hand;
            waitSeconds += wait;
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("kind", pr.kind);
            o.put("branch", pr.branch);
            o.put("number", pr.number);
            o.put("preparedAt", pr.preparedAt);
            o.put("recordedAt", pr.recordedAt);
            o.put("mergedAt", pr.merged == null ? null : pr.merged.at);
            o.put("outcome", pr.outcome);
            o.put("agentMinutes", minutes(agentSecondsFor(steps, ordered, i)));
            o.put("handMinutes", minutes(hand));
            o.put("waitingMinutes", minutes(wait));
            o.put("commitsAfterOpen", commitsAfterOpen(d, pr, warnings));
            prs.add(o);
        }
        long agentSeconds = steps.stream().mapToLong(Step::seconds).sum();

        Instant start = ReportData.instant(s.createdAt);
        Instant end = ReportData.instant(s.completedAt);
        Instant until = end != null ? end : ReportData.instant(d.generatedAt);
        long total = start == null || until == null ? 0 : Math.max(0, Duration.between(start, until).toSeconds());
        long other = Math.max(0, total - agentSeconds - handSeconds - waitSeconds);
        Map<String, Object> lead = new LinkedHashMap<>();
        lead.put("start", s.createdAt);
        lead.put("end", s.completedAt);
        lead.put("totalMinutes", minutes(total));
        lead.put("agentMinutes", minutes(agentSeconds));
        lead.put("handPrMinutes", minutes(handSeconds));
        lead.put("waitingMinutes", minutes(waitSeconds));
        lead.put("otherMinutes", minutes(other));
        m.put("leadTime", lead);
        m.put("prs", prs);
        m.put("counts", counts(d));
        List<Map<String, Object>> tasks = new ArrayList<>();
        for (Map.Entry<String, FeatureState.Work> e : s.work.entrySet()) {
            FeatureState.Work w = e.getValue();
            if (!"task".equals(w.kind) && !"contract-setup".equals(w.kind)) {
                continue;
            }
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("id", e.getKey());
            o.put("finishedBy", w.finishedBy);
            o.put("attempts", w.attempts.size());
            tasks.add(o);
        }
        m.put("tasks", tasks);
        m.put("briefs", briefs(s));
        m.put("usage", usage(feature));
        m.put("retro", retro(feature, s));
        if (!warnings.isEmpty()) {
            m.put("warnings", warnings);
        }
        return m;
    }

    // ---- context measures (slice 2, DD-31 rules 4 and 8) ----

    /**
     * Brief sizes per stage, from each agent step's {@code step.issued} record: {@code {"<stage>": {runs, totalChars,
     * maxChars}}}, in stage order. Steps issued before slice 2 carry no size and are not counted.
     */
    static Map<String, Object> briefs(FeatureState s) {
        Map<Integer, long[]> by = new java.util.TreeMap<>();
        for (FeatureState.HistoryEntry h : s.history) {
            if (!"step.issued".equals(h.event) || h.detail == null || !(h.detail.get("briefChars") instanceof Number n)) {
                continue;
            }
            int stage = h.detail.get("stage") instanceof Number st ? st.intValue() : -1;
            long[] a = by.computeIfAbsent(stage, k -> new long[3]);
            a[0]++;
            a[1] += n.longValue();
            a[2] = Math.max(a[2], n.longValue());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<Integer, long[]> e : by.entrySet()) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("runs", e.getValue()[0]);
            o.put("totalChars", e.getValue()[1]);
            o.put("maxChars", e.getValue()[2]);
            out.put(String.valueOf(e.getKey()), o);
        }
        return out;
    }

    /**
     * Token use per stage from the UI's usage lines ({@code .aisdlc/local/usage/<feature>.jsonl}); terminal runs are not
     * in it. {@code aiCredits} only when a line reported credits. A line that cannot be read is skipped.
     */
    Map<String, Object> usage(String feature) {
        Path file = env.paths().usageFile(feature);
        Map<Integer, Map<String, Object>> by = new java.util.TreeMap<>();
        if (!Files.isRegularFile(file)) {
            return new LinkedHashMap<>();
        }
        for (String line : TextFiles.read(file).split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            JsonNode n;
            try {
                n = Json.parse(line);
            } catch (RuntimeException e) {
                continue;
            }
            Map<String, Object> o = by.computeIfAbsent(n.path("stage").asInt(-1), k -> {
                Map<String, Object> m = new LinkedHashMap<>();
                for (String key : List.of("inputTokens", "outputTokens", "cacheReadTokens", "cacheWriteTokens")) {
                    m.put(key, 0L);
                }
                return m;
            });
            for (String key : List.of("inputTokens", "outputTokens", "cacheReadTokens", "cacheWriteTokens")) {
                o.put(key, (Long) o.get(key) + n.path(key).asLong(0));
            }
            if (n.path("aiCredits").isNumber()) {
                double before = o.get("aiCredits") instanceof Double d ? d : 0.0;
                o.put("aiCredits", before + n.path("aiCredits").asDouble());
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        by.forEach((stage, o) -> out.put(String.valueOf(stage), o));
        return out;
    }

    /**
     * The retro (slice 2, DD-32; spec 10.3): the reported retro runs, the suggestions in
     * {@code .aisdlc/local/retro/<feature>.json}, and how many of them rest only on the model's memory. Zeros when no retro
     * ran; a report that cannot be read counts no suggestion.
     */
    Map<String, Object> retro(String feature, FeatureState s) {
        long runs = s.retro == null ? 0 : s.retro.runs.stream().filter(r -> r.reportedAt != null).count();
        int suggestions = 0;
        int memory = 0;
        Path file = env.paths().retroJson(feature);
        if (Files.isRegularFile(file)) {
            try {
                JsonNode list = Json.readTree(file).path("suggestions");
                for (JsonNode x : list) {
                    suggestions++;
                    if (x.path("fromMemory").asBoolean(false)) {
                        memory++;
                    }
                }
            } catch (RuntimeException e) {
                suggestions = 0;
                memory = 0;
            }
        }
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("runs", runs);
        o.put("suggestions", suggestions);
        o.put("fromModelMemory", memory);
        return o;
    }

    /** The measures as indented JSON (section 6.7). */
    public String toJson(String feature) {
        return Json.pretty(compute(feature));
    }

    /** Writes the measures to the file the developer names (O-40); parent folders are created. Returns the file. */
    public Path export(String feature, Path file) {
        Path target = file.toAbsolutePath().normalize();
        if (Files.isDirectory(target)) {
            throw aisdlc.core.AisdlcException.usage("--export needs a file name, not a folder: " + target);
        }
        TextFiles.write(target, toJson(feature) + "\n");
        return target;
    }

    // ---- minutes ----

    /** Whole minutes, rounded to the nearest; sums are made in seconds first. */
    static long minutes(long seconds) {
        return Math.round(seconds / 60.0);
    }

    private static long between(String from, String to) {
        Instant a = ReportData.instant(from);
        Instant b = ReportData.instant(to);
        if (a == null || b == null || b.isBefore(a)) {
            return 0;
        }
        return Duration.between(a, b).toSeconds();
    }

    /** Hand PR time: prepared to recorded, plus each retarget's. */
    private static long handSeconds(FeatureState.Pr pr) {
        long sum = between(pr.preparedAt, pr.recordedAt);
        for (FeatureState.Retarget r : pr.retargets) {
            sum += between(r.preparedAt, r.recordedAt);
        }
        return sum;
    }

    /** Waiting time: recorded to merged; a PR not merged yet has none. */
    private static long waitSeconds(FeatureState.Pr pr) {
        return pr.merged == null ? 0 : between(pr.recordedAt, pr.merged.at);
    }

    // ---- agent steps ----

    private record Step(String id, String work, Instant issued, long seconds) {
    }

    /** Each agent step with both its {@code step.issued} and its {@code step.reported} in the history. */
    static List<Step> agentSteps(FeatureState s) {
        Map<String, FeatureState.HistoryEntry> issued = new LinkedHashMap<>();
        List<Step> out = new ArrayList<>();
        for (FeatureState.HistoryEntry h : s.history) {
            if (h.detail == null || h.detail.get("id") == null) {
                continue;
            }
            String id = String.valueOf(h.detail.get("id"));
            if ("step.issued".equals(h.event) && h.detail.get("agent") != null) {
                issued.put(id, h);
            } else if ("step.reported".equals(h.event)) {
                FeatureState.HistoryEntry i = issued.remove(id);
                if (i != null) {
                    Object work = i.detail.get("work");
                    out.add(new Step(id, work == null ? null : String.valueOf(work), ReportData.instant(i.at),
                            between(i.at, h.at)));
                }
            }
        }
        return out;
    }

    /**
     * The agent seconds of one PR: steps on that phase's work (by the work ID's prefix), and steps with no work ID
     * (planner, griller) that were issued after the previous PR was prepared and up to this one.
     */
    private static long agentSecondsFor(List<Step> steps, List<FeatureState.Pr> prs, int index) {
        FeatureState.Pr pr = prs.get(index);
        Instant prepared = ReportData.instant(pr.preparedAt);
        Instant previous = null;
        for (int i = 0; i < index; i++) {
            Instant p = ReportData.instant(prs.get(i).preparedAt);
            if (p != null && (previous == null || p.isAfter(previous))) {
                previous = p;
            }
        }
        long sum = 0;
        for (Step st : steps) {
            String phase = null;
            if (st.work() != null) {
                Matcher m = WORK_PHASE.matcher(st.work());
                phase = m.matches() ? m.group(1) : null;
            }
            if (phase != null) {
                if (pr.phase != null && pr.phase.equals(phase)) {
                    sum += st.seconds();
                }
            } else if (st.issued() != null && prepared != null && !st.issued().isAfter(prepared)
                    && (previous == null || st.issued().isAfter(previous))) {
                sum += st.seconds();
            }
        }
        return sum;
    }

    // ---- commits after open ----

    private static Map<String, Object> commitsAfterOpen(ReportData d, FeatureState.Pr pr, List<String> warnings) {
        Map<String, Object> o = new LinkedHashMap<>();
        CommitStats.Result r;
        if (pr.branch == null) {
            r = CommitStats.Result.unavailable("the PR has no branch");
        } else {
            String until = pr.merged == null ? null : pr.merged.at;
            String tip = d.tip(pr.branch).orElse(null);
            r = CommitStats.since(d.env.runner(), d.env.root(), tip, pr.headCommit, until);
        }
        if (r.problem() != null) {
            warnings.add("commits after open for " + pr.branch + ": " + r.problem());
        }
        o.put("agent", r.count(true));
        o.put("human", r.count(false));
        o.put("linesAgent", r.lines(true));
        o.put("linesHuman", r.lines(false));
        if (r.problem() != null) {
            o.put("problem", r.problem()); // the zeros above then mean "not known"
        }
        return o;
    }

    // ---- counts ----

    private Map<String, Object> counts(ReportData d) {
        FeatureState s = d.state;
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("findings", findings(d));
        List<Question> questions = d.allQuestions();
        c.put("questions", questions.size());
        Map<String, Object> by = new LinkedHashMap<>();
        for (String a : Question.ANSWERERS) {
            by.put(a, questions.stream().filter(q -> a.equals(q.answerer)).count());
        }
        c.put("questionsByAnswerer", by);
        int attempts = 0;
        int failed = 0;
        int escalations = 0;
        int hand = 0;
        int partial = 0;
        String escalation = d.escalationAgent();
        for (FeatureState.Work w : s.work.values()) {
            attempts += w.attempts.size();
            for (FeatureState.Attempt a : w.attempts) {
                if (a.counted && !"green".equals(a.result)) {
                    failed++;
                }
            }
            if (w.attempts.stream().anyMatch(a -> escalation.equals(a.agent))) {
                escalations++;
            }
            boolean task = "task".equals(w.kind) || "contract-setup".equals(w.kind);
            if (task && "by-hand".equals(w.status)) {
                hand++;
            }
            if (task && "partial".equals(w.status)) {
                partial++;
            }
        }
        c.put("attempts", attempts);
        c.put("failedAttempts", failed);
        c.put("escalations", escalations);
        c.put("overrides", s.overrides.size());
        c.put("revisions", Sections.revisions(d).size());
        int rounds = 0;
        int reviewFindings = 0;
        for (FeatureState.Phase p : s.phases) {
            rounds += p.review == null ? 0 : p.review.rounds;
            JsonNode review = d.reviewFile(ReportData.phaseNumber(p.id));
            if (review != null) {
                reviewFindings += review.path("findings").size();
            }
        }
        c.put("reviewRounds", rounds);
        c.put("reviewFindings", reviewFindings);
        c.put("docsFetches", DocsLog.count(d.paths.docsLog(), d.feature));
        c.put("handTasks", hand);
        c.put("partialTasks", partial);
        long stops = s.history.stream().filter(h -> "run.ended".equals(h.event) && h.detail != null
                && "stop".equals(h.detail.get("why"))).count();
        c.put("stops", stops);
        return c;
    }

    private static int findings(ReportData d) {
        Path file = d.paths.findingsJson(d.feature);
        if (!Files.isRegularFile(file)) {
            return 0;
        }
        try {
            FindingsFile f = FindingsFile.read(file);
            return f == null ? 0 : f.findings.size();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    // ---- text ----

    /** A short text of the measures for the terminal. */
    public String toText(String feature) {
        return text(compute(feature));
    }

    @SuppressWarnings("unchecked")
    public static String text(Map<String, Object> m) {
        StringBuilder sb = new StringBuilder();
        sb.append("Measures for ").append(m.get("feature")).append(" (mode ").append(m.get("mode")).append(", contract tests ")
                .append(m.get("contractTests")).append(m.get("rebuilt").equals(true) ? ", state rebuilt" : "").append(")\n");
        Map<String, Object> lead = (Map<String, Object>) m.get("leadTime");
        sb.append("Lead time: ").append(lead.get("totalMinutes")).append(" min (agent ").append(lead.get("agentMinutes"))
                .append(", hand PR steps ").append(lead.get("handPrMinutes")).append(", waiting ")
                .append(lead.get("waitingMinutes")).append(", other ").append(lead.get("otherMinutes")).append(")")
                .append(lead.get("end") == null ? ", not finished" : "").append('\n');
        List<Map<String, Object>> skipped = (List<Map<String, Object>>) m.get("skippedStages");
        if (!skipped.isEmpty()) {
            sb.append("Skipped stages: ");
            List<String> st = new ArrayList<>();
            skipped.forEach(k -> st.add(String.valueOf(k.get("stage"))));
            sb.append(String.join(", ", st)).append('\n');
        }
        for (Map<String, Object> pr : (List<Map<String, Object>>) m.get("prs")) {
            Map<String, Object> c = (Map<String, Object>) pr.get("commitsAfterOpen");
            sb.append("PR ").append(pr.get("branch")).append(pr.get("number") == null ? "" : " #" + pr.get("number"))
                    .append(": ").append(pr.get("mergedAt") == null ? "not merged" : "merged " + pr.get("mergedAt"))
                    .append(pr.get("outcome") == null ? "" : ", " + pr.get("outcome")).append("; agent ")
                    .append(pr.get("agentMinutes")).append(" min, hand ").append(pr.get("handMinutes")).append(" min, waiting ")
                    .append(pr.get("waitingMinutes")).append(" min; after open: ").append(c.get("agent"))
                    .append(" agent and ").append(c.get("human")).append(" human commits (").append(c.get("linesAgent"))
                    .append(" and ").append(c.get("linesHuman")).append(" lines)\n");
        }
        Map<String, Object> c = (Map<String, Object>) m.get("counts");
        sb.append("Counts:");
        for (Map.Entry<String, Object> e : c.entrySet()) {
            if (!(e.getValue() instanceof Map)) {
                sb.append(' ').append(e.getKey()).append('=').append(e.getValue());
            }
        }
        sb.append('\n');
        if (m.get("retro") instanceof Map<?, ?> r && r.get("runs") instanceof Number runs && runs.longValue() > 0) {
            sb.append("Retro: ").append(runs).append(" run(s), ").append(r.get("suggestions")).append(" suggestion(s), ")
                    .append(r.get("fromModelMemory")).append(" from model memory\n");
        }
        Object warnings = m.get("warnings");
        if (warnings instanceof List<?> w) {
            for (Object x : w) {
                sb.append("Warning: ").append(x).append('\n');
            }
        }
        return sb.toString();
    }
}
