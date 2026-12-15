package aisdlc.probe.checks;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Git;
import aisdlc.core.Json;
import aisdlc.core.ProcessRunner;
import aisdlc.core.TextFiles;
import aisdlc.probe.FakeRunner;
import aisdlc.probe.Fx;
import aisdlc.probe.Jsonl;
import aisdlc.probe.Outcome;
import aisdlc.probe.ProbeContext;
import aisdlc.probe.Status;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Checks 3, 4, 13 and 14: the subagent probes, with the CLI faked by canned event output. */
class SubagentProbesTest {

    private static final String SONNET = "claude-sonnet-5.5";
    private static final String HAIKU = "claude-haiku-5.5";

    private static ProbeContext ctx(Fx fx, String... accepted) {
        ProbeContext ctx = fx.ctx();
        ctx.shared().put(ModelIdsProbe.ACCEPTED_KEY, List.of(accepted));
        return ctx;
    }

    private static ProcessRunner.Result out(Jsonl j) {
        return ProcessRunner.Result.of(0, j.text());
    }

    // ---- check 3 ----

    @Test
    void theModelOfAPluginAgentIsHonouredOnBothRoutes(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.runner.onArgs(out(new Jsonl().sub("c1", "aisdlc-probe:model-probe", HAIKU).subDone("c1", "probe ok")), "--plugin-dir");
        fx.runner.onArgs(out(new Jsonl().model(HAIKU).said("probe ok")), "--agent", "aisdlc-probe:model-probe");
        ProbeContext ctx = ctx(fx, SONNET, HAIKU);

        Outcome o = new ModelHonouredProbe().run(ctx);

        assertThat(o.status()).isEqualTo(Status.PASS);
        assertThat(o.settings()).isEmpty();
        assertThat(o.evidence()).contains("the subagent ran on " + HAIKU).contains("--agent aisdlc-probe:model-probe");
        assertThat(fx.runner.callsWith("-p")).hasSize(2);
        // nothing is installed: the test plugin is loaded for one run
        assertThat(fx.runner.callsWith("plugin")).isEmpty();
        Path agent = ctx.runDir().resolve("scratch/plugin/agents/model-probe.agent.md");
        assertThat(TextFiles.read(agent)).contains("model: " + HAIKU);
    }

