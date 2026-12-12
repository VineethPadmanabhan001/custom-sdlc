package aisdlc.evals;

import aisdlc.contract.FindingsFile;
import aisdlc.core.AisdlcException;
import aisdlc.core.Feature;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.TextFiles;
import aisdlc.questions.QuestionsFile;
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

/** {@code grade}: scores a feature's questions.json and findings.json against the answer key. */
@Command(name = "grade", mixinStandardHelpOptions = true,
        description = "Score the batch-grilling questions of a feature against the answer key and write report.md and report.json.")
public final class GradeCommand implements Callable<Integer> {

    @Option(names = "--workspace", required = true, description = "The eval workspace (a git repo with docs/aisdlc/<feature>/).")
    Path workspace;

    @Option(names = "--feature", required = true, description = "The feature name, for example sample-order-status.")
    String feature;

    @Option(names = "--key", required = true, description = "The answer key (answer-key.yaml).")
    Path key;

    @Option(names = "--out", required = true, description = "The folder for report.md and report.json (created if missing).")
    Path out;

    @Option(names = "--cli-output", description = "The CLI's JSON output (JSONL) or usage file, for the cost figures. May be repeated.")
    List<Path> cliOutput = new ArrayList<>();

    @Spec
    CommandSpec spec;

    @Override
    public Integer call() {
        Feature.require(feature);
        AnswerKey answerKey = AnswerKey.load(key);
        Paths paths = new Paths(workspace);
        List<String> notes = new ArrayList<>();

        QuestionsFile questions = null;
        Path qf = paths.questionsJson(feature);
        if (Files.isRegularFile(qf)) {
            questions = Json.read(qf, QuestionsFile.class);
        }
        FindingsFile findings = FindingsFile.read(paths.findingsJson(feature));

        CostReader.Cost cost = cliOutput.isEmpty() ? null : CostReader.read(cliOutput);
        String now = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString();
        Grader.Result result = Grader.grade(answerKey, questions, findings, cost, feature, now,
                key.getFileName().toString(), notes);

        try {
            Files.createDirectories(out);
        } catch (java.io.IOException e) {
            throw AisdlcException.internal("cannot create " + out + ": " + e.getMessage(), e);
        }
        Json.write(out.resolve("report.json"), ReportWriter.toMap(result));
        TextFiles.write(out.resolve("report.md"), ReportWriter.toMarkdown(result));

        PrintWriter w = spec.commandLine().getOut();
        w.print("Recall " + result.raisedCount() + " of " + result.issues().size() + " ("
                + Math.round(result.recall() * 1000.0) / 10.0 + "%); questions " + result.questions().size()
                + ", matching no issue " + result.withoutIssue().size() + " (about deviations "
                + result.aboutDeviations().stream().filter(q -> q.issueIds().isEmpty()).count() + ", neither "
                + result.unmatched().size() + "); deviations covered "
                + result.deviationsCovered() + " of " + result.deviations().size() + "\n");
        w.print("Report: " + out.resolve("report.md") + "\n");
        w.flush();
        return 0;
    }
}
