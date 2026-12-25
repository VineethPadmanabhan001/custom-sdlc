package aisdlc.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

/**
 * The wiring of {@link Main} (WP21; spec section 7, A-11 to A-25): every command is registered, {@code pr open} sits under
 * {@code pr}, {@code check plan} under {@code check}, {@code questions answer|import} are wrapped by
 * {@code QuestionsImpact}, the probe's handler is on the class path, and every command and subcommand prints its
 * {@code --help}.
 */
class CommandsTest {

    /**
     * Every top-level command of the jar after slice 1b (and WP41's {@code mkdir}, slice 2's {@code input}, {@code note},
     * {@code knowledge}, {@code needs}, {@code deps}).
     */
    static final List<String> COMMANDS = List.of("config", "ingest", "input", "note", "knowledge", "needs", "contract", "questions", "guard", "check", "start", "step",
            "status", "state", "mode", "close", "cleanup", "plugin", "watch", "plan", "task", "review", "commit", "precheck", "test",
            "mkdir", "pr", "restack", "fix", "conflict", "sync", "clone", "report", "retro", "docs", "deps", "lint-kit", "lint-writing", "setup", "doctor", "update");

    private record Result(int code, String out, String err) {
    }

    private static Result run(List<String> args) {
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        int code = Main.run(args.toArray(new String[0]), new PrintWriter(out), new PrintWriter(err));
        return new Result(code, plain(out.toString()), plain(err.toString()));
    }

    /** The text without the colour codes picocli adds when it thinks it writes to a terminal. */
    private static String plain(String s) {
        return s.replaceAll("\u001B\\[[0-9;]*m", "");
    }

    private static CommandLine root() {
        return Main.commandLine(new PrintWriter(new StringWriter()), new PrintWriter(new StringWriter()));
    }

    @Test
    void everyCommandIsRegistered() {
        Map<String, CommandLine> subs = root().getSubcommands();
        assertThat(subs.keySet()).containsExactlyInAnyOrderElementsOf(COMMANDS);
        assertThat(subs.get("pr").getSubcommands().keySet()).containsExactlyInAnyOrder("record", "merged", "status",
                "retarget", "open");
        assertThat(subs.get("check").getSubcommands().keySet()).containsExactlyInAnyOrder("contract", "clarifications", "plan",
                "state");
        assertThat((Object) subs.get("check").getSubcommands().get("plan").getCommand())
                .isInstanceOf(aisdlc.plan.cli.CheckPlanCommand.class);
        assertThat((Object) subs.get("pr").getSubcommands().get("open").getCommand()).isInstanceOf(aisdlc.engine.cli.PrOpenCommand.class);
        assertThat((Object) subs.get("questions").getSubcommands().get("answer").getCommand())
                .isInstanceOf(aisdlc.engine.cli.QuestionsImpact.Answer.class);
        assertThat((Object) subs.get("questions").getSubcommands().get("import").getCommand())
                .isInstanceOf(aisdlc.engine.cli.QuestionsImpact.Import.class);
        assertThat(subs.get("task").getSubcommands().keySet()).containsExactlyInAnyOrder("done", "reset");
        assertThat(subs.get("review").getSubcommands().keySet()).contains("record");
        assertThat(subs.get("plan").getSubcommands().keySet()).contains("revise");
        assertThat(subs.get("docs").getSubcommands().keySet()).contains("api", "web");
        assertThat(subs.get("deps").getSubcommands().keySet()).containsExactlyInAnyOrder("map", "show", "find"); // slice 2, DD-29
        assertThat(subs.get("needs").getSubcommands().keySet()).containsExactly("done"); // slice 2, DD-30
    }

    @Test
    void theProbesHandlerIsFoundThroughTheServiceLoader() {
        // doctor --probe finds aisdlc-probe's checks this way (A-17); the jar keeps the services file (shade transformer)
        assertThat(ServiceLoader.load(aisdlc.install.ProbeHandler.class).findFirst()).isPresent();
    }

    @Test
    void everyCommandAndSubcommandPrintsItsHelp() {
        List<List<String>> paths = new ArrayList<>();
        walk(root(), new ArrayList<>(), paths);
        assertThat(paths).hasSizeGreaterThan(COMMANDS.size());
        for (List<String> path : paths) {
            List<String> args = new ArrayList<>(path);
            args.add("--help");
            Result r = run(args);
            assertThat(r.code()).as(String.join(" ", args) + ": " + r.err()).isZero();
            assertThat(r.out()).as(String.join(" ", args)).startsWith("Usage: aisdlc " + String.join(" ", path));
            assertThat(r.err()).as(String.join(" ", args)).isEmpty();
        }
        Result top = run(List.of("--help"));
        assertThat(top.code()).isZero();
        for (String c : COMMANDS) {
            assertThat(top.out()).as("aisdlc --help lists " + c).containsPattern("(?m)^  " + java.util.regex.Pattern.quote(c)
                    + "\\b");
        }
    }

    private static void walk(CommandLine cl, List<String> prefix, List<List<String>> out) {
        for (Map.Entry<String, CommandLine> e : cl.getSubcommands().entrySet()) {
            List<String> path = new ArrayList<>(prefix);
            path.add(e.getKey());
            out.add(path);
            walk(e.getValue(), path, out);
        }
    }
}
