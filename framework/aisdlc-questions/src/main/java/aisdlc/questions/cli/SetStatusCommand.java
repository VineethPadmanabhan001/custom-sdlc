package aisdlc.questions.cli;

import aisdlc.questions.Question;
import java.util.LinkedHashMap;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code aisdlc questions set-status <id> <status> [--note <n>]}. Never changes the answer. */
@Command(name = "set-status", description = "Set a question's status: answered, follow-up, assumption or deferred.")
public class SetStatusCommand extends QuestionsBase {

    @Parameters(index = "0", paramLabel = "<id>", description = "Question ID, such as GQ-003.")
    String id;

    @Parameters(index = "1", paramLabel = "<status>", description = "answered, follow-up, assumption or deferred.")
    String status;

    @Option(names = "--note", description = "Why, in a few words.")
    String note;

    @Override
    protected int run() {
        Question q = service().setStatus(id, status, note);
        if (json) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("id", q.id);
            o.put("status", q.status);
            o.put("statusNote", q.statusNote);
            printJson(o);
        } else {
            println(q.id + " is now " + q.status);
        }
        return 0;
    }
}
