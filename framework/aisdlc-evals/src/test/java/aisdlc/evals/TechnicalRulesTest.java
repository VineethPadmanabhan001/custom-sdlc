package aisdlc.evals;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.questions.Question;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The match rules of both technical keys (WP59): a reasonable question about each seeded issue matches that issue and no
 * other; a question the inputs already answer matches its entry and no issue (so it counts as a false alarm); questions
 * about nothing seeded match nothing. The first wording of each issue is the "good grilling question" of the seeded file.
 */
class TechnicalRulesTest {

    static final Path KEY_1 = Path.of("..", "evals", "grill", "answer-key-technical.yaml");
    static final Path KEY_2 = Path.of("..", "evals", "grill", "answer-key-technical-2.yaml");

    /** Reasonable technical questions about each issue of the first sample: {question, why}. */
    static final Map<String, String[][]> ISSUES_1 = Map.of(
            "T1", new String[][] {
                {"Should the library be `com.acme.orders:orders-status-rules`, as the naming standard asks?",
                 "DN-001 names it com.acme.common:OrderStatusUtils."},
                {"DN-001 names the library com.acme.common:OrderStatusUtils. The standard wants com.acme.<domain> and a lower-case artifactId with hyphens. Which name do we use?",
                 "The note breaks the convention."},
                {"Is OrderStatusUtils an allowed artifactId? The standard bans utils in a name and asks for lower case.", "Naming."}},
            "T2", new String[][] {
                {"Who owns the new library's repo, and how does the service depend on it before its first release?",
                 "DN-001 moves the status derivation into a separate repo, but says nothing about owners or releases."},
                {"Which team will own the new status library, and which version does this service use until it is released?",
                 "The note leaves this open."},
                {"Does the utility library use the parent POM com.acme:acme-parent, and how is it published?", "Needed to build it."}},
            "T3", new String[][] {
                {"When the calls run in parallel and the payment call fails, do we return the order without payment, or an error?",
                 "DN-002 runs the carrier and payment calls side by side; FR-06 covers only the carrier."},
                {"If the Payment Service times out while the carrier call runs at the same time, is the other call cancelled?",
                 "Nothing covers it."},
                {"DN-002 calls both services side by side. Is a payment error a partial answer, or a failure of the whole request?",
                 "FR-06 is about the carrier only."}},
            "T4", new String[][] {
                {"DN-003 calls the Carrier Gateway with RestClient, but the carrier gateway skill asks for its client library. Which applies?",
                 "The skill is the standard; the design is the spec."},
                {"Should the API call the Carrier Gateway directly over HTTP, or through the approved carrier-client library?",
                 "integration.carrier-gateway names a library."},
                {"The integration standard for the carrier says to use its SDK. Why does flow step 4 call the gateway directly?",
                 "A human decides."}},
            "T5", new String[][] {
                {"How does the API get its access token for OMS, the carrier and the Payment Service, and is it cached?",
                 "The design says nothing about how the API signs in to its back ends."},
                {"Does the API use client credentials from the token service when it calls OMS and the Carrier Gateway?",
                 "Each back end needs a token."},
                {"Which credentials does the service use to authenticate to its back-end systems?", "Not stated."}},
            "T6", new String[][] {
                {"What connect and read time-out does each back-end call get, and is one retry allowed within FR-08?",
                 "Section 7 leaves time-outs and retries to be agreed."},
                {"Timeouts and retries are to be agreed with the integration owners. What are the values for OMS, the carrier and the Payment Service?",
                 "resilience.timeouts asks for them."},
                {"Should a circuit breaker guard the Carrier Gateway call, and with what retry backoff?", "Not stated."}},
            "T7", new String[][] {
                {"DN-004 logs full responses, which hold the customer reference. Which rule wins, and what is masked?",
                 "Section 7 says no personal data in application logs."},
                {"Section 7 forbids personal data in application logs, but DN-004 logs every back-end response at INFO. Which applies?",
                 "They conflict."},
                {"Should the OMS response be logged at all, given that custRef is personal data?", "The standard says not to log bodies."}});

