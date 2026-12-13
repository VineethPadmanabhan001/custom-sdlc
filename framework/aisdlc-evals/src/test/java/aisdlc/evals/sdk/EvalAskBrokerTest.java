package aisdlc.evals.sdk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import aisdlc.engine.Answer;
import aisdlc.evals.AnswerKey;
import aisdlc.questions.Question;
import aisdlc.runner.AskReply;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The ask broker's matching and fallback (WP38; 12.1). */
class EvalAskBrokerTest {

    static final Path KEY = Path.of("..", "evals", "grill", "answer-key.yaml");

    @TempDir
    Path tmp;

    private static Question question(String id, String text, String why, String recommended, String... chunks) {
        Question q = new Question();
        q.id = id;
        q.question = text;
        q.why = why;
        q.recommended = recommended;
        q.refs.chunks = List.of(chunks);
        return q;
    }

    private static Answer ask(Question q) {
        Answer a = new Answer();
        a.kind = Answer.ASK;
        a.id = "S-" + q.id;
        a.ask = new Answer.Ask();
        a.ask.questionId = q.id;
        a.ask.question = q.question;
        a.ask.why = q.why;
        a.ask.recommended = q.recommended;
        return a;
    }

    private static Answer choice(String type, Answer.Choice... choices) {
        Answer a = new Answer();
        a.kind = Answer.ASK;
        a.id = "S-choice";
        a.ask = new Answer.Ask();
        a.ask.type = type;
        a.ask.prompt = "Accept?";
        a.ask.choices = List.of(choices);
        return a;
    }

    private ScriptedAnswers scripts(String yaml) throws IOException {
        Path f = tmp.resolve("answers.yaml");
        Files.writeString(f, yaml);
        return ScriptedAnswers.load(f, AnswerKey.load(KEY));
    }

    private EvalAskBroker broker(ScriptedAnswers s, Map<String, Question> known) {
        return new EvalAskBroker(s, known::get, tmp.resolve("out").resolve("answers.jsonl"));
    }

    private List<JsonNode> log() throws IOException {
        List<JsonNode> out = new ArrayList<>();
        for (String l : Files.readAllLines(tmp.resolve("out").resolve("answers.jsonl"))) {
            if (!l.isBlank()) {
                out.add(Json.parse(l));
            }
        }
        return out;
    }

    @Test
    void aQuestionThatMatchesAnIssueEntryByTermsGetsItsAnswerWords() throws Exception {
        ScriptedAnswers s = scripts("""
                schema: 1
                answers:
                  - issue: 5
                    answer: "UTC, with a Z."
                  - issue: 4
                    answer: "Omit the field."
                """);
        Question q = question("GQ-001", "Is createdAt returned in UTC with a Z suffix, or in a local offset? The design only says to"
                + " convert epoch milliseconds to ISO-8601.", "No time zone is stated.", "UTC", "final-api-mapping");
        EvalAskBroker b = broker(s, Map.of(q.id, q));
        AskReply r = b.onAsk("sample-order-status", ask(q));
        assertThat(r.kind()).isEqualTo(AskReply.Kind.ANSWER);
        assertThat(r.text()).isEqualTo("UTC, with a Z.");
        JsonNode line = log().get(0);
        assertThat(line.path("reply").asText()).isEqualTo("answer");
        assertThat(line.path("matched").asText()).isEqualTo("issue 5, by terms");
        assertThat(line.path("questionId").asText()).isEqualTo("GQ-001");
        assertThat(line.path("text").asText()).isEqualTo("UTC, with a Z.");
    }

    @Test
    void aQuestionThatMatchesNoEntryGetsItsRecommendedAnswer() throws Exception {
        ScriptedAnswers s = scripts("schema: 1\nanswers:\n  - issue: 5\n    answer: \"UTC.\"\n");
        Question q = question("GQ-002", "Which logging library should the service use?", "Not decided.", "slf4j");
        EvalAskBroker b = broker(s, Map.of(q.id, q));
        assertThat(b.onAsk("f", ask(q)).kind()).isEqualTo(AskReply.Kind.ACCEPT_RECOMMENDED);
        assertThat(log().get(0).path("reply").asText()).isEqualTo("accept-recommended");
        assertThat(log().get(0).path("matched").isNull()).isTrue();
        assertThat(broker(ScriptedAnswers.none(), Map.of()).onAsk("f", ask(q)).kind()).isEqualTo(AskReply.Kind.ACCEPT_RECOMMENDED);
    }

    @Test
    void anEntryCanAcceptTheRecommendedAnswerOnPurpose() throws Exception {
        ScriptedAnswers s = scripts("""
                schema: 1
                answers:
                  - issue: 5
                    accept: true
                """);
        Question q = question("GQ-003", "Is createdAt in UTC with a Z suffix or a local offset?", "No time zone is stated.", "UTC");
        AskReply r = broker(s, Map.of(q.id, q)).onAsk("f", ask(q));
        assertThat(r.kind()).isEqualTo(AskReply.Kind.ACCEPT_RECOMMENDED);
        assertThat(log().get(0).path("matched").asText()).isEqualTo("issue 5, by terms");
    }

