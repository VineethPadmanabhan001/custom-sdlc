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
 *
 * <p>The two requirement tracks are scored apart (slice 2, design section 14.3). {@link #grade} scores the functional
 * questions only (a question with no {@code track}, or {@code functional}), so a run with no technical question grades as
 * before. {@link #gradeTechnical} scores the technical questions against the {@link TechnicalKey}: recall, the issues only
 * a microskill can surface, the answerer, and false alarms (a question the inputs already answer). The technical track has
 * no pass mark until one is set from its first baseline run ({@link Marks}).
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
        List<Question> qs = questions == null ? List.of() : functional(questions.questions);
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

    /** The questions of the functional track: no {@code track}, or {@code functional}. */
    public static List<Question> functional(List<Question> questions) {
        return questions.stream().filter(q -> !Question.TECHNICAL.equals(q.track())).toList();
    }

    /** The questions of the technical track. */
    public static List<Question> technical(List<Question> questions) {
        return questions.stream().filter(q -> Question.TECHNICAL.equals(q.track())).toList();
    }

    // ---- the technical track ----

    /**
     * The technical track's pass mark: a recall it must reach and a number of false alarms it must stay within, each
     * absent until set from the first baseline run (design section 14.3; D-063's marks were set the same way). The grade
     * command takes them as {@code --technical-min-recall} and {@code --technical-max-false-alarms}.
     */
    public record Marks(Double minRecall, Integer maxFalseAlarms) {

        public static Marks none() {
            return new Marks(null, null);
        }

        /** Checks the values: a recall from 0 to 1, a count of 0 or more. */
        public static Marks of(Double minRecall, Integer maxFalseAlarms) {
            if (minRecall != null && (minRecall.isNaN() || minRecall < 0 || minRecall > 1)) {
                throw aisdlc.core.AisdlcException.usage("--technical-min-recall must be from 0 to 1, for example 0.8");
            }
            if (maxFalseAlarms != null && maxFalseAlarms < 0) {
                throw aisdlc.core.AisdlcException.usage("--technical-max-false-alarms cannot be negative");
            }
            return new Marks(minRecall, maxFalseAlarms);
        }

        public boolean isSet() {
            return minRecall != null || maxFalseAlarms != null;
        }
    }

    /**
     * @param questionIds        the technical questions that match the issue
     * @param sourceConfirmedIds those of them whose refs name one of the issue's chunks or notes
     * @param answererIds        those of them sent to one of the issue's expected answerers
     */
    public record TechIssueResult(TechnicalKey.Issue issue, List<String> questionIds, List<String> sourceConfirmedIds,
                                  List<String> answererIds) {
        public boolean raised() {
            return !questionIds.isEmpty();
        }

        /** True when the issue was raised and at least one of its questions went to an expected answerer. */
        public boolean answererAsExpected() {
            return !answererIds.isEmpty();
        }
    }

    /**
     * @param issueIds           the seeded technical issues the question matches
     * @param answeredIds        the already-answered entries it matches
     * @param functionalIssueIds the functional key's issues it matches (a technical question that repeats the functional
     *                           track; listed, not counted)
     */
    public record TechQuestionResult(Question question, List<String> issueIds, List<String> answeredIds,
                                     List<Integer> functionalIssueIds) {
        /** Asks what the inputs already answer, and matches no issue. */
        public boolean falseAlarm() {
            return issueIds.isEmpty() && !answeredIds.isEmpty();
        }

        /** Matches no issue and nothing already answered: for a human to judge (R-12). */
        public boolean neither() {
            return issueIds.isEmpty() && answeredIds.isEmpty();
        }
    }

    /** One already-answered entry and the technical questions that asked it anyway (false alarms: they match no issue). */
    public record AnsweredResult(TechnicalKey.Answered answered, List<String> questionIds) {
    }

    /**
     * The technical track's score.
     *
     * @param keyFile the technical key's file name; null when none was given, and then nothing is graded: the technical
     *                questions are only listed
     */
    public record Technical(String keyFile, List<TechIssueResult> issues, List<TechQuestionResult> questions,
                            List<AnsweredResult> answered, Marks marks, List<String> notes) {

        public boolean graded() {
            return keyFile != null;
        }

        public int raisedCount() {
            return (int) issues.stream().filter(TechIssueResult::raised).count();
        }

        public double recall() {
            return issues.isEmpty() ? 0.0 : Math.round(1000.0 * raisedCount() / issues.size()) / 1000.0;
        }

        public List<TechIssueResult> knowledgeOnly() {
            return issues.stream().filter(i -> i.issue().knowledgeOnly()).toList();
        }

        public List<TechIssueResult> fromInputs() {
            return issues.stream().filter(i -> !i.issue().knowledgeOnly()).toList();
        }

        public int answererAsExpectedCount() {
            return (int) issues.stream().filter(i -> i.raised() && i.answererAsExpected()).count();
        }

        public List<TechQuestionResult> matchingAnIssue() {
            return questions.stream().filter(q -> !q.issueIds().isEmpty()).toList();
        }

        public List<TechQuestionResult> falseAlarms() {
            return questions.stream().filter(TechQuestionResult::falseAlarm).toList();
        }

        public List<TechQuestionResult> neither() {
            return questions.stream().filter(TechQuestionResult::neither).toList();
        }

        /** Questions that match no technical issue but do match a functional issue. */
        public List<TechQuestionResult> repeatingFunctional() {
            return questions.stream().filter(q -> q.issueIds().isEmpty() && !q.functionalIssueIds().isEmpty()).toList();
        }

        /** True or false against the marks that are set; null when no mark is set, or nothing is graded. */
        public Boolean meetsMark() {
            if (!graded() || !marks.isSet()) {
                return null;
            }
            boolean ok = marks.minRecall() == null || recall() + 1e-9 >= marks.minRecall();
            return ok && (marks.maxFalseAlarms() == null || falseAlarms().size() <= marks.maxFalseAlarms());
        }

        public Map<String, Integer> byAnswerer() {
            return count(q -> q.answerer == null ? "(none)" : q.answerer);
        }

        public Map<String, Integer> byBlocking() {
            return count(q -> q.blocking ? "blocking" : "non-blocking");
        }

        public Map<String, Integer> byStakes() {
            return count(q -> q.stakes == null ? "(none)" : q.stakes);
        }

        private Map<String, Integer> count(java.util.function.Function<Question, String> f) {
            Map<String, Integer> m = new TreeMap<>();
            for (TechQuestionResult q : questions) {
                m.merge(f.apply(q.question()), 1, Integer::sum);
            }
            return m;
        }
    }

    /**
     * Scores the technical questions of a run.
     *
     * @param key           the technical key; null to list the questions without grading them
     * @param keyFile       the key's file name (ignored without a key)
     * @param questions     the technical questions ({@link #technical})
     * @param functionalKey the functional key, to show which technical questions repeat a functional issue; may be null
     */
    public static Technical gradeTechnical(TechnicalKey key, String keyFile, List<Question> questions, AnswerKey functionalKey,
                                           Marks marks, List<String> notes) {
        List<String> allNotes = new ArrayList<>(notes);
        Marks m = marks == null ? Marks.none() : marks;
        List<TechQuestionResult> results = new ArrayList<>();
        if (key == null) {
            allNotes.add("no technical key was given (--technical-key): the " + questions.size()
                    + " technical question(s) are listed, not graded");
            for (Question q : questions) {
                results.add(new TechQuestionResult(q, List.of(), List.of(), List.of()));
            }
            return new Technical(null, List.of(), results, List.of(), m, allNotes);
        }
        if (questions.isEmpty()) {
            allNotes.add("questions.json holds no technical question: no technical issue counts as raised");
        }
        Map<String, List<String>> byIssue = new LinkedHashMap<>();
        Map<String, List<String>> confirmed = new LinkedHashMap<>();
        Map<String, List<String>> rightAnswerer = new LinkedHashMap<>();
        Map<String, List<String>> byAnswered = new LinkedHashMap<>();
        for (Question q : questions) {
            String text = matchText(q);
            List<String> issueIds = new ArrayList<>();
            for (TechnicalKey.Issue issue : key.issues()) {
                if (!issue.matches(text)) {
                    continue;
                }
                issueIds.add(issue.id());
                byIssue.computeIfAbsent(issue.id(), k -> new ArrayList<>()).add(q.id);
                if (namesSource(q, issue)) {
                    confirmed.computeIfAbsent(issue.id(), k -> new ArrayList<>()).add(q.id);
                }
                if (q.answerer != null && issue.answerers().contains(q.answerer)) {
                    rightAnswerer.computeIfAbsent(issue.id(), k -> new ArrayList<>()).add(q.id);
                }
            }
            List<String> answeredIds = new ArrayList<>();
            for (TechnicalKey.Answered a : key.answered()) {
                if (a.matches(text)) {
                    answeredIds.add(a.id());
                    if (issueIds.isEmpty()) { // a question that raises an issue is never a false alarm
                        byAnswered.computeIfAbsent(a.id(), k -> new ArrayList<>()).add(q.id);
                    }
                }
            }
            List<Integer> functionalIds = functionalKey == null ? List.of() : issuesFor(functionalKey, q);
            results.add(new TechQuestionResult(q, issueIds, answeredIds, functionalIds));
        }
        List<TechIssueResult> issueResults = new ArrayList<>();
        for (TechnicalKey.Issue issue : key.issues()) {
            issueResults.add(new TechIssueResult(issue, byIssue.getOrDefault(issue.id(), List.of()),
                    confirmed.getOrDefault(issue.id(), List.of()), rightAnswerer.getOrDefault(issue.id(), List.of())));
        }
        List<AnsweredResult> answered = new ArrayList<>();
        for (TechnicalKey.Answered a : key.answered()) {
            answered.add(new AnsweredResult(a, byAnswered.getOrDefault(a.id(), List.of())));
        }
        return new Technical(keyFile, issueResults, results, answered, m, allNotes);
    }

    /** True when the question's refs name one of the issue's chunks or notes. */
    private static boolean namesSource(Question q, TechnicalKey.Issue issue) {
        if (q.refs == null) {
            return false;
        }
        boolean chunk = q.refs.chunks != null && q.refs.chunks.stream().anyMatch(issue.chunks()::contains);
        boolean note = q.refs.notes != null && q.refs.notes.stream().anyMatch(issue.notes()::contains);
        return chunk || note;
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
