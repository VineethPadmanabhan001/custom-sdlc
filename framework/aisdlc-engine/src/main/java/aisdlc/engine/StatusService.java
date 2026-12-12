package aisdlc.engine;

import aisdlc.contract.Finding;
import aisdlc.contract.FindingsFile;
import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.questions.Question;
import aisdlc.questions.QuestionRules;
import aisdlc.questions.QuestionsFile;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** {@code aisdlc status}: where a feature is (N-12). */
public final class StatusService {

    /** One feature's report: the data for {@code --json}, and the lines for people. */
    public record Report(Map<String, Object> data, List<String> lines) {
    }

    private final Engine engine;

    public StatusService(Engine engine) {
        this.engine = engine;
    }

    public Report report(String feature) {
        new StaleSync(engine).sync(feature);
        FeatureState s = engine.store().read(feature);
        Map<String, Object> m = new LinkedHashMap<>();
        List<String> lines = new ArrayList<>();
        boolean complete = Engine.isComplete(s);
        m.put("feature", feature);
        m.put("mode", s.mode);
        m.put("stage", s.stage);
        m.put("stageName", Stages.name(s.stage));
        m.put("complete", complete);
        lines.add("Feature " + feature + ": mode " + s.mode + ", " + (complete ? "complete (all of stages 0 to 5 are done)"
                : "stage " + s.stage + " (" + Stages.name(s.stage) + ")"));
        String plan = s.branches.get("plan");
        String current = engine.git().currentBranch();
        Map<String, Object> branch = new LinkedHashMap<>();
        branch.put("plan", plan);
        branch.put("current", current);
        m.put("branch", branch);
        lines.add("Branch: " + plan + (plan != null && !plan.equals(current) ? " (you are on " + current + ")" : ""));

        runLines(s, m, lines);
        questionLines(feature, m, lines);
        findingLines(feature, m, lines);

        List<Map<String, Object>> overrides = new ArrayList<>();
        for (FeatureState.Override o : s.overrides) {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("stage", o.stage);
            x.put("check", o.check);
            x.put("reason", o.reason);
            x.put("at", o.at);
            overrides.add(x);
            lines.add("Override at stage " + o.stage + " (" + o.at + "): " + o.reason);
        }
        m.put("overrides", overrides);
        List<Map<String, Object>> skipped = new ArrayList<>();
        for (FeatureState.Skip k : s.skipped) {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("stage", k.stage);
            x.put("reason", k.reason);
            x.put("at", k.at);
            skipped.add(x);
            lines.add("Skipped stage " + k.stage + " (" + k.at + "): " + k.reason);
        }
        m.put("skipped", skipped);
        String next = complete ? "Complete. A human can run `aisdlc mode full` to go on to the plan (slice 1b)."
                : s.stage > Stages.LAST_BUILT ? "Stages 6 and later are built in slice 1b."
                : "Run `aisdlc step` (or the stage's skill) to carry on stage " + s.stage + "; `aisdlc state advance` moves to the next.";
        m.put("next", next);
        lines.add("Next: " + next);
        return new Report(m, lines);
    }

    private void runLines(FeatureState s, Map<String, Object> m, List<String> lines) {
        if (s.run == null && s.openStep == null) {
            m.put("run", null);
            lines.add("Run: none open");
            return;
        }
        Map<String, Object> run = new LinkedHashMap<>();
        if (s.run != null) {
            boolean expired = engine.clock().isExpired(s.run.leaseUntil);
            long age = ageMinutes(s.run.startedAt);
            run.put("id", s.run.id);
            run.put("startedAt", s.run.startedAt);
            run.put("leaseUntil", s.run.leaseUntil);
            run.put("frontEnd", s.run.frontEnd);
            run.put("ageMinutes", age);
            run.put("expired", expired);
            lines.add("Run: " + s.run.id + " on the " + s.run.frontEnd + " front end, open for " + age + " min"
                    + (expired ? " (lease expired: it counts as abandoned)" : ", lease until " + s.run.leaseUntil)
                    + ". A human ends it with `aisdlc step --abandon`.");
        }
        if (s.openStep != null) {
            Map<String, Object> os = new LinkedHashMap<>();
            os.put("id", s.openStep.id);
            os.put("kind", s.openStep.kind);
            os.put("issuedAt", s.openStep.issuedAt);
            os.put("leaseUntil", s.openStep.leaseUntil);
            os.put("expired", engine.clock().isExpired(s.openStep.leaseUntil));
            run.put("openStep", os);
            lines.add("Open step: " + s.openStep.kind + " " + s.openStep.id + " since " + s.openStep.issuedAt);
        }
        m.put("run", run);
    }

