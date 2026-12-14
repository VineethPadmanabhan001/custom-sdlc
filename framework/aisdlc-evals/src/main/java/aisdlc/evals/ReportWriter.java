package aisdlc.evals;

import aisdlc.questions.Question;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Turns a {@link Grader.Result} into {@code report.json} content and {@code report.md} text. With a {@link Grader.Technical}
 * the technical track is added beside the functional one, scored apart: a {@code technical} block at the end of
 * {@code report.json}, one line in the summary and a last section in {@code report.md}. Without one, both files are exactly
 * as they were before slice 2.
 */
public final class ReportWriter {

    private ReportWriter() {
    }

    public static Map<String, Object> toMap(Grader.Result r) {
        return toMap(r, null);
    }

    /** As {@link #toMap(Grader.Result)}, with the technical track when {@code t} is not null. */
    public static Map<String, Object> toMap(Grader.Result r, Grader.Technical t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("schema", 1);
        m.put("feature", r.feature());
        m.put("generatedAt", r.generatedAt());
        m.put("answerKey", r.keyFile());

        Map<String, Object> s = new LinkedHashMap<>();
        s.put("issues", r.issues().size());
        s.put("issuesRaised", r.raisedCount());
        s.put("recall", r.recall());
        s.put("questions", r.questions().size());
        s.put("questionsMatchingAnIssue", r.questions().size() - r.withoutIssue().size());
        s.put("questionsMatchingNoIssue", r.withoutIssue().size());
        s.put("questionsAboutDeviations", r.aboutDeviations().size());
        s.put("questionsMatchingNeither", r.unmatched().size());
        s.put("deviations", r.deviations().size());
        s.put("deviationsCovered", r.deviationsCovered());
        m.put("summary", s);

        List<Object> issues = new ArrayList<>();
        for (Grader.IssueResult i : r.issues()) {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("id", i.issue().id());
            e.put("title", i.issue().title());
            e.put("category", i.issue().category());
            e.put("chunks", i.issue().chunks());
            e.put("raised", i.raised());
            e.put("questions", i.questionIds());
            e.put("chunkConfirmedQuestions", i.chunkConfirmedIds());
            issues.add(e);
        }
        m.put("issues", issues);
        m.put("missed", r.issues().stream().filter(i -> !i.raised()).map(i -> i.issue().id()).toList());

        List<Object> qs = new ArrayList<>();
        for (Grader.QuestionResult q : r.questions()) {
            qs.add(questionMap(q, true));
        }
        m.put("questions", qs);
        m.put("unmatchedQuestions", r.unmatched().stream().map(q -> q.question().id).toList());
        m.put("deviationQuestions", r.aboutDeviations().stream().map(q -> q.question().id).toList());

        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("byAnswerer", r.byAnswerer());
        counts.put("byBlocking", r.byBlocking());
        counts.put("byStakes", r.byStakes());
        m.put("counts", counts);

        List<Object> devs = new ArrayList<>();
        for (Grader.DeviationResult d : r.deviations()) {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("id", d.deviation().id());
            e.put("title", d.deviation().title());
            e.put("covered", d.covered());
            e.put("findings", d.foundIds());
            e.put("missing", d.missing());
            devs.add(e);
        }
        m.put("deviations", devs);
        m.put("cost", r.cost() == null ? null : r.cost().toMap());
        m.put("notes", r.notes());
        if (t != null) {
            m.put("technical", technicalMap(t));
        }
        return m;
    }

