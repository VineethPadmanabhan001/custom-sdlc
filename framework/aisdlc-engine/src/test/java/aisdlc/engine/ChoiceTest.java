package aisdlc.engine;

import static aisdlc.engine.Support.assertExit;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

/** Typed asks and their choices (section 8.1, O-2): {@code step --after <id> --token <t> --choice <v> [--text-file <f>]}. */
class ChoiceTest {

    @TempDir
    Path tmp;

    TestEnv env;
    Fakes.Handler handler;
    StepEngine steps;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp);
        env.start();
        env.setStage(6);
        handler = new Fakes.Handler(6);
        handler.decide = ctx -> {
            FeatureState s = ctx.state();
            boolean answered = s.history.stream().anyMatch(h -> h.event.equals("step.reported") && h.detail.get("choice") != null);
            if (answered) {
                return ctx.done("all patches are decided");
            }
            return ctx.askChoice(new StepContext.ChoiceCall(Answer.ASK_PATCH, "Accept the contract patch for deviation D-001?",
                    "- orderNumber\n+ orderId",
                    List.of(new Answer.Choice("accept", "Accept", false), new Answer.Choice("reject", "Reject, and say why", true)),
                    "Ask the developer about the patch for D-001.").data("patch", "D-001"));
        };
        steps = new StepEngine(env.engine, StepRegistry.standard(env.engine).with(handler));
    }

    Answer ask() {
        Answer a = steps.step(TestEnv.FEATURE, "cli", false);
        assertThat(a.kind).isEqualTo("ask");
        return a;
    }

    @Test
    void theAskCarriesItsChoicesAndTheReportFormWithTheTextFile() {
        Answer a = ask();
        assertThat(a.ask.type).isEqualTo("patch");
        assertThat(a.ask.prompt).contains("D-001");
        assertThat(a.ask.detail).contains("+ orderId");
        assertThat(a.ask.questionId).isNull();
        assertThat(a.ask.blocking).isNull();
        assertThat(a.ask.report).isEqualTo("aisdlc step --after " + a.id + " --token <token> --choice <value> --text-file "
                + "docs/aisdlc/order-status/choice-" + a.id + ".txt");
        assertThat(a.token).hasSize(32);
        assertThat(env.guardJson().path("run").path("agentStep").isNull()).as("an ask is not an agent step").isTrue();
        assertThat(OpenStepView.of(env.state().openStep).dataString("patch")).isEqualTo("D-001");
        assertThat(steps.choiceFile(TestEnv.FEATURE, a.id)).isEqualTo("docs/aisdlc/order-status/choice-" + a.id + ".txt");
    }

    @Test
    void aChoiceWithoutTheTokenOrWithAnUnknownValueIsRefused() {
        Answer a = ask();
        assertExit(3, () -> steps.after(TestEnv.FEATURE, a.id, null, null, false, "accept", null)).hasMessageContaining("token");
        assertExit(3, () -> steps.after(TestEnv.FEATURE, a.id, "0".repeat(32), null, false, "accept", null))
                .hasMessageContaining("token");
        assertExit(2, () -> steps.after(TestEnv.FEATURE, a.id, a.token, null, false, "maybe", null))
                .hasMessageContaining("accept, reject");
        assertExit(2, () -> steps.after(TestEnv.FEATURE, a.id, a.token, null, false)).hasMessageContaining("--choice");
        assertExit(2, () -> steps.after(TestEnv.FEATURE, a.id, a.token, null, false, "reject", null))
                .hasMessageContaining("needs a text");
        assertThat(handler.calls).doesNotContain("afterChoice:accept", "afterChoice:reject");
        assertThat(env.state().openStep).as("the ask stays open").isNotNull();

        Answer done = steps.after(TestEnv.FEATURE, a.id, a.token, null, false, "accept", null);
        assertThat(done.kind).isEqualTo("done");
        assertThat(handler.calls).contains("afterChoice:accept");
        assertThat(handler.reports.get(0).text()).isNull();
    }

    @Test
    void theTextFileIsReadAsWrittenAndDeleted() throws IOException {
        Answer a = ask();
        Path file = env.root.resolve("docs/aisdlc/order-status/choice-" + a.id + ".txt");
        Files.write(file, "﻿The API designers want orderNumber; keep $HOME and %PATH% as typed.\r\n\r\n"
                .getBytes(StandardCharsets.UTF_8));
        Answer done = steps.after(TestEnv.FEATURE, a.id, a.token, null, false, "reject", file);
        assertThat(done.kind).isEqualTo("done");
        assertThat(handler.reports.get(0).choice()).isEqualTo("reject");
        assertThat(handler.reports.get(0).text()).isEqualTo("The API designers want orderNumber; keep $HOME and %PATH% as typed.");
        assertThat(file).doesNotExist();
        assertThat(env.state().history).anyMatch(h -> h.event.equals("step.reported") && "reject".equals(h.detail.get("choice"))
                && "patch".equals(h.detail.get("type")) && String.valueOf(h.detail.get("text")).startsWith("The API designers"));
    }

    @Test
    void aTextFileOutsideTheFeatureFolderIsRefusedAndKept() {
        Answer a = ask();
        Path outside = env.root.resolve("reason.txt");
        TextFiles.write(outside, "because\n");
        assertExit(2, () -> steps.after(TestEnv.FEATURE, a.id, a.token, null, false, "reject", outside))
                .hasMessageContaining("inside the feature folder");
        assertThat(outside).exists();
        assertExit(2, () -> steps.after(TestEnv.FEATURE, a.id, a.token, null, false, "reject",
                env.featureDir().resolve("missing.txt"))).hasMessageContaining("no such file");
        Path empty = env.featureDir().resolve("choice-" + a.id + ".txt");
        TextFiles.write(empty, "\n");
        assertExit(2, () -> steps.after(TestEnv.FEATURE, a.id, a.token, null, false, "reject", empty))
                .hasMessageContaining("empty");
    }

    @Test
    void aTextFileThatIsNotAChoiceFileIsRefusedAndKept() {
        Answer a = ask();
        Path plan = env.featureDir().resolve("plan.md");
        TextFiles.write(plan, "# Plan\n");
        assertExit(2, () -> steps.after(TestEnv.FEATURE, a.id, a.token, null, false, "reject", plan))
                .hasMessageContaining("choice-");
        assertThat(plan).exists();
        Path nested = env.featureDir().resolve("sub/choice-" + a.id + ".txt");
        TextFiles.write(nested, "because\n");
        assertExit(2, () -> steps.after(TestEnv.FEATURE, a.id, a.token, null, false, "reject", nested));
        assertThat(nested).exists();
        assertThat(env.state().openStep).as("nothing was reported").isNotNull();
    }

    @Test
    void aWrongTokenIsRefusedBeforeTheTextFileIsTouched() {
        Answer a = ask();
        Path file = env.featureDir().resolve("choice-" + a.id + ".txt");
        TextFiles.write(file, "a reason\n");
        assertExit(3, () -> steps.after(TestEnv.FEATURE, a.id, "f".repeat(32), null, false, "reject", file));
        assertThat(file).exists();
    }

    @Test
    void aMissingTextFileIsIgnoredForAChoiceThatNeedsNoText() {
        Answer a = ask();
        Answer done = steps.after(TestEnv.FEATURE, a.id, a.token, null, false, "accept",
                Path.of("docs/aisdlc/order-status/choice-" + a.id + ".txt"));
        assertThat(done.kind).isEqualTo("done");
    }

    @Test
    void aChoiceOnAnAgentStepOrAQuestionIsAUsageError() throws IOException {
        TestEnv other = new TestEnv(tmp.resolve("other"));
        other.readyForGrill();
        Answer agent = other.steps.step(TestEnv.FEATURE, "cli", false);
        assertExit(2, () -> other.steps.after(TestEnv.FEATURE, agent.id, agent.token, null, false, "accept", null))
                .hasMessageContaining("agent step");
        other.questions().add(List.of(TestEnv.q("Q one", "developer", true, "high")));
        Answer ask = other.steps.after(TestEnv.FEATURE, agent.id, agent.token, null, false);
        assertThat(ask.ask.questionId).isEqualTo("GQ-001");
        assertExit(2, () -> other.steps.after(TestEnv.FEATURE, ask.id, ask.token, null, false, "accept", null))
                .hasMessageContaining("question");
    }

    @Test
    void abandoningAChoiceLeavesItToBeAskedAgain() {
        Answer a = ask();
        String msg = steps.abandon(TestEnv.FEATURE, false);
        assertThat(msg).contains("The choice stays open.");
        assertThat(handler.calls).contains("onAbandon:false");
        Answer again = ask();
        assertThat(again.id).isNotEqualTo(a.id);
    }

    @Test
    void theCommandLineChecksItsOptions() {
        assertThat(cli("step", "--choice", "accept")).isEqualTo(2);
        assertThat(cli("step", "--after", "S-1", "--token", "x", "--text-file", "f.txt")).isEqualTo(2);
        assertThat(cli("step", "--text-file", "f.txt")).isEqualTo(2);
    }

    private int cli(String... args) {
        CommandLine cl = new CommandLine(new aisdlc.engine.cli.StepCommand());
        cl.setOut(new PrintWriter(new StringWriter()));
        cl.setErr(new PrintWriter(new StringWriter()));
        cl.setExecutionExceptionHandler((ex, c, r) -> ex instanceof aisdlc.core.AisdlcException e ? e.exitCode() : 4);
        java.util.List<String> all = new java.util.ArrayList<>(List.of(args).subList(1, args.length));
        all.add("--repo");
        all.add(env.root.toString());
        return cl.execute(all.toArray(new String[0]));
    }
}
