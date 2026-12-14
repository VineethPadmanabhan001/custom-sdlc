package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.contract.DeviationsFile;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.questions.Question;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Late answers (section 8.9; DD-11, DD-20, N-19): the griller run, the patch asks, the contract commit, the revise run. */
class LateAnswersTest {

    static final String A_001 = """
            ## Assumptions

            ### A-001: How long an order can be cancelled
            - Question: GQ-001
            - Stakes: high
            - Assumed: until the order ships
            - Answerer: developer

            """;

    @TempDir
    Path tmp;

    TestEnv env;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp);
        env.start();
        env.ingest();
        env.pin();
        env.checkContract();
        env.questions().add(List.of(TestEnv.q("Until when can an order be cancelled?", "developer", true, "high")));
        env.questions().acceptRecommended("GQ-001");
        TextFiles.write(env.featureDir().resolve("clarifications.md"),
                Support.validClarifications(env).replace("## Assumptions\n\nNone.\n\n", A_001));
        env.setStage(5);
        env.minutes(1);
        assertThat(env.lifecycle.advance(TestEnv.FEATURE, null).ok()).isTrue();
        env.minutes(1);
    }

    /** The plan written and the plan PR prepared: the feature is at stage 7 with a locked plan that relies on A-001. */
    void planned() throws IOException {
        Answer a = step();
        assertThat(a.agent.name).isEqualTo("aisdlc:planner");
        DocsFixture.writePlan(env, DocsFixture.validPlan(env).replace("Relies on: C-001\n", "Relies on: C-001, A-001\n"));
        assertThat(after(a).kind).isEqualTo("done");
        env.lifecycle.advance(TestEnv.FEATURE, null);
        DocsFixture.commitDocs(env, "plan");
        String head = env.git.headCommit();
        env.engine.store().update(TestEnv.FEATURE, s -> {
            FeatureState.Pr pr = new FeatureState.Pr();
            pr.kind = "plan";
            pr.branch = s.branches.get("plan");
            pr.number = 101;
            pr.preparedAt = env.clock.iso();
            pr.headCommit = head;
            s.prs.add(pr);
        });
        env.minutes(1);
    }

    Answer step() {
        return env.steps.step(TestEnv.FEATURE, "cli", false);
    }

    Answer after(Answer a) {
        return env.steps.after(TestEnv.FEATURE, a.id, a.token, "cli", false);
    }

    Answer choose(Answer a, String choice, String text) throws IOException {
        Path file = null;
        if (text != null) {
            file = env.root.resolve(env.steps.choiceFile(TestEnv.FEATURE, a.id));
            TextFiles.write(file, text + "\n");
        }
        return env.steps.after(TestEnv.FEATURE, a.id, a.token, "cli", false, choice, file);
    }

    void answerLate(String text, String vs) {
        env.questions().answer("GQ-001", text, vs);
    }

    /** What the fake griller does for a different answer: a new deviation D-001 and its patch. */
    void grillerWritesTheDeviation() throws IOException {
        Path clar = env.featureDir().resolve("clarifications.md");
        String d001 = """
                ## Deviations from the contract

                ### D-001: Field orderId; the contract has orderNumber
                - Findings: F-001
                - Questions: GQ-001
                - Owner: API designers
                - Side: design
                - Build: orderId

                """;
        TextFiles.write(clar, TextFiles.read(clar).replace("## Deviations from the contract\n\nNone.\n\n", d001));
        TextFiles.write(env.featureDir().resolve("deviation-patches.yaml"), DocsFixture.PATCH_C1);
        env.questions().setStatus("GQ-001", "answered", "differs", null);
    }

    @Test
    void anAnswerMarkedAsAssumedIsProcessedAtOnceWithNoRun() throws IOException {
        planned();
        answerLate("Until it ships, as we assumed.", "as-assumed");
        Answer a = step();
        assertThat(a.kind).as("then stage 7: the plan PR #101 is recorded").isEqualTo("done");
        FeatureState s = env.state();
        assertThat(s.lateAnswers.processed).containsExactly("GQ-001");
        assertThat(s.lateAnswers.pending).isEmpty();
        assertThat(s.plan.pendingRevise).isNull();
        assertThat(s.history).anyMatch(h -> h.event.equals("lateanswers.processed") && "as-assumed".equals(h.detail.get("how")));
        // processed once: the next step does nothing about it (stage 7 is done)
        assertThat(step().kind).isEqualTo("done");
        assertThat(env.state().lateAnswers.processed).containsExactly("GQ-001");
    }

    @Test
    void aDifferentAnswerRunsTheGrillerThenAsksForThePatchThenCommitsTheContractThenRevisesThePlan() throws IOException {
        planned();
        answerLate("Until the carrier has the parcel.", "different");
        // the griller run
        Answer g = step();
        assertThat(g.kind).isEqualTo("agent");
        assertThat(g.agent.name).isEqualTo("aisdlc:griller");
        assertThat(g.agent.role).isEqualTo("griller");
        assertThat(g.agent.reason).contains("Late answer to GQ-001");
        String brief = TextFiles.read(env.briefFile(g));
        assertThat(brief).contains("GQ-001").contains("Assumption used: recommended Until when can an order be cancelled?")
                .contains("New answer (developer, developer, in chat): Until the carrier has the parcel.").contains("Mark: different")
                .contains("P1-T2 Status of a known order").contains("relies on A-001").doesNotContain("{{");
        JsonNode step = env.guardJson().path("run").path("agentStep");
        assertThat(step.path("role").asText()).isEqualTo("griller");
        assertThat(step.path("unlocked").toString()).isEqualTo("[\"clarifications.md\",\"deviation-patches.yaml\"]");
        assertThat(step.path("locked").toString()).contains("plan.md").contains("clarifications.md");

        grillerWritesTheDeviation();
        Answer ask = after(g);
        assertThat(ask.kind).isEqualTo("ask");
        assertThat(ask.ask.type).isEqualTo("patch");
        assertThat(ask.ask.prompt).contains("D-001");
        assertThat(ask.ask.detail).contains("orderId");
        FeatureState mid = env.state();
        assertThat(mid.lateAnswers.pending).containsExactly("GQ-001");
        assertThat(mid.documents.clarifications.acceptedBlob).isEqualTo(
                env.git.run("hash-object", "docs/aisdlc/order-status/clarifications.md").out().trim());
        assertThat(mid.history).anyMatch(h -> h.event.equals("lateanswers.handled"));
        assertThat(mid.documents.pendingAgents).contains("aisdlc:griller");

        // accepted: the contract changes, the branch is red until a follow-up task, and the planner is asked to add it
        Answer revise = choose(ask, "accept", null);
        assertThat(revise.kind).isEqualTo("agent");
        assertThat(revise.agent.name).isEqualTo("aisdlc:planner");
        assertThat(revise.agent.work).isEqualTo("REV-001");
        FeatureState s = env.state();
        assertThat(s.contract.redUntil).isNotNull();
        assertThat(s.contract.redUntil.task).isNull();
        assertThat(s.contract.redUntil.reason).isEqualTo("late answer GQ-001");
        assertThat(s.plan.pendingRevise.kind).isEqualTo("late-answer");
        assertThat(s.plan.pendingRevise.question).isEqualTo("GQ-001");
        String rb = TextFiles.read(env.briefFile(revise));
        assertThat(rb).contains("GQ-001").contains("Until the carrier has the parcel.").contains("red until the first task").doesNotContain("{{");
        assertThat(DeviationsFile.read(env.root.resolve("docs/aisdlc/contract/deviations.yaml")).deviations).containsKey("order-status/D-001");

        // the planner adds the follow-up task
        DocsFixture.writePlan(env, DocsFixture.plan(env).replace("## Deviations", """
                - [ ] P1-T3: Use orderId everywhere
                  - Files: src/main/java/**/status/**
                  - Requirements: none
                  - Relies on: D-001
                  - Tests: OrderIdTest
                  - Revision: REV-001

                ## Deviations"""));
        after(revise);
        s = env.state();
        assertThat(s.plan.pendingRevise).isNull();
        assertThat(s.contract.redUntil.task).isEqualTo("P1-T3");
        assertThat(s.lateAnswers.processed).containsExactly("GQ-001");
        assertThat(s.lateAnswers.pending).isEmpty();
        assertThat(s.plan.revisions).singleElement().satisfies(r -> {
            assertThat(r.kind).isEqualTo("late-answer");
            assertThat(r.by).isEqualTo("jar");
            assertThat(r.question).isEqualTo("GQ-001");
            assertThat(r.added).containsExactly("P1-T3");
        });
        assertThat(DocsFixture.plan(env)).contains("- Asked by: jar (GQ-001)");
        // two commits: the contract change (no trailer, no precheck), then the plan with the planner's trailers
        String contractCommit = env.git.run("log", "-2", "--format=%B", "--skip=1").out();
        assertThat(contractCommit).startsWith("order-status: contract deviations (red until P1-T3)").doesNotContain("AI-");
        assertThat(env.git.run("show", "--stat", "--format=", "HEAD~1").out()).contains("deviations.yaml").contains("orders-api.effective.yaml");
        assertThat(env.git.run("log", "-1", "--format=%B").out()).contains("order-status: plan revision REV-001").contains("AI-Task: REV-001");
        JsonNode eff = Json.readYamlTree(env.root.resolve("docs/aisdlc/contract/orders-api.effective.yaml"));
        assertThat(eff.at("/components/schemas/OrderStatus/required").toString()).contains("orderId");
        assertThat(step().kind).as("nothing is left to do about GQ-001: stage 7, its PR recorded, is done").isEqualTo("done");
    }

    @Test
    void aRejectedPatchSendsTheAnswerBackToTheGrillerWithTheReason() throws IOException {
        planned();
        answerLate("Until the carrier has the parcel.", "different");
        Answer g = step();
        grillerWritesTheDeviation();
        Answer ask = after(g);
        Answer again = choose(ask, "reject", "The contract owner will change the field name; keep orderNumber.");
        assertThat(again.kind).isEqualTo("agent");
        assertThat(again.agent.name).isEqualTo("aisdlc:griller");
        assertThat(again.agent.reason).contains("The last run failed").contains("rejected the patch for D-001")
                .contains("keep orderNumber");
        assertThat(env.state().lateAnswers.pending).isEmpty();
        assertThat(DeviationsFile.read(env.root.resolve("docs/aisdlc/contract/deviations.yaml")).deviations).isEmpty();
    }

    @Test
    void aGrillerRunThatLeavesTheAnswerUnmarkedIsRestoredAndGetsOneMoreRunThenStops() throws IOException {
        planned();
        answerLate("Until the carrier has the parcel.", null);
        Path clar = env.featureDir().resolve("clarifications.md");
        String before = TextFiles.read(clar);
        Answer g = step();
        assertThat(TextFiles.read(env.briefFile(g))).contains("Mark: not set yet");
        TextFiles.write(clar, before.replace("noted.", "edited by the griller."));
        Answer second = after(g);
        assertThat(second.kind).isEqualTo("agent");
        assertThat(TextFiles.read(clar)).as("put back").isEqualTo(before);
        assertThat(second.agent.reason).contains("The last run failed").contains("GQ-001: the answer is not marked");
        Answer stop = after(second);
        assertThat(stop.kind).isEqualTo("stop");
        assertThat(stop.stop.kind).isEqualTo("invalid-result");
        assertThat(stop.reason).contains("failed its checks 2 times").contains("GQ-001");
        // a later step starts over
        assertThat(step().kind).isEqualTo("agent");
    }

    @Test
    void theGrillerMarkingTheAnswerAsAssumedEndsItWithNoRevision() throws IOException {
        planned();
        answerLate("Until it ships.", null);
        Answer g = step();
        env.questions().setStatus("GQ-001", "answered", "same", "as-assumed");
        Answer next = after(g);
        assertThat(next.kind).as("nothing to accept or revise: stage 7, its PR recorded, is done").isEqualTo("done");
        FeatureState s = env.state();
        assertThat(s.lateAnswers.processed).containsExactly("GQ-001");
        assertThat(s.plan.pendingRevise).isNull();
        assertThat(s.plan.revisions).isEmpty();
    }

    @Test
    void aDifferentAnswerBeforeThePlanIsWrittenNeedsNoRevision() throws IOException {
        // stage 6, the planner has not run
        answerLate("Until the carrier has the parcel.", "different");
        Answer g = step();
        assertThat(g.agent.name).isEqualTo("aisdlc:griller");
        env.questions().setStatus("GQ-001", "answered", "differs", null);
        Answer planner = after(g);
        assertThat(planner.kind).isEqualTo("agent");
        assertThat(planner.agent.name).as("the planner writes the plan from the new record").isEqualTo("aisdlc:planner");
        FeatureState s = env.state();
        assertThat(s.lateAnswers.processed).containsExactly("GQ-001");
        assertThat(s.plan.pendingRevise).isNull();
    }

    @Test
    void aSecondDifferentAnswerToAQuestionAlreadyProcessedIsALateAnswerAgain() throws IOException {
        planned();
        answerLate("Until it ships, as we assumed.", "as-assumed");
        assertThat(step().kind).isEqualTo("done");
        assertThat(env.state().lateAnswers.processed).containsExactly("GQ-001");
        env.minutes(1);
        answerLate("Until the carrier has the parcel.", "different");
        Answer g = step();
        assertThat(g.kind).as("the new answer is late again (A14)").isEqualTo("agent");
        assertThat(g.agent.name).isEqualTo("aisdlc:griller");
        assertThat(g.agent.reason).contains("Late answer to GQ-001");
        assertThat(TextFiles.read(env.briefFile(g))).contains("Until the carrier has the parcel.");
    }

    @Test
    void anAnswerGivenBeforeStage5WasLeftIsNotLate() throws IOException {
        // GQ-001 was answered (accepted as an assumption) before the advance in setUp
        Answer a = step();
        assertThat(a.agent.name).isEqualTo("aisdlc:planner");
        assertThat(env.state().lateAnswers.pending).isEmpty();
        assertThat(env.state().lateAnswers.processed).isEmpty();
    }

    @Test
    void anAbandonedGrillerRunPutsTheDocumentsBack() throws IOException {
        planned();
        answerLate("Until the carrier has the parcel.", "different");
        Path clar = env.featureDir().resolve("clarifications.md");
        String before = TextFiles.read(clar);
        Answer g = step();
        TextFiles.write(clar, before + "\n- half done\n");
        env.steps.abandon(TestEnv.FEATURE, false);
        assertThat(TextFiles.read(clar)).isEqualTo(before);
        assertThat(step().kind).isEqualTo("agent");
    }
}
