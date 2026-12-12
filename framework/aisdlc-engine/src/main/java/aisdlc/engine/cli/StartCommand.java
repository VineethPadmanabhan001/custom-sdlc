package aisdlc.engine.cli;

import aisdlc.engine.StartService;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code aisdlc start <feature> [--mode full|understand]}: stage 0. */
@Command(name = "start", description = "Start a feature: its folder, plan branch, local state and the repo's guards (stage 0).")
public class StartCommand extends EngineCommand {

    @Parameters(index = "0", paramLabel = "<feature>", description = "Lower case letters, digits and hyphens, 2 to 40 characters, starting with a letter.")
    String name;

    @Option(names = "--mode", paramLabel = "<mode>", defaultValue = "full", description = "full (stages 0 to 11, default) or understand (stages 0 to 5).")
    String mode;

    @Override
    protected int run() {
        StartService.Result r = new StartService(engine()).start(name, mode);
        if (json) {
            printJson(r.toMap());
            return 0;
        }
        println("Started feature " + r.feature() + " in mode " + r.mode() + ".");
        println("  folder: " + r.featureDir());
        println("  branch: " + r.branch() + " (you are on it now)");
        println("  guards: installed in the " + r.guardForm() + " form (act only during a driver run)");
        println("Next: aisdlc ingest <design.docx>, or the /aisdlc:ingest skill.");
        return 0;
    }
}
