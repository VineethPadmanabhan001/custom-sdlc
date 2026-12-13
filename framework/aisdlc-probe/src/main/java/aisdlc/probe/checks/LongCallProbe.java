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
 * Check 13: does a shell call of several minutes finish inside a subagent without a timeout? This decides whether
 * {@code aisdlc step} can run the Maven build inside the step ({@code precheck.inStep: true}) or has to hand it to the
 * developer (the fallback of design section 9, item 13). The test agent sets its own long command timeout (the laptop
 * found a 30 second default when the call sets none; check 13). One premium request, and it takes as long as the call.
 *
 * <p>{@code precheck.inStep} is not a probe key (Config.PROBE_KEYS; spec section 4), so the runner withholds it and the
 * result says what to set by hand. A run that fails for another reason (the CLI did not start, no reply) sets nothing.
 */
final class LongCallProbe extends BaseProbe {

    private static final String DONE = "long-call-done";

    LongCallProbe() {
        super("13", "A shell call of several minutes finishes in a subagent", Mode.MODEL_CALLS, "precheck.inStep");
    }

    @Override
    public int modelRuns(ProbeContext ctx) {
        return 1;
    }

    @Override
    public String waitNote() {
        return "one model call that waits several minutes on purpose; do not stop it";
    }

    @Override
    public Outcome run(ProbeContext ctx) {
        CopilotCli cli = ctx.env().copilot();
        if (cli == null) {
            return Outcome.fail("the Copilot CLI was not found on the PATH (set AISDLC_COPILOT to its path)");
        }
        int seconds = ctx.tuning().longCallSeconds();
        Path plugin = SubagentSupport.plugin(ctx, ModelIdsProbe.CONTRAST);
        Path work = ctx.scratch("scratch/empty");
        String prompt = "Use the cmd-runner agent as a subagent to run this shell command: Start-Sleep -Seconds " + seconds
                + "; Write-Output " + DONE;
        CopilotRun.Result r = CopilotRun.run(ctx, cli, work, prompt,
                List.of("--model", SubagentSupport.mainModel(ctx), "--plugin-dir", plugin.toString(),
                        "--allow-tool", "shell(Start-Sleep:*)"),
                "check13", Duration.ofSeconds(seconds + (long) ctx.tuning().modelRunSeconds()), Map.of());
        if (SubagentSupport.pluginDirRefused(r)) {
            return Outcome.skipped(SubagentSupport.PLUGIN_DIR_REFUSED);
        }
        Optional<String> reply = r.events().subagent("cmd-runner").flatMap(s -> r.events().reply(s.callId()));
        String text = reply.orElse(r.output());
        boolean refused = text.contains("REFUSED:") && !text.contains(DONE);
        boolean done = text.contains(DONE) && !refused;
        long minMs = seconds * 900L;
        if (done && r.durationMs() >= minMs) {
            return Outcome.pass("a shell call of " + seconds + " seconds finished inside a subagent after "
                    + r.durationMs() / 1000 + " seconds: precheck.inStep: true can stay. (precheck.inStep is not a probe key,"
                    + " so nothing is written.)", Outcome.setting("precheck.inStep", "true"));
        }
        if (done) {
            return Outcome.fail("the reply holds " + DONE + " but the run took only " + r.durationMs() / 1000 + " seconds for a "
                    + seconds + " second call: not settled");
        }
        if (refused || r.timedOut()) {
            return Outcome.fail("the call of " + seconds + " seconds did not finish (" + (r.timedOut() ? "the run timed out"
                    : "the agent was refused or timed out") + "): set precheck.inStep: false by hand in platform.yaml, so"
                    + " that step hands the build to the developer (design check 13)",
                    Outcome.setting("precheck.inStep", "false"));
        }
        return Outcome.fail("not settled: no result of the call is in the output (" + ModelHonouredProbe.describe(r) + ")");
    }
}
