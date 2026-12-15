package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The versions of the two documents agents write (UI redesign, step 8): one for each agent step that changed the text, kept
 * in the object store under a ref; none for a step that changed nothing, nor for the tool's own ticks.
 */
class DocumentVersionsTest {

    private static final String F = TestEnv.FEATURE;

    @TempDir
    Path tmp;

    private TestEnv env;
    private Path clarifications;

    @BeforeEach
    void setUp() throws Exception {
        env = new TestEnv(tmp);
        env.start("full");
        clarifications = env.featureDir().resolve("clarifications.md");
        TextFiles.write(clarifications, "# Clarifications\n\nfirst\n");
    }

    private List<DocumentVersions.Version> write(FeatureState s, String step) {
        return write(s, step, "griller");
    }

    private List<DocumentVersions.Version> write(FeatureState s, String step, String role) {
        FeatureState.OpenStep os = new FeatureState.OpenStep();
        os.id = step;
        DocumentVersions versions = new DocumentVersions(env.engine);
        List<DocumentVersions.Version> found = versions.written(F, s, os, role);
        env.engine.store().update(F, st -> versions.keep(F, found).forEach(d -> st.record(env.clock, DocumentVersions.WRITTEN, d)));
        return DocumentVersions.of(env.state(), "clarifications.md");
    }

    private String text(DocumentVersions.Version v) {
        return new DocumentLocks(env.engine).textOfBlob(v.blob());
    }

    @Test
    void eachStepThatChangesTheTextAddsAVersionAndAStepThatDoesNotAddsNone() {
        assertThat(write(env.state(), "S-1")).singleElement().satisfies(v -> {
            assertThat(v.n()).isEqualTo(1);
            assertThat(v.step()).isEqualTo("S-1");
            assertThat(text(v)).contains("first");
        });
        assertThat(write(env.state(), "S-2")).as("nothing changed").hasSize(1);
        TextFiles.write(clarifications, "# Clarifications\n\nsecond\n");
        List<DocumentVersions.Version> two = write(env.state(), "S-3");
        assertThat(two).extracting(DocumentVersions.Version::n).containsExactly(1, 2);
        assertThat(text(two.get(0))).contains("first");
        assertThat(text(two.get(1))).contains("second");
        // a ref each, so git gc keeps a draft that is in no commit
        assertThat(env.git.run("for-each-ref", "--format=%(refname) %(objectname)", "refs/aisdlc/docs/").out()).contains(
                "refs/aisdlc/docs/" + F + "/clarifications.md/1 " + two.get(0).blob(),
                "refs/aisdlc/docs/" + F + "/clarifications.md/2 " + two.get(1).blob());
    }

    @Test
    void theToolsOwnTicksAreNoNewVersionOfThePlan() throws Exception {
        Files.delete(clarifications);
        Path plan = env.featureDir().resolve("plan.md");
        TextFiles.write(plan, BuildFakes.plan(false));
        write(env.state(), "S-1", "planner");
        TextFiles.write(plan, BuildFakes.plan(false).replaceFirst("- \\[ \\]", "- [x]"));
        write(env.state(), "S-2", "planner");
        assertThat(DocumentVersions.of(env.state(), "plan.md")).hasSize(1);
    }

    /** The tool adds its own entry to the plan's revision log after the planner's step: no work of the next griller. */
    @Test
    void aStepIsOnlyCreditedWithTheDocumentItsAgentWrites() throws Exception {
        Path plan = env.featureDir().resolve("plan.md");
        TextFiles.write(plan, BuildFakes.plan(false));
        write(env.state(), "S-1", "planner");
        TextFiles.write(plan, TextFiles.read(plan) + "\nAn entry of the tool.\n");
        write(env.state(), "S-2", "griller");
        assertThat(DocumentVersions.of(env.state(), "plan.md")).extracting(DocumentVersions.Version::step).containsExactly("S-1");
        assertThat(DocumentVersions.of(env.state(), "clarifications.md")).extracting(DocumentVersions.Version::step)
                .containsExactly("S-2");
    }

    @Test
    void aRebuiltStateGoesOnAfterTheRefsItNoLongerKnows() {
        write(env.state(), "S-1");
        env.engine.store().update(F, s -> s.history.clear());
        TextFiles.write(clarifications, "# Clarifications\n\nafter the rebuild\n");
        assertThat(write(env.state(), "S-2")).extracting(DocumentVersions.Version::n).containsExactly(2);
        assertThat(env.git.run("for-each-ref", "refs/aisdlc/docs/").out().lines()).hasSize(2);
    }

    @Test
    void aLineOfTheHistoryThatNamesNoBlobIsLeftOut() {
        env.engine.store().update(F, s -> {
            for (Object blob : new Object[] {"--output=x", "HEAD", "", 7}) {
                java.util.Map<String, Object> d = new java.util.LinkedHashMap<>();
                d.put("document", "plan.md");
                d.put("version", 1);
                d.put("blob", blob);
                s.record(env.clock, DocumentVersions.WRITTEN, d);
            }
        });
        assertThat(DocumentVersions.of(env.state(), "plan.md")).isEmpty();
    }

    @Test
    void aReportedAgentStepKeepsWhatItWrote() throws Exception {
        env = new TestEnv(Files.createDirectories(tmp.resolve("second")));
        DocsFixture.toStage5(env, Support::validClarifications);
        Path file = env.featureDir().resolve("clarifications.md");
        new ReviewComments(env.engine).add(F, "clarifications.md", "C-001", "Say why.");
        Answer run = env.steps.step(F, StepEngine.FRONT_CLI, false);
        assertThat(run.kind).isEqualTo(Answer.AGENT);
        TextFiles.write(file, TextFiles.read(file) + "\nA line the griller added.\n");
        env.steps.after(F, run.id, run.token, StepEngine.FRONT_CLI, false);
        assertThat(DocumentVersions.of(env.state(), "clarifications.md")).last().satisfies(v -> {
            assertThat(v.step()).isEqualTo(run.id);
            assertThat(text(v)).contains("A line the griller added.");
        });
    }
}
