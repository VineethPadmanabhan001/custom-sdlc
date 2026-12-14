package aisdlc.evals;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.questions.QuestionsFile;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The two tracks are scored apart (WP59; design section 14.3): the functional score leaves the technical questions out and
 * stays as before; the technical score has its recall, the knowledge-only issues, the answerer, false alarms, and no pass
 * mark until one is given. The runs are fixture {@code questions.json} files in {@code src/test/resources/technical/}.
 */
class TechnicalGradeTest {

    private static final Path FIXTURES = Path.of("src", "test", "resources", "technical");
    private static final Path KEY_2 = Path.of("..", "evals", "grill", "answer-key-2.yaml");

    @TempDir
    Path tmp;

    private record Run(int exit, String out, String err) {
    }

    private Run grade(String feature, Path functionalKey, String... extra) {
        StringWriter o = new StringWriter();
        StringWriter e = new StringWriter();
        List<String> args = new ArrayList<>(List.of("grade", "--workspace", tmp.toString(), "--feature", feature, "--key",
                functionalKey.toString(), "--out", tmp.resolve("out").toString()));
        args.addAll(List.of(extra));
        int exit = Main.run(args.toArray(new String[0]), new PrintWriter(o), new PrintWriter(e));
        return new Run(exit, o.toString(), e.toString());
    }

    private Run grade(String... extra) {
        return grade(Samples.FEATURE, Samples.KEY, extra);
    }

    private void fixture(String name, String feature) throws IOException {
        Path dir = Files.createDirectories(tmp.resolve("docs/aisdlc").resolve(feature));
        Files.copy(FIXTURES.resolve(name), dir.resolve("questions.json"));
        Json.write(dir.resolve("findings.json"), Samples.sampleFindings());
    }

    private JsonNode report() {
        return Json.readTree(tmp.resolve("out/report.json"));
    }

    private String markdown() throws IOException {
        return TextFiles.read(tmp.resolve("out/report.md"));
    }

    private static List<String> texts(JsonNode n) {
        List<String> out = new ArrayList<>();
        n.forEach(x -> out.add(x.asText()));
        return out;
    }

    @Test
    void theFunctionalScoreLeavesTheTechnicalQuestionsOut() throws IOException {
        QuestionsFile both = Json.read(FIXTURES.resolve("two-tracks-1.json"), QuestionsFile.class);
        QuestionsFile functional = Json.read(FIXTURES.resolve("two-tracks-1.json"), QuestionsFile.class);
        functional.questions.removeIf(q -> "technical".equals(q.track));
        assertThat(functional.questions).hasSize(3);
        AnswerKey key = AnswerKey.load(Samples.KEY);
        Grader.Result a = Grader.grade(key, both, Samples.sampleFindings(), null, Samples.FEATURE, "t", "k", List.of());
        Grader.Result b = Grader.grade(key, functional, Samples.sampleFindings(), null, Samples.FEATURE, "t", "k", List.of());
        assertThat(Json.compact(ReportWriter.toMap(a))).isEqualTo(Json.compact(ReportWriter.toMap(b)));
        assertThat(ReportWriter.toMarkdown(a)).isEqualTo(ReportWriter.toMarkdown(b));

        fixture("two-tracks-1.json", Samples.FEATURE);
        Run r = grade("--technical-key", TechnicalRulesTest.KEY_1.toString());
        assertThat(r.exit()).as(r.err()).isZero();
        JsonNode s = report().get("summary");
        assertThat(s.get("questions").asInt()).isEqualTo(3);
        assertThat(s.get("issuesRaised").asInt()).isEqualTo(2);
        assertThat(s.get("questionsMatchingNeither").asInt()).isEqualTo(1);
        assertThat(texts(report().get("unmatchedQuestions"))).containsExactly("GQ-003");
        assertThat(texts(report().get("notes"))).containsExactly("7 technical question(s) are scored apart, in the technical track");
        assertThat(r.out()).contains("Recall 2 of 16 (12.5%); questions 3, matching no issue 1");
    }