    private void questionLines(String feature, Map<String, Object> m, List<String> lines) {
        Map<String, Object> q = new LinkedHashMap<>();
        m.put("questions", q);
        if (!Files.isRegularFile(engine.paths().questionsJson(feature))) {
            q.put("total", 0);
            lines.add("Questions: none yet");
            return;
        }
        QuestionsFile f;
        try {
            f = engine.questions(feature).load();
        } catch (AisdlcException e) {
            q.put("error", e.getMessage());
            lines.add("Questions: questions.json is not valid: " + e.getMessage());
            return;
        }
        q.put("total", f.questions.size());
        Map<String, Object> open = new LinkedHashMap<>();
        List<String> stale = new ArrayList<>();
        long answered = f.questions.stream().filter(x -> x.answer != null).count();
        StringBuilder text = new StringBuilder();
        for (String who : Question.ANSWERERS) {
            List<Question> list = f.questions.stream().filter(x -> QuestionRules.isOpen(x) && who.equals(x.answerer))
                    .sorted(QuestionRules.ORDER).toList();
            long blocking = list.stream().filter(x -> x.blocking).count();
            Map<String, Object> w = new LinkedHashMap<>();
            w.put("count", list.size());
            w.put("blocking", blocking);
            w.put("ids", list.stream().map(x -> x.id).toList());
            open.put(who, w);
            text.append(who).append(" ").append(list.size()).append(blocking > 0 ? " (" + blocking + " blocking)" : "").append("; ");
        }
        for (Question x : f.questions) {
            if (Question.STALE.equals(x.status)) {
                stale.add(x.id);
            }
        }
        q.put("open", open);
        q.put("answered", answered);
        q.put("stale", stale);
        lines.add("Questions: " + f.questions.size() + " in all, " + answered + " answered. Open: " + text.toString().replaceAll("; $", "."));
        if (!stale.isEmpty()) {
            lines.add("Stale questions (their design chunk or finding changed): " + String.join(", ", stale));
        }
    }

    private void findingLines(String feature, Map<String, Object> m, List<String> lines) {
        FindingsFile f;
        try {
            f = FindingsFile.read(engine.paths().findingsJson(feature));
        } catch (AisdlcException e) {
            lines.add("Findings: findings.json cannot be read: " + e.getMessage());
            return;
        }
        Map<String, Object> o = new LinkedHashMap<>();
        m.put("findings", o);
        if (f == null) {
            o.put("total", 0);
            lines.add("Findings: the contract check has not run");
            return;
        }
        o.put("total", f.findings.size());
        o.put("open", f.countByStatus(Finding.OPEN));
        o.put("resolved", f.countByStatus(Finding.RESOLVED));
        o.put("stale", f.countByStatus(Finding.STALE));
        lines.add("Findings: " + f.countByStatus(Finding.OPEN) + " open, " + f.countByStatus(Finding.RESOLVED) + " resolved, "
                + f.countByStatus(Finding.STALE) + " stale"
                + (f.countByStatus(Finding.STALE) > 0 ? " (run `aisdlc check contract` to look at them again)" : ""));
    }

    private long ageMinutes(String since) {
        try {
            return Math.max(0, Duration.between(Instant.parse(since), engine.clock().now()).toMinutes());
        } catch (RuntimeException e) {
            return 0;
        }
    }
}
