package aisdlc.evals;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.contract.FindingsFile;
import aisdlc.questions.Question;
import aisdlc.questions.Refs;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The match rules of the contract deviations C1 to C5, and how a question is tied to a deviation. */
class DeviationRulesTest {

    private static final AnswerKey KEY = AnswerKey.load(Samples.KEY);

    private static Question q(String text, String why) {
        return Samples.question("GQ-999", text, why, "developer", false, "low");
    }

    private static List<String> devs(Question x) {
        List<String> ids = new ArrayList<>();
        for (AnswerKey.Deviation d : KEY.deviations()) {
            if (d.matches(Grader.matchText(x))) {
                ids.add(d.id());
            }
        }
        return ids;
    }

    /** One or two reasonable questions for each deviation, written the way the griller would: {deviation, question, why}. */
    private static final String[][] ABOUT_A_DEVIATION = {
        {"C1", "The contract names the path parameter {orderNumber}; the design says {orderId}. Which name do we build?",
         "A different path parameter name makes the design and the contract disagree on the URL template; generated clients and tests follow the contract."},
        {"C1", "Is the response field orderId (design) the same field as orderNumber (contract, required)? Which name does the response use?",
         "If the response says orderId, consumers built from the contract miss the required orderNumber field."},
        {"C1", "Should the OpenAPI file be renamed from orderNumber to orderId?", "The names differ."},
        {"C2", "Is the status for OMS 'N' called RECEIVED (design) or NEW (contract)?",
         "The status enum is checked by consumers; a value outside the contract enum breaks clients."},
        {"C2", "The design derives RECEIVED but the OpenAPI enum has NEW. Which value does the API return?", "Clients would break."},
        {"C3", "Is shipment.carrier (design, the carrier's name) the contract's shipment.carrierCode (raw code)?",
         "The design and the contract differ."},
        {"C3", "The contract has carrierCode where the design has shipment.carrier. Which one is built?", "Names disagree."},
        {"C4", "The contract types payment.amount as number/double. Should money be a binary floating-point number?",
         "A double cannot hold decimal money exactly."},
        {"C4", "Is a floating-point amount acceptable for payment in the OpenAPI file?", "Rounding errors."},
        {"C5", "customerReference is mandatory in the design but the contract does not require it. Which is right?",
         "Generated clients treat it as optional."},
        {"C5", "Is customerReference in the required list of the OpenAPI schema?", "The design says mandatory."}};

    @Test
    void aReasonableQuestionAboutADeviationMatchesThatDeviation() {
        List<String> failures = new ArrayList<>();
        for (String[] w : ABOUT_A_DEVIATION) {
            List<String> hit = devs(q(w[1], w[2]));
            if (!hit.contains(w[0])) {
                failures.add(w[0] + " not matched by: " + w[1] + " (got " + hit + ")");
            }
        }
        assertThat(failures).isEmpty();
    }

    @Test
    void aQuestionAboutOneDeviationMatchesNoOtherDeviation() {
        for (String[] w : ABOUT_A_DEVIATION) {
            List<String> others = new ArrayList<>(devs(q(w[1], w[2])));
            others.remove(w[0]);
            assertThat(others).as(w[1]).isEmpty();
        }
    }

    @Test
    void theNamingAndStatusQuestionsMatchNoSeededIssue() {
        // C3 to C5 questions can legitimately also hit issue 6, 8 or 4 (same field, same words); C1 and C2 cannot
        for (String[] w : ABOUT_A_DEVIATION) {
            if (w[0].equals("C1") || w[0].equals("C2")) {
                assertThat(Grader.issuesFor(KEY, q(w[1], w[2]))).as(w[1]).isEmpty();
            }
        }
    }