    @Test
    void theTechnicalTrackIsScoredApartWithRecallKnowledgeAnswerersAndFalseAlarms() throws IOException {
        fixture("two-tracks-1.json", Samples.FEATURE);
        Run r = grade("--technical-key", TechnicalRulesTest.KEY_1.toString());
        assertThat(r.exit()).as(r.err()).isZero();
        JsonNode j = report();
        assertThat(j.fieldNames()).toIterable().containsExactly("schema", "feature", "generatedAt", "answerKey", "summary", "issues",
                "missed", "questions", "unmatchedQuestions", "deviationQuestions", "counts", "deviations", "cost", "notes", "technical");
        JsonNode t = j.get("technical");
        assertThat(t.get("answerKey").asText()).isEqualTo("answer-key-technical.yaml");
        assertThat(t.get("graded").asBoolean()).isTrue();
        JsonNode s = t.get("summary");
        assertThat(s.get("issues").asInt()).isEqualTo(7);
        assertThat(s.get("issuesRaised").asInt()).isEqualTo(3);
        assertThat(s.get("recall").asDouble()).isEqualTo(0.429);
        assertThat(s.get("knowledgeOnlyIssues").asInt()).isEqualTo(3);
        assertThat(s.get("knowledgeOnlyRaised").asInt()).isEqualTo(1);
        assertThat(s.get("otherIssues").asInt()).isEqualTo(4);
        assertThat(s.get("otherRaised").asInt()).isEqualTo(2);
        assertThat(s.get("raisedWithTheExpectedAnswerer").asInt()).isEqualTo(2);
        assertThat(s.get("questions").asInt()).isEqualTo(7);
        assertThat(s.get("questionsMatchingAnIssue").asInt()).isEqualTo(3);
        assertThat(s.get("falseAlarms").asInt()).isEqualTo(2);
        assertThat(s.get("questionsMatchingNeither").asInt()).isEqualTo(2);
        assertThat(s.get("questionsRepeatingAFunctionalIssue").asInt()).isEqualTo(1);

        JsonNode t1 = t.get("issues").get(0);
        assertThat(t1.get("id").asText()).isEqualTo("T1");
        assertThat(texts(t1.get("questions"))).containsExactly("GQ-004");
        assertThat(texts(t1.get("sourceConfirmedQuestions"))).containsExactly("GQ-004");
        assertThat(texts(t1.get("questionsToTheExpectedAnswerer"))).containsExactly("GQ-004");
        JsonNode t3 = t.get("issues").get(2);
        assertThat(texts(t3.get("questions"))).containsExactly("GQ-006");
        assertThat(texts(t3.get("sourceConfirmedQuestions"))).as("by its note").containsExactly("GQ-006");
        assertThat(texts(t3.get("answerers"))).containsExactly("tech-lead", "ba");
        assertThat(texts(t3.get("questionsToTheExpectedAnswerer"))).containsExactly("GQ-006");
        JsonNode t5 = t.get("issues").get(4);
        assertThat(t5.get("knowledgeOnly").asBoolean()).isTrue();
        assertThat(t5.get("skill").asText()).isEqualTo("security.token-service");
        assertThat(texts(t5.get("questions"))).containsExactly("GQ-005");
        assertThat(t5.get("questionsToTheExpectedAnswerer")).as("sent to the developer, not the tech lead").isEmpty();
        assertThat(texts(t.get("missed"))).containsExactly("T2", "T4", "T6", "T7");
        assertThat(texts(t.get("alreadyAnswered").get(0).get("askedBy"))).containsExactly("GQ-007");
        // GQ-006 also matches A2 (the carrier case), but it raises T3, so it is no false alarm
        assertThat(t.get("alreadyAnswered").get(1).get("askedBy")).isEmpty();
        assertThat(texts(t.get("questions").get(2).get("alreadyAnswered"))).containsExactly("A2");
        assertThat(texts(t.get("alreadyAnswered").get(3).get("askedBy"))).containsExactly("GQ-008");
        assertThat(texts(t.get("falseAlarmQuestions"))).containsExactly("GQ-007", "GQ-008");
        assertThat(texts(t.get("unmatchedQuestions"))).containsExactly("GQ-009", "GQ-010");
        JsonNode gq9 = t.get("questions").get(5);
        assertThat(gq9.get("id").asText()).isEqualTo("GQ-009");
        assertThat(gq9.get("functionalIssues").get(0).asInt()).as("repeats functional issue 5").isEqualTo(5);
        assertThat(t.get("questions").get(0).get("notes").get(0).asText()).isEqualTo("DN-001");
        assertThat(t.get("passMark").get("minRecall").isNull()).isTrue();
        assertThat(t.get("passMark").get("maxFalseAlarms").isNull()).isTrue();
        assertThat(t.get("passMark").get("meets").isNull()).isTrue();
        assertThat(t.get("counts").get("byAnswerer").get("tech-lead").asInt()).isEqualTo(2);
        assertThat(t.get("notes")).isEmpty();

        assertThat(r.out()).contains("Technical track: recall 3 of 7 (42.9%), knowledge-only 1 of 3; questions 7, false alarms 2, "
                + "matching neither 2; pass mark none yet (set after the first baseline run)");
        String md = markdown();
        assertThat(md).contains("- Technical track, scored apart (see its section at the end): recall 3 of 7 (42.9%)")
                .contains("- Questions written: 3, of which 2 match a seeded issue")
                .contains("\n## Technical track\n").contains("Answer key: answer-key-technical.yaml")
                .contains("- Recall: **3 of 7** seeded technical issues raised (42.9%)")
                .contains("only a microskill's Questions can surface: 1 of 3 raised").contains("the others: 2 of 4")
                .contains("- Raised with a question to the expected answerer: 2 of 3")
                .contains("2 are false alarms (they ask what the inputs already answer); 2 match neither (for a human to judge); "
                        + "1 of the rest repeat a functional issue")
                .contains("- Pass mark: none yet (set after the first baseline run)")
                .contains("| T5 | Skill question | How the API signs in to OMS, the Carrier Gateway and the Payment Service is not stated "
                        + "| security.token-service | yes | yes | tech-lead (not asked) | GQ-005 |")
                .contains("- T4. DN-003 and flow step 4 call the Carrier Gateway directly")
                .contains("- **GQ-007** (A1)").contains("- **GQ-008** (A4)")
                .contains("- **GQ-009** (ba, non-blocking, stakes medium; refs: final-api-mapping)")
                .contains("  - Repeats functional issue(s): 5").contains("- By answerer: api-designer 1, ba 2, developer 2, tech-lead 2");
        // the functional sections come first, unchanged in form; the technical section is the last one
        assertThat(md.indexOf("## Cost")).isLessThan(md.indexOf("## Technical track"));
    }

