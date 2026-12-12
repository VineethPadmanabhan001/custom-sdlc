package aisdlc.evals;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.questions.Question;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The key of the second sample (Return Request API): its shape, and its match rules against hand-written questions of
 * each issue, of each deviation, and against near misses that must match nothing.
 */
class AnswerKey2Test {

    private static final Path KEY_FILE = Path.of("..", "evals", "grill", "answer-key-2.yaml");
    private static final AnswerKey KEY = AnswerKey.load(KEY_FILE);

    private static Question q(String text, String why) {
        return Samples.question("GQ-999", text, why, "developer", false, "low");
    }

    /** Three questions for each seeded issue, written the way the griller would: {question, why}. */
    private static final Map<Integer, String[][]> REASONABLE = Map.ofEntries(
            Map.entry(1, new String[][] {
                {"FR-07 says a customer can return only lines of their own orders, but step 3 loads whatever order ID is in the body. Where is the order's customerId compared with the caller?",
                 "Order Hub returns the customerId, and nothing in the flow uses it."},
                {"When is the returns.create.any scope checked? As written, any token with returns.create can submit a return for another customer's order.",
                 "Only returns.create is checked in step 2."},
                {"Should the API answer 404 or 403 when the order belongs to someone else, so that order IDs cannot be probed?",
                 "Ownership of the order is not enforced anywhere in the design."}}),
            Map.entry(2, new String[][] {
                {"What is the lifetime of the labelUrl returned by the warehouse service, and can anyone who has the link open it?",
                 "The label shows the customer's address and the link is copied into the response."},
                {"Is label.url a pre-signed link? Who is allowed to download the label, and when does the link expire?",
                 "A link that works without authentication is a data exposure."},
                {"Should the API hand the return label link to the caller as it is, or serve the label itself behind the token check?",
                 "The warehouse link could be shared or leaked."}}),
            Map.entry(3, new String[][] {
                {"FR-06 says the same request twice must not create two returns. How does the API recognise a repeated request: an Idempotency-Key header, or the order and lines?",
                 "The request table has no key and the flow has no duplicate check."},
                {"If the client times out and sends the same POST again, does it get the original 201 response or a 409?",
                 "A mobile client on a bad network will resubmit."},
                {"Is the API idempotent for a double-tap on the submit button?",
                 "Without a rule, two returns and two refunds are created."}}),
            Map.entry(4, new String[][] {
                {"What validation applies to the request body: the maximum number of lines, a minimum quantity of 1, and the length of the comment?",
                 "Table 6.1 gives types only, no limits."},
                {"What happens when the same lineNo appears twice in one request? Each entry may pass the quantity check on its own.",
                 "The check in step 4 works per line."},
                {"Which HTTP status and error body does the API return for an empty lines array or a negative quantity?",
                 "Only 404 and 422 are described in the error handling."}}),
            Map.entry(5, new String[][] {
                {"If the Refund Service call in step 8 fails after the warehouse has already issued the return authorisation, what does the API return and who cancels the authorisation?",
                 "The warehouse table has no cancel call, so the return exists without a refund."},
                {"What does the API do when the warehouse call times out? The authorisation may have been created even though no answer came back.",
                 "Step 7 is followed by step 8 with no rollback or compensation rule."},
                {"Is there a compensation step when the refund request is rejected after the RMA exists?",
                 "The design lists only two error cases."}}),
            Map.entry(6, new String[][] {
                {"FR-08 rejects the whole request if any line is not returnable, but step 5 accepts some lines and rejects others. Which rule applies?",
                 "FR-09, the status PARTIALLY_AUTHORISED and the response outcome all assume partial success."},
                {"Can a response ever contain a line with outcome REJECTED, given the all-or-nothing rule in FR-08?",
                 "The final mapping and the requirement disagree."},
                {"When one line is outside the window and the others are fine, is a return created for the rest?",
                 "Step 5 only returns 422 when no line is accepted."}}),
            Map.entry(7, new String[][] {
                {"FR-03 needs the quantity already returned for each line. Which system holds it, since table 5.1 has no such field?",
                 "Without it the API cannot compute the remaining quantity."},
                {"How does the API know that a line was fully returned earlier? Order Hub gives only qtyDelivered.",
                 "A second return for the same line would pass step 4."},
                {"Where does the returned quantity come from, and is it updated when a new return is created?",
                 "FR-03 and the order table do not match."}}),
            Map.entry(8, new String[][] {
                {"The request allows the reason CHANGED_MIND, but the warehouse service accepts only DAMAGED, WRONG_ITEM, NOT_AS_DESCRIBED and OTHER. What is sent for CHANGED_MIND?",
                 "Table 5.2 and table 6.1 list different values."},
                {"Should CHANGED_MIND be mapped to OTHER for the warehouse, or does the warehouse service need to support it?",
                 "A value the downstream rejects would fail the whole call."},
                {"Do the reasons in the request and in the warehouse service have the same list of values?",
                 "The two enums differ by one value."}}),
            Map.entry(9, new String[][] {
                {"Is the 30-day window inclusive of day 30, and in which time zone is today's date taken, given that deliveredDate is a date without time?",
                 "FR-02 does not say how the days are counted."},
                {"The return window runs from deliveredDate. Is it counted per line, as the order may be delivered in several parcels?",
                 "Lines of one order can have different delivery dates."},
                {"At what time on the last day does the return window close?",
                 "Customers in other time zones may see a different cut-off."}}),
            Map.entry(10, new String[][] {
                {"How is the refund amount computed in step 6: unitPrice plus taxRate per unit or per line, and when is it rounded?",
                 "A rounding rule differs by one minor unit between the two."},
                {"How does the API convert the amount to amountMinor for currencies without two decimals, such as JPY?",
                 "The minor-unit exponent depends on the currency."},
                {"Does the refund include line discounts and shipping, or only quantity times unit price excluding tax?",
                 "The Order Hub table gives a net unit price and a tax rate only."}}),
            Map.entry(11, new String[][] {
                {"Which calendar defines the working days in refund.expectedBy: the country of the customer or of the refund service?",
                 "Holidays change the date."},
                {"From which moment are settlementDays counted: the approval of the refund, or the day the goods arrive?",
                 "The rule says today plus working days, and the refund is held until receipt."},
                {"What time zone decides what today is when expectedBy is calculated?",
                 "The result is a date without a time."}}),
            Map.entry(12, new String[][] {
                {"Can the API reach 99.95% availability when it needs the Warehouse Returns Service, which is published at 99.5%?",
                 "All three calls are made in sequence, so the availability of the dependencies multiplies."},
                {"What is the availability the API can really promise, given the published targets of its three back-end systems?",
                 "The NFR is higher than the weakest dependency."},
                {"Is a fallback planned when the warehouse service is down so the SLA of 99.95% can be met?",
                 "A synchronous call chain cannot be more available than its parts."}}),
            Map.entry(13, new String[][] {
                {"Section 7 says no personal data in application logs, but step 9 logs the request body at INFO. Which one wins?",
                 "The comment field is free text and may hold personal data."},
                {"Should the log in step 9 redact the comment and the label link?",
                 "The warehouse response contains a link to a label with the customer's address."},
                {"Is logging the full responses of Order Hub, the warehouse and the refund service allowed under the logging NFR?",
                 "Personal data would end up in the logs."}}),
            Map.entry(14, new String[][] {
                {"Section 1 puts refunds to other payment methods out of scope, yet the request has refundMethod with STORE_CREDIT. Is store credit in scope?",
                 "The scope statement and table 6.1 disagree."},
                {"Should refundMethod be removed from the request, or is the scope statement wrong?",
                 "The Refund Service table also lists STORE_CREDIT."},
                {"What happens for STORE_CREDIT: is the refund still held until the goods are received?",
                 "A refund to a store credit account is not covered by the original-payment scope."}}));

