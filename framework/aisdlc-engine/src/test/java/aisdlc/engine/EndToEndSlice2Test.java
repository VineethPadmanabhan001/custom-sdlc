package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.ingest.InputModel;
import aisdlc.plan.PlanCheck;
import aisdlc.questions.ClarificationsCheck;
import aisdlc.questions.NewQuestion;
import aisdlc.questions.Notes;
import aisdlc.questions.Question;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The slice 2 story (spec 13.1, WP51): the sample feature with a note and an extra technical document, through stage 1
 * "Gather inputs" ended by {@code input done}, a grilling round with a functional and a technical run, a record with
 * technical requirements traced to the note and the document, and a plan that covers them, with the fake agents writing
 * what the real ones write.
 */
class EndToEndSlice2Test {

    @TempDir
    Path tmp;

    TestEnv env;
    GatherInputs inputs;
    final List<String> briefs = new ArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp);
        inputs = new GatherInputs(env.engine);
    }

    private Answer step() {
        return keep(env.steps.step(TestEnv.FEATURE, StepEngine.FRONT_CLI, false));
    }

    private Answer after(Answer a) {
        return keep(env.steps.after(TestEnv.FEATURE, a.id, a.token, null, false));
    }

    private Answer choose(Answer a, String choice) {
        return keep(env.steps.after(TestEnv.FEATURE, a.id, a.token, null, false, choice, null));
    }

    private Answer keep(Answer a) {
        if (Answer.AGENT.equals(a.kind) && a.agent != null && a.agent.brief != null) {
            briefs.add(a.agent.brief);
        }
        return a;
    }

    private void advance() {
        Lifecycle.Moved m = env.lifecycle.advance(TestEnv.FEATURE, null);
        assertThat(m.ok()).as("advance from " + m.from() + ": " + m.failures()).isTrue();
    }

    private static final String TECHNICAL = """

            ## Technical requirements

            ### TR-01: The service calls the order store through the shared client
            - Statement: Every call to the order store goes through the shared client, with twenty connections.
            - Source: DN-001, pool-notes/connection-pool
            - Status: agreed
            - Answerer: tech-lead
            - Questions: GQ-001

            ### TR-02: The retry helper lives in the utility project
            - Statement: The retry helper is a class of util-x, not of this service.
            - Source: pool-notes/connection-pool
            - Status: agreed
            - Repo: util-x
            """;

    @Test
    void aNoteAndATechnicalDocumentRunTheTechnicalTrackIntoTheRecordAndThePlan() throws Exception {
        // ---- stage 0 ----
        env.start();
        assertThat(step().kind).isEqualTo("done");
        advance();

        // ---- stage 1, Gather inputs: the design, an extra document, a note; then input done ----
        Answer gather = step();
        assertThat(gather.kind).isEqualTo("human");
        assertThat(gather.human.action).isEqualTo("gather-inputs");
        assertThat(gather.human.command).contains("aisdlc input done");
        env.ingest();
        Path doc = tmp.resolve("pool-notes.md");
        TextFiles.write(doc, "# Connection pool\n\nUse twenty connections to the order store, through the shared client.\n");
        inputs.addFiles(TestEnv.FEATURE, List.of(doc.toString()), "technical", null, tmp);
        inputs.noteAdd(TestEnv.FEATURE, "The retry helper becomes part of the utility project util-x.", Notes.CHAT);
        List<InputModel.Source> sources = inputs.list(TestEnv.FEATURE);
        assertThat(sources).extracting(InputModel.Source::name).containsExactly("pool-notes");
        assertThat(sources.get(0).chunks()).extracting(InputModel.Chunk::id).containsExactly("pool-notes/connection-pool");
        Answer still = step();
        assertThat(still.kind).as("stage 1 waits for input done").isEqualTo("human");
        assertThat(still.message).contains("pool-notes");
        inputs.done(TestEnv.FEATURE);
        assertThat(step().kind).isEqualTo("done");
        advance();

        // ---- stages 2 and 3: pin and check the contract ----
        assertThat(step().kind).isEqualTo("human");
        env.pin();
        assertThat(step().kind).isEqualTo("done");
        advance();
        assertThat(step().kind).isEqualTo("done");
        advance();

        // ---- stage 4: a functional run, then a technical run in a fresh context ----
        Answer functional = step();
        assertThat(functional.agent.name).isEqualTo("aisdlc:griller");
        assertThat(functional.message).contains("functional run");
        assertThat(TextFiles.read(env.briefFile(functional))).contains("grilling round 1").doesNotContain("util-x");
        Answer technical = after(functional);
        assertThat(technical.kind).isEqualTo("agent");
        assertThat(technical.message).contains("technical run");
        assertThat(TextFiles.read(env.briefFile(technical))).contains("technical grilling")
                .contains("DN-001").contains("util-x")
                .contains("inputs/pool-notes/chunks/connection-pool.md").contains("Connection pool");
        env.questions().add(List.of(new NewQuestion("Which client library and version does the order store call use?",
                "the note and the document name a shared client but no version", "the platform's client, 3.x", "tech-lead",
                false, "medium", List.of("pool-notes/connection-pool"), List.of(), List.of("DN-001"), null)));
        Question asked = env.questions().get("GQ-001").orElseThrow();
        assertThat(asked.track()).isEqualTo(Question.TECHNICAL);
        assertThat(asked.refs.notes).containsExactly("DN-001");
        Answer export = after(technical);
        assertThat(export.kind).isEqualTo("human");
        assertThat(export.human.action).isEqualTo("export-questions");
        env.questions().export();
        env.minutes(2);
        env.questions().answerFor("GQ-001", "The platform's client 3.2.", "Lee", null);
        Answer round2 = step();
        assertThat(round2.kind).isEqualTo("agent");
        assertThat(round2.message).contains("round 2");
        assertThat(TextFiles.read(env.briefFile(round2))).contains("technical grilling").contains("3.2");
        assertThat(env.state().grill.due).containsExactly(Question.TECHNICAL);
        env.questions().setStatus("GQ-001", Question.ANSWERED, "settled by the tech lead");
        assertThat(after(round2).kind).isEqualTo("done");
        FeatureState grilled = env.state();
        assertThat(grilled.history.stream().filter(h -> h.event.equals(GrillStage.ROUND_DONE)).findFirst().orElseThrow()
                .detail.get("tracks")).isEqualTo(List.of(Question.FUNCTIONAL, Question.TECHNICAL));
        advance();

        // ---- stage 5: the record, with its technical section, traced to the note and the document ----
        Answer clarify = step();
        assertThat(clarify.kind).isEqualTo("agent");
        assertThat(TextFiles.read(env.briefFile(clarify))).contains("Technical requirements").contains("DN-001");
        assertThat(TextFiles.read(env.featureDir().resolve("clarifications.md"))).as("the jar's copy holds the TR section")
                .contains("## Technical requirements");
        String record = SampleStory.clarifications(env) + TECHNICAL;
        TextFiles.write(env.featureDir().resolve("clarifications.md"), record);
        assertThat(ClarificationsCheck.check(env.root, TestEnv.FEATURE).failures()).isEmpty();
        TextFiles.write(env.featureDir().resolve("deviation-patches.yaml"), DocsFixture.PATCH_C1 + SampleStory.PATCH_C5);
        Answer patch1 = after(clarify);
        assertThat(patch1.ask.type).isEqualTo("patch");
        Answer patch5 = choose(patch1, "accept");
        assertThat(choose(patch5, "accept").kind).isEqualTo("done");
        advance();

        // ---- stage 6: the plan covers TR-01; TR-02 belongs to util-x ----
        Answer planner = step();
        assertThat(planner.agent.name).isEqualTo("aisdlc:planner");
        assertThat(TextFiles.read(env.briefFile(planner))).contains("TR-01");
        String plan = SampleStory.plan(env);
        String reqs = String.join(", ", Support.requirementIds(env));
        TextFiles.write(env.featureDir().resolve("plan.md"), plan);
        assertThat(PlanCheck.check(env.root, TestEnv.FEATURE).withCode("requirement-uncovered"))
                .extracting(PlanCheck.Failure::item).containsExactly("TR-01");
        TextFiles.write(env.featureDir().resolve("plan.md"),
                plan.replace("  - Requirements: " + reqs + "\n", "  - Requirements: " + reqs + ", TR-01\n"));
        assertThat(PlanCheck.check(env.root, TestEnv.FEATURE).messages()).isEmpty();
        assertThat(after(planner).kind).isEqualTo("done");
        advance();
        assertThat(env.state().stage).isEqualTo(7);

        // ---- no brief holds a placeholder ----
        assertThat(briefs).hasSizeGreaterThanOrEqualTo(5);
        try (Stream<Path> s = Files.list(env.root.resolve(".aisdlc/local/briefs"))) {
            for (Path p : s.toList()) {
                assertThat(TextFiles.read(p)).as(p.toString()).doesNotContain("{{");
            }
        }
    }
}