    @Test
    void withoutATechnicalKeyTheTechnicalQuestionsAreListedAndNotGraded() throws IOException {
        fixture("two-tracks-1.json", Samples.FEATURE);
        Run r = grade();
        assertThat(r.exit()).as(r.err()).isZero();
        JsonNode t = report().get("technical");
        assertThat(t.get("answerKey").isNull()).isTrue();
        assertThat(t.get("graded").asBoolean()).isFalse();
        assertThat(t.get("summary").fieldNames()).toIterable().containsExactly("questions");
        assertThat(t.get("summary").get("questions").asInt()).isEqualTo(7);
        assertThat(t.has("issues")).isFalse();
        assertThat(t.get("questions").get(0).has("issues")).isFalse();
        assertThat(texts(t.get("notes"))).anyMatch(n -> n.contains("no technical key was given (--technical-key)"));
        assertThat(r.out()).contains("Technical track: 7 question(s), not graded (no technical key)");
        assertThat(markdown()).contains("No technical key was given (`--technical-key`), so these 7 question(s) are listed, not graded.")
                .contains("- **GQ-004** (tech-lead, blocking, stakes medium; refs: orders-integration-standards/library-names, DN-001)");
        assertThat(report().get("summary").get("questions").asInt()).isEqualTo(3);
    }

