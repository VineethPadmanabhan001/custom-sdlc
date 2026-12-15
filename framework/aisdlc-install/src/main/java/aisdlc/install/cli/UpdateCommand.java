package aisdlc.install.cli;

import aisdlc.core.AisdlcException;
import aisdlc.install.InstallEnvironment;
import aisdlc.install.UpdateService;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/** {@code aisdlc update [--version <v>] [--from <dir>]} (spec 15.4). */
@Command(name = "update", description = "Install a newer version: unpack it, migrate the state files, switch the command,"
        + " install the plugins again, move the team kit and each knowledge source to its latest release tag, build the"
        + " knowledge catalogue and name the open features a changed skill touches. Refused while Copilot runs.")
public class UpdateCommand implements Callable<Integer> {

    @Option(names = {"-h", "--help"}, usageHelp = true, description = "Show this help message and exit.")
    boolean help;

    @Option(names = "--version", paramLabel = "<v>", description = "Fetch this version from the internal Maven feed. "
            + "Only when your platform team publishes the release files there; else use --from.")
    String version;

    @Option(names = "--from", paramLabel = "<dir>", description = "A folder with the three artefacts of one version.")
    Path from;

    @Option(names = "--sandbox", hidden = true,
            description = "Write the user variables to <user home>/user-env.json instead of the registry.")
    boolean sandbox;

    @Option(names = "--copilot", hidden = true, paramLabel = "<path>", description = "The Copilot CLI program.")
    String copilot;

    @Spec
    CommandSpec spec;

    private final InstallEnvironment preset;

    public UpdateCommand() {
        this(null);
    }

    public UpdateCommand(InstallEnvironment preset) {
        this.preset = preset;
    }

    @Override
    public Integer call() {
        if (version == null && from == null) {
            throw AisdlcException.usage("give --version <v> (from the feed) or --from <dir>");
        }
        PrintWriter out = spec.commandLine().getOut();
        InstallEnvironment env = preset != null ? preset.withOut(out) : InstallEnvironment.real(out, sandbox, copilot);
        return new UpdateService(env).run(new UpdateService.Options(version, from));
    }
}
