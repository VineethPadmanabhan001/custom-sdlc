package aisdlc.questions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.StateStore;
import aisdlc.core.TextFiles;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Slice 2 (DD-26, DD-27): tracks, the tech lead, note and source references, notes, technical requirements. */
class Slice2QuestionsTest {

    @TempDir
    Path tmp;

    TestRepo repo;
    QuestionService svc;

    @BeforeEach
    void setUp() throws Exception {
        repo = new TestRepo(tmp.resolve("repo"));
        svc = repo.service();
        repo.setRound(1, false);
    }

    private NewQuestion q(String text, String answerer, List<String> chunks, List<String> notes, String track) {
        return new NewQuestion(text, "why", "rec", answerer, false, "low", chunks, List.of(), notes, track);
    }

    @Test
    void aFunctionalQuestionStoresNoTrackSoOldFilesStayAsTheyWere() throws Exception {
        Question added = svc.add(List.of(TestRepo.q("one", "developer", false, "low"))).get(0);
        assertThat(added.track).isNull();
        assertThat(added.track()).isEqualTo(Question.FUNCTIONAL);
        String json = TextFiles.read(repo.featureDir().resolve("questions.json"));
        assertThat(json).doesNotContain("track").doesNotContain("notes");
    }

    @Test
    void theFileTrackCountsOutsideARunAndTheOpenRunsTrackWins() {
        Question t = svc.add(List.of(q("tech", "tech-lead", List.of(), List.of(), "technical"))).get(0);
        assertThat(t.track).isEqualTo("technical");
        assertThat(QuestionRules.isExternal(t)).isTrue();

        openRun("technical");
        Question forced = svc.add(List.of(q("said functional", "developer", List.of(), List.of(), "functional"))).get(0);
        assertThat(forced.track()).isEqualTo("technical");

        openRun("functional");
        Question f = svc.add(List.of(q("said technical", "developer", List.of(), List.of(), "technical"))).get(0);
        assertThat(f.track()).isEqualTo("functional");
    }

    private void openRun(String track) {
        new StateStore(repo.root).update(TestRepo.FEATURE, s -> {
            s.openStep = new FeatureState.OpenStep();
            s.openStep.id = "s-1";
            s.openStep.kind = "agent";
            Map<String, Object> engine = new LinkedHashMap<>();
            engine.put("data", Map.of("track", track));
            s.openStep.answer.put("_engine", engine);
        });
    }

    @Test
    void aTrackOtherThanTheTwoIsRefused() {
        assertThatThrownBy(() -> svc.add(List.of(q("x", "developer", List.of(), List.of(), "business"))))
                .isInstanceOf(AisdlcException.class).hasMessageContaining("track must be one of");
    }

    @Test
    void sourceChunksAndNotesMustExist() throws Exception {
        Path chunk = repo.featureDir().resolve("inputs/ia/chunks/limits.md");
        Files.createDirectories(chunk.getParent());
        Files.writeString(chunk, "# Limits\n");
        Question ok = svc.add(List.of(q("x", "developer", List.of("ia/limits"), List.of(), null))).get(0);
        assertThat(ok.refs.chunks).containsExactly("ia/limits");

        assertThatThrownBy(() -> svc.add(List.of(q("x", "developer", List.of("ia/none"), List.of(), null))))
                .hasMessageContaining("no chunk 'ia/none'");
        assertThatThrownBy(() -> svc.add(List.of(q("x", "developer", List.of(), List.of("DN-001"), null))))
                .hasMessageContaining("no note 'DN-001'");

        Files.writeString(repo.featureDir().resolve("notes.md"),
                Notes.load(repo.root, TestRepo.FEATURE).plus("Use the shared client.", Notes.CHAT, "2026-12-14T10:00:00Z")
                        .render(TestRepo.FEATURE));
        Question withNote = svc.add(List.of(q("y", "developer", List.of(), List.of("DN-001"), null))).get(0);
        assertThat(withNote.refs.notes).containsExactly("DN-001");
        assertThat(svc.markStaleByNote(Set.of("DN-001"))).containsExactly(withNote.id);
        assertThat(svc.markStaleByChunk(Set.of("ia/limits"))).containsExactly(ok.id);
    }

    @Test
    void theExportCarriesTheTechLeadAndTheTrack() {
        svc.add(List.of(q("Which pool size?", "tech-lead", List.of(), List.of(), "technical")));
        QuestionService.Exported e = svc.export();
        assertThat(e.markdown()).contains("Who should answer: tech-lead").contains("Track: technical");
        String back = e.markdown().replace("Answer:\n", "Answer: twenty\n").replace("Answered by:\n", "Answered by: Lee\n");
        QuestionService.Imported imp = svc.importAnswers(back);
        assertThat(imp.imported()).hasSize(1);
        assertThat(svc.load().questions.get(0).answer.by).isEqualTo("Lee");
    }

