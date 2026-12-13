package aisdlc.probe.checks;

import aisdlc.core.ProcessRunner;
import aisdlc.install.CopilotCli;
import aisdlc.probe.ProbeContext;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One {@code copilot --no-auto-update -p <prompt> --output-format json} run: one premium request. Only the model-call
 * probes use it, and only the runner's {@code --allow-model-calls} gate lets them run. The output goes to a log file in
 * the run folder (raw: it stays on the machine) and the events are read from it.
 */
final class CopilotRun {

    private static final Pattern CLAUDE_ID = Pattern.compile("claude-[a-z0-9][a-z0-9.\\-]*[a-z0-9]");
    /** A prompt goes to the CLI as one argument, perhaps through cmd.exe: none of these characters may be in it. */
    static final String SHELL_CHARACTERS = "&|<>^%\"'`()";

    /** What the run gave. {@code reason} is a short cause for a run that did not end well, else null. */
    record Result(boolean started, boolean ok, int exitCode, boolean timedOut, String output, EventLog events,
                  long durationMs, String reason) {

        boolean modelUnavailable() {
            return output.toLowerCase(java.util.Locale.ROOT).contains("not available");
        }

        /** The Claude model IDs the output names, for the evidence when a model is refused. */
        List<String> claudeIds() {
            List<String> ids = new ArrayList<>();
            Matcher m = CLAUDE_ID.matcher(output);
            while (m.find()) {
                if (!ids.contains(m.group())) {
                    ids.add(m.group());
                }
            }
            return ids;
        }
    }

    private CopilotRun() {
    }

    /**
     * @param workDir   the folder the CLI starts in (a scratch repo or an empty folder)
     * @param prompt    plain words only (see {@link #SHELL_CHARACTERS})
     * @param extraArgs flags after the prompt: {@code --model}, {@code --agent}, {@code --plugin-dir}, {@code --allow-tool}
     */
    static Result run(ProbeContext ctx, CopilotCli cli, Path workDir, String prompt, List<String> extraArgs, String logName,
                      Duration timeout, Map<String, String> env) {
        for (char c : SHELL_CHARACTERS.toCharArray()) {
            if (prompt.indexOf(c) >= 0) {
                throw new IllegalArgumentException("a probe prompt may not hold '" + c + "'");
            }
        }
        List<String> args = new ArrayList<>(List.of("-p", prompt, "--output-format", "json"));
        args.addAll(extraArgs);
        ProcessRunner.Request req = new ProcessRunner.Request(cli.command(args.toArray(String[]::new)), workDir, env, timeout,
                ctx.runDir().resolve("logs").resolve(logName + ".log"), null, true, 20000, null);
        ProcessRunner.Result r = ctx.runner().run(req);
        if (r.notStarted()) {
            return new Result(false, false, -1, false, "", EventLog.parse(""), 0, "the Copilot CLI could not be started");
        }
        String reason = r.timedOut() ? "no end within " + timeout.toSeconds() + " seconds" : r.ok() ? null : "exit " + r.exitCode();
        return new Result(true, r.ok(), r.exitCode(), r.timedOut(), r.out(), EventLog.parse(r.out()), r.durationMs(), reason);
    }
}