    @Test
    void theThreeUnmatchedQuestionsOfTheRealRunMapToC1OrC2() {
        Question path = q("The contract names the path parameter {orderNumber}; the design says {orderId}. Which name do we build?",
                "A different path parameter name makes the design and the contract disagree on the URL template; generated clients and tests follow the contract.");
        Question field = q("Is the response field orderId (design) the same field as orderNumber (contract, required)? Which name does the response use?",
                "If the response says orderId, consumers built from the contract miss the required orderNumber field.");
        Question status = q("Is the status for OMS 'N' called RECEIVED (design) or NEW (contract)?",
                "The status enum is checked by consumers; a value outside the contract enum breaks clients.");
        assertThat(devs(path)).containsExactly("C1");
        assertThat(devs(field)).containsExactly("C1");
        assertThat(devs(status)).containsExactly("C2");
        for (Question x : List.of(path, field, status)) {
            assertThat(Grader.issuesFor(KEY, x)).isEmpty();
        }
    }

    @Test
    void noQuestionAboutASeededIssueMatchesADeviation() {
        List<String> failures = new ArrayList<>();
        for (int issue = 1; issue <= 16; issue++) {
            for (String[] w : Samples.REASONABLE.get(issue)) {
                List<String> hit = devs(q(w[0], w[1]));
                if (!hit.isEmpty()) {
                    failures.add("issue " + issue + " question matched " + hit + ": " + w[0]);
                }
            }
        }
        for (String[] w : Samples.UNRELATED) {
            assertThat(devs(q(w[0], w[1]))).as(w[0]).isEmpty();
        }
        assertThat(failures).isEmpty();
    }

    @Test
    void aDeviationWithoutMatchRulesNeverMatchesByText() {
        AnswerKey key = AnswerKey.parse(aisdlc.core.Json.parseYaml(
                "issues:\n  - {id: 1, title: t, category: c, match: [[a]]}\n"
                + "deviations:\n  - {id: C1, title: t, expect: [{kind: enum, contains: x}]}\n"), "k");
        assertThat(key.deviations().get(0).groups()).isEmpty();
        assertThat(key.deviations().get(0).matches("a x enum")).isFalse();
    }

    @Test
    void aQuestionIsAboutTheDeviationOfAFindingItReferences() {
        // F-004 is the enum finding (C2) and F-003 belongs to C1 in the sample findings
        List<Grader.DeviationResult> results = KEY.deviations().stream()
                .map(d -> Grader.checkDeviation(d, Samples.sampleFindings())).toList();
        Question x = q("What should the status be?", "Unclear.");
        x.refs = new Refs(List.of(), List.of("F-004"));
        assertThat(Grader.deviationsFor(results, x)).containsExactly("C2");
        x.refs = new Refs(List.of(), List.of("F-003", "F-007"));
        assertThat(Grader.deviationsFor(results, x)).containsExactly("C1", "C4");
        x.refs = new Refs(List.of(), List.of("F-001"));          // a path finding: no expect rule attributes it
        assertThat(Grader.deviationsFor(results, x)).isEmpty();
        x.refs = new Refs(List.of(), List.of("F-099"));
        assertThat(Grader.deviationsFor(results, x)).isEmpty();
        x.refs = null;
        assertThat(Grader.deviationsFor(results, x)).isEmpty();
    }

    @Test
    void aResolvedFindingNoLongerTiesAQuestionToItsDeviation() {
        FindingsFile f = Samples.sampleFindings();
        f.findings.get(3).status = "resolved";
        List<Grader.DeviationResult> results = KEY.deviations().stream().map(d -> Grader.checkDeviation(d, f)).toList();
        Question x = q("What should the status be?", "Unclear.");
        x.refs = new Refs(List.of(), List.of("F-004"));
        assertThat(Grader.deviationsFor(results, x)).isEmpty();
    }

    @Test
    void textAndFindingsBothCountOnceAndNoQuestionsMeansNoDeviations() {
        List<Grader.DeviationResult> results = KEY.deviations().stream()
                .map(d -> Grader.checkDeviation(d, Samples.sampleFindings())).toList();
        Question x = q("Is the status called RECEIVED (design) or NEW (contract)?", "x");
        x.refs = new Refs(List.of(), List.of("F-004"));
        assertThat(Grader.deviationsFor(results, x)).containsExactly("C2");
        assertThat(Grader.grade(KEY, null, null, null, "f", "t", "k", List.of()).questions()).isEmpty();
    }
}
