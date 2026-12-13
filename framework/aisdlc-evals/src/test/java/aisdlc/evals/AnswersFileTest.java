package aisdlc.evals;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.engine.Answer;
import aisdlc.evals.sdk.EvalAskBroker;
import aisdlc.evals.sdk.ScriptedAnswers;
import aisdlc.questions.Question;
import aisdlc.runner.AskReply;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** evals/grill/answers-1.yaml against the answer key: every issue's reasonable questions find that issue's scripted answer. */
class AnswersFileTest {

    static final Path ANSWERS = Path.of("..", "evals", "grill", "answers-1.yaml");

    @TempDir
    Path tmp;

    @Test
    void theFileHasOneAnswerForEachIssueOfTheKey() {
        AnswerKey key = AnswerKey.load(Samples.KEY);
        ScriptedAnswers s = ScriptedAnswers.load(ANSWERS, key);
        assertThat(s.entries()).hasSize(key.issues().size());
        assertThat(s.entries()).extracting(ScriptedAnswers.Entry::label).containsExactly(
                key.issues().stream().map(i -> "issue " + i.id()).toArray(String[]::new));
        assertThat(s.entries()).allSatisfy(e -> {
            assertThat(e.accept()).isFalse();
            assertThat(e.answer()).isNotBlank();
        });
    }

    @Test
    void aReasonableQuestionOfEachIssueGetsThatIssuesAnswer() throws Exception {
        AnswerKey key = AnswerKey.load(Samples.KEY);
        ScriptedAnswers s = ScriptedAnswers.load(ANSWERS, key);
        Map<Integer, String> answerOf = new TreeMap<>();
        for (int i = 1; i <= 16; i++) {
            final int id = i;
            answerOf.put(id, s.entries().stream().filter(e -> e.label().equals("issue " + id)).findFirst().orElseThrow().answer());
        }
        EvalAskBroker broker = new EvalAskBroker(s, qid -> null, tmp.resolve("answers.jsonl"));
        int n = 0;
        for (var e : Samples.REASONABLE.entrySet()) {
            for (String[] qa : e.getValue()) {
                Question q = new Question();
                q.id = "GQ-" + String.format("%03d", ++n);
                q.question = qa[0];
                q.why = qa[1];
                Answer a = new Answer();
                a.kind = Answer.ASK;
                a.id = "S-" + n;
                a.ask = new Answer.Ask();
                a.ask.questionId = q.id;
                a.ask.question = q.question;
                a.ask.why = q.why;
                AskReply r = broker.onAsk("sample-order-status", a);
                assertThat(r.kind()).as("issue " + e.getKey() + ": " + qa[0]).isEqualTo(AskReply.Kind.ANSWER);
                // the first entry that matches wins; a question can match two issues' rules, so it must at least find an entry
                // of an issue it matches
                assertThat(Grader.issuesFor(key, q)).as(qa[0]).contains(e.getKey());
                int found = answerOf.entrySet().stream().filter(x -> x.getValue().equals(r.text())).findFirst().orElseThrow().getKey();
                assertThat(Grader.issuesFor(key, q)).as("the answer found is of an issue the question matches: " + qa[0])
                        .contains(found);
            }
        }
        assertThat(n).isGreaterThanOrEqualTo(32);
    }
}
