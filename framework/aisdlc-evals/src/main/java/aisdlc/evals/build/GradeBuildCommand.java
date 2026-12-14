package aisdlc.evals.build;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import aisdlc.core.ProcessRunner;
import aisdlc.core.TextFiles;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/**
 * {@code grade-build}: grades a finished build-e2e workspace against the key and writes report.md and report.json.
 * Exit code 0 when every check passes, 1 when a check fails, 2 for wrong arguments.
 */
@Command(name = "grade-build", mixinStandardHelpOptions = true,
        description = "Grade a build-e2e workspace (branches, ticks, trailers, reports, PRs, the final precheck, the effective"
                + " contract, the patches) against the key and write report.md and report.json.")
public final class GradeBuildCommand implements Callable<Integer> {

    @Option(names = "--workspace", required = true, description = "The eval workspace (a git repo with docs/aisdlc/<feature>/).")
    Path workspace;

    @Option(names = "--origin", required = true, description = "The bare repo the branches were pushed to.")
    Path origin;

    @Option(names = "--key", required = true, description = "The key (expect.yaml). Keep it outside the workspace.")
    Path key;

    @Option(names = "--out", required = true, description = "The folder for report.md and report.json (created if missing).")
    Path out;

    @Option(names = "--feature", description = "The feature, when it is not the key's.")
    String feature;

    @Option(names = "--max-phases", defaultValue = "0",
            description = "Grade only the first n phases (a smoke run). 0 grades every phase of the plan.")
    int maxPhases;

    @Option(names = "--final-precheck", description = "The saved result (PC-nnnn.json) of the final forced precheck."
            + " Default: the newest forced one under .aisdlc/local/prechecks/<feature>.")
    Path finalPrecheck;

    @Option(names = "--runs", description = "The run log (runs.json) the run script wrote: one entry for each model run, with its usage file.")
    Path runs;

    @Option(names = "--usage", description = "A usage file (or JSONL output) of one model run, for the cost. May be repeated.")
    List<Path> usage = new ArrayList<>();

    @Option(names = "--front-end", defaultValue = "cli", description = "The front end that made the commits: cli or ui. Only ui"
            + " commits may carry AI-Model-Reported (m13).")
    String frontEnd;

    @Option(names = "--model", description = "A tier model the model trailer may name, instead of the key's trailers.models."
            + " May be repeated.")
    List<String> models = new ArrayList<>();

    @Spec
    CommandSpec spec;

    @Override
    public Integer call() {
        BuildKey k = BuildKey.load(key);
        if (!BuildGrader.FRONT_CLI.equals(frontEnd) && !BuildGrader.FRONT_UI.equals(frontEnd)) {
            throw AisdlcException.usage("--front-end is cli or ui, not '" + frontEnd + "'");
        }
        if (!models.isEmpty()) {
            k = k.withModels(models);
        }
        if (feature != null && !feature.equals(k.feature)) {
            throw AisdlcException.usage("--feature " + feature + " differs from the key's feature " + k.feature);
        }
        if (maxPhases < 0) {
            throw AisdlcException.usage("--max-phases cannot be negative");
        }
        if (!Files.isDirectory(workspace)) {
            throw AisdlcException.usage("the workspace is not a folder: " + workspace);
        }
        Path ws = workspace.toAbsolutePath().normalize();
        Path outDir = out.toAbsolutePath().normalize();
        Path keyFull = key.toAbsolutePath().normalize();
        if (keyFull.startsWith(ws) || outDir.startsWith(ws)) {
            throw AisdlcException.usage("the key and the output folder must be outside the workspace");
        }
        String now = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString();
        BuildGrader.Options options = new BuildGrader.Options(ws, origin.toAbsolutePath().normalize(), maxPhases,
                finalPrecheck, runs, usage, ProcessRunner.system(), now, frontEnd);
        BuildResult result = BuildGrader.grade(k, options);
        try {
            Files.createDirectories(outDir);
        } catch (java.io.IOException e) {
            throw AisdlcException.internal("cannot create " + outDir + ": " + e.getMessage(), e);
        }
        Json.write(outDir.resolve("report.json"), BuildReportWriter.toMap(result));
        TextFiles.write(outDir.resolve("report.md"), BuildReportWriter.toMarkdown(result));

        PrintWriter w = spec.commandLine().getOut();
        w.print("Build eval " + (result.passed() ? "GREEN" : "RED") + ": " + result.passedCount() + " of "
                + result.checks().size() + " checks passed, " + result.failedCount() + " failed ("
                + result.phases() + " of " + result.planPhases() + " phase(s) graded)\n");
        for (BuildResult.Check c : result.checks()) {
            w.print("  " + c.status().toUpperCase() + "  " + c.id() + ": " + c.detail() + "\n");
        }
        w.print("Report: " + outDir.resolve("report.md") + "\n");
        w.flush();
        return result.passed() ? 0 : AisdlcException.CHECK_FAILED;
    }
}
