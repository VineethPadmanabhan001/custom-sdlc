package aisdlc.evals;

import aisdlc.contract.Finding;
import aisdlc.contract.FindingsFile;
import aisdlc.core.Json;
import aisdlc.questions.Question;
import aisdlc.questions.QuestionsFile;
import aisdlc.questions.Refs;
import aisdlc.questions.Round;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Synthetic questions and findings for the tests: no real run, no network. */
final class Samples {

    private Samples() {
    }

    static final Path KEY = Path.of("..", "evals", "grill", "answer-key.yaml");
    static final Path SEEDED = Path.of("..", "evals", "grill", "seeded-issues.md");
    static final String FEATURE = "sample-order-status";

    /** Two reasonable questions for each seeded issue, written the way the griller would: {question, why}. */
    static final Map<Integer, String[][]> REASONABLE = Map.ofEntries(
            Map.entry(1, new String[][] {
                {"Step 4 of the API flow tests for OMS status D (delivered), but table 5.1 lists only N, P, S, C and X. Does OMS ever return D, or should step 4 test only S?",
                 "The flow and the OMS table disagree about the status codes, so the carrier call may be skipped or wrongly made."},
                {"Is `D` a real value of OMS ordStatus? The API flow mentions it and the order header table does not.",
                 "It is unclear whether delivered orders ever reach the API as D."}}),
            Map.entry(2, new String[][] {
                {"What status does the API return for OMS S combined with carrier status EXCEPTION or RETURNED, and for S when the carrier call fails?",
                 "Table 5.2 has no row for these combinations, so the derived status is undefined."},
                {"The status derivation table does not cover carrier shipStatus EXCEPTION or RETURNED. Which API status should be returned?",
                 "Without a row the code has to guess."}}),
            Map.entry(3, new String[][] {
                {"Does OMS status C (Completed) mean the order was delivered, or only invoiced? Table 5.2 maps C straight to DELIVERED without asking the carrier.",
                 "If Completed means invoiced, customers see DELIVERED for parcels still in transit."},
                {"Should the carrier status decide when OMS reports Completed, instead of mapping Completed to DELIVERED directly?",
                 "Completed may be a billing state."}}),
            Map.entry(4, new String[][] {
                {"What does the API return when the OMS field custRef is empty, given that customerReference is mandatory in table 6? Omit the field, return null, or fail?",
                 "custRef is optional in OMS but mandatory in the API."},
                {"customerReference is mandatory in the API but custRef is optional in OMS. What should happen for orders without a customer reference?",
                 "Clients may break on a missing mandatory field."}}),
            Map.entry(5, new String[][] {
                {"Is createdAt returned in UTC with a Z suffix, or in a local offset? The design only says to convert epoch milliseconds to ISO-8601.",
                 "No time zone is stated, so clients may parse the value differently."},
                {"Which time zone should be used to turn createdTs into an ISO-8601 date-time?",
                 "Two builders could pick different offsets."}}),
            Map.entry(6, new String[][] {
                {"Where is the list that maps carrier codes to carrier names for shipment.carrier, who owns it, and what is returned for an unknown code?",
                 "The rule says to map the code to the carrier's name but gives no table."},
                {"The rule for shipment.carrier says to map the code to the carrier's name. What is the code-to-name table, and what happens with an unknown code?",
                 "No owner is named for the reference data."}}),
            Map.entry(7, new String[][] {
                {"Does the Payment Service return a currency? The final mapping reads payment.currency from currencyCode, but table 5.4 has no such field.",
                 "The source of the currency is missing."},
                {"Where does payment.currency come from if the Payment Service summary has no currencyCode?",
                 "The field cannot be built from what the design lists."}}),
            Map.entry(8, new String[][] {
                {"What locale and precision apply when converting capturedAmount such as \"125,50\" to a number, and what happens if it cannot be parsed?",
                 "The amount has a decimal comma and the rule only says convert to a number."},
                {"How should payment.amount be converted from a string with a decimal comma, and which rounding applies?",
                 "Money precision is not stated."}}),
            Map.entry(9, new String[][] {
                {"The Carrier Gateway returns a list of shipments but the API has a single shipment object. Can an order have several shipments, and which one is returned?",
                 "The mapping cannot be built without a rule."},
                {"Should shipment become an array if an order is split into multiple shipments?",
                 "Clients would lose data."}}),
            Map.entry(10, new String[][] {
                {"Should the API skip the Payment Service call and omit payment when the caller lacks the orders.payment.read scope?",
                 "Step 5 calls payment for every request regardless of scope."},
                {"What happens in the response for callers without the payment scope: is payment left out, and is the Payment Service still called?",
                 "Table 6 is silent about it."}}),
            Map.entry(11, new String[][] {
                {"How does the client tell an order that has not shipped yet from one where the carrier was unavailable and shipment details were left out?",
                 "FR-06 omits shipment details, but nothing in the response says the data is partial."},
                {"Should the response flag that shipment data is partial when the Carrier Gateway times out?",
                 "A client cannot distinguish the two cases."}}),
            Map.entry(12, new String[][] {
                {"What does the API return when OMS returns a 5xx error or when the Payment Service fails or times out?",
                 "Only the 404 case and the carrier time-out are handled."},
                {"How are Payment Service failures and OMS errors other than 404 handled in the flow?",
                 "A back-end failure would surface as an unplanned 500."}}),
            Map.entry(13, new String[][] {
                {"What are the time-outs for each back-end call, and can the carrier and payment calls run in parallel to fit the 500 ms p95 target?",
                 "Up to three sequential calls must fit in 500 ms but the timeouts are to be agreed."},
                {"Timeouts are 'to be agreed'. Can the three sequential calls run in parallel so the API stays within 500 ms at p95?",
                 "FR-08 cannot be tested without them."}}),
            Map.entry(14, new String[][] {
                {"Must the audit record be written before the response is returned, and what happens if the audit write fails?",
                 "Audit is a Must (FR-07) but step 7 writes it after step 6."},
                {"Step 7 writes the audit record after returning 200 OK. Is that acceptable for FR-07?",
                 "An audit entry could be lost."}}),
            Map.entry(15, new String[][] {
                {"Is lastScan.ts needed? If so, in what format?",
                 "The field is in table 5.3 but is not mapped to the response and has no format."},
                {"What format does the last scan time have, and can it be dropped since it is not mapped?",
                 "It is minor."}}),
            Map.entry(16, new String[][] {
                {"Are order lines and channel deliberately left out of the response? They are in the OMS table but not in the final mapping.",
                 "Section 8 flags lines as an open point; channel is not mentioned."},
                {"Should lines[] and channel be returned to clients, or are they intentionally excluded?",
                 "Clients may expect them."}}));

