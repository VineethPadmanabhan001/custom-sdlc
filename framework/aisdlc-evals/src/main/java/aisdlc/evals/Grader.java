package aisdlc.evals;

import aisdlc.contract.Finding;
import aisdlc.contract.FindingsFile;
import aisdlc.questions.Question;
import aisdlc.questions.QuestionsFile;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Scores a run of batch grilling against the answer key. A question can match several issues; an issue is raised when
 * any question matches it. A question can also be about a known contract deviation (C1 to C5): its text matches the
 * deviation's rules, or it references a finding that the deviation check attributes to the deviation. Such a question is
 * on target, not unmatched. Questions that match neither an issue nor a deviation are listed for a human to judge and are
 * never counted as false alarms.
 */
public final class Grader {

    public record IssueResult(AnswerKey.Issue issue, List<String> questionIds, List<String> chunkConfirmedIds) {
        public boolean raised() {
            return !questionIds.isEmpty();
        }
    }

    /**
     * @param issueIds     the seeded issues the question matches
     * @param deviationIds the contract deviations (C1 to C5) the question is about, in key order
     */
    public record QuestionResult(Question question, List<Integer> issueIds, List<String> deviationIds) {
        public boolean aboutDeviation() {
            return !deviationIds.isEmpty();
        }
    }

    public record DeviationResult(AnswerKey.Deviation deviation, boolean covered, List<String> foundIds,
                                  List<String> missing) {
    }

    public record Result(String feature, String generatedAt, String keyFile, List<String> notes,
                         List<IssueResult> issues, List<QuestionResult> questions, List<DeviationResult> deviations,
                         boolean findingsFound, CostReader.Cost cost) {

        public int raisedCount() {
            return (int) issues.stream().filter(IssueResult::raised).count();
        }

        public double recall() {
            return issues.isEmpty() ? 0.0 : Math.round(1000.0 * raisedCount() / issues.size()) / 1000.0;
        }

        /** Questions that match no issue and are not about a deviation either. */
        public List<QuestionResult> unmatched() {
            return questions.stream().filter(q -> q.issueIds().isEmpty() && q.deviationIds().isEmpty()).toList();
        }

        /** Questions that match no issue, whether or not they are about a deviation. */
        public List<QuestionResult> withoutIssue() {
            return questions.stream().filter(q -> q.issueIds().isEmpty()).toList();
        }

        /** Questions about at least one contract deviation (some of them also match an issue). */
        public List<QuestionResult> aboutDeviations() {
            return questions.stream().filter(QuestionResult::aboutDeviation).toList();
        }

        public int deviationsCovered() {
            return (int) deviations.stream().filter(DeviationResult::covered).count();
        }

        public Map<String, Integer> countBy(java.util.function.Function<Question, String> f) {
            Map<String, Integer> m = new TreeMap<>();
            for (QuestionResult q : questions) {
                m.merge(f.apply(q.question()), 1, Integer::sum);
            }
            return m;
        }

        public Map<String, Integer> byAnswerer() {
            return countBy(q -> q.answerer == null ? "(none)" : q.answerer);
        }

        public Map<String, Integer> byBlocking() {
            return countBy(q -> q.blocking ? "blocking" : "non-blocking");
        }

        public Map<String, Integer> byStakes() {
            return countBy(q -> q.stakes == null ? "(none)" : q.stakes);
        }
    }

    private Grader() {
    }

    /** The text a question is matched on: its question and its why. */
    public static String matchText(Question q) {
        return AnswerKey.normalize((q.question == null ? "" : q.question) + "\n" + (q.why == null ? "" : q.why));
    }

    /** Which issues of the key the question matches. */
    public static List<Integer> issuesFor(AnswerKey key, Question q) {
        String text = matchText(q);
        List<Integer> ids = new ArrayList<>();
        for (AnswerKey.Issue issue : key.issues()) {
            if (issue.matches(text)) {
                ids.add(issue.id());
            }
        }
        return ids;
    }

