package aisdlc.engine.cli;

import aisdlc.core.AisdlcException;
import aisdlc.core.Feature;
import aisdlc.engine.AffectedWork;
import aisdlc.engine.Engine;
import aisdlc.ingest.FeatureResolver;
import aisdlc.questions.Question;
import aisdlc.questions.QuestionService;
import aisdlc.questions.cli.AnswerCommand;
import aisdlc.questions.cli.ImportCommand;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import picocli.CommandLine;
import picocli.CommandLine.Command;

/**
 * {@code questions answer} and {@code questions import}, wrapped (section 7; DD-11). They do what the plain commands do;
 * after an answer that differs from the assumption ({@code --vs-assumption different}, or an import that says so) they
 * print the plan tasks that rely on the question's clarification items and the PRs of their branches
 * ({@link AffectedWork}). The tasks are not changed here: the late-answer run does that ({@code step}).
 *
 * <p>Register these two in place of {@code AnswerCommand} and {@code ImportCommand}: {@link #install}.
 */
public final class QuestionsImpact {

    private QuestionsImpact() {
    }

    /** Replaces the {@code answer} and {@code import} subcommands of the {@code questions} command line with these. */
    public static void install(CommandLine questions) {
        questions.getCommandSpec().removeSubcommand("answer");
        questions.getCommandSpec().removeSubcommand("import");
        questions.addSubcommand(new CommandLine(new Answer()));
        questions.addSubcommand(new CommandLine(new Import()));
    }

    /** {@code questions answer}, then the impact of a different answer. */
    @Command(name = "answer", description = "Record the developer's answer, in the developer's own words. "
            + "For a late answer that differs from the assumption, list what was built on it.")
    public static class Answer extends AnswerCommand {
        @Override
        protected int run() {
            return QuestionsImpact.around(repoRoot(), feature, json, this::println, () -> super.run());
        }
    }

    /** {@code questions import}, then the impact of each imported answer that differs. */
    @Command(name = "import", description = "Record the answers in a returned questions file (human-only). "
            + "For an answer that differs from the assumption, list what was built on it.")
    public static class Import extends ImportCommand {
        @Override
        protected int run() {
            return QuestionsImpact.around(repoRoot(), feature, json, this::println, () -> super.run());
        }
    }

    private static int around(Path root, String feature, boolean json, java.util.function.Consumer<String> out,
                              java.util.function.IntSupplier run) {
        String f = FeatureResolver.resolve(root, feature);
        Map<String, String> before = answers(root, f);
        int code = run.getAsInt();
        if (code != 0 || json) {
            return code;
        }
        Engine engine = Engine.forRepo(root);
        AffectedWork work = new AffectedWork(engine);
        List<String> lines = new ArrayList<>();
        for (Question q : new QuestionService(root, Feature.require(f)).all()) {
            if (q.answer == null || !aisdlc.questions.Answer.DIFFERENT.equals(q.answer.vsAssumption)) {
                continue;
            }
            if ((q.answer.at + "|" + q.answer.text).equals(before.get(q.id))) {
                continue; // not recorded by this command
            }
            List<String> l = work.lines(work.forQuestion(f, q.id));
            lines.add(q.id + " differs from the assumption" + (l.isEmpty() ? "; no task relies on it." : "."));
            lines.addAll(l);
        }
        if (!lines.isEmpty()) {
            lines.forEach(out);
        }
        return code;
    }

    /** The answers' times by question, to tell which ones a command recorded. */
    private static Map<String, String> answers(Path root, String feature) {
        Map<String, String> m = new LinkedHashMap<>();
        Path file = new aisdlc.core.Paths(root).questionsJson(feature);
        if (!Files.isRegularFile(file)) {
            return m;
        }
        try {
            for (Question q : new QuestionService(root, feature).all()) {
                m.put(q.id, q.answer == null ? null : q.answer.at + "|" + q.answer.text);
            }
        } catch (AisdlcException e) {
            // the command reports a questions file that cannot be read
        }
        return m;
    }
}
