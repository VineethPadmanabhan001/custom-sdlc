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
 * Check 3: does the CLI honour a plugin agent's {@code model}? (a) when the main agent hands work to it as a subagent,
 * (b) when it is chosen with {@code --agent} (the qualified name; laptop check 3b). The test agent names a model other
 * than the main session's; the events must show it ran on that one. Two runs, two premium requests.
 */
final class ModelHonouredProbe extends BaseProbe {

    ModelHonouredProbe() {
        super("3", "The CLI honours a plugin agent's model (subagent and --agent)", Mode.MODEL_CALLS);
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
        String main = SubagentSupport.mainModel(ctx);
        String sub = SubagentSupport.subModel(ctx, main);
        if (sub == null) {
            return Outcome.skipped("only " + main + " is accepted (check 2), so there is no second model to tell the agent's"
                    + " model from the main one");
        }
        Path plugin = SubagentSupport.plugin(ctx, sub);
        Path work = ctx.scratch("scratch/empty");
        Duration limit = Duration.ofSeconds(ctx.tuning().modelRunSeconds());

        CopilotRun.Result viaSub = CopilotRun.run(ctx, cli, work,
                "Use the model-probe agent as a subagent. Reply with what it returned.",
                List.of("--model", main, "--plugin-dir", plugin.toString()), "check3-subagent", limit, Map.of());
        if (SubagentSupport.pluginDirRefused(viaSub)) {
            return Outcome.skipped(SubagentSupport.PLUGIN_DIR_REFUSED);
        }
        String a = subagentRoute(viaSub, sub);

        CopilotRun.Result viaAgent = CopilotRun.run(ctx, cli, work, "Reply as instructed.",
                List.of("--agent", Scratch.PLUGIN_NAME + ":model-probe", "--plugin-dir", plugin.toString()),
                "check3-agent", limit, Map.of());
        String b = agentRoute(viaAgent, sub);

        boolean ok = a.startsWith("ok") && b.startsWith("ok");
        String text = "(a) subagent route, main " + main + ": " + a + ". (b) --agent " + Scratch.PLUGIN_NAME + ":model-probe: " + b + ".";
        return ok ? Outcome.pass(text) : Outcome.fail(text + " Fallback of design check 3: the skill asks the developer to /model"
                + " before the stage and back after (D-045).");
    }

    private static String subagentRoute(CopilotRun.Result r, String sub) {
        if (!r.started()) {
            return "the CLI did not start";
        }
        EventLog log = r.events();
        if (!log.readable()) {
            return "not settled: the output holds no readable events (" + describe(r) + ")";
        }
        Optional<EventLog.Sub> s = log.subagent("model-probe");
        if (s.isEmpty()) {
            return "the main agent did not start the subagent (" + describe(r) + ")";
        }
        String ran = s.get().model();
        if (ran == null && log.models().contains(sub)) {
            ran = sub;
        }
        if (ran == null) {
            return "not settled: the subagent's model is not in the events";
        }
        return ran.equals(sub) ? "ok, the subagent ran on " + ran + " as its file says"
                : "the subagent ran on " + ran + ", not on " + sub + " as its file says";
    }

    private static String agentRoute(CopilotRun.Result r, String sub) {
        if (!r.started()) {
            return "the CLI did not start";
        }
        String lower = r.output().toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("no such agent")) {
            return "the CLI does not know the agent by that name (" + describe(r) + ")";
        }
        if (lower.contains("not available") && lower.contains(sub.toLowerCase(java.util.Locale.ROOT))) {
            return "the CLI says " + sub + " is not available and used the session model";
        }
        EventLog log = r.events();
        if (!log.readable() && !r.output().contains(sub)) {
            return "not settled: the output holds no readable events (" + describe(r) + ")";
        }
        return log.models().contains(sub) || (!log.readable() && r.output().contains(sub))
                ? "ok, the session ran on " + sub + " as the agent's file says"
                : "the session did not run on " + sub + (log.models().isEmpty() ? "" : " (it ran on " + String.join(", ", log.models()) + ")");
    }

    static String describe(CopilotRun.Result r) {
        return r.reason() == null ? "exit 0" : r.reason();
    }
}
