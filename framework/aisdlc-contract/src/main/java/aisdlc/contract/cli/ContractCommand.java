package aisdlc.contract.cli;

import aisdlc.contract.ContractPin;
import aisdlc.contract.ContractSetup;
import aisdlc.contract.EffectiveContract;
import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.ingest.FeatureResolver;
import aisdlc.ingest.cli.CommandBase;
import java.nio.file.Path;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Spec;

/** {@code aisdlc contract pin <path> [--name <n>] [--feature <f>]}: stage 2. */
@Command(name = "contract", description = "Work with the service's contract.", subcommands = {
        ContractCommand.Pin.class, ContractCommand.Effective.class, ContractCommand.Setup.class})
public class ContractCommand implements Runnable {

    @Spec
    picocli.CommandLine.Model.CommandSpec spec;

    @Override
    public void run() {
        throw new ParameterException(spec.commandLine(), "contract needs a subcommand: pin <path>, effective or setup");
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
            if (r.deviations() != null) {
                println("  deviations: " + r.deviations().kept().size() + " kept, " + r.deviations().incorporated().size()
                        + " incorporated, " + r.deviations().conflicts().size() + " in conflict");
                r.deviations().incorporated().forEach(k -> println("    incorporated: " + k));
                r.deviations().conflicts().forEach((k, why) -> println("    conflict: " + k + " (a patch-conflict finding was added): " + why));
            }
            if (r.effectiveFile() != null) {
                println("  effective: " + r.effectiveFile());
            }
            if (!r.stateRecorded()) {
                println("  note: no state for feature " + f + " yet, so the pin was not recorded (aisdlc start " + f + ")");
            }
            return 0;
        }
    }

    /** {@code aisdlc contract effective}: writes the effective contract (DD-22). */
    @Command(name = "effective", description = "Write the effective contract: the pinned file plus the active deviation patches.")
    public static class Effective extends CommandBase {

        @Option(names = "--feature", paramLabel = "<feature>", description = "The feature whose state records the hash (default: the only feature).")
        String feature;

        @Override
        protected int run() {
            Path root = repoRoot();
            EffectiveContract.Result r = new EffectiveContract(root, Clock.system()).write(featureOrNull(root, feature));
            if (json) {
                printJson(r.toMap());
                return 0;
            }
            if (!r.written()) {
                println("contract.tests is off: no effective contract is written.");
                return 0;
            }
            println("Wrote " + r.file());
            println("  sha256: " + r.sha256());
            println("  applied: " + (r.applied().isEmpty() ? "none (it equals the pinned contract)" : String.join(", ", r.applied())));
            return 0;
        }
    }

    /** {@code aisdlc contract setup [--module <dir>]}: generates the contract-test setup (section 10.5). */
    @Command(name = "setup", description = "Generate the contract-test setup into the service (pom.xml, test base class, "
            + "recorder, properties). Where it is already, write the mode of contract.tests into it.")
    public static class Setup extends CommandBase {

        @Option(names = "--module", paramLabel = "<dir>", description = "The service's module folder (default: the one with a @SpringBootApplication class).")
        Path module;

        @Override
        protected int run() {
            Path root = repoRoot();
            ContractSetup.Result r = new ContractSetup(root).generate(module);
            if (json) {
                printJson(r.toMap());
                return 0;
            }
            if (r.testPackage() == null) {
                println("contract.tests is off: the contract tests of module " + r.module() + " are in mode " + r.mode() + " now. "
                        + "Commit the file, so that the pipeline does the same.");
            } else {
                println("Contract-test setup for module " + r.module() + " (package " + r.testPackage() + ", mode " + r.mode() + ")");
                println("  pom.xml: " + (r.dependencyAdded() ? "validator dependency added" : "validator dependency already there")
                        + (r.propertyAdded() ? ", version property added" : ""));
            }
            r.files().forEach(f -> println("  " + f.action() + ": " + f.path()));
            println("  contract: " + r.contractFile() + " (relative to the module)");
            r.notes().forEach(n -> println("  note: " + n));
            return 0;
        }
    }

    private static String featureOrNull(Path root, String explicit) {
        try {
            return FeatureResolver.resolve(root, explicit);
        } catch (AisdlcException e) {
            if (explicit != null) {
                throw e;
            }
            return null;
        }
    }
}
