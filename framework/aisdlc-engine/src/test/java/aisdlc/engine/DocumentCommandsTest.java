package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.engine.cli.PlanCommand;
import aisdlc.engine.cli.QuestionsImpact;
import aisdlc.engine.cli.StateCommand;
import aisdlc.plan.PlanWriter;
import aisdlc.questions.cli.QuestionsCommand;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;
import picocli.CommandLine.Command;

/** {@code plan revise}, {@code state accept-edit}, {@code state rebuild} and the wrapped {@code questions answer|import}. */
class DocumentCommandsTest {

    @Command(name = "aisdlc")
    static class Root {
    }

    @TempDir
    Path tmp;

    TestEnv env;
    String out;
    String err;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp, true);
        System.setProperty("AISDLC_HOME", env.platformHome.toString());
        env.start();
        env.ingest();
        env.pin();
        env.checkContract();
        env.questions().add(List.of(TestEnv.q("Until when can an order be cancelled?", "developer", true, "high")));
        env.questions().acceptRecommended("GQ-001");
        TextFiles.write(env.featureDir().resolve("clarifications.md"), Support.validClarifications(env)
                .replace("## Assumptions\n\nNone.\n\n", "## Assumptions\n\n### A-001: Cancel window\n- Question: GQ-001\n- Stakes: high\n"
                        + "- Assumed: until it ships\n- Answerer: developer\n\n"));
        env.setStage(6);
        DocsFixture.writePlan(env, DocsFixture.validPlan(env).replace("Relies on: C-001\n", "Relies on: C-001, A-001\n"));
        env.engine.store().update(TestEnv.FEATURE, s -> s.plan.attempts = 1);
    }

    @AfterEach
    void tearDown() {
        System.clearProperty("AISDLC_HOME");
    }

    int cmd(String... args) {
        List<String> all = new ArrayList<>(List.of(args));
        all.add("--repo");
        all.add(env.root.toString());
        StringWriter o = new StringWriter();
        StringWriter e = new StringWriter();
        CommandLine cl = new CommandLine(new Root());
        CommandLine questions = new CommandLine(new QuestionsCommand());
        QuestionsImpact.install(questions);
        cl.addSubcommand(questions);
        cl.addSubcommand(new CommandLine(new PlanCommand()));
        cl.addSubcommand(new CommandLine(new StateCommand()));
        cl.setOut(new PrintWriter(o));
        cl.setErr(new PrintWriter(e));
        cl.setExecutionExceptionHandler((ex, c, r) -> {
            e.write(ex.getMessage());
            return ex instanceof aisdlc.core.AisdlcException a ? a.exitCode() : 4;
        });
        int code = cl.execute(all.toArray(new String[0]));
        out = o.toString();
        err = e.toString();
        return code;
    }

    @Test
    void planReviseOpensACommentsRevisionAndSplitsATask() {
        DocsFixture.commitDocs(env, "docs");
        assertThat(cmd("plan", "revise")).isEqualTo(2);
        assertThat(err).contains("no review comments");
        TextFiles.write(env.featureDir().resolve("reviews/plan.md"), "Split the lookup.\n");
        assertThat(cmd("plan", "revise", "--json")).as(err).isZero();
        JsonNode j = Json.parse(out);
        assertThat(j.get("revision").asText()).isEqualTo("REV-001");
        assertThat(j.get("kind").asText()).isEqualTo("comments");
        assertThat(env.state().plan.pendingRevise.id).isEqualTo("REV-001");
        assertThat(cmd("plan", "revise", "--split", "P1-T2")).isEqualTo(3);
        assertThat(err).contains("REV-001 is waiting");
        env.engine.store().update(TestEnv.FEATURE, s -> s.plan.pendingRevise = null);
        assertThat(cmd("plan", "revise", "--split", "P1-T2", "--reason", "too big for one run")).as(err).isZero();
        assertThat(out).contains("Opened revision REV-001 (split): too big for one run");
        assertThat(env.state().plan.pendingRevise.task).isEqualTo("P1-T2");
        assertThat(cmd("plan")).isEqualTo(2);
        String help = new CommandLine(new PlanCommand()).getSubcommands().get("revise").getUsageMessage();
        assertThat(help).contains("Human-only").contains("--split").contains("--reason");
    }

    @Test
    void stateAcceptEditAndRebuildRunThroughThePicocliCommands() throws IOException {
        // the plan locked and then edited by hand
        Answer a = env.steps.step(TestEnv.FEATURE, "cli", false);
        env.steps.abandon(TestEnv.FEATURE, false);
        env.engine.store().update(TestEnv.FEATURE, s -> s.stage = 8);
        env.git.run("add", "-A");
        env.git.commit("plan");
        env.engine.store().update(TestEnv.FEATURE, s -> {
            s.stage = 8;
            s.phase = 1;
            s.phases.clear();
        });
        env.git.createAndCheckout("aisdlc/order-status/p1", null);
        env.steps.step(TestEnv.FEATURE, "cli", false); // starts the plan lock (stage 8 without a plan PR)
        env.steps.abandon(TestEnv.FEATURE, false);
        assertThat(env.state().documents.plan.lockedAt).isNotNull();
        Path plan = env.featureDir().resolve("plan.md");
        TextFiles.write(plan, TextFiles.read(plan).replace("## Deviations", """
                - [ ] P1-T3: Error responses
                  - Files: src/main/java/**/error/**
                  - Requirements: none
                  - Relies on: none
                  - Tests: ErrorTest

                ## Deviations"""));
        assertThat(cmd("state", "accept-edit", "docs/aisdlc/order-status/plan.md", "--reason", "one more task")).as(err).isZero();
        assertThat(out).contains("Accepted the edit of plan.md as revision REV-001");
        assertThat(cmd("state", "accept-edit", "plan.md", "--reason", "again")).isEqualTo(2);
        assertThat(cmd("state", "accept-edit", "plan.md")).isEqualTo(2);
        // rebuild: refused while the state is there; made when it is lost
        assertThat(cmd("state", "rebuild")).isEqualTo(3);
        assertThat(err).contains("has a state file");
        Files.delete(env.root.resolve(".aisdlc/local/order-status.json"));
        Files.delete(env.root.resolve(".aisdlc/local/order-status.hash"));
        assertThat(cmd("state", "rebuild", "--json")).as(err).isZero();
        assertThat(Json.parse(out).get("stage").asInt()).isEqualTo(8);
        assertThat(env.state().rebuiltAt).isNotNull();
        // the skip help names stages 0 to 12 (12 is the retro since slice 2, O-114)
        String help = new CommandLine(new StateCommand()).getSubcommands().get("skip").getUsageMessage();
        assertThat(help).contains("0 to 12").doesNotContain("0 to 5");
        assertThat(new CommandLine(new StateCommand()).getSubcommands()).containsKeys("accept-edit", "rebuild");
    }

    @Test
    void aDifferentAnswerPrintsWhatWasBuiltOnIt() throws IOException {
        DocsFixture.writePlan(env, DocsFixture.validPlan(env).replace("Relies on: C-001\n", "Relies on: C-001, A-001\n"));
        new PlanWriter(env.featureDir().resolve("plan.md")).tick("P1-T2", true);
        env.engine.store().update(TestEnv.FEATURE, s -> {
            FeatureState.Phase p = new FeatureState.Phase();
            p.id = "P1";
            p.branch = "aisdlc/order-status/p1";
            s.phases.add(p);
            FeatureState.Pr pr = new FeatureState.Pr();
            pr.kind = "phase";
            pr.phase = "P1";
            pr.branch = "aisdlc/order-status/p1";
            pr.number = 102;
            s.prs.add(pr);
        });
        Path file = env.featureDir().resolve("answer-GQ-001.txt");
        TextFiles.write(file, "Until the carrier has the parcel.\n");
        assertThat(cmd("questions", "answer", "GQ-001", "--text-file", file.toString(), "--vs-assumption", "different")).as(err).isZero();
        assertThat(out).contains("Recorded the answer for GQ-001").contains("GQ-001 differs from the assumption.")
                .contains("Built on GQ-001 (A-001):").contains("P1-T2 Status of a known order (done").contains("PR #102 of aisdlc/order-status/p1");
        // as assumed: nothing printed
        assertThat(cmd("questions", "answer", "GQ-001", "--text", "Until it ships.", "--vs-assumption", "as-assumed")).isZero();
        assertThat(out).isEqualTo("Recorded the answer for GQ-001\n");
        // no vs mark: nothing printed
        assertThat(cmd("questions", "answer", "GQ-001", "--text", "Something else.")).isZero();
        assertThat(out).doesNotContain("Built on");
        // json: the command's own output only
        assertThat(cmd("questions", "answer", "GQ-001", "--text", "Again.", "--vs-assumption", "different", "--json")).isZero();
        assertThat(Json.parse(out).get("id").asText()).isEqualTo("GQ-001");
    }

    @Test
    void aDifferentImportedAnswerPrintsItToo() throws IOException {
        env.questions().add(List.of(TestEnv.q("What is the cancel window?", "ba", true, "high")));
        TextFiles.write(env.featureDir().resolve("clarifications.md"), TextFiles.read(env.featureDir().resolve("clarifications.md"))
                .replace("- Question: GQ-001\n", "- Question: GQ-002\n"));
        Path export = tmp.resolve("export.md");
        assertThat(cmd("questions", "export", "--format", "md", "--to", export.toString())).as(err).isZero();
        String md = TextFiles.read(export);
        int s = md.indexOf("### GQ-002");
        int answerAt = md.indexOf("Answer:\n", s);
        int byAt = md.indexOf("Answered by:\n", s);
        String filled = md.substring(0, answerAt) + "Answer: Until the carrier has it.\nAnswered by: A. Analyst\nVersus assumption: different\n"
                + md.substring(byAt + "Answered by:\n".length());
        Path back = tmp.resolve("back.md");
        TextFiles.write(back, filled);
        assertThat(cmd("questions", "import", back.toString())).as(err).isZero();
        assertThat(out).contains("Imported 1 answer(s): GQ-002").contains("GQ-002 differs from the assumption.").contains("Built on GQ-002 (A-001):");
    }
}
