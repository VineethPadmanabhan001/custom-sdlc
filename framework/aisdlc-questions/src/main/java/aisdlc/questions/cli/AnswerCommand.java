package aisdlc.questions.cli;

import aisdlc.core.AisdlcException;
import aisdlc.questions.Question;
import java.util.LinkedHashMap;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/** {@code aisdlc questions answer <id> --text <t> | --accept-recommended}. The source is always "developer, in chat". */
@Command(name = "answer", description = "Record the developer's answer, in the developer's own words.")
public class AnswerCommand extends QuestionsBase {

    @Parameters(index = "0", paramLabel = "<id>", description = "Question ID, such as GQ-003.")
    String id;

    @Option(names = "--text", description = "The answer, as the developer gave it.")
    String text;

    @Option(names = "--accept-recommended", description = "Take the recommended answer as an assumption.")
    boolean acceptRecommended;

    @Option(names = "--vs-assumption", description = "For a late answer: as-assumed or different.")
    String vsAssumption;

    @Override
    protected int run() {
        if (acceptRecommended == (text != null)) {
            throw AisdlcException.usage("give exactly one of --text <answer> or --accept-recommended");
        }
        if (acceptRecommended && vsAssumption != null) {
            throw AisdlcException.usage("--vs-assumption goes with --text");
        }
        Question q = acceptRecommended ? service().acceptRecommended(id) : service().answer(id, text, vsAssumption);
        if (json) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("id", q.id);
            o.put("status", q.status);
            o.put("answer", q.answer);
            printJson(o);
        } else if (acceptRecommended) {
            println("Recorded the recommended answer for " + q.id + " as an assumption");
        } else {
            println("Recorded the answer for " + q.id);
        }
        return 0;
    }
}