    @Test
    void notesAreParsedRenderedAndWithdrawnNeverEdited() {
        Notes n = Notes.parse("").plus("﻿First line\r\nsecond line\r\n\r\n", Notes.CHAT, "2026-12-14T10:00:00Z")
                .plus("Another\n## DN-009 trick", Notes.UI, "2026-12-14T10:01:00Z");
        String text = n.render("f");
        Notes back = Notes.parse(text);
        assertThat(back.all()).extracting(Notes.Note::id).containsExactly("DN-001", "DN-002");
        assertThat(back.get("DN-001").orElseThrow().text()).isEqualTo("First line\nsecond line");
        assertThat(back.get("DN-002").orElseThrow().text()).contains(" ## DN-009 trick");
        Notes w = back.withdrawn("DN-001", "wrong\nlibrary", "2026-12-14T11:00:00Z");
        Notes again = Notes.parse(w.render("f"));
        assertThat(again.active()).extracting(Notes.Note::id).containsExactly("DN-002");
        assertThat(again.get("DN-001").orElseThrow().reason()).isEqualTo("wrong library");
        assertThat(again.plus("third", Notes.CHAT, "t").all().get(2).id()).isEqualTo("DN-003");
        assertThatThrownBy(() -> again.withdrawn("DN-001", "x", "t")).hasMessageContaining("withdrawn already");
        assertThatThrownBy(() -> again.withdrawn("DN-002", " ", "t")).hasMessageContaining("--reason");
        assertThatThrownBy(() -> again.plus("  \n", Notes.CHAT, "t")).hasMessageContaining("empty");
    }

    @Test
    void technicalRequirementsAndKnowledgeAppliedAreParsed() {
        ClarificationsDoc doc = ClarificationsDoc.parse("""
                ## Technical requirements

                ### TR-01: Use the shared client
                - Statement: Call Provider X through providerx-client.
                - Source: DN-001
                - Status: agreed

                ### TR-02: Pool size
                - Source: ia/limits
                - Status: open
                - Answerer: tech-lead

                ## Knowledge applied

                - integration.provider-x (team): the design names Provider X
                - `security.token-service` (team): required by integration.provider-x
                """);
        assertThat(doc.technical()).extracting(ClarificationsDoc.Item::id).containsExactly("TR-01", "TR-02");
        assertThat(doc.technical().get(1).key("answerer")).isEqualTo("tech-lead");
        assertThat(doc.knowledgeApplied()).containsExactly("integration.provider-x", "security.token-service");
        assertThat(doc.requirements()).isEmpty();
    }

    @Test
    void theTechnicalChecksRunOnlyWithATechnicalSource() {
        String md = """
                ## Technical requirements

                ### TR-01: Use the shared client
                - Source: DN-001
                - Status: assumption

                ### TR-02: Retry rule
                - Source: old/retries
                - Status: maybe
                """;
        ClarificationsDoc doc = ClarificationsDoc.parse(md);
        TechnicalSources t = new TechnicalSources(Set.of("DN-002"), Set.of("DN-001"), Map.of("ia", "both"), Set.of());
        List<ClarificationsCheck.Failure> f = ClarificationsCheck.technical(doc, t);
        assertThat(f).extracting(ClarificationsCheck.Failure::code)
                .contains("tr-answerer", "tr-stale", "tr-status", "note-untraced");
        assertThat(f).filteredOn(x -> x.code().equals("tr-stale")).hasSize(2);

        TechnicalSources withKnowledge = TechnicalSources.none().withKnowledge(Set.of("integration.s3"));
        assertThat(ClarificationsCheck.technical(ClarificationsDoc.parse("## Technical requirements\n\nNone.\n"), withKnowledge))
                .extracting(ClarificationsCheck.Failure::code).containsExactly("knowledge-unlisted");
        ClarificationsCheck.Result onlyThat = new ClarificationsCheck.Result(ClarificationsCheck.technical(
                ClarificationsDoc.parse("## Technical requirements\n\nNone.\n"), withKnowledge));
        assertThat(onlyThat.blocking()).as("it only warns (DD-28)").isEmpty();
        assertThat(onlyThat.warnings()).hasSize(1);
        assertThat(TechnicalSources.none().any()).isFalse();
        assertThat(new TechnicalSources(Set.of(), Set.of(), Map.of("x", "functional"), Set.of()).any()).isFalse();
        assertThat(new TechnicalSources(Set.of(), Set.of(), Map.of("x", "both"), Set.of()).any()).isTrue();
    }
}
