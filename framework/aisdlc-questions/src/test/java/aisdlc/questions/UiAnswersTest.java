package aisdlc.questions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Answers recorded from the UI (slice 1c, O-76; WP28): the source constants, the overload with a source, answerFor. */
class UiAnswersTest {

    @TempDir
    Path tmp;

    TestRepo repo;
    QuestionService svc;

    @BeforeEach
    void setUp() throws Exception {
        repo = new TestRepo(tmp.resolve("repo"));
        svc = repo.service();
        svc.add(List.of(TestRepo.q("one", "developer", true, "high"), TestRepo.q("two", "ba", false, "medium")));
        repo.clock.advance(Duration.ofMinutes(5));
    }

    private static int code(Runnable r) {
        try {
            r.run();
        } catch (AisdlcException e) {
            return e.exitCode();
        }
        return 0;
    }

    @Test
    void theSourceConstantsAreTheWordsOfO76() {
        assertThat(Answer.UI).isEqualTo("developer, in the UI");
        assertThat(Answer.UI_ENTRY).isEqualTo("entered in the UI");
        assertThat(Answer.CHAT).isEqualTo("developer, in chat");
        assertThat(Answer.IMPORT).isEqualTo("import");
    }

    @Test
    void anAnswerTypedInTheUiIsRecordedAsTypedByTheDeveloperWithTheUiSource() throws Exception {
        String typed = "  Yes -  use  RECEIVED\r\n(see $call and %PATH%)  ";
        Question q = svc.answer("GQ-001", typed, Answer.DIFFERENT, Answer.UI);
        assertThat(q.answer.text).isEqualTo(typed);
        assertThat(q.answer.by).isEqualTo("developer");
        assertThat(q.answer.source).isEqualTo("developer, in the UI");
        assertThat(q.answer.at).isEqualTo("2026-12-13T10:05:00Z");
        assertThat(q.answer.vsAssumption).isEqualTo("different");
        assertThat(q.status).as("the status stays as it is").isEqualTo("open");
        // it is written and reads back: the file check accepts the new source
        Question back = repo.service().get("GQ-001").orElseThrow();
        assertThat(back.answer.source).isEqualTo(Answer.UI);
        assertThat(back.answer.text).isEqualTo(typed);
        assertThat(Files.readString(repo.featureDir().resolve("questions.md"))).contains("(developer, developer, in the UI, ");
    }

    @Test
    void theOverloadTakesOnlyTheDevelopersOwnSources() {
        assertThat(svc.answer("GQ-001", "chat words", null, Answer.CHAT).answer.source).isEqualTo(Answer.CHAT);
        assertThat(svc.answer("GQ-001", "chat words", null).answer.source).as("1a's form is chat").isEqualTo(Answer.CHAT);
        assertThat(code(() -> svc.answer("GQ-001", "x", null, Answer.IMPORT))).isEqualTo(2);
        assertThat(code(() -> svc.answer("GQ-001", "x", null, Answer.UI_ENTRY))).isEqualTo(2);
        assertThat(code(() -> svc.answer("GQ-001", "x", null, null))).isEqualTo(2);
        assertThat(code(() -> svc.answer("GQ-001", "x", null, "agent"))).isEqualTo(2);
        assertThat(code(() -> svc.answer("GQ-001", " ", null, Answer.UI))).isEqualTo(2);
        assertThat(code(() -> svc.answer("GQ-001", "x", "maybe", Answer.UI))).isEqualTo(2);
        assertThat(code(() -> svc.answer("GQ-009", "x", null, Answer.UI))).isEqualTo(2);
    }

    @Test
    void answerForRecordsTheAnswerersNameWithTheEntrySource() {
        String typed = "Use the warehouse code.\nNot the shop code.";
        Question q = svc.answerFor("GQ-002", typed, "  A. Analyst ", Answer.AS_ASSUMED);
        assertThat(q.answer.text).isEqualTo(typed);
        assertThat(q.answer.by).isEqualTo("A. Analyst");
        assertThat(q.answer.source).isEqualTo("entered in the UI");
        assertThat(q.answer.at).isEqualTo("2026-12-13T10:05:00Z");
        assertThat(q.answer.vsAssumption).isEqualTo("as-assumed");
        assertThat(q.status).isEqualTo("open");
        assertThat(repo.service().get("GQ-002").orElseThrow().answer.source).isEqualTo(Answer.UI_ENTRY);
        assertThat(svc.openByAnswerer().get("ba")).isEmpty();
    }

    @Test
    void answerForNeedsAName() {
        assertThat(code(() -> svc.answerFor("GQ-002", "x", null, null))).isEqualTo(2);
        assertThat(code(() -> svc.answerFor("GQ-002", "x", "   ", null))).isEqualTo(2);
        assertThat(code(() -> svc.answerFor("GQ-002", "", "A. Analyst", null))).isEqualTo(2);
        assertThat(code(() -> svc.answerFor("GQ-002", "x", "A. Analyst", "maybe"))).isEqualTo(2);
        assertThat(code(() -> svc.answerFor("GQ-009", "x", "A. Analyst", null))).isEqualTo(2);
        assertThat(svc.get("GQ-002").orElseThrow().answer).as("nothing recorded").isNull();
    }

    @Test
    void theFileCheckStillRefusesHandWrittenSourcesAndAUiAnswerByAnotherName() throws Exception {
        svc.answer("GQ-001", "x", null, Answer.UI);
        Path file = repo.featureDir().resolve("questions.json");
        rewriteFirstAnswer(file, Map.of("text", "x", "by", "somebody", "source", Answer.UI, "at", "2026-12-13T10:00:00Z"));
        assertThatThrownBy(() -> svc.load()).hasMessageContaining("typed in the UI must be by 'developer'");
        rewriteFirstAnswer(file, Map.of("text", "x", "by", "A. Analyst", "source", Answer.UI_ENTRY, "at", "2026-12-13T10:00:00Z"));
        assertThat(svc.load().find("GQ-001").answer.by).isEqualTo("A. Analyst");
        rewriteFirstAnswer(file, Map.of("text", "x", "by", "A. Analyst", "source", "in the UI", "at", "2026-12-13T10:00:00Z"));
        assertThatThrownBy(() -> svc.load()).hasMessageContaining("source 'in the UI'");
    }

    @SuppressWarnings("unchecked")
    private static void rewriteFirstAnswer(Path file, Map<String, Object> answer) throws Exception {
        Map<String, Object> m = Json.mapper().readValue(Files.readString(file), Map.class);
        List<Map<String, Object>> qs = (List<Map<String, Object>>) m.get("questions");
        Map<String, Object> first = qs.stream().filter(q -> "GQ-001".equals(q.get("id"))).findFirst().orElseThrow();
        first.put("answer", answer);
        Files.writeString(file, Json.pretty(m));
    }
}
