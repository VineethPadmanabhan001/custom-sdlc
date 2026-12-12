package aisdlc.install;

import aisdlc.core.ProcessRunner;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Copilot CLI as the install code uses it. Every call goes through {@link ProcessRunner} and names
 * {@code --no-auto-update} (D-056), so a test passes a fake and no test starts the real CLI. The environment the CLI
 * sees (for example {@code COPILOT_HOME}) is the one the jar runs in.
 */
public final class CopilotCli {

    private static final Duration TIMEOUT = Duration.ofSeconds(120);
    private static final Pattern VERSION = Pattern.compile("(\\d+\\.\\d+\\.\\d+(?:[-+][0-9A-Za-z.-]+)?)");

    /** What a CLI call gave. {@code warning} is the CLI's deprecation line for local installs (Q-042), or null. */
    public record Outcome(boolean ok, int exitCode, String output, String warning) {

        /** A short reason for a failed call: the last output line or the start error. */
        public String reason() {
            if (ok) {
                return "";
            }
            String text = output == null ? "" : output.strip();
            if (text.isEmpty()) {
                return "exit " + exitCode;
            }
            String[] lines = text.split("\n");
            return lines[lines.length - 1].strip();
        }
    }

    private final ProcessRunner runner;
    private final List<String> launch;

    /** @param launch the command that starts the CLI: the program, and {@code cmd.exe /c} before it for a script */
    public CopilotCli(ProcessRunner runner, List<String> launch) {
        this.runner = runner;
        this.launch = List.copyOf(launch);
    }

    public List<String> launchCommand() {
        return launch;
    }

    /** The CLI's command line with {@code --no-auto-update} and then the arguments. */
    public List<String> command(String... args) {
        List<String> cmd = new ArrayList<>(launch);
        cmd.add("--no-auto-update");
        cmd.addAll(List.of(args));
        return cmd;
    }

    /** {@code copilot --no-auto-update --version}: the version number, if the CLI answers. */
    public Optional<String> version() {
        Outcome o = run(command("--version"));
        if (!o.ok()) {
            return Optional.empty();
        }
        Matcher m = VERSION.matcher(o.output());
        return m.find() ? Optional.of(m.group(1)) : Optional.empty();
    }

    /** {@code copilot --no-auto-update plugin install <folder>}. */
    public Outcome pluginInstall(Path folder) {
        return run(command("plugin", "install", folder.toString()));
    }

    /** {@code copilot --no-auto-update plugin uninstall <name>}. */
    public Outcome pluginUninstall(String name) {
        return run(command("plugin", "uninstall", name));
    }

    /** {@code copilot --no-auto-update plugin list}. */
    public Outcome pluginList() {
        return run(command("plugin", "list"));
    }

    /** True when the {@code plugin list} output names the plugin as a whole word. */
    public static boolean lists(String pluginListOutput, String pluginName) {
        if (pluginListOutput == null) {
            return false;
        }
        return Pattern.compile("(?<![\\w-])" + Pattern.quote(pluginName) + "(?![\\w-])")
                .matcher(pluginListOutput).find();
    }

    /**
     * The CLI's deprecation notice for direct plugin installs (Q-042: "Direct plugin installs (repos, URLs, local
     * paths) are deprecated ..."), or null when the output has none.
     */
    public static String deprecationWarning(String output) {
        if (output == null) {
            return null;
        }
        for (String line : output.split("\n")) {
            String l = line.strip();
            if (!l.isEmpty() && l.toLowerCase(java.util.Locale.ROOT).contains("deprecated")
                    && l.toLowerCase(java.util.Locale.ROOT).contains("plugin")) {
                return l;
            }
        }
        return null;
    }

    private Outcome run(List<String> cmd) {
        ProcessRunner.Result r = runner.run(ProcessRunner.Request.of(cmd, null, TIMEOUT));
        String output = r.notStarted() ? r.startError() : r.timedOut() ? "timed out" : r.out();
        return new Outcome(r.ok(), r.exitCode(), output, deprecationWarning(r.out()));
    }
}
