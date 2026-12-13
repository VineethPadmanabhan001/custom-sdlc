package aisdlc.questions.cli;

import aisdlc.core.AisdlcException;
import aisdlc.questions.Answer;
import aisdlc.questions.Question;
import java.util.LinkedHashMap;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/**
 * {@code aisdlc questions set-status <id> <status> [--note <n>] [--differs | --as-assumed]}. Never changes the answer's
 * text. For a late answer, {@code --differs} or {@code --as-assumed} records how it compares with the assumption the
 * build used; it is written only when the answer has no such mark yet.
 */
@Command(name = "set-status", description = "Set a question's status: answered, follow-up, assumption or deferred. "
        + "For a late answer, say whether it differs from the assumption.")
public class SetStatusCommand extends QuestionsBase {

    @Parameters(index = "0", paramLabel = "<id>", description = "Question ID, such as GQ-003.")
    String id;

    @Parameters(index = "1", paramLabel = "<status>", description = "answered, follow-up, assumption or deferred.")
    String status;

    @Option(names = "--note", description = "Why, in a few words.")
    String note;

    @Option(names = "--differs", description = "The recorded answer differs from the assumption the build used. "
            + "Recorded only when the answer has no such mark yet.")
    boolean differs;

    @Option(names = "--as-assumed", description = "The recorded answer is what the build assumed. "
            + "Recorded only when the answer has no such mark yet.")
    boolean asAssumed;

    @Override
    protected int run() {
        if (differs && asAssumed) {
            throw AisdlcException.usage("give --differs or --as-assumed, not both");
        }
        String vs = differs ? Answer.DIFFERENT : asAssumed ? Answer.AS_ASSUMED : null;
        Question q = service().setStatus(id, status, note, vs);
        String kept = vs != null && q.answer != null && !vs.equals(q.answer.vsAssumption) ? q.answer.vsAssumption : null;
        if (json) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("id", q.id);
            o.put("status", q.status);
            o.put("statusNote", q.statusNote);
            if (vs != null) {
                o.put("vsAssumption", q.answer.vsAssumption);
                o.put("vsAssumptionKept", kept != null);
            }
            printJson(o);
        } else {
            println(q.id + " is now " + q.status);
            if (vs != null) {
                println(kept == null ? q.id + ": the answer " + (Answer.DIFFERENT.equals(vs) ? "differs from" : "is as")
                        + " the assumption" : q.id + ": the answer was already marked " + kept + "; that mark stays");
            }
        }
        return 0;
    }
}