    /** Questions the key must not match: plausible, but about nothing seeded. */
    static final String[][] UNRELATED = {
        {"Which log level should the audit logger use in production?", "The design says no personal data in logs."},
        {"Should the API be versioned in the URL or in a header?", "The design uses /v1 in the path."},
        {"How long may the mobile app cache a response?", "Caching is not mentioned."},
        {"Is the JWT validated against a JWKS endpoint, and how often are the keys refreshed?", "Authentication is described in one line."},
        {"What is the maximum length of the order ID in the path?", "The OMS field is string(12)."}};

    static Question question(String id, String text, String why, String answerer, boolean blocking, String stakes,
                             String... chunks) {
        Question q = new Question();
        q.id = id;
        q.round = 1;
        q.question = text;
        q.why = why;
        q.recommended = "Take the sensible default.";
        q.answerer = answerer;
        q.blocking = blocking;
        q.stakes = stakes;
        q.refs = new Refs(List.of(chunks), List.of());
        return q;
    }

    static QuestionsFile file(List<Question> questions) {
        QuestionsFile f = new QuestionsFile();
        Round r = new Round();
        r.n = 1;
        r.at = "2026-12-13T10:00:00Z";
        r.batch = true;
        f.rounds.add(r);
        f.questions.addAll(questions);
        return f;
    }

