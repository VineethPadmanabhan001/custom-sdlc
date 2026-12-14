package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.ingest.InputService;
import aisdlc.questions.Notes;
import aisdlc.questions.Question;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Slice 2, step 1 (DD-26, T-28, T-33, T-35): stage 1's inputs, notes, the end of the stage, the watch, late inputs. */
class GatherInputsTest {

    @TempDir
    Path tmp;

    TestEnv env;
    GatherInputs inputs;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp);
        inputs = new GatherInputs(env.engine);
    }

    private Answer step() {
        return env.steps.step(TestEnv.FEATURE, StepEngine.FRONT_CLI, false);
    }

    private Path doc(String name, String text) {
        Path p = env.outside.resolve(name);
        TextFiles.write(p, text);
        return p;
    }

    private Path noteFile(String text) {
        Path p = env.featureDir().resolve("note.txt");
        TextFiles.write(p, text);
        return p;
    }

    @Test
    void inputDoneIsRefusedWithNoInputAndEndsStage1OtherwiseWithoutADesign() {
        env.start();
        env.setStage(1);
        assertThatThrownBy(() -> inputs.done(TestEnv.FEATURE)).isInstanceOf(AisdlcException.class)
                .hasMessageContaining("add an input first");
        inputs.noteFromFile(TestEnv.FEATURE, noteFile("This becomes a utility project in its own repo."), Notes.CHAT);
        assertThat(env.featureDir().resolve("note.txt")).as("the note's file is deleted").doesNotExist();
        assertThat(step().kind).isEqualTo("human");
        assertThat(inputs.done(TestEnv.FEATURE)).contains("1 source(s)");
        assertThat(env.state().inputs.doneAt).isNotNull();
        Answer done = step();
        assertThat(done.kind).isEqualTo("done");
        assertThat(env.lifecycle.advance(TestEnv.FEATURE, null).ok()).as("no design is needed (T-7)").isTrue();
        assertThat(inputs.done(TestEnv.FEATURE)).contains("over already");
    }

    @Test
    void theExitCheckWarnsUntilTheInputsAreComplete() throws IOException {
        env.start();
        env.setStage(1);
        env.ingest();
        Lifecycle.Moved m = env.lifecycle.advance(TestEnv.FEATURE, null);
        assertThat(m.status()).isEqualTo("failed");
        assertThat(m.failures()).anyMatch(f -> f.contains("aisdlc input done"));
        assertThat(env.lifecycle.advance(TestEnv.FEATURE, "the design is all we have").ok()).as("it only warns").isTrue();
    }

    @Test
    void inQuickModeInputDoneChangesNothing() {
        new StartService(env.engine).start(TestEnv.FEATURE, "quick", writeQuickDescription(), "no");
        assertThat(inputs.done(TestEnv.FEATURE)).contains("Quick mode has no stage 1");
        assertThat(env.state().inputs).isNull();
    }

    private Path writeQuickDescription() {
        Path f = env.root.resolve(new StartService(env.engine).prepareQuick(TestEnv.FEATURE));
        TextFiles.write(f, "Add the field X.");
        return f;
    }

    @Test
    void documentsAreAddedRecordedHashedAndRemoved() {
        env.start();
        InputService.AddResult r = inputs.addFiles(TestEnv.FEATURE,
                List.of(doc("Interface Agreement.md", "# Limits\n\nAt most 10 calls a second.\n").toString()), "technical",
                null, env.outside);
        assertThat(r.added()).hasSize(1);
        String name = r.added().get(0).name();
        assertThat(name).isEqualTo("interface-agreement");
        FeatureState s = env.state();
        assertThat(s.inputs.hashes).containsKey("inputs/" + name + "/manifest.json");
        assertThat(s.history).anyMatch(h -> h.event.equals(GatherInputs.ADDED));
        assertThat(inputs.summary(TestEnv.FEATURE)).anyMatch(l -> l.startsWith(name + " (md, technical"));

        env.questions().add(List.of(new aisdlc.questions.NewQuestion("q", "w", "r", "tech-lead", false, "low",
                List.of(name + "/limits"), List.of(), List.of(), "technical")));
        inputs.remove(TestEnv.FEATURE, name);
        assertThat(env.questions().all().get(0).status).isEqualTo(Question.STALE);
        assertThat(env.state().inputs.hashes).doesNotContainKey("inputs/" + name + "/manifest.json");
    }

    @Test
    void aNoteIsWithdrawnNeverEditedAndItsQuestionsGoStale() {
        env.start();
        Notes.Note n = inputs.noteAdd(TestEnv.FEATURE, "Use providerx-client.", Notes.UI);
        assertThat(n.id()).isEqualTo("DN-001");
        assertThat(TextFiles.read(env.featureDir().resolve("notes.md"))).contains("- Source: developer, in the UI");
        env.questions().add(List.of(new aisdlc.questions.NewQuestion("q", "w", "r", "developer", false, "low",
                List.of(), List.of(), List.of("DN-001"), "technical")));
        inputs.noteWithdraw(TestEnv.FEATURE, "DN-001", "wrong library");
        assertThat(inputs.notes(TestEnv.FEATURE).get("DN-001").orElseThrow().active()).isFalse();
        assertThat(env.questions().all().get(0).status).isEqualTo(Question.STALE);
        assertThatThrownBy(() -> inputs.noteFromFile(TestEnv.FEATURE, env.outside.resolve("x.txt"), Notes.CHAT))
                .hasMessageContaining("inside");
    }

    @Test
    void aHandEditOfTheNotesStopsTheNextStepUntilPutBackOrAccepted() {
        env.start();
        env.setStage(1);
        inputs.noteAdd(TestEnv.FEATURE, "Use providerx-client.", Notes.CHAT);
        Path notes = env.featureDir().resolve("notes.md");
        String before = TextFiles.read(notes);
        TextFiles.write(notes, before.replace("providerx-client", "my-own-client"));
        Answer a = step();
        assertThat(a.kind).isEqualTo("stop");
        assertThat(a.reason).contains("notes.md");
        assertThat(new InputWatch(env.engine).changed(TestEnv.FEATURE, env.state())).containsExactly("notes.md");
        new DocumentLocks(env.engine).acceptEdit(TestEnv.FEATURE, "notes.md", "the developer fixed a typo");
        assertThat(step().kind).isEqualTo("human");
        assertThat(env.state().history).anyMatch(h -> h.event.equals(InputWatch.ACCEPTED));
    }

    @Test
    void aLateNoteBecomesOneRaisedDeveloperQuestion() {
        env.start();
        env.engine.store().update(TestEnv.FEATURE, s -> {
            s.stage = 8;
            s.documents.clarifications.lockedAt = "2026-12-13T10:00:00Z";
        });
        inputs.noteAdd(TestEnv.FEATURE, "Cache the token for ten minutes.", Notes.CHAT);
        List<Question> qs = env.questions().all();
        assertThat(qs).hasSize(1);
        assertThat(qs.get(0).answerer).isEqualTo("developer");
        assertThat(qs.get(0).blocking).isFalse();
        assertThat(qs.get(0).track()).isEqualTo("technical");
        assertThat(qs.get(0).question).contains("DN-001").contains("Does it change what is built?");
    }

    @Test
    void urlsOffTheAllowListAndAdoPagesAreRefused() {
        env.start();
        assertThat(GatherInputs.isUrl(" https://x.example/a")).isTrue();
        assertThat(GatherInputs.isUrl("C:\\docs\\a.md")).isFalse();
        assertThatThrownBy(() -> inputs.addUrl(TestEnv.FEATURE, "https://dev.azure.com/org/p/_wiki/x", null, null, null))
                .hasMessageContaining("export the page");
    }

    @Test
    void stage1ListsTheInputsSoFar() {
        env.start();
        env.setStage(1);
        inputs.addFiles(TestEnv.FEATURE, List.of(doc("notes from the meeting.txt", "Use the shared client.\n").toString()),
                null, null, env.outside);
        inputs.noteAdd(TestEnv.FEATURE, "Name it util-x.", Notes.CHAT);
        Answer a = step();
        assertThat(a.message).contains("notes-from-the-meeting (txt, both").contains("DN-001: Name it util-x.");
        assertThat(Files.isRegularFile(env.featureDir().resolve("notes.md"))).isTrue();
    }
}