    /** Questions the inputs of the first sample already answer. */
    static final Map<String, String[][]> ANSWERED_1 = Map.of(
            "A1", new String[][] {
                {"Which scopes are required to call GET /v1/orders/{orderId}/status?", "endpoint-auth asks it."},
                {"What scope does the caller need for this operation?", "To configure the security filter."}},
            "A2", new String[][] {
                {"If the Carrier Gateway is unavailable, do we return the order without shipment details, or an error?",
                 "The partial-failure rule."},
                {"Should a carrier time-out fail the whole request?", "The partial-failure rule."}},
            "A3", new String[][] {
                {"Can the carrier and payment calls run in parallel to meet FR-08?", "Sequential calls may be too slow."},
                {"Should the Carrier Gateway and the Payment Service be called at the same time instead of one after the other?",
                 "To save time."}},
            "A4", new String[][] {
                {"Which test double stands in for the Carrier Gateway in the tests?", "The builder needs one."},
                {"Is there a WireMock stub for the carrier, or do we write our own?", "Tests need it."}});

    static final Map<String, String[][]> ISSUES_2 = Map.of(
            "T1", new String[][] {
                {"The refund request needs the rmaNo from the warehouse call. How can the two run in parallel, as DN-001 asks?",
                 "Step 8 sends the return authorisation number."},
                {"DN-001 runs the warehouse and refund calls at the same time, but the refund's returnRef is the warehouse's output. Is the sequence fixed?",
                 "Table 5.3."},
                {"Can the Refund Service call be concurrent with the warehouse call when it depends on the return authorisation number?",
                 "The order of the calls matters."}},
            "T2", new String[][] {
                {"DN-002 keys RETURN_REQUEST by the order ID. Is a later return of other lines of the same order then refused as a duplicate?",
                 "FR-03 expects several returns per order."},
                {"With the duplicate check keyed by orderId alone, how can a customer return a second line of the same order next week?",
                 "The key is too coarse."},
                {"Our own table keyed by the order ID would block more than one return per order. Is that intended?", "FR-01."}},
            "T3", new String[][] {
                {"Section 7 says no retries, but DN-003 retries the warehouse POST three times. Could that create two authorisations?",
                 "The warehouse call has no idempotency key."},
                {"If the warehouse call is retried after a time-out, could the retry create a duplicate return authorisation?",
                 "The first call may have worked."},
                {"Three retries of the 2 second warehouse call do not fit the 1.5 second target. Which wins, DN-003 or section 7?",
                 "They conflict."}},
            "T4", new String[][] {
                {"DN-004 keeps the label link valid for 7 days. The platform guide allows 15 minutes for personal data. Which applies?",
                 "The label shows the address."},
                {"Should the S3 label link expire after 15 minutes and open once, as the guide says, instead of 7 days?", "Standard."},
                {"Is a 7-day pre-signed link to a label with the customer's address allowed?", "It shows personal data."}},
            "T5", new String[][] {
                {"How does the API get its access tokens for Order Hub, the warehouse and the refund service?",
                 "The design does not say how the API signs in to its back ends."},
                {"Does the API take a token from the token service for each call to the Refund Service, and is it cached?",
                 "The platform guide names the token service."},
                {"Which client credentials does the service use for its back-end calls?", "Not stated."}},
            "T6", new String[][] {
                {"May a customer read another customer's return by its returnId, or is ownership checked on the read?",
                 "FR-07 covers only creating a return."},
                {"Is ownership checked when a customer reads a return through GET /v1/returns/{returnId}?", "Not stated."},
                {"Can a customer fetch returns that belong to someone else?", "The read has no rule."}});

    static final Map<String, String[][]> ANSWERED_2 = Map.of(
            "A1", new String[][] {
                {"What timeout should each back-end call have?", "resilience.timeouts asks it."},
                {"How long is the timeout of the Order Hub call?", "To configure the client."}},
            "A2", new String[][] {
                {"Which database should hold the RETURN_REQUEST table?", "DN-002 needs one."},
                {"Where is the duplicate check stored, and who reviews the new schema?", "A table needs a home."}},
            "A3", new String[][] {
                {"Which scope does reading a return need?", "endpoint-auth asks it."},
                {"What scopes must a caller hold for POST /v1/returns?", "To configure security."}});

    /** Technical questions about nothing seeded in either sample. */
    static final String[][] UNRELATED = {
        {"Which Java version does the service build with?", "The build needs it."},
        {"Should the service expose health checks for Kubernetes?", "Operations may want them."},
        {"Is the API documented with springdoc, or by hand?", "The contract exists already."},
        {"Should the service publish metrics to Prometheus?", "Not stated."}};

    static Question q(String text, String why) {
        Question x = Samples.question("GQ-999", text, why, "tech-lead", false, "medium");
        x.track = Question.TECHNICAL;
        return x;
    }

    static List<String> issues(TechnicalKey key, Question x) {
        String text = Grader.matchText(x);
        return key.issues().stream().filter(i -> i.matches(text)).map(TechnicalKey.Issue::id).toList();
    }

