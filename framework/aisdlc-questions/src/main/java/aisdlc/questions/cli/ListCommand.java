package aisdlc.questions.cli;

import aisdlc.questions.Question;
import aisdlc.questions.QuestionRules;
import aisdlc.questions.QuestionService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/** {@code aisdlc questions list [--open] [--json]}. */
@Command(name = "list", description = "List the questions in asking order.")
public class ListCommand extends QuestionsBase {

    @Option(names = "--open", description = "Only questions that still wait for an answer.")
    boolean open;

    @Override
    protected int run() {
        QuestionService service = service();
        List<Question> questions = service.all().stream().filter(q -> !open || QuestionRules.isOpen(q)).toList();
        if (json) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("feature", service.feature());
            o.put("questions", questions);
            printJson(o);
            return 0;
        }
        if (questions.isEmpty()) {
            println(open ? "No open questions." : "No questions.");
            return 0;
        }
        for (Question q : questions) {
            String state = q.answer != null && Question.OPEN.equals(q.status) ? "answered*" : q.status;
            println(String.format("%s  r%d  %-10s  %-12s  %-8s  %-6s  %s", q.id, q.round, state, q.answerer,
                    q.blocking ? "blocking" : "-", q.stakes, q.question.strip().replaceAll("\\s+", " ")));
        }
        if (questions.stream().anyMatch(q -> q.answer != null && Question.OPEN.equals(q.status))) {
            println("* answer recorded; the griller sets the status in its next round");
        }
        return 0;
    }
}