    @Test
    void aTechnicalKeyWithNoTechnicalQuestionGradesZeroAndLeavesTheFunctionalReportAsItWas() throws IOException {
        Samples.write(tmp, Samples.FEATURE, Samples.goodRun(), Samples.sampleFindings());
        Run r = grade("--technical-key", TechnicalRulesTest.KEY_1.toString());
        assertThat(r.exit()).as(r.err()).isZero();
        JsonNode t = report().get("technical");
        assertThat(t.get("summary").get("issuesRaised").asInt()).isZero();
        assertThat(t.get("missed")).hasSize(7);
        assertThat(texts(t.get("notes"))).containsExactly("questions.json holds no technical question: no technical issue counts as raised");
        assertThat(report().get("notes")).isEmpty();

        // the functional part is the report of slice 1: the same map, and the same text but the one summary line and the
        // last section
        AnswerKey key = AnswerKey.load(Samples.KEY);
        Grader.Result fr = Grader.grade(key, Samples.goodRun(), Samples.sampleFindings(), null, Samples.FEATURE, "t", "k", List.of());
        Grader.Technical tr = Grader.gradeTechnical(TechnicalKey.load(TechnicalRulesTest.KEY_1), "answer-key-technical.yaml",
                List.of(), key, Grader.Marks.none(), List.of());
        var withTech = new java.util.LinkedHashMap<>(ReportWriter.toMap(fr, tr));
        assertThat(withTech.remove("technical")).isNotNull();
        assertThat(Json.compact(withTech)).isEqualTo(Json.compact(ReportWriter.toMap(fr)));
        String md = ReportWriter.toMarkdown(fr, tr);
        String line = "- Technical track, scored apart (see its section at the end): " + ReportWriter.technicalLine(tr) + "\n";
        assertThat(md).contains(line);
        String without = md.replace(line, "");
        String functionalOnly = without.substring(0, without.indexOf("\n## Technical track\n"));
        assertThat(functionalOnly).isEqualTo(ReportWriter.toMarkdown(fr));
    }

    @Test
    void thePassMarkIsAbsentByDefaultAndCheckedWhenGiven() throws IOException {
        fixture("two-tracks-1.json", Samples.FEATURE);
        Run met = grade("--technical-key", TechnicalRulesTest.KEY_1.toString(), "--technical-min-recall", "0.4");
        assertThat(met.exit()).as(met.err()).isZero();
        JsonNode mark = report().get("technical").get("passMark");
        assertThat(mark.get("minRecall").asDouble()).isEqualTo(0.4);
        assertThat(mark.get("maxFalseAlarms").isNull()).isTrue();
        assertThat(mark.get("meets").asBoolean()).isTrue();
        assertThat(met.out()).contains("pass mark recall at least 40.0%: met");

        Run notMet = grade("--technical-key", TechnicalRulesTest.KEY_1.toString(), "--technical-min-recall", "0.4",
                "--technical-max-false-alarms", "1");
        assertThat(notMet.exit()).as("a mark not met is reported, not an error").isZero();
        assertThat(report().get("technical").get("passMark").get("meets").asBoolean()).isFalse();
        assertThat(markdown()).contains("- Pass mark: recall at least 40.0% and at most 1 false alarm(s): **not met**");

        grade("--technical-key", TechnicalRulesTest.KEY_1.toString(), "--technical-max-false-alarms", "2");
        assertThat(report().get("technical").get("passMark").get("meets").asBoolean()).isTrue();
        grade("--technical-key", TechnicalRulesTest.KEY_1.toString(), "--technical-min-recall", "0.5");
        assertThat(report().get("technical").get("passMark").get("meets").asBoolean()).isFalse();
    }