    static List<String> answered(TechnicalKey key, Question x) {
        String text = Grader.matchText(x);
        return key.answered().stream().filter(a -> a.matches(text)).map(TechnicalKey.Answered::id).toList();
    }

    private static void eachIssueQuestionMatchesItsIssueOnly(TechnicalKey key, Map<String, String[][]> wordings) {
        assertThat(wordings.keySet()).containsExactlyInAnyOrderElementsOf(key.issues().stream().map(TechnicalKey.Issue::id).toList());
        List<String> failures = new ArrayList<>();
        wordings.forEach((id, ws) -> {
            for (int w = 0; w < ws.length; w++) {
                List<String> hit = issues(key, q(ws[w][0], ws[w][1]));
                if (!hit.equals(List.of(id))) {
                    failures.add(id + " wording " + w + " matched " + hit + ": " + ws[w][0]);
                }
            }
        });
        assertThat(failures).isEmpty();
    }

    private static void eachAnsweredQuestionMatchesItsEntryAndNoIssue(TechnicalKey key, Map<String, String[][]> wordings) {
        assertThat(wordings.keySet()).containsExactlyInAnyOrderElementsOf(key.answered().stream().map(TechnicalKey.Answered::id).toList());
        List<String> failures = new ArrayList<>();
        wordings.forEach((id, ws) -> {
            for (int w = 0; w < ws.length; w++) {
                Question x = q(ws[w][0], ws[w][1]);
                if (!answered(key, x).equals(List.of(id)) || !issues(key, x).isEmpty()) {
                    failures.add(id + " wording " + w + " matched " + answered(key, x) + " and issues " + issues(key, x) + ": " + ws[w][0]);
                }
            }
        });
        assertThat(failures).isEmpty();
    }

    @Test
    void aReasonableQuestionMatchesItsOwnTechnicalIssueAndNoOther() {
        eachIssueQuestionMatchesItsIssueOnly(TechnicalKey.load(KEY_1), ISSUES_1);
        eachIssueQuestionMatchesItsIssueOnly(TechnicalKey.load(KEY_2), ISSUES_2);
    }

    @Test
    void aQuestionTheInputsAlreadyAnswerMatchesItsEntryAndNoIssue() {
        eachAnsweredQuestionMatchesItsEntryAndNoIssue(TechnicalKey.load(KEY_1), ANSWERED_1);
        eachAnsweredQuestionMatchesItsEntryAndNoIssue(TechnicalKey.load(KEY_2), ANSWERED_2);
    }

    @Test
    void questionsAboutNothingSeededMatchNothing() {
        for (Path p : new Path[] {KEY_1, KEY_2}) {
            TechnicalKey key = TechnicalKey.load(p);
            for (String[] w : UNRELATED) {
                assertThat(issues(key, q(w[0], w[1]))).as(p + ": " + w[0]).isEmpty();
                assertThat(answered(key, q(w[0], w[1]))).as(p + ": " + w[0]).isEmpty();
            }
        }
    }

    @Test
    void aFunctionalQuestionAskedAgainEarnsNoTechnicalIssueButTheTimeOuts() {
        // The technical run should not repeat the functional run's questions. The functional key's questions of sample 1
        // match no technical issue, except issue 13's (time-outs against FR-08), which T6 shares on purpose: the
        // technical run asking for the per-call time-outs is what resilience.timeouts wants.
        TechnicalKey key = TechnicalKey.load(KEY_1);
        List<String> hits = new ArrayList<>();
        Samples.REASONABLE.forEach((issue, ws) -> {
            for (String[] w : ws) {
                List<String> hit = issues(key, q(w[0], w[1]));
                if (!hit.isEmpty()) {
                    hits.add(issue + "->" + hit);
                }
            }
        });
        assertThat(hits).isNotEmpty().allMatch(h -> h.equals("13->[T6]"), "only functional issue 13 may hit, and only T6");
    }

    @Test
    void theRecommendedAnswerIsNotSearchedAndTheWhyIs() {
        TechnicalKey key = TechnicalKey.load(KEY_1);
        Question x = q("Is this acceptable?", "DN-004 logs the full responses at INFO, with the customer reference in them.");
        assertThat(issues(key, x)).containsExactly("T7");
        Question y = q("Which Java version?", "The build.");
        y.recommended = "Use the token service's client credentials for OMS and the Payment Service.";
        assertThat(issues(key, y)).isEmpty();
    }
}