    /** A good run: one reasonable question for each issue (the first wording), numbered in order. */
    static QuestionsFile goodRun() {
        List<Question> qs = new ArrayList<>();
        for (int i = 1; i <= 16; i++) {
            String[] q = REASONABLE.get(i)[0];
            qs.add(question(String.format("GQ-%03d", i), q[0], q[1], i % 3 == 0 ? "ba" : i % 3 == 1 ? "developer" : "api-designer",
                    i <= 4, i <= 4 ? "high" : "medium"));
        }
        return file(qs);
    }

    /** A poor run: three of the issues, plus two questions about nothing seeded. */
    static QuestionsFile poorRun() {
        List<Question> qs = new ArrayList<>();
        qs.add(question("GQ-001", REASONABLE.get(5)[1][0], REASONABLE.get(5)[1][1], "developer", false, "low", "final-api-mapping"));
        qs.add(question("GQ-002", UNRELATED[0][0], UNRELATED[0][1], "developer", false, "low", "non-functional-requirements"));
        qs.add(question("GQ-003", REASONABLE.get(14)[0][0], REASONABLE.get(14)[0][1], "ba", true, "high", "api-flow"));
        qs.add(question("GQ-004", UNRELATED[1][0], UNRELATED[1][1], "api-designer", false, "medium"));
        qs.add(question("GQ-005", REASONABLE.get(9)[1][0], REASONABLE.get(9)[1][1], "developer", false, "medium", "carrier-gateway-shipment"));
        return file(qs);
    }

    static void write(Path workspace, String feature, QuestionsFile q, FindingsFile f) {
        Path dir = workspace.resolve("docs/aisdlc").resolve(feature);
        if (q != null) {
            Json.write(dir.resolve("questions.json"), q);
        }
        if (f != null) {
            Json.write(dir.resolve("findings.json"), f);
        }
    }

    static Finding finding(String id, String kind, String rowKey, String pointer, String message) {
        Finding f = new Finding();
        f.id = id;
        f.kind = kind;
        f.design = new Finding.DesignRef("final-api-mapping", rowKey, null);
        f.contract = new Finding.ContractRef(pointer, null);
        f.message = message;
        f.status = Finding.OPEN;
        return f;
    }

    /** The eight findings the contract check reports on the sample (see ContractCheckTest in aisdlc-contract). */
    static FindingsFile sampleFindings() {
        FindingsFile f = new FindingsFile();
        f.generatedAt = "2026-12-13T10:00:00Z";
        f.findings.add(finding("F-001", "path", "{orderId}", "/paths/~1v1~1orders~1{orderNumber}~1status", "Path parameter {orderId} is {orderNumber} in the contract."));
        f.findings.add(finding("F-002", "missing-in-contract", "orderId", "/components/schemas/OrderStatus", "orderId is not in the contract; possibly orderNumber."));
        f.findings.add(finding("F-003", "missing-in-design", null, "/components/schemas/OrderStatus/properties/orderNumber", "orderNumber (required) is not in the design; possibly orderId."));
        f.findings.add(finding("F-004", "enum", "status", "/components/schemas/OrderStatus/properties/status", "Only in the design: RECEIVED. Only in the contract: NEW."));
        f.findings.add(finding("F-005", "missing-in-contract", "shipment.carrier", "/components/schemas/Shipment", "shipment.carrier is not in the contract; possibly shipment.carrierCode."));
        f.findings.add(finding("F-006", "missing-in-design", null, "/components/schemas/Shipment/properties/carrierCode", "carrierCode is not in the design."));
        f.findings.add(finding("F-007", "format", "payment.amount", "/components/schemas/Payment/properties/amount", "money as double; use a decimal string."));
        f.findings.add(finding("F-008", "required", "customerReference", "/components/schemas/OrderStatus", "customerReference is mandatory in the design but not in the contract."));
        return f;
    }
}