    @Test
    void wrongTechnicalArgumentsExitTwo() throws IOException {
        fixture("two-tracks-1.json", Samples.FEATURE);
        Run noKey = grade("--technical-min-recall", "0.8");
        assertThat(noKey.exit()).isEqualTo(2);
        assertThat(noKey.err()).contains("a technical pass mark needs --technical-key");
        Run high = grade("--technical-key", TechnicalRulesTest.KEY_1.toString(), "--technical-min-recall", "80");
        assertThat(high.exit()).isEqualTo(2);
        assertThat(high.err()).contains("--technical-min-recall must be from 0 to 1");
        Run negative = grade("--technical-key", TechnicalRulesTest.KEY_1.toString(), "--technical-max-false-alarms", "-1");
        assertThat(negative.exit()).isEqualTo(2);
        Run swapped = grade(Samples.FEATURE, TechnicalRulesTest.KEY_1, "--technical-key", Samples.KEY.toString());
        assertThat(swapped.exit()).isEqualTo(2);
        assertThat(swapped.err()).contains("is a key of the technical track");
        Run otherSample = grade("--technical-key", TechnicalRulesTest.KEY_2.toString());
        assertThat(otherSample.exit()).isEqualTo(2);
        assertThat(otherSample.err()).contains("the technical key is for sample-return-request, the functional key for sample-order-status");
        Run functionalAsTechnical = grade("--technical-key", Samples.KEY.toString());
        assertThat(functionalAsTechnical.exit()).isEqualTo(2);
        assertThat(functionalAsTechnical.err()).contains("is not a key of the technical track");
        assertThat(tmp.resolve("out")).as("nothing written for wrong arguments").doesNotExist();
    }

    @Test
    void theSecondSampleIsGradedWithItsOwnKeys() throws IOException {
        fixture("two-tracks-2.json", "sample-return-request");
        Run r = grade("sample-return-request", KEY_2, "--technical-key", TechnicalRulesTest.KEY_2.toString());
        assertThat(r.exit()).as(r.err()).isZero();
        JsonNode j = report();
        assertThat(j.get("summary").get("questions").asInt()).isEqualTo(1);
        assertThat(j.get("issues").get(2).get("raised").asBoolean()).as("functional issue 3, duplicates").isTrue();
        JsonNode t = j.get("technical").get("summary");
        assertThat(t.get("issuesRaised").asInt()).isEqualTo(2);
        assertThat(t.get("knowledgeOnlyRaised").asInt()).isEqualTo(1);
        assertThat(t.get("falseAlarms").asInt()).isEqualTo(1);
        assertThat(texts(j.get("technical").get("falseAlarmQuestions"))).containsExactly("GQ-004");
        assertThat(texts(j.get("technical").get("missed"))).containsExactly("T2", "T3", "T4", "T5");
    }

    @Test
    void theHelpOfGradeAndSdkRunNamesTheTechnicalOptions() {
        for (String cmd : new String[] {"grade", "sdk-run"}) {
            StringWriter out = new StringWriter();
            assertThat(Main.run(new String[] {cmd, "--help"}, new PrintWriter(out), new PrintWriter(new StringWriter()))).isZero();
            assertThat(out.toString()).as(cmd).contains("--technical-key", "--technical-min-recall", "--technical-max-false-alarms");
        }
    }

    @Test
    void sdkRunChecksTheTechnicalArgumentsBeforeItStartsAnything() throws IOException {
        Path ws = Files.createDirectories(tmp.resolve("ws/.git")).getParent();
        Path plugin = Files.createDirectories(tmp.resolve("plugin"));
        String[] base = {"sdk-run", "--workspace", ws.toString(), "--feature", "sample-order-status", "--plugin-dir",
            plugin.toString(), "--out", tmp.resolve("sdk-out").toString()};
        StringWriter err = new StringWriter();
        assertThat(Main.run(concat(base, "--technical-key", TechnicalRulesTest.KEY_1.toString()), new PrintWriter(new StringWriter()),
                new PrintWriter(err))).isEqualTo(2);
        assertThat(err.toString()).contains("--technical-key needs --key");
        StringWriter err2 = new StringWriter();
        assertThat(Main.run(concat(base, "--key", Samples.KEY.toString(), "--technical-key", Samples.KEY.toString()),
                new PrintWriter(new StringWriter()), new PrintWriter(err2))).isEqualTo(2);
        assertThat(err2.toString()).contains("is not a key of the technical track");
        StringWriter err3 = new StringWriter();
        assertThat(Main.run(concat(base, "--key", Samples.KEY.toString(), "--technical-max-false-alarms", "1"),
                new PrintWriter(new StringWriter()), new PrintWriter(err3))).isEqualTo(2);
        assertThat(err3.toString()).contains("needs --technical-key");
        assertThat(tmp.resolve("sdk-out")).doesNotExist();
    }

    private static String[] concat(String[] a, String... b) {
        String[] r = java.util.Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }
}