    @Test
    void aChunkAloneMatchesOnlyWhenExactlyOneEntryHasIt() throws Exception {
        // issues 16 and 14 do not share the chunk "open-points" with any other entry here; 4 and 5 share "final-api-mapping"
        ScriptedAnswers s = scripts("""
                schema: 1
                answers:
                  - issue: 16
                    answer: "Left out on purpose."
                  - issue: 4
                    answer: "Omit it."
                  - issue: 5
                    answer: "UTC."
                """);
        Question onlyOne = question("GQ-004", "Should anything else be returned?", "Unclear.", "no", "open-points");
        AskReply r = broker(s, Map.of(onlyOne.id, onlyOne)).onAsk("f", ask(onlyOne));
        assertThat(r.kind()).isEqualTo(AskReply.Kind.ANSWER);
        assertThat(r.text()).isEqualTo("Left out on purpose.");
        assertThat(log().get(0).path("matched").asText()).isEqualTo("issue 16, by chunk");

        Question shared = question("GQ-005", "Something unrelated to any term?", "Unclear.", "no", "final-api-mapping");
        AskReply r2 = broker(s, Map.of(shared.id, shared)).onAsk("f", ask(shared));
        assertThat(r2.kind()).as("final-api-mapping is in issues 4, 5 and 16: ambiguous, so no entry").isEqualTo(
                AskReply.Kind.ACCEPT_RECOMMENDED);
    }

    @Test
    void anEntryWithItsOwnTermsAndChunksNeedsNoKey() throws Exception {
        Path f = tmp.resolve("own.yaml");
        Files.writeString(f, """
                schema: 1
                answers:
                  - match: [['order identifier', 'orderId'], ['name']]
                    answer: "orderId."
                  - chunks: [api-flow]
                    answer: "Retry once."
                """);
        ScriptedAnswers s = ScriptedAnswers.load(f, null);
        Question byTerms = question("GQ-006", "Which name does the API use for the order identifier?", "They differ.", "orderId");
        Question byChunk = question("GQ-007", "What if OMS is down?", "Unclear.", "502", "api-flow");
        EvalAskBroker b = broker(s, Map.of(byTerms.id, byTerms, byChunk.id, byChunk));
        assertThat(b.onAsk("f", ask(byTerms)).text()).isEqualTo("orderId.");
        assertThat(b.onAsk("f", ask(byChunk)).text()).isEqualTo("Retry once.");
    }

    @Test
    void aQuestionTheBrokerCannotLookUpIsMatchedOnItsTextAlone() throws Exception {
        ScriptedAnswers s = scripts("schema: 1\nanswers:\n  - issue: 5\n    answer: \"UTC.\"\n");
        Question q = question("GQ-008", "Is createdAt returned in UTC with a Z suffix or a local offset?", "No time zone is stated.", "UTC");
        assertThat(broker(s, new HashMap<>()).onAsk("f", ask(q)).kind()).isEqualTo(AskReply.Kind.ANSWER);
    }

    @Test
    void choicesGetAcceptWithAReasonWhenItNeedsOne() throws Exception {
        EvalAskBroker b = broker(ScriptedAnswers.none(), Map.of());
        AskReply patch = b.onAsk("f", choice(Answer.ASK_PATCH, new Answer.Choice("accept", "Accept", false),
                new Answer.Choice("reject", "Reject, and say why", true)));
        assertThat(patch.kind()).isEqualTo(AskReply.Kind.CHOOSE);
        assertThat(patch.choice()).isEqualTo("accept");
        assertThat(patch.text()).isNull();

        AskReply files = b.onAsk("f", choice(Answer.ASK_FILES, new Answer.Choice("accept", "Accept, and say why", true),
                new Answer.Choice("reject", "Reject", false)));
        assertThat(files.choice()).isEqualTo("accept");
        assertThat(files.text()).contains("accepted by the eval");

        // skipped tests: 1b's eval rejects them, so an accept that needs a reason is not given
        AskReply tests = b.onAsk("f", choice(Answer.ASK_TESTS, new Answer.Choice("accept", "Accept them, and say why", true),
                new Answer.Choice("reject", "Reject", false)));
        assertThat(tests.choice()).isEqualTo("reject");
        assertThat(log().get(2).path("choice").asText()).isEqualTo("reject");
        assertThat(log().get(0).path("kind").asText()).isEqualTo("choice");

        AskReply none = b.onAsk("f", choice(Answer.ASK_PATCH, new Answer.Choice("other", "Other", false)));
        assertThat(none.waits()).as("a choice it does not know is left to wait").isTrue();
    }

    @Test
    void aBadAnswersFileIsAUsageError() throws Exception {
        for (String yaml : new String[] {
                "schema: 1\n",
                "schema: 1\nanswers:\n  - answer: \"x\"\n",
                "schema: 1\nanswers:\n  - issue: 99\n    answer: \"x\"\n",
                "schema: 1\nanswers:\n  - issue: 1\n",
                "schema: 1\nanswers:\n  - issue: 1\n    answer: \"x\"\n    accept: true\n",
                "schema: 1\nanswers:\n  - match: [[]]\n    answer: \"x\"\n"}) {
            Path f = tmp.resolve("bad.yaml");
            Files.writeString(f, yaml);
            assertThatThrownBy(() -> ScriptedAnswers.load(f, AnswerKey.load(KEY))).as(yaml).isInstanceOf(AisdlcException.class);
        }
        Path f = tmp.resolve("needs-key.yaml");
        Files.writeString(f, "schema: 1\nanswers:\n  - issue: 1\n    answer: \"x\"\n");
        assertThatThrownBy(() -> ScriptedAnswers.load(f, null)).isInstanceOf(AisdlcException.class).hasMessageContaining("--key");
        assertThatThrownBy(() -> ScriptedAnswers.load(tmp.resolve("missing.yaml"), null)).isInstanceOf(AisdlcException.class)
                .hasMessageContaining("not found");
    }
}
