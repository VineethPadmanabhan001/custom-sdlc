package aisdlc.evals.parity;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.evals.sdk.AllowList;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/**
 * {@code parity}: compares the graded runs of the CLI route and the SDK route (slice 1c, 12.3) and writes {@code parity.md} and
 * {@code parity.json}. Exit code 0 when parity passes, 1 when it does not, 2 for wrong arguments. Starts no model.
 */
@Command(name = "parity", mixinStandardHelpOptions = true,
        description = "Compare the graded batch-grilling runs of the CLI route and the SDK route: quality (D-063's pass mark on"
                + " each route and a margin between them) and shape (same agent, model, brief, no refused call). Writes parity.md"
                + " and parity.json.")
public final class ParityCommand implements Callable<Integer> {

    @Option(names = "--cli", required = true, description = "The CLI route's runs: a folder of run folders, or one run folder"
            + " (each holds report.json and run/).")
    Path cli;

    @Option(names = "--sdk", required = true, description = "The SDK route's runs, the same way (each also holds usage.json and"
            + " permissions.jsonl).")
    Path sdk;

    @Option(names = "--out", description = "Where parity.md and parity.json are written (created). Default: the folder above --cli.")
    Path out;

    @Option(names = "--allow", arity = "1", description = "The eval's --allow-tool patterns, to judge guard refusals."
            + " Default: shell(aisdlc:*) and write.")
    List<String> allow = new ArrayList<>();

    @Option(names = "--model", defaultValue = "claude-sonnet-5.5", description = "The tier model both routes must report (D-058).")
    String model;

    @Option(names = "--agent", defaultValue = "aisdlc:griller", description = "The agent both routes must run.")
    String agent;

    @Option(names = "--min-recall", defaultValue = "0.80", description = "Mean recall each route must reach (D-063).")
    double minRecall;

    @Option(names = "--max-neither", defaultValue = "1", description = "Most questions per run matching neither an issue nor a"
            + " deviation (D-063).")
    int maxNeither;

    @Option(names = "--margin", defaultValue = "0.10", description = "Most the routes' mean recall may differ (O-83).")
    double margin;

    @Option(names = "--runs", description = "How many graded runs each route must have (M6). A route with fewer fails, and a run"
            + " folder with no report.json counts as a run that could not be graded. Default: no particular number.")
    Integer runs;

    @Spec
    CommandSpec spec;

    @Override
    public Integer call() {
        if (minRecall < 0 || minRecall > 1 || margin < 0 || margin > 1 || maxNeither < 0) {
            throw AisdlcException.usage("--min-recall and --margin are between 0 and 1; --max-neither is not negative");
        }
        if (runs != null && runs < 1) {
            throw AisdlcException.usage("--runs is at least 1");
        }
        Path outDir = out != null ? out : defaultOut(cli);
        AllowList list = AllowList.parse(allow.isEmpty() ? AllowList.DEFAULT : allow);
        Parity.Result result = Parity.compare(cli, sdk, new Parity.Thresholds(minRecall, maxNeither, margin, model, agent), list,
                runs == null ? 0 : runs);
        try {
            Files.createDirectories(outDir);
        } catch (java.io.IOException e) {
            throw AisdlcException.internal("cannot create " + outDir + ": " + e.getMessage(), e);
        }
        Json.write(outDir.resolve("parity.json"), Parity.toMap(result));
        TextFiles.write(outDir.resolve("parity.md"), Parity.toMarkdown(result));

        PrintWriter w = spec.commandLine().getOut();
        w.print("Parity " + (result.passed() ? "PASS" : "FAIL") + "\n");
        for (Parity.Check c : result.checks()) {
            w.print("  " + c.status().toUpperCase(java.util.Locale.ROOT) + "  " + c.id() + ": " + c.detail() + "\n");
        }
        w.print("Report: " + outDir.resolve("parity.md") + "\n");
        w.flush();
        return result.passed() ? 0 : AisdlcException.CHECK_FAILED;
    }

    private static Path defaultOut(Path cli) {
        Path abs = cli.toAbsolutePath().normalize();
        return abs.getParent() == null ? abs : abs.getParent();
    }
}