    /**
     * Which deviations the question is about: those whose match rules hit its text, and those that the deviation check
     * attributes to a finding the question references (refs.findings).
     *
     * @param devResults the outcome of {@link #checkDeviation} for each deviation of the key
     */
    public static List<String> deviationsFor(List<DeviationResult> devResults, Question q) {
        String text = matchText(q);
        List<String> refs = q.refs == null || q.refs.findings == null ? List.of() : q.refs.findings;
        List<String> ids = new ArrayList<>();
        for (DeviationResult d : devResults) {
            if (d.deviation().matches(text) || d.foundIds().stream().anyMatch(refs::contains)) {
                ids.add(d.deviation().id());
            }
        }
        return ids;
    }

    /**
     * @param questions null when there is no questions.json (counted as an empty run)
     * @param findings  null when there is no findings.json
     * @param cost      null when no CLI output was given
     */
    public static Result grade(AnswerKey key, QuestionsFile questions, FindingsFile findings, CostReader.Cost cost,
                               String feature, String generatedAt, String keyFile, List<String> notes) {
        List<String> allNotes = new ArrayList<>(notes);
        if (questions == null) {
            allNotes.add("questions.json was not found: the run counts as empty");
        }
        if (findings == null) {
            allNotes.add("findings.json was not found: no deviation counts as covered");
        }
        List<Question> qs = questions == null ? List.of() : questions.questions;
        Map<Integer, List<String>> byIssue = new LinkedHashMap<>();
        Map<Integer, List<String>> confirmed = new LinkedHashMap<>();
        List<DeviationResult> devResults = new ArrayList<>();
        for (AnswerKey.Deviation d : key.deviations()) {
            devResults.add(checkDeviation(d, findings));
        }
        List<QuestionResult> results = new ArrayList<>();
        for (Question q : qs) {
            List<Integer> ids = issuesFor(key, q);
            results.add(new QuestionResult(q, ids, deviationsFor(devResults, q)));
            for (int id : ids) {
                byIssue.computeIfAbsent(id, k -> new ArrayList<>()).add(q.id);
                AnswerKey.Issue issue = key.issues().stream().filter(i -> i.id() == id).findFirst().orElseThrow();
                if (q.refs != null && q.refs.chunks != null && q.refs.chunks.stream().anyMatch(issue.chunks()::contains)) {
                    confirmed.computeIfAbsent(id, k -> new ArrayList<>()).add(q.id);
                }
            }
        }
        List<IssueResult> issueResults = new ArrayList<>();
        for (AnswerKey.Issue issue : key.issues()) {
            issueResults.add(new IssueResult(issue, byIssue.getOrDefault(issue.id(), List.of()),
                    confirmed.getOrDefault(issue.id(), List.of())));
        }
        return new Result(feature, generatedAt, keyFile, allNotes, issueResults, results, devResults, findings != null, cost);
    }

    static DeviationResult checkDeviation(AnswerKey.Deviation d, FindingsFile findings) {
        List<String> found = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (AnswerKey.Expect e : d.expect()) {
            Finding hit = null;
            if (findings != null) {
                for (Finding f : findings.findings) {
                    if (!Finding.RESOLVED.equals(f.status) && e.kind().equals(f.kind) && mentions(f, e.contains())) {
                        hit = f;
                        break;
                    }
                }
            }
            if (hit != null) {
                found.add(hit.id);
            } else {
                missing.add(e.kind() + " " + e.contains());
            }
        }
        return new DeviationResult(d, missing.isEmpty(), found, missing);
    }

    private static boolean mentions(Finding f, String text) {
        String t = text.toLowerCase(Locale.ROOT);
        return contains(f.design == null ? null : f.design.rowKey, t)
                || contains(f.contract == null ? null : f.contract.pointer, t)
                || contains(f.message, t);
    }

    private static boolean contains(String haystack, String lowerNeedle) {
        return haystack != null && haystack.toLowerCase(Locale.ROOT).contains(lowerNeedle);
    }
}
