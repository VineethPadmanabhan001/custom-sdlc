package aisdlc.install.cli;

import aisdlc.install.InstallEnvironment;
import aisdlc.install.SetupService;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/**
 * {@code aisdlc setup --team <name> [--kit-url <url>] [--from <dir>] [--standards]} (spec 15.1). Exit 0 when setup and the
 * doctor run after it pass, 1 when the kit fails lint or doctor finds a failure, 3 when something refuses it.
 */
@Command(name = "setup", description = "One-time setup for a developer: the aisdlc command on the user Path, Copilot auto-update"
        + " off, the platform plugin and the team kit installed, the knowledge sources cloned and the catalogue built,"
        + " then doctor.")
public class SetupCommand implements Callable<Integer> {

    @Option(names = "--team", required = true, paramLabel = "<name>", description = "The team whose kit to install.")
    String team;

    @Option(names = "--kit-url", paramLabel = "<url>",
            description = "The team kit's git address (default: teams.<name>.repo in platform.yaml).")
    String kitUrl;

    @Option(names = "--from", paramLabel = "<dir>",
            description = "A folder with aisdlc-platform-<v>.zip, aisdlc-<v>.jar and aisdlc-ui-<v>.jar (default: the version the running jar belongs to).")
    Path from;

    @Option(names = "--standards", description = "Also write standards.instructions.md into the Copilot CLI's personal instructions.")
    boolean standards;

    @Option(names = "--sandbox", hidden = true,
            description = "Write the user variables to <user home>/user-env.json instead of the registry (tests and the eval).")
    boolean sandbox;

    @Option(names = "--copilot", hidden = true, paramLabel = "<path>", description = "The Copilot CLI program.")
    String copilot;

    @Spec
    CommandSpec spec;

    private final InstallEnvironment preset;

    public SetupCommand() {
        this(null);
    }

    /** For tests: the injected environment (fake runner, fake user environment, temp user home). */
    public SetupCommand(InstallEnvironment preset) {
        this.preset = preset;
    }

    @Override
    public Integer call() {
        PrintWriter out = spec.commandLine().getOut();
        InstallEnvironment env = preset != null ? preset.withOut(out) : InstallEnvironment.real(out, sandbox, copilot);
        return new SetupService(env).run(new SetupService.Options(team, kitUrl, from, standards));
    }
}