    /** Questions about a contract deviation: {deviation, question, why}. */
    private static final String[][] ABOUT_A_DEVIATION = {
        {"D1", "The contract names the label link downloadUrl; the design calls it label.url. Which name does the response use?",
         "Generated clients follow the contract."},
        {"D1", "Is label.url in the design the same field as label.downloadUrl in the OpenAPI file?",
         "The names differ."},
        {"D2", "The design says refund.state is PENDING_RECEIPT, the contract enum has PENDING. Which value is returned?",
         "Clients that follow the contract would not know the design's value."},
        {"D2", "Does the OpenAPI enum for the refund state need to change from PENDING to PENDING_RECEIPT?",
         "The two values disagree."},
        {"D3", "The contract types refund.amountMinor as a string, while the design says integer (int64). Which one is right?",
         "Money in minor units is normally an integer."},
        {"D3", "Should the OpenAPI schema for amountMinor be changed from string to int64?",
         "Design and contract disagree."},
        {"D4", "createdAt is mandatory in the design but missing from the contract's required list. Which one is right?",
         "Generated clients would treat it as optional."},
        {"D4", "Is createdAt required in the OpenAPI Return schema?",
         "The design says mandatory."}};

    /** Plausible questions about nothing seeded. */
    private static final String[][] NEAR_MISSES = {
        {"Which log level should the support team use when they troubleshoot a failed return?", "Support needs to find a return quickly."},
        {"How long are return records kept?", "Section 8 lists it as an open point."},
        {"Should the API answer 429 when one client sends too many calls per minute?", "Rate limiting is not mentioned."},
        {"Is the return label printed on A4 or on Letter paper?", "The warehouse produces it."},
        {"Who owns the Order Hub and how are its changes announced?", "The mapping depends on its field names."},
        {"Which endpoint of the identity provider publishes the signing keys of the JWT?", "Authentication is described in one line."},
        {"Does the portal show the return in the customer's language?", "Localisation is not mentioned."}};

