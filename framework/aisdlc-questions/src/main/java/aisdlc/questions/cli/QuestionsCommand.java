package aisdlc.questions.cli;

import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Spec;

/**
 * {@code aisdlc questions add|set-status|answer|list|export|import}. Register one instance in the main program.
 * Agents may run only {@code add} and {@code set-status}; the guard enforces that. {@code import} is human-only.
 */
@Command(name = "questions", description = "Questions of the grilling stage.",
        subcommands = {AddCommand.class, SetStatusCommand.class, AnswerCommand.class, ListCommand.class,
            ExportCommand.class, ImportCommand.class})
public class QuestionsCommand implements Runnable {

    @Spec
    CommandSpec spec;

    @Override
    public void run() {
        throw new ParameterException(spec.commandLine(),
                "questions needs a subcommand: add, set-status, answer, list, export or import");
    }
}