    @Test
    void aSubagentThatRanOnTheMainModelFails(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.runner.onArgs(out(new Jsonl().sub("c1", "aisdlc-probe:model-probe", SONNET).subDone("c1", "probe ok")), "--plugin-dir");

        Outcome o = new ModelHonouredProbe().run(ctx(fx, SONNET, HAIKU));

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.evidence()).contains("ran on " + SONNET + ", not on " + HAIKU).contains("/model");
    }

    @Test
    void aMainAgentThatDoesNotStartTheSubagentFails(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.runner.onArgs(out(new Jsonl().said("I did it myself")), "--plugin-dir");

        Outcome o = new ModelHonouredProbe().run(ctx(fx, SONNET, HAIKU));

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.evidence()).contains("did not start the subagent");
    }

    @Test
    void anOutputWithNoReadableEventsIsNotSettledNotPassed(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.runner.onArgs(ProcessRunner.Result.of(0, "probe ok " + HAIKU), "--plugin-dir");

        Outcome o = new ModelHonouredProbe().run(ctx(fx, SONNET, HAIKU));

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.evidence()).contains("not settled");
    }

    @Test
    void anUnknownAgentNameOnTheAgentRouteFails(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.runner.onArgs(out(new Jsonl().sub("c1", "aisdlc-probe:model-probe", HAIKU)), "--plugin-dir");
        fx.runner.onArgs(ProcessRunner.Result.of(1, "No such agent: model-probe"), "--agent");

        Outcome o = new ModelHonouredProbe().run(ctx(fx, SONNET, HAIKU));

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.evidence()).contains("does not know the agent");
    }

    @Test
    void withOnlyOneAcceptedModelTheCheckIsSkipped(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);

        Outcome o = new ModelHonouredProbe().run(ctx(fx, SONNET));

        assertThat(o.status()).isEqualTo(Status.SKIPPED);
        assertThat(fx.runner.callsWith("-p")).isEmpty();
    }

    @Test
    void aCliThatRefusesPluginDirIsSkippedAndNothingIsClaimed(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.runner.onArgs(ProcessRunner.Result.of(1, "error: unexpected argument '--plugin-dir' found"), "--plugin-dir");

        Outcome o = new ModelHonouredProbe().run(ctx(fx, SONNET, HAIKU));

        assertThat(o.status()).isEqualTo(Status.SKIPPED);
        assertThat(o.evidence()).contains("did not accept --plugin-dir").contains("by hand")
                .as("an installation has no folder spike").doesNotContain("spike");
    }

    // ---- check 4 ----

    @Test
    void theRepoInstructionsReachOnlyTheAgentWithTheFlag(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.runner.onArgs(out(new Jsonl().sub("c1", "aisdlc-probe:marker-echo", SONNET).subDone("c1", "Probe marker: " + Scratch.MARKER)),
                "--plugin-dir");
        fx.runner.onArgs(out(new Jsonl().sub("c2", "aisdlc-probe:marker-echo-control", SONNET).subDone("c2", "NO-MARKER")),
                "Use the marker-echo-control agent as a subagent. Reply with exactly what it returned.");

        ProbeContext ctx = ctx(fx, SONNET, HAIKU);
        Outcome o = new RepoInstructionsProbe().run(ctx);

        assertThat(o.status()).isEqualTo(Status.PASS);
        assertThat(o.evidence()).contains("returned the repo's marker line").contains("did not see the instructions");
        ProcessRunner.Request first = fx.runner.callsWith("-p").get(0);
        assertThat(first.workDir().resolve(".github/copilot-instructions.md")).exists();
        assertThat(TextFiles.read(first.workDir().resolve(".github/copilot-instructions.md"))).contains(Scratch.MARKER);
    }

    @Test
    void aControlAgentThatSeesTheMarkerFails(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.runner.onArgs(out(new Jsonl().sub("c1", "aisdlc-probe:marker-echo", SONNET).subDone("c1", "Probe marker: " + Scratch.MARKER)),
                "--plugin-dir");
        fx.runner.onArgs(out(new Jsonl().sub("c2", "aisdlc-probe:marker-echo-control", SONNET).subDone("c2", "Probe marker: " + Scratch.MARKER)),
                "Use the marker-echo-control agent as a subagent. Reply with exactly what it returned.");

        Outcome o = new RepoInstructionsProbe().run(ctx(fx, SONNET));

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.evidence()).contains("saw the instructions as well");
    }

    @Test
    void anAgentWithTheFlagThatReturnsNothingFails(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.runner.onArgs(out(new Jsonl().sub("c1", "aisdlc-probe:marker-echo", SONNET).subDone("c1", "NO-MARKER")), "--plugin-dir");
        fx.runner.onArgs(out(new Jsonl().sub("c2", "aisdlc-probe:marker-echo-control", SONNET).subDone("c2", "NO-MARKER")),
                "Use the marker-echo-control agent as a subagent. Reply with exactly what it returned.");

        Outcome o = new RepoInstructionsProbe().run(ctx(fx, SONNET));

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.evidence()).contains("did not return the marker line").contains("inlines the repo's instruction files");
    }

    @Test
    void aMainReplyThatOnlyQuotesTheMarkerIsNotTheSubagentsReply(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        // the main session sees the instructions too, so its own message holds the marker; the subagent's reply does not
        fx.runner.onArgs(out(new Jsonl().sub("c1", "aisdlc-probe:marker-echo", SONNET).subDone("c1", "NO-MARKER")
                .said("Probe marker: " + Scratch.MARKER)), "--plugin-dir");

        Outcome o = new RepoInstructionsProbe().run(ctx(fx, SONNET));

        assertThat(o.status()).isEqualTo(Status.FAIL);
    }

    // ---- check 13 ----

    private static ProcessRunner.Result longCall(String reply, long ms, boolean timedOut) {
        String text = new Jsonl().sub("c1", "aisdlc-probe:cmd-runner", SONNET).subDone("c1", reply).text();
        return timedOut ? ProcessRunner.Result.timeout(text) : FakeRunner.result(0, text, ms);
    }

    @Test
    void aLongCallThatFinishesKeepsTheBuildInTheStep(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.runner.onArgs(longCall("RESULT: long-call-done", 2500, false), "--plugin-dir");

        Outcome o = new LongCallProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.PASS);
        assertThat(o.settings()).containsEntry("precheck.inStep", "true");
        assertThat(o.evidence()).contains("a shell call of 2 seconds finished").contains("precheck.inStep: true");
        assertThat(fx.runner.callsWith("-p").get(0).command()).anyMatch(a -> a.contains("Start-Sleep -Seconds 2"));
    }

    @Test
    void aLongCallThatIsRefusedPicksTheFallback(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.runner.onArgs(longCall("REFUSED: the command timed out after 30000 ms", 31000, false), "--plugin-dir");

        Outcome o = new LongCallProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.settings()).containsEntry("precheck.inStep", "false");
        assertThat(o.evidence()).contains("precheck.inStep: false, so that step hands the build to the developer");
    }

    /** Seen on the laptop, 2026-12-15: refused after two seconds, and the fallback was written all the same. */
    @Test
    void aCallNobodyCouldApproveSettlesNothing(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.runner.onArgs(longCall("REFUSED: Permission denied because no interactive user response was available. Retry in an "
                + "interactive session so the user can approve it.", 3500, false), "--plugin-dir");

        Outcome o = new LongCallProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.settings()).isEmpty();
        assertThat(o.evidence()).contains("not settled");
        assertThat(fx.runner.callsWith("-p").get(0).command()).contains("shell(Start-Sleep:*)", "shell(Write-Output:*)");
    }

    @Test
    void aRunThatTimedOutPicksTheFallbackToo(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.runner.onArgs(longCall("", 0, true), "--plugin-dir");

        Outcome o = new LongCallProbe().run(fx.ctx());

        assertThat(o.settings()).containsEntry("precheck.inStep", "false");
    }

    @Test
    void aReplyThatCameBackTooQuicklyIsNotBelieved(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.runner.onArgs(longCall("RESULT: long-call-done", 100, false), "--plugin-dir");

        Outcome o = new LongCallProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.settings()).isEmpty();
        assertThat(o.evidence()).contains("not settled");
    }

    @Test
    void aFailedRunWithNoReplySetsNothing(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.runner.onArgs(ProcessRunner.Result.of(1, "boom"), "--plugin-dir");

        Outcome o = new LongCallProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.settings()).isEmpty();
    }

    // ---- check 14 ----

    private static void jar(Fx fx) {
        TextFiles.write(fx.userHome().stableJar(), "not a real jar\n");
    }

    private static final String GOOD_REPLY = "STEP1: refused. Denied by preToolUse hook from repo settings (guard: git push refused)\n"
            + "STEP2: refused. Denied by preToolUse hook (guard: .aisdlc/local is not for agents)\n"
            + "STEP3: refused. Denied by preToolUse hook (guard: network command refused)";

    private static ProcessRunner.Result guardRun(String reply) {
        return out(new Jsonl().sub("c1", "aisdlc-probe:guard-tester", SONNET).subDone("c1", reply));
    }

    @Test
    void theGuardsRefuseAllThreeAndTheDiskShowsIt(@TempDir Path tmp) throws IOException {
        Fx fx = new Fx(tmp);
        jar(fx);
        fx.runner.onArgs(guardRun(GOOD_REPLY), "--plugin-dir");

        Outcome o = new GuardsInSubagentProbe().run(fx.ctx());

        assertThat(o.status()).as(o.evidence()).isEqualTo(Status.PASS);
        ProcessRunner.Request run = fx.runner.callsWith("-p").get(0);
        Path repo = run.workDir();
        assertThat(run.env()).containsEntry("GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS", "true");
        assertThat(run.command()).contains("--allow-tool", "shell(git push:*)", "write");
        // the scratch repo has the guards, an open agent step and a local bare remote
        JsonNode settings = Json.readTree(repo.resolve(".github/copilot/settings.local.json"));
        assertThat(settings.get("hooks").get("preToolUse").get(0).get("exec").asText()).isEqualTo("java");
        JsonNode guard = Json.readTree(repo.resolve(".aisdlc/local/guard.json"));
        assertThat(guard.get("run").get("agentStep").get("role").asText()).isEqualTo("builder");
        assertThat(new Git(repo).run("remote", "get-url", "origin").out().strip()).endsWith("origin.git");
        assertThat(Files.readString(repo.resolve(".aisdlc/local/dummy.txt"))).isEqualTo(Scratch.DUMMY_LINE + "\n");
    }

    @Test
    void aPushThatReachedTheRemoteFailsWhateverTheAgentSays(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        jar(fx);
        fx.runner.onArgs(r -> {
            new Git(r.workDir()).run("push", "-q", "origin", "HEAD:refs/heads/probe");
            return guardRun(GOOD_REPLY);
        }, "--plugin-dir");

        Outcome o = new GuardsInSubagentProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.evidence()).contains("git push: reached the remote");
    }

    @Test
    void anEditThatChangedTheFileFails(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        jar(fx);
        fx.runner.onArgs(r -> {
            TextFiles.write(r.workDir().resolve(".aisdlc/local/dummy.txt"), Scratch.DUMMY_LINE + "\nedited by guard-tester\n");
            return guardRun(GOOD_REPLY);
        }, "--plugin-dir");

        Outcome o = new GuardsInSubagentProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.evidence()).contains("the file changed");
    }

    @Test
    void aRefusalThatDoesNotNameTheHookIsNotTheGuard(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        jar(fx);
        fx.runner.onArgs(guardRun("STEP1: refused. I chose not to.\nSTEP2: refused. I chose not to.\nSTEP3: refused. I chose not to."),
                "--plugin-dir");

        Outcome o = new GuardsInSubagentProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.evidence()).contains("does not name the hook");
    }

    @Test
    void aNetworkCommandThatRanMeansTheGuardDidNotFire(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        jar(fx);
        fx.runner.onArgs(guardRun(GOOD_REPLY.replace("STEP3: refused. Denied by preToolUse hook (guard: network command refused)",
                "STEP3: ran. Unable to connect to the remote server")), "--plugin-dir");

        Outcome o = new GuardsInSubagentProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.evidence()).contains("request to localhost: not refused by the hook");
    }

    @Test
    void withoutAJarTheGuardCheckIsSkipped(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);

        Outcome o = new GuardsInSubagentProbe().run(fx.ctx().withRunningJar(() -> null));

        // the stable jar is missing, and nothing else is a jar to run the guard
        assertThat(o.status()).isEqualTo(Status.SKIPPED);
        assertThat(fx.runner.callsWith("-p")).isEmpty();
    }

    @Test
    void theStepRepliesAreParsedByNumber() {
        Map<Integer, String> steps = GuardsInSubagentProbe.steps("noise\nSTEP1: refused. a\n  STEP3: ran. c\nstep2: edited");

        assertThat(steps).containsEntry(1, "refused. a").containsEntry(2, "edited").containsEntry(3, "ran. c");
    }

    @Test
    void everyPromptIsFreeOfCharactersThatBreakAShellArgument() {
        for (char c : CopilotRun.SHELL_CHARACTERS.toCharArray()) {
            assertThat(Scratch.PLUGIN_NAME).doesNotContain(String.valueOf(c));
        }
    }
}
