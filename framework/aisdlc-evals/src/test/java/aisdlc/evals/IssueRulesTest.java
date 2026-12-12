package aisdlc.evals;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.questions.Question;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The match rules of each seeded issue, against reasonable questions and against questions about other issues. */
class IssueRulesTest {

    private static final AnswerKey KEY = AnswerKey.load(Samples.KEY);

    private static Question q(String text, String why) {
        return Samples.question("GQ-999", text, why, "developer", false, "low");
    }

    @Test
    void aReasonableQuestionMatchesItsOwnIssue() {
        List<String> failures = new ArrayList<>();
        for (int issue = 1; issue <= 16; issue++) {
            String[][] wordings = Samples.REASONABLE.get(issue);
            for (int w = 0; w < wordings.length; w++) {
                List<Integer> hit = Grader.issuesFor(KEY, q(wordings[w][0], wordings[w][1]));
                if (!hit.contains(issue)) {
                    failures.add("issue " + issue + " wording " + w + " matched " + hit);
                }
            }
        }
        assertThat(failures).isEmpty();
    }

    @Test
    void aQuestionAboutOneIssueMatchesNoOtherIssue() {
        List<String> failures = new ArrayList<>();
        for (int issue = 1; issue <= 16; issue++) {
            String[][] wordings = Samples.REASONABLE.get(issue);
            for (int w = 0; w < wordings.length; w++) {
                List<Integer> hit = Grader.issuesFor(KEY, q(wordings[w][0], wordings[w][1]));
                List<Integer> others = new ArrayList<>(hit);
                others.remove(Integer.valueOf(issue));
                if (!others.isEmpty()) {
                    failures.add("issue " + issue + " wording " + w + " also matched " + others);
                }
            }
        }
        assertThat(failures).isEmpty();
    }

    @Test
    void eachIssueRejectsEveryReasonableQuestionOfEveryOtherIssue() {
        for (AnswerKey.Issue issue : KEY.issues()) {
            for (int other = 1; other <= 16; other++) {
                if (other == issue.id()) {
                    continue;
                }
                for (String[] w : Samples.REASONABLE.get(other)) {
                    assertThat(issue.matches(Grader.matchText(q(w[0], w[1]))))
                            .as("issue " + issue.id() + " must not match a question about issue " + other + ": " + w[0])
                            .isFalse();
                }
            }
        }
    }

    @Test
    void questionsAboutNothingSeededMatchNoIssue() {
        for (String[] w : Samples.UNRELATED) {
            assertThat(Grader.issuesFor(KEY, q(w[0], w[1]))).as(w[0]).isEmpty();
        }
    }

    @Test
    void theRecommendedAnswerIsNotSearched() {
        Question x = q("Which log level should the audit logger use?", "Logs.");
        x.recommended = "Skip the Payment Service call without the orders.payment.read scope.";
        assertThat(Grader.issuesFor(KEY, x)).isEmpty();
    }

    @Test
    void theWhyIsSearchedAsWellAsTheQuestion() {
        Question x = q("Is this acceptable?", "The audit record is written after the response is returned.");
        assertThat(Grader.issuesFor(KEY, x)).containsExactly(14);
    }

    @Test
    void aQuestionCanMatchSeveralIssues() {
        Question x = q("Should createdAt use UTC, and should the audit record be written before the response?", "Two things at once.");
        assertThat(Grader.issuesFor(KEY, x)).containsExactlyInAnyOrder(5, 14);
    }

    @Test
    void matchingIsNotCaseSensitiveExceptForCsTerms() {
        assertThat(Grader.issuesFor(KEY, q("WHAT TIME ZONE FOR CREATEDAT?", "x"))).containsExactly(5);
        // enum values of the carrier: RETURNED in capitals is the status, the word returned is not
        assertThat(Grader.issuesFor(KEY, q("What status is derived for RETURNED?", "x"))).containsExactly(2);
        assertThat(Grader.issuesFor(KEY, q("What status is derived for what the carrier returned?", "x"))).isEmpty();
    }

    @Test
    void aStatusCodeRuleNeedsTheCodeNotAnyLetter() {
        assertThat(Grader.issuesFor(KEY, q("Is there a status D in table 5.1?", "x"))).containsExactly(1);
        assertThat(Grader.issuesFor(KEY, q("What is the day and date of the release?", "The flow is not clear."))).isEmpty();
    }
}
