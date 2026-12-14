package aisdlc.evals.sdk;

import aisdlc.copilot.CopilotEngine;
import aisdlc.copilot.EngineConnection;
import aisdlc.copilot.EngineFactory;
import aisdlc.copilot.EngineLocator;
import aisdlc.core.AisdlcException;
import aisdlc.core.ProcessRunner;
import aisdlc.engine.Engine;
import aisdlc.evals.AnswerKey;
import aisdlc.evals.GradeCommand;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/**
 * {@code sdk-run}: the SDK engine for evals (slice 1c, 12.1). It runs one stage of a feature in an eval workspace through the
 * stage runner and the installed Copilot CLI (the 1.0.34 SDK, {@code cli} route), with the eval permission broker and the
 * eval ask broker, then writes the outputs and grades. Exit code 0 when the run reached {@code done}, 1 when it did not,
 * 2 for wrong arguments. <b>This command calls a model.</b>
 */
@Command(name = "sdk-run", mixinStandardHelpOptions = true,
        description = "Run one stage of an eval workspace through the SDK engine (the UI's route, headless), then grade it."
                + " This starts the Copilot CLI and uses premium requests.")
public final class SdkRunCommand implements Callable<Integer> {

    @Option(names = "--workspace", required = true, description = "The eval workspace (a git repo with docs/aisdlc/<feature>/).")
    Path workspace;

    @Option(names = "--feature", required = true, description = "The feature name, for example sample-order-status.")
    String feature;

    @Option(names = "--plugin-dir", required = true, arity = "1",
            description = "The rendered plugin folder: the one the CLI eval passes with --plugin-dir. May be repeated.")
    List<Path> pluginDirs = new ArrayList<>();

    @Option(names = "--stage", defaultValue = "grill", description = "The stage to run: grill (stage 4) or clarify (stage 5).")
    String stage;

    @Option(names = "--batch", description = "Batch grilling: one round, no questions to the developer.")
    boolean batch;

    @Option(names = "--answers", description = "Scripted answers of the developer (evals/grill/answers-1.yaml)."
            + " A question that matches an entry gets its answer; any other gets its recommended answer.")
    Path answers;

    @Option(names = "--allow", arity = "1", description = "A pattern of the CLI eval's --allow-tool list. May be repeated."
            + " Default: shell(aisdlc:*) and write. Reads inside the workspace are always allowed.")
    List<String> allow = new ArrayList<>();

    @Option(names = "--out", required = true, description = "The output folder (created); it must be outside the workspace.")
    Path out;

    @Option(names = "--key", description = "The answer key. With it the existing grader runs at the end and writes report.md and"
            + " report.json to --out. It is also what --answers uses to find a question's issue.")
    Path key;

    @Option(names = "--technical-key", description = "The technical track's key (slice 2). With --key, the grader scores the"
            + " technical questions apart against it.")
    Path technicalKey;

    @Option(names = "--technical-min-recall", paramLabel = "<0..1>", description = "The technical pass mark's recall (as grade)."
            + " Absent by default.")
    Double technicalMinRecall;

    @Option(names = "--technical-max-false-alarms", paramLabel = "<n>", description = "The technical pass mark's most false"
            + " alarms (as grade). Absent by default.")
    Integer technicalMaxFalseAlarms;

    @Option(names = "--max-sessions", defaultValue = "0", description = "Open no more than n sessions (0: no limit).")
    int maxSessions;

    @Option(names = "--max-cost", defaultValue = "0", description = "Stop when the cost the engine reports passes x (0: no limit).")
    double maxCost;

    @Option(names = "--cli-path", description = "The Copilot CLI (copilot.exe). Default: found on PATH.")
    Path cliPath;

    @Option(names = "--timeout-minutes", defaultValue = "45", description = "Stop a turn, and the run, after this many minutes.")
    int timeoutMinutes;

    @Spec
    CommandSpec spec;

    @Override
    public Integer call() {
        int stageNumber = SdkRun.stageOf(stage);
        if (!Files.isDirectory(workspace)) {
            throw AisdlcException.usage("the workspace is not a folder: " + workspace);
        }
        if (!Files.isDirectory(workspace.resolve(".git"))) {
            throw AisdlcException.usage("the workspace is not a git repo: " + workspace);
        }
        if (timeoutMinutes < 1 || maxSessions < 0 || maxCost < 0) {
            throw AisdlcException.usage("--timeout-minutes must be at least 1; --max-sessions and --max-cost cannot be negative");
        }
        for (Path p : pluginDirs) {
            if (!Files.isDirectory(p)) {
                throw AisdlcException.usage("the plugin folder does not exist: " + p);
            }
        }
        if (technicalKey != null && key == null) {
            throw AisdlcException.usage("--technical-key needs --key: the grader scores both tracks");
        }
        GradeCommand.Technical technical = GradeCommand.Technical.of(technicalKey, technicalMinRecall, technicalMaxFalseAlarms);
        if (technicalKey != null) {
            aisdlc.evals.TechnicalKey.load(technicalKey); // a wrong key stops the run before any model call
        }
        AllowList list = AllowList.parse(allow.isEmpty() ? AllowList.DEFAULT : allow);
        AnswerKey answerKey = key == null ? null : AnswerKey.load(key);
        ScriptedAnswers scripts = answers == null ? ScriptedAnswers.none() : ScriptedAnswers.load(answers, answerKey);
        Path ws = workspace.toAbsolutePath().normalize();
        Engine engine = Engine.forRepo(ws);

        EngineLocator.Located found = EngineLocator.system().locate(
                new EngineLocator.Settings("legacy", "cli", cliPath == null ? null : cliPath.toString(), null), null,
                EngineLocator.testedCliVersions(engine.locations().platformFile("compatibility.yaml")));
        PrintWriter w = spec.commandLine().getOut();
        for (String warning : found.warnings()) {
            w.print("warning: " + warning + "\n");
        }
        CopilotEngine copilot = EngineFactory.create("legacy", found.connection());
        try {
            SdkRun.Options options = new SdkRun.Options(feature, stageNumber, batch, out, pluginDirs,
                    Duration.ofMinutes(timeoutMinutes), new RunLimits(maxSessions, maxCost), list, scripts, key, technical);
            SdkRun.Result r = SdkRun.run(engine, () -> copilot, options, ProcessRunner.system(), w);
            return r.success() ? 0 : AisdlcException.CHECK_FAILED;
        } finally {
            copilot.close();
        }
    }
}
