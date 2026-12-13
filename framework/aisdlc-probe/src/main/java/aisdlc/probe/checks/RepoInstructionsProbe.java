package aisdlc.probe.checks;

import aisdlc.install.CopilotCli;
import aisdlc.probe.Mode;
import aisdlc.probe.Outcome;
import aisdlc.probe.ProbeContext;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Check 4: does {@code include-custom-instructions: true} give a subagent the repo's own instructions? The scratch
 * repo's {@code .github/copilot-instructions.md} holds one marker line. The agent with the flag must return it; the
 * control agent without the flag must return {@code NO-MARKER}. Two runs, two premium requests. The subagent's own reply
 * is read from the events, because the main session sees the instructions too.
 */
final class RepoInstructionsProbe extends BaseProbe {

    RepoInstructionsProbe() {
        super("4", "include-custom-instructions gives a subagent the repo's instructions", Mode.MODEL_CALLS);
    }

    @Override
    public int modelRuns(ProbeContext ctx) {
        return 2;
    }

    @Override
    public String waitNote() {
        return "two model calls, about a minute";
    }

    @Override
    public Outcome run(ProbeContext ctx) {
        CopilotCli cli = ctx.env().copilot();
        if (cli == null) {
            return Outcome.fail("the Copilot CLI was not found on the PATH (set AISDLC_COPILOT to its path)");
        }
        Path plugin = SubagentSupport.plugin(ctx, ModelIdsProbe.CONTRAST);
        Path repo = Scratch.createRepo(ctx.scratch("scratch/repo-instructions"), false);
        Duration limit = Duration.ofSeconds(ctx.tuning().modelRunSeconds());
        List<String> flags = List.of("--model", SubagentSupport.mainModel(ctx), "--plugin-dir", plugin.toString());

        CopilotRun.Result echo = CopilotRun.run(ctx, cli, repo,
                "Use the marker-echo agent as a subagent. Reply with exactly what it returned.", flags, "check4-echo", limit, Map.of());
        if (SubagentSupport.pluginDirRefused(echo)) {
            return Outcome.skipped(SubagentSupport.PLUGIN_DIR_REFUSED);
        }
        CopilotRun.Result control = CopilotRun.run(ctx, cli, repo,
                "Use the marker-echo-control agent as a subagent. Reply with exactly what it returned.", flags,
                "check4-control", limit, Map.of());

        Optional<String> withFlag = reply(echo, "marker-echo");
        Optional<String> without = reply(control, "marker-echo-control");
        if (withFlag.isEmpty() || without.isEmpty()) {
            return Outcome.fail("not settled: the subagent's reply is not in the output ("
                    + (withFlag.isEmpty() ? "marker-echo: " + ModelHonouredProbe.describe(echo) + "; " : "")
                    + (without.isEmpty() ? "control: " + ModelHonouredProbe.describe(control) : "") + ")");
        }
        boolean gotIt = withFlag.get().contains(Scratch.MARKER);
        boolean controlClean = !without.get().contains(Scratch.MARKER);
        String text = "with the flag the subagent " + (gotIt ? "returned the repo's marker line" : "did not return the marker line")
                + "; without it " + (controlClean ? "it did not see the instructions" : "it saw the instructions as well");
        return gotIt && controlClean ? Outcome.pass(text + ". The inline fallback is not needed.")
                : Outcome.fail(text + ". Fallback of design check 4: the jar inlines the repo's instruction files into the brief.");
    }

    private static Optional<String> reply(CopilotRun.Result r, String agent) {
        return r.events().subagent(agent).flatMap(s -> r.events().reply(s.callId()));
    }
}
