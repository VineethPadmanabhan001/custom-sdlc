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
        m.put("phase", s.phase == 0 ? null : "P" + s.phase);
        m.put("completedAt", s.completedAt);
        boolean understand = FeatureState.MODE_UNDERSTAND.equals(s.mode);
        lines.add("Feature " + feature + ": mode " + s.mode + ", " + (complete
                ? (understand ? "complete (all of stages 0 to 5 are done)" : "complete (stage " + Stages.COMPLETE
                        + (s.completedAt == null ? "" : ", since " + s.completedAt) + ")")
                : "stage " + s.stage + " (" + Stages.name(s.stage) + ")"
                        + (Stages.isPhaseStage(s.stage) && s.phase > 0 ? ", phase P" + s.phase : "")));
        if (s.quick != null) {
            Map<String, Object> q = new LinkedHashMap<>();
            q.put("description", s.quick.description);
            q.put("apiChange", s.quick.apiChange);
            m.put("quick", q);
            lines.add("Quick change: " + s.quick.description + " (API change: " + (s.quick.apiChange ? "yes" : "no") + ")");
        }
        String plan = s.branches.get("plan");
        String current = engine.git().currentBranch();
        Map<String, Object> branch = new LinkedHashMap<>();
        branch.put("plan", plan);
        branch.put("current", current);
        m.put("branch", branch);
        lines.add("Branch: " + plan + (plan != null && !plan.equals(current) ? " (you are on " + current + ")" : ""));

        runLines(s, m, lines);
        inputLines(feature, s, m, lines);
        knowledgeLines(s, m, lines);
        depsLines(s, m, lines);
        retroLines(s, m, lines);
        questionLines(feature, m, lines);
        findingLines(feature, m, lines);
        buildLines(s, m, lines);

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
            if (k.phase != null) {
                x.put("phase", k.phase);
            }
            x.put("reason", k.reason);
            x.put("at", k.at);
            skipped.add(x);
            lines.add("Skipped stage " + k.stage + (k.phase == null ? "" : " of " + k.phase) + " (" + k.at + "): " + k.reason);
        }
        m.put("skipped", skipped);
        String next = complete
                ? (understand ? "Complete. A human can run `aisdlc mode full` to go on to the plan."
                        : "Complete. `aisdlc pr status` follows the PRs; `aisdlc report --measures` builds the measures.")
                : "Run `aisdlc step` (or the stage's skill) to carry on stage " + s.stage + "; `aisdlc state advance` moves to the next.";
        m.put("next", next);
        lines.add("Next: " + next);
        return new Report(m, lines);
    }

    /**
     * Slice 2 (DD-26): the extra sources and the notes, each source "changed since it was added" when its file changed,
     * and whether stage 1 was ended. Nothing is added for a feature with neither, so its report is as before.
     */
    private void inputLines(String feature, FeatureState s, Map<String, Object> m, List<String> lines) {
        GatherInputs gi = new GatherInputs(engine);
        List<aisdlc.ingest.InputModel.Source> sources = gi.list(feature);
        List<aisdlc.questions.Notes.Note> notes = gi.notes(feature).all();
        if (sources.isEmpty() && notes.isEmpty() && s.inputs == null) {
            return;
        }
        Map<String, Object> x = new LinkedHashMap<>();
        x.put("doneAt", s.inputs == null ? null : s.inputs.doneAt);
        List<Map<String, Object>> list = new ArrayList<>();
        for (aisdlc.ingest.InputModel.Source src : sources) {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("name", src.name());
            e.put("kind", src.kind());
            e.put("format", src.format());
            e.put("chunks", src.chunks().size());
            e.put("changed", src.changed());
            list.add(e);
            lines.add("Input " + src.name() + " (" + src.format() + ", " + src.kind() + ", " + src.chunks().size()
                    + " chunk(s))" + (src.changed() == null ? "" : ": " + src.changed()
                    + "; add it again to bring the change in"));
        }
        x.put("sources", list);
        long active = notes.stream().filter(aisdlc.questions.Notes.Note::active).count();
        x.put("notes", active);
        x.put("withdrawnNotes", notes.size() - active);
        if (!notes.isEmpty()) {
            lines.add("Notes: " + active + " active" + (notes.size() > active ? ", " + (notes.size() - active) + " withdrawn" : ""));
        }
        List<String> changed = new InputWatch(engine).changed(feature, s);
        if (!changed.isEmpty()) {
            x.put("changedOutsideTheJar", changed);
            lines.add("Changed outside the jar: " + String.join(", ", changed));
        }
        m.put("inputs", x);
    }

    /**
     * Slice 2 (DD-28): the feature's matches, the waivers and the gaps, and "new knowledge since the clarifications"
     * (T-22). Nothing is added for a feature with no knowledge, so its report is as before.
     */
    /** Slice 2, step 5 (DD-32): the retro's runs and its report, once a retro ran. */
    private static void retroLines(FeatureState s, Map<String, Object> m, List<String> lines) {
        if (s.retro == null) {
            return;
        }
        long reported = s.retro.runs.stream().filter(r -> r.reportedAt != null).count();
        Map<String, Object> x = new LinkedHashMap<>();
        x.put("runs", reported);
        x.put("seen", s.retro.seen.size());
        x.put("report", s.retro.report);
        m.put("retro", x);
        lines.add("Retro: " + reported + " run(s), " + s.retro.seen.size() + " signal(s) reviewed"
                + (s.retro.report == null ? "" : "; the suggestions are in " + s.retro.report)
                + ". /aisdlc:retro runs it again on a new signal.");
    }

    private void knowledgeLines(FeatureState s, Map<String, Object> m, List<String> lines) {
        if (s.knowledge == null) {
            return;
        }
        FeatureState.Knowledge k = s.knowledge;
        Map<String, Object> x = new LinkedHashMap<>();
        List<String> applied = k.applied.stream().map(a -> a.id).toList();
        x.put("applied", applied);
        x.put("waivers", k.waivers.size());
        x.put("gaps", k.gaps.stream().map(g -> g.task + " " + g.id).toList());
        x.put("newSinceClarifications", k.newSinceClarifications);
        x.put("flags", k.flags.size()); // the griller's knowledge flags (slice 2, spec 10.4)
        m.put("knowledge", x);
        lines.add("Knowledge: " + (applied.isEmpty() ? "no skill matched the feature" : applied.size() + " skill(s) matched "
                + "the feature (" + String.join(", ", applied) + ")") + "; " + k.waivers.size() + " waiver(s); "
                + k.gaps.size() + " gap(s)");
        if (!k.newSinceClarifications.isEmpty()) {
            lines.add("New knowledge since the clarifications: " + String.join(", ", k.newSinceClarifications)
                    + ". The briefs of the tasks built from now on carry it; run /aisdlc:grill again if its questions matter.");
        }
        for (FeatureState.Gap g : k.gaps) {
            lines.add("Knowledge gap in " + g.task + ": " + g.id + " (" + g.where + ")");
        }
    }

    /**
     * Slice 2 (DD-29, spec 9.1): the dependency map, "not built" or "partial" once its moment has passed. Nothing is
     * added without {@code deps.internalGroups}, so the report is as before.
     */
    private void depsLines(FeatureState s, Map<String, Object> m, List<String> lines) {
        DepsSteps deps = new DepsSteps(engine);
        Map<String, Object> x = deps.statusData(s);
        if (x == null) {
            return;
        }
        m.put("depsMap", x);
        String line = deps.statusLine(s);
        if (line != null) {
            lines.add(line);
        }
    }

    /** Phases, work, PRs, the fix path and "red until" (slice 1b; section 17 names these keys for the UI). */
    private void buildLines(FeatureState s, Map<String, Object> m, List<String> lines) {
        List<Map<String, Object>> phases = new ArrayList<>();
        for (FeatureState.Phase p : s.phases) {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("id", p.id);
            x.put("title", p.title);
            x.put("branch", p.branch);
            x.put("base", p.base);
            x.put("baseCommit", p.baseCommit);
            x.put("reviewRounds", p.review == null ? 0 : p.review.rounds);
            phases.add(x);
            lines.add("Phase " + p.id + (p.title == null ? "" : ": " + p.title) + (p.branch == null ? "" : " on " + p.branch)
                    + (p.review != null && p.review.rounds > 0 ? ", " + p.review.rounds + " review round(s)" : ""));
        }
        m.put("phases", phases);
        Map<String, Object> work = new LinkedHashMap<>();
        for (Map.Entry<String, FeatureState.Work> e : s.work.entrySet()) {
            FeatureState.Work w = e.getValue();
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("kind", w.kind);
            x.put("phase", w.phase);
            x.put("status", w.status);
            x.put("attempts", w.attempts.size());
            x.put("failed", w.failed);
            x.put("pendingCheck", w.pendingCheck != null);
            x.put("finishedBy", w.finishedBy);
            x.put("commit", w.commit);
            work.put(e.getKey(), x);
            if (!"done".equals(w.status) && !"superseded".equals(w.status)) {
                lines.add("Work " + e.getKey() + ": " + w.status + ", " + w.attempts.size() + " attempt(s), " + w.failed
                        + " failed" + (w.pendingCheck != null ? ", a check is pending (the next `aisdlc step` runs it)" : ""));
            }
        }
        m.put("work", work);
        List<Map<String, Object>> prs = new ArrayList<>();
        for (FeatureState.Pr p : s.prs) {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("kind", p.kind);
            x.put("phase", p.phase);
            x.put("branch", p.branch);
            x.put("target", p.target);
            x.put("number", p.number);
            x.put("preparedAt", p.preparedAt);
            x.put("recordedAt", p.recordedAt);
            x.put("merged", p.merged == null ? null : p.merged.at);
            x.put("outcome", p.outcome);
            prs.add(x);
            lines.add("PR " + (p.number == null ? "(not recorded yet)" : "#" + p.number) + " " + p.branch + " -> " + p.target
                    + (p.merged != null ? ", merged " + p.merged.at : ""));
        }
        m.put("prs", prs);
        if (s.fix != null) {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("phase", s.fix.phase);
            x.put("n", s.fix.n);
            x.put("startedAt", s.fix.startedAt);
            x.put("returnTo", s.fix.returnTo == null ? null : s.fix.returnTo.branch);
            m.put("fix", x);
            lines.add("Fix pending on " + s.fix.phase + " (fix " + s.fix.n + ", since " + s.fix.startedAt + ")");
        } else {
            m.put("fix", null);
        }
        FeatureState.RedUntil red = s.contract == null ? null : s.contract.redUntil;
        if (red != null) {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("task", red.task);
            x.put("since", red.since);
            x.put("reason", red.reason);
            m.put("redUntil", x);
            lines.add("Red until " + red.task + " (since " + red.since + "): " + red.reason);
        } else {
            m.put("redUntil", null);
        }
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
