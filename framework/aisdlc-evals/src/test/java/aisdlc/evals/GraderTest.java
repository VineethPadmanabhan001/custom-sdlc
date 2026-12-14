package aisdlc.evals;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.contract.FindingsFile;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.questions.QuestionsFile;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GraderTest {

    private record Run(int exit, String out, String err) {
    }

    private static Run grade(Path workspace, Path out, String... extra) {
        StringWriter o = new StringWriter();
        StringWriter e = new StringWriter();
        List<String> args = new java.util.ArrayList<>(List.of("grade", "--workspace", workspace.toString(), "--feature",
                Samples.FEATURE, "--key", Samples.KEY.toString(), "--out", out.toString()));
        args.addAll(List.of(extra));
        int exit = Main.run(args.toArray(new String[0]), new PrintWriter(o), new PrintWriter(e));
        return new Run(exit, o.toString(), e.toString());
    }

    @Test
    void aGoodRunRaisesEveryIssue(@TempDir Path dir) {
        Samples.write(dir, Samples.FEATURE, Samples.goodRun(), Samples.sampleFindings());
        Run r = grade(dir, dir.resolve("out"));
        assertThat(r.exit()).as(r.err()).isZero();
        assertThat(r.out()).contains("Recall 16 of 16 (100.0%)").contains("matching no issue 0 (about deviations 0, neither 0)").contains("deviations covered 5 of 5");

        JsonNode j = Json.readTree(dir.resolve("out/report.json"));
        assertThat(j.get("summary").get("recall").asDouble()).isEqualTo(1.0);
        assertThat(j.get("summary").get("issuesRaised").asInt()).isEqualTo(16);
        assertThat(j.get("missed")).isEmpty();
        assertThat(j.get("unmatchedQuestions")).isEmpty();
        assertThat(j.get("deviationQuestions")).isEmpty();
        assertThat(j.get("summary").get("questionsAboutDeviations").asInt()).isZero();
        assertThat(j.get("questions").get(0).get("deviations")).isEmpty();
        JsonNode issue5 = j.get("issues").get(4);
        assertThat(issue5.get("id").asInt()).isEqualTo(5);
        assertThat(issue5.get("raised").asBoolean()).isTrue();
        assertThat(issue5.get("questions")).extracting(JsonNode::asText).containsExactly("GQ-005");
        assertThat(j.get("counts").get("byAnswerer").fieldNames()).toIterable().containsExactly("api-designer", "ba", "developer");
        assertThat(j.get("counts").get("byBlocking").get("blocking").asInt()).isEqualTo(4);
        assertThat(j.get("counts").get("byBlocking").get("non-blocking").asInt()).isEqualTo(12);
        assertThat(j.get("counts").get("byStakes").get("high").asInt()).isEqualTo(4);
        assertThat(j.get("cost").isNull()).isTrue();

        String md = TextFiles.read(dir.resolve("out/report.md"));
        assertThat(md).contains("Recall: **16 of 16**").contains("## Issues missed\n\nNone.").contains("not measured")
                .doesNotContain("\r");
    }

    @Test
    void aPoorRunRaisesFewIssuesAndListsTheOthersAsUnmatched(@TempDir Path dir) {
        Samples.write(dir, Samples.FEATURE, Samples.poorRun(), Samples.sampleFindings());
        Run r = grade(dir, dir.resolve("out"));
        assertThat(r.exit()).isZero();

        JsonNode j = Json.readTree(dir.resolve("out/report.json"));
        assertThat(j.get("summary").get("issuesRaised").asInt()).isEqualTo(3);
        assertThat(j.get("summary").get("recall").asDouble()).isEqualTo(0.188);
        assertThat(j.get("summary").get("questions").asInt()).isEqualTo(5);
        assertThat(j.get("summary").get("questionsMatchingNoIssue").asInt()).isEqualTo(2);
        assertThat(j.get("unmatchedQuestions")).extracting(JsonNode::asText).containsExactly("GQ-002", "GQ-004");
        assertThat(j.get("missed")).hasSize(13);
        assertThat(j.get("missed")).extracting(JsonNode::asInt).doesNotContain(5, 9, 14);
        JsonNode issue14 = j.get("issues").get(13);
        assertThat(issue14.get("questions")).extracting(JsonNode::asText).containsExactly("GQ-003");
        assertThat(issue14.get("chunkConfirmedQuestions")).extracting(JsonNode::asText).containsExactly("GQ-003");
        // GQ-001 refs final-api-mapping, which is a chunk of issue 5
        assertThat(j.get("issues").get(4).get("chunkConfirmedQuestions")).extracting(JsonNode::asText).containsExactly("GQ-001");

        String md = TextFiles.read(dir.resolve("out/report.md"));
        assertThat(md).contains("Recall: **3 of 16**").contains("**GQ-002**").contains("**GQ-004**")
                .contains("not counted as false alarms").contains("| 1 | Consistency |");
        assertThat(md).contains("- 1. Flow step 4 tests OMS status D");
    }

    /** The three questions of a real run that matched no issue, plus one about nothing, one about issue 4 and one that cites a finding. */
    private static QuestionsFile deviationRun() {
        List<aisdlc.questions.Question> qs = new java.util.ArrayList<>();
        qs.add(Samples.question("GQ-001", "The contract names the path parameter {orderNumber}; the design says {orderId}. Which name do we build?",
                "The design and the contract disagree on the URL template.", "api-designer", true, "high", "api-flow"));
        qs.add(Samples.question("GQ-002", "Is the response field orderId (design) the same field as orderNumber (contract, required)?",
                "Consumers built from the contract miss the required orderNumber field.", "api-designer", false, "medium"));
        qs.add(Samples.question("GQ-003", "Is the status for OMS 'N' called RECEIVED (design) or NEW (contract)?",
                "The status enum is checked by consumers.", "ba", true, "high"));
        qs.add(Samples.question("GQ-004", Samples.UNRELATED[0][0], Samples.UNRELATED[0][1], "developer", false, "low"));
        qs.add(Samples.question("GQ-005", Samples.REASONABLE.get(4)[0][0], Samples.REASONABLE.get(4)[0][1], "ba", false, "medium"));
        aisdlc.questions.Question byFinding = Samples.question("GQ-006", "What should the response carry here?", "Unclear.", "developer", false, "low");
        byFinding.refs = new aisdlc.questions.Refs(List.of(), List.of("F-007"));
        qs.add(byFinding);
        return Samples.file(qs);
    }

    @Test
    void questionsAboutDeviationsAreOnTargetAndNotUnmatched(@TempDir Path dir) {
        Samples.write(dir, Samples.FEATURE, deviationRun(), Samples.sampleFindings());
        Run r = grade(dir, dir.resolve("out"));
        assertThat(r.exit()).as(r.err()).isZero();
        assertThat(r.out()).contains("questions 6, matching no issue 5 (about deviations 4, neither 1)");

        JsonNode j = Json.readTree(dir.resolve("out/report.json"));
        // recall is over the 16 issues only: GQ-005 is the sole question that matches one
        assertThat(j.get("summary").get("issuesRaised").asInt()).isEqualTo(1);
        assertThat(j.get("summary").get("questionsMatchingAnIssue").asInt()).isEqualTo(1);
        assertThat(j.get("summary").get("questionsMatchingNoIssue").asInt()).isEqualTo(5);
        assertThat(j.get("summary").get("questionsAboutDeviations").asInt()).isEqualTo(4);
        assertThat(j.get("summary").get("questionsMatchingNeither").asInt()).isEqualTo(1);
        assertThat(j.get("unmatchedQuestions")).extracting(JsonNode::asText).containsExactly("GQ-004");
        assertThat(j.get("deviationQuestions")).extracting(JsonNode::asText).containsExactly("GQ-001", "GQ-002", "GQ-003", "GQ-006");
        JsonNode qs = j.get("questions");
        assertThat(qs.get(0).get("deviations")).extracting(JsonNode::asText).containsExactly("C1");
        assertThat(qs.get(0).get("issues")).isEmpty();
        assertThat(qs.get(2).get("deviations")).extracting(JsonNode::asText).containsExactly("C2");
        assertThat(qs.get(3).get("deviations")).isEmpty();
        // GQ-005 is about seeded issue 4 and about no deviation (no rule hits, no finding is cited)
        assertThat(qs.get(4).get("issues")).extracting(JsonNode::asInt).containsExactly(4);
        assertThat(qs.get(4).get("deviations")).isEmpty();
        assertThat(qs.get(5).get("deviations")).extracting(JsonNode::asText).containsExactly("C4");

        String md = TextFiles.read(dir.resolve("out/report.md"));
        assertThat(md).contains("of which 1 match a seeded issue, and of which 4 ask about contract deviations (some do both); 1 match neither");
        String section = md.substring(md.indexOf("## Questions about contract deviations"), md.indexOf("## Questions that match no seeded issue and no deviation"));
        assertThat(section).contains("- **GQ-001** (C1; api-designer, blocking, stakes high)")
                .contains("  - Question: The contract names the path parameter {orderNumber}")
                .contains("- **GQ-003** (C2; ba, blocking, stakes high)").contains("**GQ-006** (C4; developer").doesNotContain("GQ-004");
        String none = md.substring(md.indexOf("## Questions that match no seeded issue and no deviation"), md.indexOf("## Questions that matched"));
        assertThat(none).contains("**GQ-004**").doesNotContain("GQ-001").doesNotContain("GQ-003");
    }

    @Test
    void anEmptyRunScoresZeroWithoutFailing(@TempDir Path dir) {
        Samples.write(dir, Samples.FEATURE, Samples.file(List.of()), Samples.sampleFindings());
        Run r = grade(dir, dir.resolve("out"));
        assertThat(r.exit()).isZero();
        JsonNode j = Json.readTree(dir.resolve("out/report.json"));
        assertThat(j.get("summary").get("recall").asDouble()).isZero();
        assertThat(j.get("summary").get("questions").asInt()).isZero();
        assertThat(j.get("missed")).hasSize(16);
        assertThat(j.get("counts").get("byAnswerer")).isEmpty();
        assertThat(j.get("summary").get("deviationsCovered").asInt()).isEqualTo(5);
        assertThat(TextFiles.read(dir.resolve("out/report.md"))).contains("Recall: **0 of 16**").contains("of which 0 match a seeded issue, and of which 0 ask about contract deviations (some do both); 0 match neither")
                .contains("## Questions about contract deviations\n\nThese ask about").contains("## Questions that match no seeded issue and no deviation");
    }

    @Test
    void aRunWithNoQuestionsFileCountsAsEmptyAndSaysSo(@TempDir Path dir) {
        Samples.write(dir, Samples.FEATURE, null, null);
        Run r = grade(dir, dir.resolve("out"));
        assertThat(r.exit()).isZero();
        JsonNode j = Json.readTree(dir.resolve("out/report.json"));
        assertThat(j.get("summary").get("issuesRaised").asInt()).isZero();
        assertThat(j.get("summary").get("deviationsCovered").asInt()).isZero();
        assertThat(j.get("notes")).extracting(JsonNode::asText)
                .anyMatch(n -> n.contains("questions.json was not found")).anyMatch(n -> n.contains("findings.json was not found"));
    }

    @Test
    void deviationsAreCoveredOnlyWhileFindingsStillShowThem(@TempDir Path dir) {
        FindingsFile f = Samples.sampleFindings();
        f.findings.removeIf(x -> x.id.equals("F-007"));          // C4 gone
        f.findings.get(3).status = "resolved";                    // C2 resolved
        f.findings.removeIf(x -> x.id.equals("F-006"));          // C3 half gone
        Samples.write(dir, Samples.FEATURE, Samples.goodRun(), f);
        grade(dir, dir.resolve("out"));
        JsonNode devs = Json.readTree(dir.resolve("out/report.json")).get("deviations");
        assertThat(devs.get(0).get("covered").asBoolean()).isTrue();
        assertThat(devs.get(0).get("findings")).extracting(JsonNode::asText).containsExactly("F-002", "F-003");
        assertThat(devs.get(1).get("covered").asBoolean()).isFalse();
        assertThat(devs.get(1).get("missing")).extracting(JsonNode::asText).containsExactly("enum RECEIVED");
        assertThat(devs.get(2).get("covered").asBoolean()).isFalse();
        assertThat(devs.get(2).get("missing")).extracting(JsonNode::asText).containsExactly("missing-in-design carrierCode");
        assertThat(devs.get(3).get("covered").asBoolean()).isFalse();
        assertThat(devs.get(4).get("covered").asBoolean()).isTrue();
        assertThat(TextFiles.read(dir.resolve("out/report.md"))).contains("covered by findings.json: 2 of 5");
    }

    @Test
    void costComesFromTheCliJsonlWhenGiven(@TempDir Path dir) throws IOException {
        Samples.write(dir, Samples.FEATURE, Samples.goodRun(), Samples.sampleFindings());
        Path jsonl = dir.resolve("cli.jsonl");
        Files.writeString(jsonl,
                "{\"type\":\"session.start\",\"data\":{\"selectedModel\":\"claude-sonnet-5.5\"}}\n"
                + "{\"type\":\"assistant.usage\",\"data\":{\"model\":\"claude-sonnet-5.5\",\"inputTokens\":1000,\"outputTokens\":200}}\n"
                + "{\"type\":\"assistant.usage\",\"data\":{\"model\":\"claude-sonnet-5.5\",\"inputTokens\":500,\"outputTokens\":50}}\n"
                + "not json at all\n"
                + "{\"type\":\"result\",\"exitCode\":0,\"usage\":{\"premiumRequests\":3,\"totalApiDurationMs\":42000,\"sessionDurationMs\":61000}}\n");
        grade(dir, dir.resolve("out"), "--cli-output", jsonl.toString());
        JsonNode cost = Json.readTree(dir.resolve("out/report.json")).get("cost");
        assertThat(cost.get("premiumRequests").asDouble()).isEqualTo(3.0);
        assertThat(cost.get("inputTokens").asLong()).isEqualTo(1500);
        assertThat(cost.get("outputTokens").asLong()).isEqualTo(250);
        assertThat(cost.get("tokenSource").asText()).isEqualTo("usage events");
        assertThat(cost.get("models")).extracting(JsonNode::asText).containsExactly("claude-sonnet-5.5");
        assertThat(cost.get("apiDurationMs").asLong()).isEqualTo(42000);
        assertThat(cost.get("eventTypes").get("assistant.usage").asInt()).isEqualTo(2);
        assertThat(cost.get("notes")).extracting(JsonNode::asText).anyMatch(n -> n.contains("1 line(s) were not JSON"));
        String md = TextFiles.read(dir.resolve("out/report.md"));
        assertThat(md).contains("premium requests 3, tokens in/out 1500/250, model claude-sonnet-5.5")
                .contains("- Premium requests: 3");
    }

    @Test
    void modelMetricsOfASessionSummaryWinOverPerCallEvents() {
        List<String> notes = new java.util.ArrayList<>();
        String text = "{\"type\":\"assistant.usage\",\"data\":{\"inputTokens\":5,\"outputTokens\":5}}\n"
                + "{\"type\":\"session.shutdown\",\"data\":{\"totalPremiumRequests\":1.5,\"modelMetrics\":{\"claude-sonnet-5.5\":"
                + "{\"requests\":{\"count\":4},\"usage\":{\"inputTokens\":900,\"outputTokens\":100,\"cacheReadTokens\":7}}}}}\n";
        CostReader.Cost c = CostReader.extract(List.of("x"), CostReader.parse(text, "x", notes), notes);
        assertThat(c.tokenSource()).isEqualTo("modelMetrics");
        assertThat(c.inputTokens()).isEqualTo(900);
        assertThat(c.cacheReadTokens()).isEqualTo(7);
        assertThat(c.premiumRequests()).isEqualTo(1.5);
        assertThat(c.models()).containsExactly("claude-sonnet-5.5");
    }

    @Test
    void theUsageFileOf1096IsReadOnceWithItsPremiumRequestCost() {
        // The shape --usage-output-file writes on CLI 1.0.96: session totals, then the same figures split by agent.
        List<String> notes = new java.util.ArrayList<>();
        String text = "{\"totalPremiumRequestCost\":1,\"totalUserRequests\":1,"
                + "\"modelMetrics\":{\"claude-sonnet-5.5\":{\"requests\":{\"count\":15,\"cost\":1},"
                + "\"usage\":{\"inputTokens\":335060,\"outputTokens\":6331,\"cacheReadTokens\":274119}}},"
                + "\"agentMetrics\":{"
                + "\"main\":{\"modelMetrics\":{\"claude-sonnet-5.5\":{\"requests\":{\"count\":7,\"cost\":1},"
                + "\"usage\":{\"inputTokens\":195286,\"outputTokens\":1154,\"cacheReadTokens\":163903}}}},"
                + "\"8ba5dd3e\":{\"agentName\":\"aisdlc:planner\",\"modelMetrics\":{\"claude-sonnet-5.5\":"
                + "{\"requests\":{\"count\":8,\"cost\":0},\"usage\":{\"inputTokens\":139774,\"outputTokens\":5177,"
                + "\"cacheReadTokens\":110216}}}}},"
                + "\"currentModel\":\"claude-sonnet-5.5\"}\n";
        CostReader.Cost c = CostReader.extract(List.of("u"), CostReader.parse(text, "u", notes), notes);
        assertThat(c.premiumRequests()).isEqualTo(1.0);
        assertThat(c.tokenSource()).isEqualTo("modelMetrics");
        assertThat(c.inputTokens()).isEqualTo(335060);
        assertThat(c.outputTokens()).isEqualTo(6331);
        assertThat(c.cacheReadTokens()).isEqualTo(274119);
        assertThat(c.models()).containsExactly("claude-sonnet-5.5");
    }

    @Test
    void theAccountingSnapshotsNanoAiuIsReadAsAiCredits() {
        // B-21: CLI 1.0.96's accounting snapshot: the session total, then the same figure per model (never more)
        List<String> notes = new java.util.ArrayList<>();
        String text = "{\"totalPremiumRequestCost\":1,\"totalUserRequests\":1,\"totalNanoAiu\":17510330000,"
                + "\"aiCreditsStatus\":\"complete\",\"modelMetrics\":{\"claude-sonnet-5.5\":{\"requests\":{\"count\":11,"
                + "\"cost\":1},\"usage\":{\"inputTokens\":937},\"totalNanoAiu\":17510330000}}}\n";
        CostReader.Cost c = CostReader.extract(List.of("u"), CostReader.parse(text, "u", notes), notes);
        assertThat(c.aiCredits()).isCloseTo(17.51033, org.assertj.core.data.Offset.offset(1e-9));
        assertThat(c.premiumRequests()).isEqualTo(1.0);
        // the SDK route's usage.json gives the credits as they are
        String sdk = "{\"totalPremiumRequestCost\":1.0,\"totalAiCredits\":20.1778,\"sessions\":[{\"aiCredits\":20.1778}]}\n";
        assertThat(CostReader.extract(List.of("s"), CostReader.parse(sdk, "s", notes), notes).aiCredits()).isEqualTo(20.1778);
    }

    @Test
    void aPrettyPrintedUsageFileIsRead() {
        List<String> notes = new java.util.ArrayList<>();
        String text = "{\n  \"premiumRequests\": 2,\n  \"model\": \"gpt-5.4\",\n  \"totalApiDurationMs\": 10\n}\n";
        CostReader.Cost c = CostReader.extract(List.of("u"), CostReader.parse(text, "u", notes), notes);
        assertThat(c.premiumRequests()).isEqualTo(2.0);
        assertThat(c.models()).containsExactly("gpt-5.4");
        assertThat(c.inputTokens()).isNull();
    }

    @Test
    void outputThatHoldsNoCostFieldsIsReportedNotInvented(@TempDir Path dir) throws IOException {
        Samples.write(dir, Samples.FEATURE, Samples.goodRun(), Samples.sampleFindings());
        Path jsonl = dir.resolve("cli.jsonl");
        Files.writeString(jsonl, "{\"type\":\"assistant.message\",\"data\":{\"content\":\"hi\"}}\n");
        Path missing = dir.resolve("absent.json");
        grade(dir, dir.resolve("out"), "--cli-output", jsonl.toString(), "--cli-output", missing.toString());
        JsonNode cost = Json.readTree(dir.resolve("out/report.json")).get("cost");
        assertThat(cost.get("premiumRequests").isNull()).isTrue();
        assertThat(cost.get("inputTokens").isNull()).isTrue();
        assertThat(cost.get("notes")).extracting(JsonNode::asText).anyMatch(n -> n.contains("no cost fields")).anyMatch(n -> n.contains("not found: absent.json"));
        assertThat(TextFiles.read(dir.resolve("out/report.md"))).contains("Premium requests: n/a");
    }

    @Test
    void reportFilesAreUtf8WithLfAndPrettyJsonInAFixedOrder(@TempDir Path dir) throws IOException {
        Samples.write(dir, Samples.FEATURE, Samples.goodRun(), Samples.sampleFindings());
        grade(dir, dir.resolve("out"));
        byte[] json = Files.readAllBytes(dir.resolve("out/report.json"));
        assertThat(json[0]).isEqualTo((byte) '{');
        assertThat(new String(json, java.nio.charset.StandardCharsets.UTF_8)).doesNotContain("\r").endsWith("}\n");
        assertThat(Json.readTree(dir.resolve("out/report.json")).fieldNames()).toIterable().containsExactly("schema", "feature",
                "generatedAt", "answerKey", "summary", "issues", "missed", "questions", "unmatchedQuestions", "deviationQuestions",
                "counts", "deviations",
                "cost", "notes");
        assertThat(Files.readAllBytes(dir.resolve("out/report.md"))[0]).isNotEqualTo((byte) 0xEF);
    }

    @Test
    void badArgumentsEndWithAnExitCode(@TempDir Path dir) {
        StringWriter e = new StringWriter();
        assertThat(Main.run(new String[] {"grade"}, new PrintWriter(new StringWriter()), new PrintWriter(e))).isEqualTo(2);
        assertThat(e.toString()).contains("--workspace");
        StringWriter e2 = new StringWriter();
        int code = Main.run(new String[] {"grade", "--workspace", dir.toString(), "--feature", Samples.FEATURE, "--key", "nope.yaml", "--out",
            dir.resolve("o").toString()}, new PrintWriter(new StringWriter()), new PrintWriter(e2));
        assertThat(code).isEqualTo(2);
        assertThat(e2.toString()).contains("answer key not found");
    }

    @Test
    void gradeReadsTheQuestionsFileOfTheFeatureOnly(@TempDir Path dir) {
        QuestionsFile other = Samples.goodRun();
        Samples.write(dir, "another-feature", other, null);
        Samples.write(dir, Samples.FEATURE, Samples.file(List.of()), null);
        grade(dir, dir.resolve("out"));
        assertThat(Json.readTree(dir.resolve("out/report.json")).get("summary").get("questions").asInt()).isZero();
    }
}