    private static Map<String, Object> technicalMap(Grader.Technical t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("answerKey", t.keyFile());
        m.put("graded", t.graded());
        Map<String, Object> s = new LinkedHashMap<>();
        if (t.graded()) {
            s.put("issues", t.issues().size());
            s.put("issuesRaised", t.raisedCount());
            s.put("recall", t.recall());
            s.put("knowledgeOnlyIssues", t.knowledgeOnly().size());
            s.put("knowledgeOnlyRaised", t.knowledgeOnly().stream().filter(Grader.TechIssueResult::raised).count());
            s.put("otherIssues", t.fromInputs().size());
            s.put("otherRaised", t.fromInputs().stream().filter(Grader.TechIssueResult::raised).count());
            s.put("raisedWithTheExpectedAnswerer", t.answererAsExpectedCount());
        }
        s.put("questions", t.questions().size());
        if (t.graded()) {
            s.put("questionsMatchingAnIssue", t.matchingAnIssue().size());
            s.put("falseAlarms", t.falseAlarms().size());
            s.put("questionsMatchingNeither", t.neither().size());
            s.put("questionsRepeatingAFunctionalIssue", t.repeatingFunctional().size());
        }
        m.put("summary", s);
        Map<String, Object> mark = new LinkedHashMap<>();
        mark.put("minRecall", t.marks().minRecall());
        mark.put("maxFalseAlarms", t.marks().maxFalseAlarms());
        mark.put("meets", t.meetsMark());
        m.put("passMark", mark);
        if (t.graded()) {
            List<Object> issues = new ArrayList<>();
            for (Grader.TechIssueResult i : t.issues()) {
                Map<String, Object> e = new LinkedHashMap<>();
                e.put("id", i.issue().id());
                e.put("title", i.issue().title());
                e.put("category", i.issue().category());
                e.put("skill", i.issue().skill());
                e.put("knowledgeOnly", i.issue().knowledgeOnly());
                e.put("answerers", i.issue().answerers());
                e.put("chunks", i.issue().chunks());
                e.put("notes", i.issue().notes());
                e.put("raised", i.raised());
                e.put("questions", i.questionIds());
                e.put("sourceConfirmedQuestions", i.sourceConfirmedIds());
                e.put("questionsToTheExpectedAnswerer", i.answererIds());
                issues.add(e);
            }
            m.put("issues", issues);
            m.put("missed", t.issues().stream().filter(i -> !i.raised()).map(i -> i.issue().id()).toList());
            List<Object> answered = new ArrayList<>();
            for (Grader.AnsweredResult a : t.answered()) {
                Map<String, Object> e = new LinkedHashMap<>();
                e.put("id", a.answered().id());
                e.put("title", a.answered().title());
                e.put("skill", a.answered().skill());
                e.put("answeredBy", a.answered().answeredBy());
                e.put("askedBy", a.questionIds());
                answered.add(e);
            }
            m.put("alreadyAnswered", answered);
        }
        List<Object> qs = new ArrayList<>();
        for (Grader.TechQuestionResult q : t.questions()) {
            Map<String, Object> e = questionMap(q.question());
            e.put("notes", q.question().refs == null ? List.of() : q.question().refs.notes);
            if (t.graded()) {
                e.put("issues", q.issueIds());
                e.put("alreadyAnswered", q.answeredIds());
                e.put("functionalIssues", q.functionalIssueIds());
            }
            qs.add(e);
        }
        m.put("questions", qs);
        if (t.graded()) {
            m.put("falseAlarmQuestions", t.falseAlarms().stream().map(q -> q.question().id).toList());
            m.put("unmatchedQuestions", t.neither().stream().map(q -> q.question().id).toList());
        }
        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("byAnswerer", t.byAnswerer());
        counts.put("byBlocking", t.byBlocking());
        counts.put("byStakes", t.byStakes());
        m.put("counts", counts);
        m.put("notes", t.notes());
        return m;
    }

