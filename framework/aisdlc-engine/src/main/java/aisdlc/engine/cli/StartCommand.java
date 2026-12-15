package aisdlc.engine.cli;

import aisdlc.engine.StartService;
import aisdlc.engine.Stages;
import java.nio.file.Path;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/**
 * {@code aisdlc start <feature> [--mode full|understand|quick] [--description-file <f> --api-change yes|no]
 * [--linked-to <home repo path>#<home feature>]}: stage 0.
 */
@Command(name = "start", description = "Start a feature: its folder, plan branch, local state and the repo's guards (stage 0).")
public class StartCommand extends EngineCommand {

    @Parameters(index = "0", paramLabel = "<feature>", description = "Lower case letters, digits and hyphens, 2 to 40 characters, starting with a letter.")
    String name;

    @Option(names = "--mode", paramLabel = "<mode>", defaultValue = "full", description = "full (stages 0 to 11, default), "
            + "understand (stages 0 to 5), or quick (a small change: one short plan, one branch, one PR).")
    String mode;

    @Option(names = "--description-file", paramLabel = "<file>", description = "Quick mode: the one-line description, in a "
            + "file inside docs/aisdlc/<feature>/ (the start skill writes quick-description.txt). The jar keeps it.")
    Path descriptionFile;

    @Option(names = "--api-change", paramLabel = "<yes|no>", description = "Quick mode: does the change touch the API? "
            + "With no, the contract stages and the grilling are skipped.")
    String apiChange;

    @Option(names = "--linked-to", paramLabel = "<home repo path>#<home feature>", description = "Slice 2: start a linked "
            + "feature for work of a home feature that belongs in this repo. The home repo is the path of its clone on "
            + "this machine. The jar reads the home feature's technical requirements for this repo, its notes and its "
            + "knowledge into the input source linked-<home feature>; the home is never written.")
    String linkedTo;

    @Option(names = "--make-folder", description = "Quick mode, before the start: only make the empty feature folder, so the "
            + "description file can be written into it. Nothing is started.")
    boolean makeFolder;

    @Override
    protected int run() {
        if (makeFolder) {
            if (!"quick".equalsIgnoreCase(mode) || descriptionFile != null || apiChange != null || linkedTo != null) {
                throw aisdlc.core.AisdlcException.usage("--make-folder goes with --mode quick only (no --description-file, "
                        + "--api-change or --linked-to; give those to the start that follows)");
            }
            String file = new StartService(engine()).prepareQuick(name);
            if (json) {
                java.util.Map<String, Object> o = new java.util.LinkedHashMap<>();
                o.put("feature", name);
                o.put("descriptionFile", file);
                printJson(o);
            } else {
                println("Made the folder for feature " + name + ". Write the description to " + file + ", then run:");
                println("  aisdlc start " + name + " --mode quick --description-file " + file + " --api-change <yes|no>");
            }
            return 0;
        }
        StartService.Result r = new StartService(engine()).start(name, mode, descriptionFile, apiChange, linkedTo);
        if (json) {
            printJson(r.toMap());
            return 0;
        }
        println("Started feature " + r.feature() + " in mode " + r.mode() + ".");
        println("  folder: " + r.featureDir());
        println("  branch: " + r.branch() + " (you are on it now)");
        println("  guards: installed in the " + r.guardForm() + " form (act only during a driver run)");
        if (r.linkedTo() != null) {
            println("  linked to: " + r.linkedTo());
        }
        if ("quick".equals(r.mode())) {
            StringBuilder sb = new StringBuilder();
            for (int s : r.skipped()) {
                sb.append(sb.length() == 0 ? "" : ", ").append(s).append(" (").append(Stages.name(s)).append(")");
            }
            println("  skipped: stages " + sb + ", recorded with the reason \"quick mode\"");
            println("  description: " + r.descriptionFile() + ", copied to " + r.featureDir() + "description.md");
        }
        r.notes().forEach(n -> println("  note: " + n));
        if ("quick".equals(r.mode())) {
            println("Next: /aisdlc:next (aisdlc state advance) moves on to the first stage that is not skipped.");
        } else {
            println("Next: aisdlc ingest <design.docx>, or the /aisdlc:ingest skill.");
        }
        return 0;
    }
}
