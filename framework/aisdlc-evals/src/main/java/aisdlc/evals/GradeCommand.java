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

/**
 * {@code grade}: scores a feature's questions.json and findings.json against the answer key. The functional questions are
 * scored against {@code --key} as before slice 2. The technical questions (track {@code technical}) are scored apart:
 * against {@code --technical-key} when given, else only listed. The technical track's pass mark is absent until it is set
 * from the first baseline run ({@code --technical-min-recall}, {@code --technical-max-false-alarms}).
 */
@Command(name = "grade", mixinStandardHelpOptions = true,
        description = "Score the batch-grilling questions of a feature against the answer key and write report.md and report.json."
                + " Technical questions are scored apart, against --technical-key.")
public final class GradeCommand implements Callable<Integer> {

    /**
     * How the technical track is graded.
     *
     * @param key   the technical key; null when none is given (technical questions are then listed, not graded)
     * @param marks the technical pass mark; {@link Grader.Marks#none()} until a baseline sets it
     */
    public record Technical(Path key, Grader.Marks marks) {

        public static final Technical NONE = new Technical(null, Grader.Marks.none());

        public Technical {
            marks = marks == null ? Grader.Marks.none() : marks;
            if (key == null && marks.isSet()) {
                throw AisdlcException.usage("a technical pass mark needs --technical-key");
            }
        }

        /** From the command line's values (each may be null). */
        public static Technical of(Path key, Double minRecall, Integer maxFalseAlarms) {
            return new Technical(key, Grader.Marks.of(minRecall, maxFalseAlarms));
        }
    }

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

    @Option(names = "--technical-key", description = "The technical track's key (answer-key-technical.yaml). Without it, the"
            + " technical questions are listed and not graded.")
    Path technicalKey;

    @Option(names = "--technical-min-recall", paramLabel = "<0..1>", description = "The technical pass mark's recall, for"
            + " example 0.8. Absent by default: the mark is set after the technical track's first baseline run.")
    Double technicalMinRecall;

    @Option(names = "--technical-max-false-alarms", paramLabel = "<n>", description = "The technical pass mark's most false"
            + " alarms (questions the inputs already answer). Absent by default, as --technical-min-recall.")
    Integer technicalMaxFalseAlarms;

    @Spec
    CommandSpec spec;

    @Override
    public Integer call() {
        run(workspace, feature, key, Technical.of(technicalKey, technicalMinRecall, technicalMaxFalseAlarms), out, cliOutput,
                spec.commandLine().getOut());
        return 0;
    }

    /**
     * Grades a feature's {@code questions.json} and {@code findings.json} and writes {@code report.md} and {@code report.json}
     * to {@code out}; prints the summary to {@code w}. Used by {@code grade} and by {@code sdk-run}. With no technical
     * question in the file and no technical key, the reports and the summary are those of slice 1.
     */
    public static Grader.Result run(Path workspace, String feature, Path key, Path out, List<Path> cliOutput, PrintWriter w) {
        return run(workspace, feature, key, Technical.NONE, out, cliOutput, w);
    }

    /** As {@link #run(Path, String, Path, Path, List, PrintWriter)}, grading the technical track as {@code technical} says. */
    public static Grader.Result run(Path workspace, String feature, Path key, Technical technical, Path out,
                                    List<Path> cliOutput, PrintWriter w) {
        Feature.require(feature);
        Technical tech = technical == null ? Technical.NONE : technical;
        AnswerKey answerKey = AnswerKey.load(key);
        TechnicalKey techKey = tech.key() == null ? null : TechnicalKey.load(tech.key());
        if (techKey != null && !answerKey.sample().isEmpty() && !techKey.sample().isEmpty()
                && !answerKey.sample().equals(techKey.sample())) {
            throw AisdlcException.usage("the technical key is for " + techKey.sample() + ", the functional key for "
                    + answerKey.sample() + ": give the two keys of one sample");
        }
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
        List<aisdlc.questions.Question> techQuestions = questions == null ? List.of() : Grader.technical(questions.questions);
        if (!techQuestions.isEmpty()) {
            notes.add(techQuestions.size() + " technical question(s) are scored apart, in the technical track");
        }
        Grader.Result result = Grader.grade(answerKey, questions, findings, cost, feature, now,
                key.getFileName().toString(), notes);
        Grader.Technical techResult = null;
        if (techKey != null || !techQuestions.isEmpty()) {
            techResult = Grader.gradeTechnical(techKey, techKey == null ? null : tech.key().getFileName().toString(),
                    techQuestions, answerKey, tech.marks(), List.of());
        }

        try {
            Files.createDirectories(out);
        } catch (java.io.IOException e) {
            throw AisdlcException.internal("cannot create " + out + ": " + e.getMessage(), e);
        }
        Json.write(out.resolve("report.json"), ReportWriter.toMap(result, techResult));
        TextFiles.write(out.resolve("report.md"), ReportWriter.toMarkdown(result, techResult));

        w.print("Recall " + result.raisedCount() + " of " + result.issues().size() + " ("
                + Math.round(result.recall() * 1000.0) / 10.0 + "%); questions " + result.questions().size()
                + ", matching no issue " + result.withoutIssue().size() + " (about deviations "
                + result.aboutDeviations().stream().filter(q -> q.issueIds().isEmpty()).count() + ", neither "
                + result.unmatched().size() + "); deviations covered "
                + result.deviationsCovered() + " of " + result.deviations().size() + "\n");
        if (techResult != null) {
            w.print("Technical track: " + ReportWriter.technicalLine(techResult) + "\n");
        }
        w.print("Report: " + out.resolve("report.md") + "\n");
        w.flush();
        return result;
    }
}