    /** A question's own fields, as in the functional list. */
    private static Map<String, Object> questionMap(Question x) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("id", x.id);
        e.put("round", x.round);
        e.put("answerer", x.answerer);
        e.put("blocking", x.blocking);
        e.put("stakes", x.stakes);
        e.put("chunks", x.refs == null ? List.of() : x.refs.chunks);
        e.put("question", x.question);
        e.put("why", x.why);
        return e;
    }

    private static Map<String, Object> questionMap(Grader.QuestionResult q, boolean withIssues) {
        Question x = q.question();
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("id", x.id);
        e.put("round", x.round);
        e.put("answerer", x.answerer);
        e.put("blocking", x.blocking);
        e.put("stakes", x.stakes);
        e.put("chunks", x.refs == null ? List.of() : x.refs.chunks);
        e.put("question", x.question);
        e.put("why", x.why);
        if (withIssues) {
            e.put("issues", q.issueIds());
            e.put("deviations", q.deviationIds());
        }
        return e;
    }

    public static String toMarkdown(Grader.Result r) {
        return toMarkdown(r, null);
    }

    /** As {@link #toMarkdown(Grader.Result)}, with the technical track when {@code t} is not null. */
    public static String toMarkdown(Grader.Result r, Grader.Technical t) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Batch grilling eval: ").append(r.feature()).append("\n\n");
        sb.append("Generated: ").append(r.generatedAt()).append("  \n");
        sb.append("Answer key: ").append(r.keyFile()).append("\n\n");

        int total = r.issues().size();
        sb.append("## Summary\n\n");
        sb.append("- Recall: **").append(r.raisedCount()).append(" of ").append(total).append("** seeded issues raised (")
                .append(percent(r.recall())).append(")\n");
        sb.append("- Questions written: ").append(r.questions().size()).append(", of which ")
                .append(r.questions().size() - r.withoutIssue().size()).append(" match a seeded issue, and of which ")
                .append(r.aboutDeviations().size()).append(" ask about contract deviations (some do both); ")
                .append(r.unmatched().size()).append(" match neither (for a human to judge, not counted as false alarms)\n");
        sb.append("- Contract deviations still covered by findings.json: ").append(r.deviationsCovered()).append(" of ")
                .append(r.deviations().size()).append("\n");
        if (t != null) {
            sb.append("- Technical track, scored apart (see its section at the end): ").append(technicalLine(t)).append("\n");
        }
        sb.append("- Cost: ").append(costLine(r.cost())).append("\n");
        if (!r.notes().isEmpty()) {
            sb.append("\nNotes:\n\n");
            for (String n : r.notes()) {
                sb.append("- ").append(n).append("\n");
            }
        }

        sb.append("\n## Seeded issues\n\n");
        sb.append("| # | Category | Issue | Raised | Questions |\n|---|---|---|---|---|\n");
        for (Grader.IssueResult i : r.issues()) {
            sb.append("| ").append(i.issue().id()).append(" | ").append(cell(i.issue().category())).append(" | ")
                    .append(cell(i.issue().title())).append(" | ").append(i.raised() ? "yes" : "**no**").append(" | ")
                    .append(String.join(", ", i.questionIds())).append(" |\n");
        }

        sb.append("\n## Issues missed\n\n");
        List<Grader.IssueResult> missed = r.issues().stream().filter(i -> !i.raised()).toList();
        if (missed.isEmpty()) {
            sb.append("None.\n");
        } else {
            for (Grader.IssueResult i : missed) {
                sb.append("- ").append(i.issue().id()).append(". ").append(i.issue().title()).append(" (")
                        .append(String.join(", ", i.issue().chunks())).append(")\n");
            }
        }

        sb.append("\n## Questions about contract deviations\n\n");
        sb.append("These ask about a known difference between the design and the contract (C1 to C5): the text matches the "
                + "deviation's rules, or the question refers to a finding that the deviation check attributes to it. "
                + "They are on target and are not counted as false alarms.\n\n");
        List<Grader.QuestionResult> deviationQs = r.aboutDeviations();
        if (deviationQs.isEmpty()) {
            sb.append("None.\n");
        } else {
            for (Grader.QuestionResult q : deviationQs) {
                Question x = q.question();
                sb.append("- **").append(x.id).append("** (").append(String.join(", ", q.deviationIds())).append("; ")
                        .append(x.answerer).append(", ").append(x.blocking ? "blocking" : "non-blocking")
                        .append(", stakes ").append(x.stakes).append(")\n");
                sb.append("  - Question: ").append(oneLine(x.question)).append("\n");
            }
        }

        sb.append("\n## Questions that match no seeded issue and no deviation\n\n");
        sb.append("These may be false alarms or real findings the key does not hold. A human judges each one.\n\n");
        List<Grader.QuestionResult> unmatched = r.unmatched();
        if (unmatched.isEmpty()) {
            sb.append("None.\n");
        } else {
            for (Grader.QuestionResult q : unmatched) {
                Question x = q.question();
                sb.append("- **").append(x.id).append("** (").append(x.answerer).append(", ")
                        .append(x.blocking ? "blocking" : "non-blocking").append(", stakes ").append(x.stakes)
                        .append("; chunks: ").append(x.refs == null ? "" : String.join(", ", x.refs.chunks)).append(")\n");
                sb.append("  - Question: ").append(oneLine(x.question)).append("\n");
                sb.append("  - Why: ").append(oneLine(x.why)).append("\n");
            }
        }

        sb.append("\n## Questions that matched\n\n");
        List<Grader.QuestionResult> matched = r.questions().stream().filter(q -> !q.issueIds().isEmpty()).toList();
        if (matched.isEmpty()) {
            sb.append("None.\n");
        } else {
            sb.append("| Question | Issues | Answerer | Blocking | Stakes |\n|---|---|---|---|---|\n");
            for (Grader.QuestionResult q : matched) {
                Question x = q.question();
                sb.append("| ").append(x.id).append(" | ")
                        .append(q.issueIds().stream().map(String::valueOf).collect(Collectors.joining(", "))).append(" | ")
                        .append(x.answerer).append(" | ").append(x.blocking ? "yes" : "no").append(" | ").append(x.stakes)
                        .append(" |\n");
            }
        }

        sb.append("\n## Counts\n\n");
        sb.append("- By answerer: ").append(countLine(r.byAnswerer())).append("\n");
        sb.append("- By blocking: ").append(countLine(r.byBlocking())).append("\n");
        sb.append("- By stakes: ").append(countLine(r.byStakes())).append("\n");

        sb.append("\n## Contract deviations\n\n");
        sb.append("| # | Deviation | Covered | Findings | Missing |\n|---|---|---|---|---|\n");
        for (Grader.DeviationResult d : r.deviations()) {
            sb.append("| ").append(d.deviation().id()).append(" | ").append(cell(d.deviation().title())).append(" | ")
                    .append(d.covered() ? "yes" : "**no**").append(" | ").append(String.join(", ", d.foundIds()))
                    .append(" | ").append(cell(String.join("; ", d.missing()))).append(" |\n");
        }

        sb.append("\n## Cost\n\n");
        if (r.cost() == null) {
            sb.append("No CLI output was given (`--cli-output`).\n");
        } else {
            CostReader.Cost c = r.cost();
            sb.append("- Premium requests: ").append(val(c.premiumRequests())).append("\n");
            sb.append("- AI credits: ").append(val(c.aiCredits())).append("\n");
            sb.append("- Models: ").append(c.models().isEmpty() ? "not found" : String.join(", ", c.models())).append("\n");
            sb.append("- Tokens: input ").append(val(c.inputTokens())).append(", output ").append(val(c.outputTokens()))
                    .append(", cache read ").append(val(c.cacheReadTokens())).append(", cache write ")
                    .append(val(c.cacheWriteTokens())).append(", reasoning ").append(val(c.reasoningTokens()))
                    .append(c.tokenSource() == null ? "" : " (from " + c.tokenSource() + ")").append("\n");
            sb.append("- API time: ").append(val(c.apiDurationMs())).append(" ms, session time: ")
                    .append(val(c.sessionDurationMs())).append(" ms\n");
            sb.append("- Read ").append(c.objectsRead()).append(" JSON objects from ").append(String.join(", ", c.files()))
                    .append("\n");
            for (String n : c.notes()) {
                sb.append("- Note: ").append(n).append("\n");
            }
        }
        if (t != null) {
            technicalMarkdown(sb, t);
        }
        return sb.toString();
    }

    /** The one-line summary of the technical track (also printed by the grade command). */
    public static String technicalLine(Grader.Technical t) {
        if (!t.graded()) {
            return t.questions().size() + " question(s), not graded (no technical key)";
        }
        long kRaised = t.knowledgeOnly().stream().filter(Grader.TechIssueResult::raised).count();
        return "recall " + t.raisedCount() + " of " + t.issues().size() + " (" + percent(t.recall()) + "), knowledge-only "
                + kRaised + " of " + t.knowledgeOnly().size() + "; questions " + t.questions().size() + ", false alarms "
                + t.falseAlarms().size() + ", matching neither " + t.neither().size() + "; pass mark " + markLine(t);
    }

    private static String markLine(Grader.Technical t) {
        if (!t.marks().isSet()) {
            return "none yet (set after the first baseline run)";
        }
        List<String> parts = new ArrayList<>();
        if (t.marks().minRecall() != null) {
            parts.add("recall at least " + percent(t.marks().minRecall()));
        }
        if (t.marks().maxFalseAlarms() != null) {
            parts.add("at most " + t.marks().maxFalseAlarms() + " false alarm(s)");
        }
        Boolean meets = t.meetsMark();
        return String.join(" and ", parts) + (meets == null ? "" : meets ? ": met" : ": **not met**");
    }

    private static void technicalMarkdown(StringBuilder sb, Grader.Technical t) {
        sb.append("\n## Technical track\n\n");
        sb.append("Scored apart from the functional track above (design section 14.3): only questions with track "
                + "`technical` count here, and the functional figures above leave them out.\n\n");
        if (!t.graded()) {
            sb.append("No technical key was given (`--technical-key`), so these ").append(t.questions().size())
                    .append(" question(s) are listed, not graded.\n\n");
            for (Grader.TechQuestionResult q : t.questions()) {
                questionLines(sb, q.question());
            }
            technicalNotes(sb, t);
            return;
        }
        long kRaised = t.knowledgeOnly().stream().filter(Grader.TechIssueResult::raised).count();
        long oRaised = t.fromInputs().stream().filter(Grader.TechIssueResult::raised).count();
        sb.append("Answer key: ").append(t.keyFile()).append("\n\n");
        sb.append("- Recall: **").append(t.raisedCount()).append(" of ").append(t.issues().size())
                .append("** seeded technical issues raised (").append(percent(t.recall())).append(")\n");
        sb.append("- Issues only a microskill's Questions can surface: ").append(kRaised).append(" of ")
                .append(t.knowledgeOnly().size()).append(" raised (a run without the knowledge, the baseline, is expected "
                        + "to miss them); the others: ").append(oRaised).append(" of ").append(t.fromInputs().size())
                .append("\n");
        sb.append("- Raised with a question to the expected answerer: ").append(t.answererAsExpectedCount()).append(" of ")
                .append(t.raisedCount()).append("\n");
        sb.append("- Questions written: ").append(t.questions().size()).append(", of which ")
                .append(t.matchingAnIssue().size()).append(" match a seeded issue; ").append(t.falseAlarms().size())
                .append(" are false alarms (they ask what the inputs already answer); ").append(t.neither().size())
                .append(" match neither (for a human to judge); ").append(t.repeatingFunctional().size())
                .append(" of the rest repeat a functional issue\n");
        sb.append("- Pass mark: ").append(markLine(t)).append("\n");

        sb.append("\n### Technical issues\n\n");
        sb.append("| # | Category | Issue | Skill | Knowledge only | Raised | Expected answerer | Questions |\n"
                + "|---|---|---|---|---|---|---|---|\n");
        for (Grader.TechIssueResult i : t.issues()) {
            TechnicalKey.Issue x = i.issue();
            sb.append("| ").append(x.id()).append(" | ").append(cell(x.category())).append(" | ").append(cell(x.title()))
                    .append(" | ").append(x.skill() == null ? "" : x.skill()).append(" | ").append(x.knowledgeOnly() ? "yes" : "no")
                    .append(" | ").append(i.raised() ? "yes" : "**no**").append(" | ")
                    .append(String.join(", ", x.answerers())).append(i.raised() && !i.answererAsExpected() ? " (not asked)" : "")
                    .append(" | ").append(String.join(", ", i.questionIds())).append(" |\n");
        }

        sb.append("\n### Technical issues missed\n\n");
        List<Grader.TechIssueResult> missed = t.issues().stream().filter(i -> !i.raised()).toList();
        if (missed.isEmpty()) {
            sb.append("None.\n");
        } else {
            for (Grader.TechIssueResult i : missed) {
                List<String> where = new ArrayList<>(i.issue().notes());
                where.addAll(i.issue().chunks());
                if (i.issue().skill() != null) {
                    where.add("skill " + i.issue().skill());
                }
                sb.append("- ").append(i.issue().id()).append(". ").append(i.issue().title()).append(" (")
                        .append(String.join(", ", where)).append(")\n");
            }
        }

        sb.append("\n### False alarms: questions the inputs already answer\n\n");
        sb.append("Each asks a question that a note, a document or the design already answers, and matches no seeded "
                + "issue. The griller should have recorded the answer as an agreed technical requirement.\n\n");
        List<Grader.TechQuestionResult> alarms = t.falseAlarms();
        if (alarms.isEmpty()) {
            sb.append("None.\n");
        } else {
            for (Grader.TechQuestionResult q : alarms) {
                sb.append("- **").append(q.question().id).append("** (").append(String.join(", ", q.answeredIds()))
                        .append(")\n");
                sb.append("  - Question: ").append(oneLine(q.question().question)).append("\n");
            }
        }

        sb.append("\n### Technical questions that match no issue and nothing already answered\n\n");
        sb.append("These may be false alarms or real findings the key does not hold. A human judges each one.\n\n");
        List<Grader.TechQuestionResult> neither = t.neither();
        if (neither.isEmpty()) {
            sb.append("None.\n");
        } else {
            for (Grader.TechQuestionResult q : neither) {
                questionLines(sb, q.question());
                if (!q.functionalIssueIds().isEmpty()) {
                    sb.append("  - Repeats functional issue(s): ").append(q.functionalIssueIds().stream().map(String::valueOf)
                            .collect(Collectors.joining(", "))).append("\n");
                }
            }
        }

        sb.append("\n### Technical counts\n\n");
        sb.append("- By answerer: ").append(countLine(t.byAnswerer())).append("\n");
        sb.append("- By blocking: ").append(countLine(t.byBlocking())).append("\n");
        sb.append("- By stakes: ").append(countLine(t.byStakes())).append("\n");
        technicalNotes(sb, t);
    }

    private static void questionLines(StringBuilder sb, Question x) {
        List<String> refs = new ArrayList<>();
        if (x.refs != null) {
            refs.addAll(x.refs.chunks);
            refs.addAll(x.refs.notes);
        }
        sb.append("- **").append(x.id).append("** (").append(x.answerer).append(", ")
                .append(x.blocking ? "blocking" : "non-blocking").append(", stakes ").append(x.stakes)
                .append("; refs: ").append(String.join(", ", refs)).append(")\n");
        sb.append("  - Question: ").append(oneLine(x.question)).append("\n");
        sb.append("  - Why: ").append(oneLine(x.why)).append("\n");
    }

    private static void technicalNotes(StringBuilder sb, Grader.Technical t) {
        if (!t.notes().isEmpty()) {
            sb.append("\nNotes:\n\n");
            for (String n : t.notes()) {
                sb.append("- ").append(n).append("\n");
            }
        }
    }

    private static String costLine(CostReader.Cost c) {
        if (c == null) {
            return "not measured (no CLI output given)";
        }
        return "premium requests " + val(c.premiumRequests()) + ", tokens in/out " + val(c.inputTokens()) + "/"
                + val(c.outputTokens()) + ", model " + (c.models().isEmpty() ? "not found" : String.join(", ", c.models()));
    }

    private static String val(Object o) {
        if (o == null) {
            return "n/a";
        }
        if (o instanceof Double d && d == Math.rint(d)) {
            return String.valueOf(d.longValue());
        }
        return String.valueOf(o);
    }

    private static String percent(double recall) {
        return Math.round(recall * 1000.0) / 10.0 + "%";
    }

    private static String countLine(Map<String, Integer> m) {
        if (m.isEmpty()) {
            return "none";
        }
        return m.entrySet().stream().map(e -> e.getKey() + " " + e.getValue()).collect(Collectors.joining(", "));
    }

    private static String cell(String s) {
        return s == null ? "" : s.replace("|", "\\|").replace("\n", " ");
    }

    private static String oneLine(String s) {
        return s == null ? "" : s.replace("\r", "").replace("\n", " ").trim();
    }
}
