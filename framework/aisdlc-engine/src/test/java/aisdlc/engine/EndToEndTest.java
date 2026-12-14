package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.questions.Question;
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

/**
 * The whole of stages 0 to 5 on the sample design and contract: a temp git repo, the real commands, the real platform
 * templates, and a fake agent that writes the griller's outputs through the same commands (questions add, set-status,
 * clarifications.md). Every answer kind and the guard state are checked along the way.
 */
class EndToEndTest {

    /** The command tree of the jar, as far as this module can build it. */
    @Command(name = "aisdlc", subcommands = {aisdlc.engine.cli.IngestCommand.class, aisdlc.contract.cli.ContractCommand.class,
        aisdlc.questions.cli.QuestionsCommand.class, aisdlc.engine.cli.CheckCommand.class, aisdlc.engine.cli.StateCommand.class,
        aisdlc.engine.cli.StepCommand.class, aisdlc.engine.cli.StatusCommand.class})
    static class Root {
    }

    @TempDir
    Path tmp;

    TestEnv env;
    String lastOut;
    String lastErr;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp, true);
        System.setProperty("AISDLC_HOME", env.platformHome.toString());
    }

    @AfterEach
    void tearDown() {
        System.clearProperty("AISDLC_HOME");
    }

    // ---- the commands, run as the jar runs them ----

    int cmd(String... args) {
        List<String> all = new ArrayList<>(List.of(args));
        all.add("--repo");
        all.add(env.root.toString());
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        CommandLine cl = new CommandLine(new Root());
        cl.setOut(new PrintWriter(out));
        cl.setErr(new PrintWriter(err));
        cl.setExecutionExceptionHandler((ex, c, r) -> {
            err.write(ex.getMessage());
            return ex instanceof aisdlc.core.AisdlcException a ? a.exitCode() : 4;
        });
        int code = cl.execute(all.toArray(new String[0]));
        lastOut = out.toString();
        lastErr = err.toString();
        return code;
    }

    Answer step(String... extra) {
        List<String> a = new ArrayList<>(List.of("step"));
        a.addAll(List.of(extra));
        assertThat(cmd(a.toArray(new String[0]))).as(lastErr).isZero();
        return Json.parse(lastOut, Answer.class);
    }

    Answer after(Answer a) {
        return step("--after", a.id, "--token", a.token);
    }

    void advance(String... extra) {
        List<String> a = new ArrayList<>(List.of("state", "advance"));
        a.addAll(List.of(extra));
        assertThat(cmd(a.toArray(new String[0]))).as(lastOut + lastErr).isZero();
    }

    void ok(String... args) {
        assertThat(cmd(args)).as(lastOut + lastErr).isZero();
    }

    /** Answers the asked question the way the driver does: with the record command of the answer. */
    void record(Answer ask, String text) {
        String record = ask.ask.record;
        String prefix = "aisdlc questions answer " + ask.ask.questionId + " --text-file ";
        assertThat(record).startsWith(prefix);
        String file = record.substring(prefix.length()).split(" ")[0];
        try {
            Files.writeString(env.root.resolve(file), text + "\n", java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        ok("questions", "answer", ask.ask.questionId, "--text-file", env.root.resolve(file).toString());
    }

    void addQuestion(String question, String answerer, boolean blocking, String stakes, String chunk, String finding) {
        List<String> a = new ArrayList<>(List.of("questions", "add", "--question", question, "--why", "why: " + question,
                "--recommended", "recommended: " + question, "--answerer", answerer, "--blocking", String.valueOf(blocking),
                "--stakes", stakes, "--chunk", chunk));
        if (finding != null) {
            a.add("--finding");
            a.add(finding);
        }
        ok(a.toArray(new String[0]));
    }

    /** After a round opened, answers must be recorded in a later second than the round's. */
    static void nextSecond() throws InterruptedException {
        Thread.sleep(1100);
    }

    void assertRunOpen(boolean agentStep) {
        JsonNode run = env.guardJson().path("run");
        assertThat(run.isNull()).as("guard.json holds a run").isFalse();
        assertThat(run.path("agentStep").isNull()).isEqualTo(!agentStep);
        assertThat(env.state().run).isNotNull();
    }

    void assertRunClosed() {
        assertThat(env.guardJson().path("run").isNull()).as("guard.json holds no run").isTrue();
        assertThat(env.state().run).isNull();
        assertThat(env.state().openStep).isNull();
    }

    // ---- the story ----

    @Test
    void stages0To5OnTheSampleDesign() throws Exception {
        // stage 0: start
        env.start();
        assertThat(env.state().stage).isZero();
        assertRunClosed();
        Answer a = step();
        assertThat(a.kind).isEqualTo("done");
        assertThat(a.stage).isZero();
        advance();

        // stage 1: ingest
        a = step();
        assertThat(a.kind).isEqualTo("human");
        assertThat(a.human.action).isEqualTo("gather-inputs");
        Path docx = env.resource("order-status-api-design.docx");
        ok("ingest", docx.toString());
        assertThat(lastOut).contains("chunks: 13");
        assertThat(step().kind).as("stage 1 waits for input done (slice 2, T-28)").isEqualTo("human");
        env.inputDone();
        assertThat(step().kind).isEqualTo("done");
        advance();

        // stage 2: pin
        a = step();
        assertThat(a.kind).isEqualTo("human");
        assertThat(a.human.command).contains("contract pin");
        ok("contract", "pin", env.resource("orders-api.yaml").toString());
        assertThat(step().kind).isEqualTo("done");
        advance();

        // stage 3: the engine runs the contract check itself
        assertThat(env.featureDir().resolve("findings.json")).doesNotExist();
        a = step();
        assertThat(a.kind).isEqualTo("done");
        assertThat(env.featureDir().resolve("findings.json")).exists();
        advance();
        assertThat(env.state().stage).isEqualTo(4);

        // stage 4, round 1: an agent answer, and the guards see the agent step
        a = step();
        assertThat(a.kind).isEqualTo("agent");
        assertThat(a.agent.name).isEqualTo("aisdlc:griller");
        assertThat(a.agent.model).isEqualTo("claude-sonnet-5.5");
        assertThat(a.token).hasSize(32);
        assertRunOpen(true);
        JsonNode agentStep = env.guardJson().path("run").path("agentStep");
        assertThat(agentStep.path("stage").asInt()).isEqualTo(4);
        String brief = TextFiles.read(env.briefFile(a));
        assertThat(brief).contains("grilling round 1 for order-status").contains("F-001").doesNotContain("{{");
        assertThat(step().open).as("asking again shows the open step").isTrue();

        // the fake griller writes its round through the commands
        addQuestion("Is the derived status computed at ship time?", "developer", true, "high", "status-derivation", "F-003");
        addQuestion("Which name does the API use for the order identifier?", "developer", true, "medium", "final-api-mapping", "F-005");
        addQuestion("What is the cut-off for cancelling an order?", "ba", true, "low", "api-flow", null);
        addQuestion("Is amount a decimal string in the contract?", "api-designer", false, "high", "final-api-mapping", "F-004");
        TextFiles.write(env.featureDir().resolve("more-questions.json"), """
                [ { "question": "Should the scope check run before the payment call?", "why": "order of calls",
                    "recommended": "yes", "answerer": "developer", "blocking": false, "stakes": "low",
                    "chunks": ["consumers-and-security"], "findings": [] } ]
                """);
        ok("questions", "add", "--from", "docs/aisdlc/order-status/more-questions.json");
        assertThat(env.questions().load().questions).hasSize(5);

        // asking: developer questions, blocking first, then stakes, then ID
        Answer ask1 = after(a);
        assertThat(ask1.kind).isEqualTo("ask");
        assertThat(ask1.ask.questionId).isEqualTo("GQ-001");
        assertThat(ask1.ask.blocking).isTrue();
        assertThat(ask1.ask.recommended).isNotBlank();
        assertRunOpen(false);
        nextSecond();
        record(ask1, "Yes, at ship time, from the carrier's event.");

        Answer ask2 = after(ask1);
        assertThat(ask2.ask.questionId).isEqualTo("GQ-002");
        ok("questions", "answer", "GQ-002", "--accept-recommended");

        Answer ask3 = after(ask2);
        assertThat(ask3.ask.questionId).isEqualTo("GQ-005");
        assertThat(ask3.ask.blocking).isFalse();
        record(ask3, "Yes, before.");

        // BA and API-designer questions leave through the export: a human answer that ends the run
        Answer human = after(ask3);
        assertThat(human.kind).isEqualTo("human");
        assertThat(human.human.action).isEqualTo("export-questions");
        assertThat(human.message).contains("GQ-003").contains("GQ-004");
        assertRunClosed();
        assertThat(step().kind).as("until it is exported").isEqualTo("human");
        Path export = env.outside.resolve("questions-for-others.md");
        ok("questions", "export", "--format", "md", "--to", export.toString());

        // round 2: the answers are in; the griller sets statuses
        a = step();
        assertThat(a.kind).isEqualTo("agent");
        assertRunOpen(true);
        assertThat(env.state().grill.round).isEqualTo(2);
        String brief2 = TextFiles.read(env.briefFile(a));
        assertThat(brief2).contains("round 2").contains("Yes, at ship time, from the carrier's event.").contains("GQ-002");
        ok("questions", "set-status", "GQ-001", "answered", "--note", "clear");
        ok("questions", "set-status", "GQ-002", "assumption", "--note", "BA to confirm");
        ok("questions", "set-status", "GQ-005", "answered");
        Answer done = after(a);
        assertThat(done.kind).isEqualTo("done");
        assertThat(done.message).contains("5 question(s)");
        assertRunClosed();

        // the BA and the API designer answer; a human imports; the next step is round 3
        String returned = TextFiles.read(export);
        returned = fill(returned, "GQ-003", "Cancellation is allowed until the carrier has the parcel.", "A. Analyst");
        returned = fill(returned, "GQ-004", "A decimal string.", "B. Designer");
        Path back = env.outside.resolve("returned.md");
        TextFiles.write(back, returned);
        nextSecond();
        ok("questions", "import", back.toString());
        a = step();
        assertThat(a.kind).isEqualTo("agent");
        assertThat(env.state().grill.round).isEqualTo(3);
        ok("questions", "set-status", "GQ-003", "answered");
        ok("questions", "set-status", "GQ-004", "answered");
        done = after(a);
        assertThat(done.kind).isEqualTo("done");

        // advance: GQ-002 is blocking and carried as an assumption, so the exit check fails until it is overridden
        int refused = cmd("state", "advance");
        assertThat(refused).isEqualTo(1);
        assertThat(lastOut).contains("GQ-002 is blocking and carried as an assumption");
        assertThat(env.state().stage).isEqualTo(4);
        advance("--override", "The BA confirms the identifier name next week; build on the recommendation.");
        FeatureState s = env.state();
        assertThat(s.stage).isEqualTo(5);
        assertThat(s.overrides).hasSize(1);
        assertThat(s.overrides.get(0).reason).contains("BA confirms");

        // stage 5: the agent writes clarifications.md; the first try is incomplete, the second passes
        a = step();
        assertThat(a.kind).isEqualTo("agent");
        assertThat(env.featureDir().resolve("clarifications.md")).exists();
        assertThat(TextFiles.read(env.briefFile(a))).contains("clarifications record for order-status");
        assertThat(env.guardJson().path("run").path("agentStep").path("stage").asInt()).isEqualTo(5);
        TextFiles.write(env.featureDir().resolve("clarifications.md"),
                Support.validClarifications(env).replaceAll("(?s)## Requirements.*", "## Requirements\n\nNone.\n"));
        a = after(a);
        assertThat(a.kind).isEqualTo("agent");
        assertThat(TextFiles.read(env.briefFile(a))).contains("requirement FR-01 from the design is missing");
        TextFiles.write(env.featureDir().resolve("clarifications.md"), Support.validClarifications(env));
        done = after(a);
        assertThat(done.kind).isEqualTo("done");
        assertRunClosed();
        ok("check", "clarifications");
        assertThat(lastOut).contains("passed");
        advance();
        assertThat(env.state().stage).isEqualTo(6);

        // stage 6: the planner writes plan.md from the template the jar copied; check plan passes; the stage is done
        Answer planner = step();
        assertThat(planner.kind).isEqualTo("agent");
        assertThat(planner.agent.name).isEqualTo("aisdlc:planner");
        assertThat(env.featureDir().resolve("plan.md")).exists();
        assertThat(TextFiles.read(env.briefFile(planner))).contains("plan for order-status").doesNotContain("{{");
        assertThat(env.guardJson().path("run").path("agentStep").path("role").asText()).isEqualTo("planner");
        TextFiles.write(env.featureDir().resolve("plan.md"), DocsFixture.validPlan(env));
        assertThat(after(planner).kind).isEqualTo("done");
        assertRunClosed();
        assertThat(aisdlc.plan.PlanCheck.check(env.root, TestEnv.FEATURE).messages()).isEmpty();

        // the state is intact, and status tells the story
        ok("check", "state");
        assertThat(lastOut).contains("passed");
        ok("status");
        assertThat(lastOut).contains("stage 6").contains("Override at stage 4").contains("Questions: 5 in all, 5 answered");
        Question gq2 = env.get("GQ-002");
        assertThat(gq2.status).isEqualTo("assumption");
        assertThat(gq2.answer.source).isEqualTo("developer, in chat");
        assertThat(env.get("GQ-003").answer.source).isEqualTo("import");
        assertThat(env.git.statusPorcelain()).as("only the feature, the contract and nothing else changed").allSatisfy(
                l -> assertThat(l).containsAnyOf("docs/aisdlc/"));
    }

    private static String fill(String md, String id, String answer, String by) {
        int start = md.indexOf("### " + id);
        int answerAt = md.indexOf("Answer:\n", start);
        int byAt = md.indexOf("Answered by:\n", start);
        String head = md.substring(0, answerAt) + "Answer: " + answer + "\n";
        String tail = md.substring(byAt + "Answered by:\n".length());
        return head + "Answered by: " + by + "\n" + tail;
    }

    @Test
    void batchGrillingOnTheSampleWritesOneRoundAndAsksNothing() throws Exception {
        env.start();
        for (int i = 0; i < 3; i++) {
            if (i == 0) {
                env.ingest();
            } else if (i == 1) {
                env.pin();
            } else {
                env.checkContract();
            }
        }
        env.setStage(4);
        Answer a = step("--batch");
        assertThat(a.kind).isEqualTo("agent");
        addQuestion("Question for the developer", "developer", true, "high", "status-derivation", "F-003");
        addQuestion("Question for the BA", "ba", true, "high", "api-flow", null);
        Answer done = after(a);
        assertThat(done.kind).isEqualTo("done");
        assertThat(done.message).contains("Batch grilling is done").contains("2 question(s)");
        assertRunClosed();
        assertThat(env.state().grill.batch).isTrue();
        assertThat(step().kind).isEqualTo("done");
    }
}
