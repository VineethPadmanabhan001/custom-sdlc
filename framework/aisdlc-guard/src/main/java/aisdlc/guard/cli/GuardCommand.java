package aisdlc.guard.cli;

import aisdlc.core.Clock;
import aisdlc.guard.ActivityFeed;
import aisdlc.guard.GuardDecision;
import aisdlc.guard.GuardRules;
import aisdlc.guard.GuardState;
import aisdlc.guard.HookInput;
import aisdlc.guard.RepoContext;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/**
 * {@code aisdlc guard --event preToolUse}: the hook entry point of the java form (DD-25). It reads the CLI's hook JSON
 * from stdin and prints the CLI's hook output for deny and ask; for allow it prints nothing. The exit code is 0
 * always: a failing preToolUse hook denies every call in the CLI. On odd input or an internal error it writes a line
 * to {@code .aisdlc/local/guard-errors.log} and answers allow when no run is active and deny when one is.
 *
 * <p>The hook feed of {@code aisdlc watch} (D-060): after a decision, one line goes to
 * {@code .aisdlc/local/activity/tools.jsonl} (only when the repo has {@code guard.json}); with
 * {@code --event subagentStart|subagentStop} the command records one line in {@code agents.jsonl}, prints nothing and
 * never denies. A failure to write the feed never changes the decision or the exit code.
 */
@Command(name = "guard", description = "Hook entry point: reads a hook call from stdin, prints deny or ask output;"
        + " records subagent starts and stops for aisdlc watch.")
public class GuardCommand implements Callable<Integer> {

    @Option(names = "--event", defaultValue = "preToolUse",
            description = "Hook event: preToolUse (decided), subagentStart or subagentStop (recorded only).")
    String event;

    @Option(names = "--repo", hidden = true, description = "Repo root (default: found from the call's folder).")
    Path repo;

    @Spec
    CommandSpec spec;

    private final InputStream stdin;
    private final Clock clock;

    public GuardCommand() {
        this(System.in, Clock.system());
    }

    /** For tests: own stdin and clock. */
    public GuardCommand(InputStream stdin, Clock clock) {
        this.stdin = stdin;
        this.clock = clock;
    }

    @Override
    public Integer call() {
        Path root = null;
        String raw = "";
        try {
            raw = new String(stdin.readAllBytes(), StandardCharsets.UTF_8);
            if (ActivityFeed.isSubagentEvent(event)) {
                recordSubagent(raw);
                return 0;
            }
            if (event != null && !event.equalsIgnoreCase("preToolUse")) {
                return 0;
            }
            HookInput input = HookInput.parse(raw);
            root = findRoot(input);
            if (root == null) {
                return 0;
            }
            RepoContext ctx = RepoContext.of(root, clock);
            if (!input.parsed() && ctx.state().present()) {
                logError(root, input.parseProblem(), raw);
            }
            GuardDecision decision = GuardRules.decide(input, ctx);
            print(decision);
            if (input.parsed()) {
                ActivityFeed.logTool(root, input, decision, clock);
            }
        } catch (Throwable t) {
            failSafe(root, t, raw);
        }
        return 0;
    }

    /** Records a subagent start or stop for {@code aisdlc watch}; never prints, never throws. */
    private void recordSubagent(String raw) {
        try {
            Path root = findRoot(HookInput.parse(raw));
            if (root != null) {
                ActivityFeed.logAgent(root, event, raw, clock);
            }
        } catch (Throwable t) {
            // the feed is best effort; the hook still exits 0
        }
    }

    private Path findRoot(HookInput input) {
        if (repo != null) {
            return repo.toAbsolutePath().normalize();
        }
        if (!input.cwd().isEmpty()) {
            try {
                Path p = RepoContext.locate(Path.of(input.cwd()));
                if (p != null) {
                    return p;
                }
            } catch (RuntimeException e) {
                // an odd folder name: fall back to the process folder
            }
        }
        return RepoContext.locate(Path.of("").toAbsolutePath());
    }

    private void failSafe(Path knownRoot, Throwable t, String raw) {
        try {
            Path root = knownRoot != null ? knownRoot
                    : repo != null ? repo.toAbsolutePath().normalize()
                    : RepoContext.locate(Path.of("").toAbsolutePath());
            if (root == null) {
                return;
            }
            GuardState state = GuardState.read(root);
            if (!state.present()) {
                return;
            }
            logError(root, "internal error: " + t, raw);
            if (state.runActive(clock)) {
                print(GuardDecision.deny("aisdlc guard: the guard failed on this tool call and a run is active."
                        + " If this run is stuck, the developer can end it with `aisdlc step --abandon`."));
            }
        } catch (Throwable ignored) {
            // nothing more can be done; the exit code stays 0
        }
    }

    private void print(GuardDecision d) {
        String text = d.toHookOutput();
        if (text == null) {
            return;
        }
        PrintWriter out = spec != null ? spec.commandLine().getOut() : new PrintWriter(System.out, true);
        out.print(text + "\n");
        out.flush();
    }

    private void logError(Path root, String what, String raw) {
        try {
            Path log = root.resolve(".aisdlc").resolve("local").resolve("guard-errors.log");
            Files.createDirectories(log.getParent());
            String oneLine = raw.replaceAll("[\\r\\n\\t]+", " ");
            if (oneLine.length() > 300) {
                oneLine = oneLine.substring(0, 300) + "...";
            }
            String line = clock.iso() + " " + what + " | input: " + oneLine + "\n";
            Files.writeString(log, line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException | RuntimeException e) {
            // logging must never change the answer
        }
    }
}