    @Test
    void theKeyHasFourteenIssuesAndFourDeviations() {
        assertThat(KEY.issues()).hasSize(14);
        assertThat(KEY.issues().stream().map(AnswerKey.Issue::id)).containsExactly(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14);
        assertThat(KEY.deviations().stream().map(AnswerKey.Deviation::id)).containsExactly("D1", "D2", "D3", "D4");
        assertThat(KEY.deviations()).allSatisfy(d -> assertThat(d.groups()).isNotEmpty());
        assertThat(KEY.issues()).allSatisfy(i -> assertThat(i.chunks()).isNotEmpty());
    }

    @Test
    void everyIssueHasThreeWordingsInThisTest() {
        for (AnswerKey.Issue issue : KEY.issues()) {
            assertThat(REASONABLE.get(issue.id()).length).as("issue " + issue.id()).isEqualTo(3);
        }
    }

    @Test
    void aReasonableQuestionMatchesItsOwnIssueAndNoOtherIssue() {
        List<String> failures = new ArrayList<>();
        for (AnswerKey.Issue issue : KEY.issues()) {
            String[][] wordings = REASONABLE.get(issue.id());
            for (int w = 0; w < wordings.length; w++) {
                List<Integer> hit = Grader.issuesFor(KEY, q(wordings[w][0], wordings[w][1]));
                if (!hit.equals(List.of(issue.id()))) {
                    failures.add("issue " + issue.id() + " wording " + w + " matched " + hit);
                }
            }
        }
        assertThat(failures).isEmpty();
    }

    @Test
    void aQuestionAboutAnIssueIsNotAboutADeviation() {
        List<String> failures = new ArrayList<>();
        for (AnswerKey.Issue issue : KEY.issues()) {
            for (String[] w : REASONABLE.get(issue.id())) {
                String text = Grader.matchText(q(w[0], w[1]));
                for (AnswerKey.Deviation d : KEY.deviations()) {
                    if (d.matches(text)) {
                        failures.add("issue " + issue.id() + " question also matched " + d.id() + ": " + w[0]);
                    }
                }
            }
        }
        assertThat(failures).isEmpty();
    }

    @Test
    void aQuestionAboutADeviationMatchesThatDeviationOnly() {
        List<String> failures = new ArrayList<>();
        for (String[] w : ABOUT_A_DEVIATION) {
            String text = Grader.matchText(q(w[1], w[2]));
            List<String> hit = new ArrayList<>();
            for (AnswerKey.Deviation d : KEY.deviations()) {
                if (d.matches(text)) {
                    hit.add(d.id());
                }
            }
            if (!hit.equals(List.of(w[0]))) {
                failures.add(w[0] + " matched " + hit + ": " + w[1]);
            }
        }
        assertThat(failures).isEmpty();
    }

    @Test
    void aQuestionAboutADeviationMatchesNoIssue() {
        List<String> failures = new ArrayList<>();
        for (String[] w : ABOUT_A_DEVIATION) {
            List<Integer> hit = Grader.issuesFor(KEY, q(w[1], w[2]));
            if (!hit.isEmpty()) {
                failures.add(w[0] + " question matched issues " + hit + ": " + w[1]);
            }
        }
        assertThat(failures).isEmpty();
    }

    @Test
    void nearMissesMatchNothing() {
        for (String[] w : NEAR_MISSES) {
            Question x = q(w[0], w[1]);
            assertThat(Grader.issuesFor(KEY, x)).as(w[0]).isEmpty();
            for (AnswerKey.Deviation d : KEY.deviations()) {
                assertThat(d.matches(Grader.matchText(x))).as(d.id() + " vs " + w[0]).isFalse();
            }
        }
    }

    @Test
    void theRecommendedAnswerIsNotSearched() {
        Question x = q("Which log level should the support team use?", "Support needs to find a return.");
        x.recommended = "Make the call idempotent with an Idempotency-Key header and refuse STORE_CREDIT.";
        assertThat(Grader.issuesFor(KEY, x)).isEmpty();
    }

    @Test
    void theWhyIsSearchedAsWellAsTheQuestion() {
        Question x = q("Is this acceptable?", "FR-06 asks for no duplicate returns, but there is no idempotency key.");
        assertThat(Grader.issuesFor(KEY, x)).containsExactly(3);
    }
}
