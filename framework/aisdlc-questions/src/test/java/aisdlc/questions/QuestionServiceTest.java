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
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class QuestionServiceTest {

    @TempDir
    Path tmp;

    TestRepo repo;
    QuestionService svc;

    @BeforeEach
    void setUp() throws Exception {
        repo = new TestRepo(tmp.resolve("repo"));
        svc = repo.service();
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
    void addAssignsIdsAndTheRoundFromTheState() {
        repo.setRound(0, false);
        List<Question> first = svc.add(List.of(TestRepo.q("one", "developer", false, "low")));
        assertThat(first.get(0).id).isEqualTo("GQ-001");
        assertThat(first.get(0).round).isEqualTo(1);

        repo.setRound(2, true);
        Question second = svc.add(List.of(TestRepo.q("two", "ba", true, "high"))).get(0);
        assertThat(second.id).isEqualTo("GQ-002");
        assertThat(second.round).isEqualTo(2);

        QuestionsFile f = svc.load();
        assertThat(f.rounds).extracting(r -> r.n).containsExactly(1, 2);
        assertThat(f.round(2).batch).isTrue();
        assertThat(f.round(1).at).isEqualTo("2026-12-13T10:00:00Z");
    }

    @Test
    void addWritesBothFilesInFixedKeyOrder() throws Exception {
        svc.add(List.of(new NewQuestion("  Which status?  ", "w", "r", "api-designer", true, "high",
                List.of("status-derivation", "status-derivation"), List.of("F-002"))));
        String json = Files.readString(repo.featureDir().resolve("questions.json"));
        assertThat(json).doesNotContain("\r").startsWith("{\n  \"schema\": 1,\n  \"rounds\": [");
        assertThat(json.indexOf("\"id\"")).isLessThan(json.indexOf("\"question\""));
        assertThat(json.indexOf("\"question\"")).isLessThan(json.indexOf("\"why\""));
        assertThat(json.indexOf("\"status\"")).isLessThan(json.indexOf("\"answer\""));
        assertThat(json).contains("\"question\": \"Which status?\"");
        assertThat(svc.load().questions.get(0).refs.chunks).containsExactly("status-derivation");
        String md = Files.readString(repo.featureDir().resolve("questions.md"));
        assertThat(md).contains("# Questions: order-status").contains("### GQ-001: Which status?")
                .contains("- Who should answer: api-designer").contains("- Findings: F-002");
    }

    @Test
    void addIsAllOrNothingAndValidatesFields() {
        List<NewQuestion> items = List.of(TestRepo.q("good", "developer", false, "low"),
                new NewQuestion("bad", "w", "r", "nobody", false, "low", null, null));
        assertThat(code(() -> svc.add(items))).isEqualTo(2);
        assertThat(svc.load().questions).isEmpty();
        assertThat(code(() -> svc.add(List.of(new NewQuestion("q", "w", "r", "ba", false, "huge", null, null))))).isEqualTo(2);
        assertThat(code(() -> svc.add(List.of(new NewQuestion(" ", "w", "r", "ba", false, "low", null, null))))).isEqualTo(2);
        assertThat(code(() -> svc.add(List.of(new NewQuestion("q", "w", "r", "ba", false, "low", List.of("Bad Chunk"), null))))).isEqualTo(2);
        assertThat(code(() -> svc.add(List.of(new NewQuestion("q", "w", "r", "ba", false, "low", null, List.of("X-1")))))).isEqualTo(2);
        assertThat(code(() -> svc.add(List.of()))).isEqualTo(2);
    }

    @Test
    void addChecksChunkAndFindingReferencesWhenThoseFilesExist() throws Exception {
        Files.createDirectories(repo.featureDir().resolve("design/chunks"));
        Files.writeString(repo.featureDir().resolve("design/chunks/api-flow.md"), "## API flow\n");
        Files.writeString(repo.featureDir().resolve("findings.json"),
                "{\"schema\":1,\"findings\":[{\"id\":\"F-001\",\"status\":\"open\"}]}");
        assertThat(code(() -> svc.add(List.of(new NewQuestion("q", "w", "r", "ba", false, "low", List.of("nope"), null))))).isEqualTo(2);
        assertThat(code(() -> svc.add(List.of(new NewQuestion("q", "w", "r", "ba", false, "low", null, List.of("F-009")))))).isEqualTo(2);
        List<Question> ok = svc.add(List.of(new NewQuestion("q", "w", "r", "ba", false, "low", List.of("api-flow"), List.of("F-001"))));
        assertThat(ok).hasSize(1);
    }

    @Test
    void addNeedsAStartedFeature() {
        QuestionService other = new QuestionService(repo.root, "other-feature", repo.clock, repo.templates);
        assertThat(code(() -> other.add(List.of(TestRepo.q("q", "ba", false, "low"))))).isEqualTo(2);
    }

    @Test
    void orderIsBlockingThenStakesThenId() {
        svc.add(List.of(
                TestRepo.q("a", "developer", false, "high"),     // GQ-001
                TestRepo.q("b", "developer", true, "low"),       // GQ-002
                TestRepo.q("c", "developer", true, "high"),      // GQ-003
                TestRepo.q("d", "developer", false, "medium"),   // GQ-004
                TestRepo.q("e", "developer", true, "high"),      // GQ-005
                TestRepo.q("f", "ba", true, "high")));           // GQ-006
        assertThat(svc.all()).extracting(q -> q.id)
                .containsExactly("GQ-003", "GQ-005", "GQ-006", "GQ-002", "GQ-001", "GQ-004");
        assertThat(svc.openByAnswerer().get("developer")).extracting(q -> q.id)
                .containsExactly("GQ-003", "GQ-005", "GQ-002", "GQ-001", "GQ-004");
        assertThat(svc.nextDeveloperQuestion().orElseThrow().id).isEqualTo("GQ-003");
        assertThat(svc.nextDeveloperQuestion(Set.of("GQ-003", "GQ-005")).orElseThrow().id).isEqualTo("GQ-002");
        svc.answer("GQ-003", "yes", null);
        assertThat(svc.nextDeveloperQuestion().orElseThrow().id).isEqualTo("GQ-005");
    }

    @Test
    void idsPastNineHundredNinetyNineSortByNumber() {
        assertThat(QuestionRules.ORDER.compare(question("GQ-999"), question("GQ-1000"))).isNegative();
    }

    private static Question question(String id) {
        Question q = new Question();
        q.id = id;
        q.stakes = "low";
        return q;
    }

    @Test
    void answerKeepsTheTextAsGivenAndTheStatusAsIs() {
        svc.add(List.of(TestRepo.q("one", "developer", true, "high")));
        repo.clock.advance(Duration.ofMinutes(5));
        Question q = svc.answer("GQ-001", "  Yes -  use  RECEIVED\n(see call)  ", null);
        assertThat(q.status).isEqualTo("open");
        assertThat(q.answer.text).isEqualTo("  Yes -  use  RECEIVED\n(see call)  ");
        assertThat(q.answer.by).isEqualTo("developer");
        assertThat(q.answer.source).isEqualTo("developer, in chat");
        assertThat(q.answer.at).isEqualTo("2026-12-13T10:05:00Z");
        assertThat(svc.openByAnswerer().get("developer")).isEmpty();
        assertThat(svc.exitCheck().ok()).isTrue();
        assertThat(code(() -> svc.answer("GQ-009", "x", null))).isEqualTo(2);
        assertThat(code(() -> svc.answer("GQ-001", "  ", null))).isEqualTo(2);
        assertThat(code(() -> svc.answer("GQ-001", "x", "maybe"))).isEqualTo(2);
    }

    @Test
    void acceptRecommendedRecordsTheRecommendationAsAnAssumption() {
        svc.add(List.of(TestRepo.q("one", "ba", false, "medium")));
        Question q = svc.acceptRecommended("GQ-001");
        assertThat(q.status).isEqualTo("assumption");
        assertThat(q.answer.text).isEqualTo("rec one");
        assertThat(q.answer.source).isEqualTo("developer, in chat");
        assertThat(q.answer.by).isEqualTo("developer");
    }

    @Test
    void anAcceptanceInTheUiCarriesTheUiAsItsSource() {
        svc.add(List.of(TestRepo.q("one", "ba", false, "medium")));
        Question q = svc.acceptRecommended("GQ-001", Answer.UI);
        assertThat(q.status).isEqualTo("assumption");
        assertThat(q.answer.source).isEqualTo("developer, in the UI");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> svc.acceptRecommended("GQ-001", " "))
                .isInstanceOf(aisdlc.core.AisdlcException.class).hasMessageContaining("source");
    }

    @Test
    void setStatusNeedsAnAnswerExceptForDeferredAndNeverTouchesTheAnswer() {
        svc.add(List.of(TestRepo.q("one", "developer", false, "low"), TestRepo.q("two", "developer", false, "low")));
        assertThat(code(() -> svc.setStatus("GQ-001", "answered", null))).isEqualTo(3);
        assertThat(code(() -> svc.setStatus("GQ-001", "stale", null))).isEqualTo(2);
        assertThat(code(() -> svc.setStatus("GQ-001", "open", null))).isEqualTo(2);
        assertThat(code(() -> svc.setStatus("GQ-077", "deferred", null))).isEqualTo(2);
        assertThat(svc.setStatus("GQ-002", "deferred", "out of scope").statusNote).isEqualTo("out of scope");
        svc.answer("GQ-001", "settled", null);
        Question q = svc.setStatus("GQ-001", "answered", "  clear ");
        assertThat(q.status).isEqualTo("answered");
        assertThat(q.statusNote).isEqualTo("clear");
        assertThat(q.answer.text).isEqualTo("settled");
    }

    @Test
    void answersRecordedSinceAndSinceLastRound() {
        svc.add(List.of(TestRepo.q("one", "developer", false, "low"), TestRepo.q("two", "developer", false, "low")));
        assertThat(svc.answersSinceLastRound()).isEmpty();
        repo.clock.advance(Duration.ofMinutes(1));
        svc.answer("GQ-001", "a", null);
        String between = "2026-12-13T10:01:30Z";
        repo.clock.advance(Duration.ofMinutes(2));
        svc.answer("GQ-002", "b", null);
        assertThat(svc.answerRecordedSince("GQ-001", between)).isFalse();
        assertThat(svc.answerRecordedSince("GQ-002", between)).isTrue();
        assertThat(svc.answerRecordedSince("GQ-002", "2030-01-01T00:00:00Z")).isFalse();
        assertThat(svc.answerRecordedSince("GQ-404", between)).isFalse();
        assertThat(svc.answersRecordedSince(between)).extracting(q -> q.id).containsExactly("GQ-002");
        assertThat(svc.answersSinceLastRound()).extracting(q -> q.id).containsExactly("GQ-001", "GQ-002");

        repo.clock.advance(Duration.ofMinutes(1));
        assertThat(svc.openRound(false)).isEqualTo(2);
        assertThat(svc.answersSinceLastRound()).isEmpty();
        repo.clock.advance(Duration.ofMinutes(1));
        svc.answer("GQ-001", "changed my mind", null);
        assertThat(svc.answersSinceLastRound()).extracting(q -> q.id).containsExactly("GQ-001");
    }

    @Test
    void openRoundNumbersRoundsAndAddReusesIt() {
        assertThat(svc.openRound(false)).isEqualTo(1);
        assertThat(svc.openRound(true)).isEqualTo(2);
        repo.setRound(2, true);
        svc.add(List.of(TestRepo.q("one", "ba", false, "low")));
        QuestionsFile f = svc.load();
        assertThat(f.rounds).hasSize(2);
        assertThat(f.round(2).batch).isTrue();
    }

    @Test
    void unexportedExternalAndExportMarking() {
        svc.add(List.of(TestRepo.q("dev", "developer", false, "low"), TestRepo.q("ba", "ba", false, "low"),
                TestRepo.q("api", "api-designer", true, "high")));
        assertThat(svc.unexportedExternal()).extracting(q -> q.id).containsExactly("GQ-003", "GQ-002");
        QuestionService.Exported e = svc.export();
        assertThat(e.ids()).containsExactly("GQ-003", "GQ-002");
        assertThat(svc.unexportedExternal()).isEmpty();
        assertThat(svc.get("GQ-002").orElseThrow().exportedAt).isEqualTo("2026-12-13T10:00:00Z");
        assertThat(svc.get("GQ-001").orElseThrow().exportedAt).isNull();
    }

    @Test
    void exitCheckListsOpenBlockingAndBlockingAssumptions() {
        svc.add(List.of(TestRepo.q("a", "developer", true, "high"), TestRepo.q("b", "ba", true, "high"),
                TestRepo.q("c", "developer", false, "low"), TestRepo.q("d", "developer", true, "low")));
        ExitCheck c = svc.exitCheck();
        assertThat(c.ok()).isFalse();
        assertThat(c.openBlocking()).containsExactly("GQ-001", "GQ-002", "GQ-004");
        svc.acceptRecommended("GQ-002");
        svc.answer("GQ-001", "yes", null);
        svc.setStatus("GQ-001", "answered", null);
        svc.setStatus("GQ-004", "deferred", "later");
        ExitCheck after = svc.exitCheck();
        assertThat(after.openBlocking()).as("deferred with no answer is still open (A6)").containsExactly("GQ-004");
        assertThat(after.blockingAssumptions()).containsExactly("GQ-002");
        assertThat(after.ok()).isFalse();
        assertThat(after.failures()).anySatisfy(f -> assertThat(f).contains("GQ-002").contains("override"));
        svc.answer("GQ-002", "real answer", "as-assumed");
        svc.setStatus("GQ-002", "answered", null);
        svc.answer("GQ-004", "settled later", null);
        assertThat(svc.exitCheck().ok()).isTrue();
    }

    @Test
    void theGrillerCannotClearAnAcceptedRecommendationOrADeferredBlockingQuestionWithASetStatus() {
        svc.add(List.of(TestRepo.q("a", "developer", true, "high"), TestRepo.q("b", "developer", true, "high"),
                TestRepo.q("c", "developer", true, "high")));
        svc.acceptRecommended("GQ-001");
        svc.setStatus("GQ-001", "answered", "looks fine");
        svc.setStatus("GQ-002", "deferred", "not now");
        svc.answer("GQ-003", "the developer's own words", null);
        svc.setStatus("GQ-003", "answered", null);
        ExitCheck c = svc.exitCheck();
        assertThat(c.blockingAssumptions()).as("the answer was recorded as the accepted recommendation").containsExactly("GQ-001");
        assertThat(c.openBlocking()).as("deferred, and nobody answered it").containsExactly("GQ-002");
        assertThat(c.failures()).hasSize(2);

        svc.setStatus("GQ-001", "follow-up", null);
        assertThat(svc.exitCheck().blockingAssumptions()).containsExactly("GQ-001");
        svc.answer("GQ-001", "the developer decided after all", null);
        assertThat(svc.exitCheck().blockingAssumptions()).as("the developer's own answer replaced it").isEmpty();
    }

    @Test
    void aStaleBlockingQuestionFailsTheExitCheckEvenWithAnAnswer() {
        svc.add(List.of(new NewQuestion("a", "w", "r", "developer", true, "high", List.of("api-flow"), null),
                new NewQuestion("b", "w", "r", "developer", false, "low", List.of("api-flow"), null)));
        svc.answer("GQ-001", "yes", null);
        svc.setStatus("GQ-001", "answered", null);
        assertThat(svc.exitCheck().ok()).isTrue();
        svc.markStaleByChunk(List.of("api-flow"));
        ExitCheck c = svc.exitCheck();
        assertThat(c.staleBlocking()).containsExactly("GQ-001");
        assertThat(c.failures()).singleElement().asString().contains("GQ-001").contains("stale");
        svc.setStatus("GQ-001", "answered", "still holds after the change");
        assertThat(svc.exitCheck().ok()).isTrue();
    }

    @Test
    void markStaleByChunkAndByFinding() {
        svc.add(List.of(
                new NewQuestion("a", "w", "r", "developer", false, "low", List.of("api-flow"), null),
                new NewQuestion("b", "w", "r", "developer", false, "low", List.of("other"), List.of("F-003")),
                new NewQuestion("c", "w", "r", "developer", false, "low", null, null)));
        assertThat(svc.markStaleByChunk(List.of("api-flow", "gone"))).containsExactly("GQ-001");
        assertThat(svc.markStaleByChunk(List.of("api-flow"))).isEmpty();
        assertThat(svc.markStaleByFinding(List.of("F-003"))).containsExactly("GQ-002");
        assertThat(svc.get("GQ-001").orElseThrow().status).isEqualTo("stale");
        assertThat(svc.get("GQ-001").orElseThrow().statusNote).contains("api-flow");
        assertThat(svc.get("GQ-003").orElseThrow().status).isEqualTo("open");
        assertThat(svc.openByAnswerer().get("developer")).extracting(q -> q.id).containsExactly("GQ-003");
    }

    // ---- validation on load ----

    private void rewrite(java.util.function.Consumer<Map<String, Object>> change) throws Exception {
        Path file = repo.featureDir().resolve("questions.json");
        @SuppressWarnings("unchecked")
        Map<String, Object> m = Json.mapper().readValue(Files.readString(file), Map.class);
        change.accept(m);
        Files.writeString(file, Json.pretty(m));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> first(Map<String, Object> m) {
        return ((List<Map<String, Object>>) m.get("questions")).get(0);
    }

    @Test
    void loadRejectsBadEnumsIdsAndHandWrittenAnswers() throws Exception {
        svc.add(List.of(TestRepo.q("one", "developer", false, "low")));
        rewrite(m -> first(m).put("stakes", "huge"));
        assertThatThrownBy(() -> svc.load()).isInstanceOf(AisdlcException.class)
                .hasMessageContaining("GQ-001").hasMessageContaining("stakes 'huge'")
                .satisfies(e -> assertThat(((AisdlcException) e).exitCode()).isEqualTo(3));

        rewrite(m -> {
            first(m).put("stakes", "low");
            first(m).put("id", "Q1");
        });
        assertThatThrownBy(() -> svc.load()).hasMessageContaining("bad ID");

        rewrite(m -> {
            first(m).put("id", "GQ-001");
            first(m).put("status", "done");
        });
        assertThatThrownBy(() -> svc.load()).hasMessageContaining("status 'done'");

        rewrite(m -> {
            first(m).put("status", "answered");
            first(m).put("answer", Map.of("text", "x", "by", "ba", "source", "agent", "at", "2026-12-13T10:00:00Z"));
        });
        assertThatThrownBy(() -> svc.load()).hasMessageContaining("source 'agent'").hasMessageContaining("only with");

        rewrite(m -> first(m).put("answer", Map.of("text", "x", "by", "somebody", "source", "developer, in chat",
                "at", "2026-12-13T10:00:00Z")));
        assertThatThrownBy(() -> svc.load()).hasMessageContaining("must be by 'developer'");

        rewrite(m -> first(m).put("answer", null));
        assertThatThrownBy(() -> svc.load()).hasMessageContaining("needs a recorded answer");
    }

    @Test
    void loadRejectsDuplicateIdsUnknownRoundsAndOtherSchemas() throws Exception {
        svc.add(List.of(TestRepo.q("one", "developer", false, "low"), TestRepo.q("two", "developer", false, "low")));
        rewrite(m -> {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> qs = (List<Map<String, Object>>) m.get("questions");
            qs.get(1).put("id", "GQ-001");
            qs.get(1).put("round", 7);
            m.put("schema", 2);
        });
        assertThatThrownBy(() -> svc.load()).hasMessageContaining("appears twice")
                .hasMessageContaining("round 7 is not listed").hasMessageContaining("unsupported schema 2");
    }

    @Test
    void aBrokenFileStopsEveryChange() throws Exception {
        svc.add(List.of(TestRepo.q("one", "developer", false, "low")));
        Files.writeString(repo.featureDir().resolve("questions.json"), "{ not json");
        assertThat(code(() -> svc.answer("GQ-001", "x", null))).isEqualTo(3);
        assertThat(code(() -> svc.add(List.of(TestRepo.q("two", "ba", false, "low"))))).isEqualTo(3);
    }

    @Test
    void noQuestionsFileMeansNoQuestions() {
        assertThat(svc.load().questions).isEmpty();
        assertThat(svc.all()).isEmpty();
        assertThat(svc.exitCheck().ok()).isTrue();
        assertThat(svc.nextDeveloperQuestion()).isEmpty();
        assertThat(svc.answersSinceLastRound()).isEmpty();
    }

    // ---- the history (UI redesign, step 5) ----

    private List<String> answered() {
        return repo.states.read(svc.feature()).history.stream()
                .filter(h -> QuestionService.ANSWERED.equals(h.event))
                .map(h -> h.detail.get("id") + " " + h.detail.get("by") + " " + h.detail.get("source")).toList();
    }

    @Test
    void eachAnswerIsAnEventWithWhoGaveItAndWhere() {
        svc.add(List.of(TestRepo.q("one", "developer", false, "low"), TestRepo.q("two", "ba", false, "low"),
                TestRepo.q("three", "developer", false, "low")));
        svc.answer("GQ-001", "first", null);
        svc.answer("GQ-001", "second thoughts", null, Answer.UI);
        svc.answerFor("GQ-002", "yes", "Priya N.", null);
        svc.acceptRecommended("GQ-003", Answer.UI);
        assertThat(answered()).containsExactly("GQ-001 developer " + Answer.CHAT, "GQ-001 developer " + Answer.UI,
                "GQ-002 Priya N. " + Answer.UI_ENTRY, "GQ-003 developer " + Answer.UI);
        // the status of an answered question, or an export, is not an answer
        svc.setStatus("GQ-001", Question.ANSWERED, null);
        svc.export();
        assertThat(answered()).hasSize(4);
    }

    @Test
    void aRefusedAnswerRecordsNothing() {
        svc.add(List.of(TestRepo.q("one", "developer", false, "low")));
        assertThatThrownBy(() -> svc.answer("GQ-009", "x", null)).isInstanceOf(AisdlcException.class);
        assertThatThrownBy(() -> svc.answer("GQ-001", " ", null)).isInstanceOf(AisdlcException.class);
        assertThat(answered()).isEmpty();
    }
}
