package aisdlc.contract.cli;

import aisdlc.contract.ContractCheck;
import aisdlc.contract.Finding;
import aisdlc.ingest.FeatureResolver;
import aisdlc.ingest.cli.CommandBase;
import aisdlc.core.Paths;
import java.nio.file.Path;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * {@code aisdlc check contract [--feature <f>]}: stage 3. Register it as a subcommand of {@code check}. Findings are
 * differences to look at, not a failure: the exit code is 0 when the check ran.
 */
@Command(name = "contract", description = "Compare the design's final API mapping with the pinned contract (stage 3).")
public class CheckContractCommand extends CommandBase {

    @Option(names = "--feature", paramLabel = "<feature>", description = "The feature (default: the only feature in .aisdlc/local).")
    String feature;

    @Override
    protected int run() {
        Path root = repoRoot();
        String f = FeatureResolver.resolve(root, feature);
        ContractCheck.Result r = new ContractCheck(root).run(f);
        if (json) {
            printJson(r.toMap());
            return 0;
        }
        Paths paths = new Paths(root);
        println("Checked " + r.contractName() + " against the design of " + f + ": " + r.operation() + ", response " + r.response());
        println("  fields: " + r.fieldsInDesign() + " in the design, " + r.fieldsInContract() + " in the contract");
        println("  findings: " + r.open() + " open, " + r.resolved() + " resolved");
        for (Finding x : r.findings()) {
            if (Finding.OPEN.equals(x.status)) {
                println("  " + x.id + " [" + x.kind + "] " + x.message);
            }
        }
        for (String n : r.notes()) {
            println("  note: " + n);
        }
        println("  written: " + paths.rel(paths.findingsJson(f)) + ", " + paths.rel(paths.findingsMd(f)));
        return 0;
    }
}
