package aisdlc.contract.cli;

import aisdlc.contract.ContractPin;
import aisdlc.ingest.FeatureResolver;
import aisdlc.ingest.cli.CommandBase;
import java.nio.file.Path;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Spec;

/** {@code aisdlc contract pin <path> [--name <n>] [--feature <f>]}: stage 2. */
@Command(name = "contract", description = "Work with the service's contract.", subcommands = ContractCommand.Pin.class)
public class ContractCommand implements Runnable {

    @Spec
    picocli.CommandLine.Model.CommandSpec spec;

    @Override
    public void run() {
        throw new ParameterException(spec.commandLine(), "contract needs a subcommand: pin <path>");
    }

    @Command(name = "pin", description = "Pin a contract file (YAML or JSON) into docs/aisdlc/contract/ (stage 2).")
    public static class Pin extends CommandBase {

        @Parameters(index = "0", paramLabel = "<path>", description = "The OpenAPI 3.0/3.1 or Swagger 2.0 file (a local file in this version).")
        Path source;

        @Option(names = "--name", paramLabel = "<name>", description = "Name of the pinned file (default: the file's base name).")
        String name;

        @Option(names = "--feature", paramLabel = "<feature>", description = "The feature (default: the only feature in .aisdlc/local).")
        String feature;

        @Override
        protected int run() {
            Path root = repoRoot();
            String f = FeatureResolver.resolve(root, feature);
            ContractPin.Result r = new ContractPin(root).pin(source.toAbsolutePath().normalize(), name, f);
            if (json) {
                printJson(r.toMap());
                return 0;
            }
            println("Pinned " + r.name() + " (OpenAPI " + r.version() + ", " + r.operations() + " operations) as " + r.file());
            println("  sha256: " + r.sha256());
            println("  source: " + r.sourcePath());
            if (!r.stateRecorded()) {
                println("  note: no state for feature " + f + " yet, so the pin was not recorded (aisdlc start " + f + ")");
            }
            return 0;
        }
    }
}
