package aisdlc.engine.cli;

import aisdlc.engine.CommitService;
import java.util.LinkedHashMap;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * {@code aisdlc commit [--message <m>]} (DD-4, spec section 11.1): commits the working tree. It refuses code changes unless
 * the last precheck on the current tree was green; a commit of documents only needs none.
 */
@Command(mixinStandardHelpOptions = true, name = "commit", description = "Commit the working tree. Code is committed only after a "
        + "green precheck on the current tree; documents alone need none.")
public class CommitCommand extends EngineCommand {

    @Option(names = "--message", paramLabel = "<m>", description = "The commit message (default: from where the feature stands, "
            + "such as 'P1: review fixes, round 2').")
    String message;

    @Override
    protected int run() {
        String f = resolveFeature();
        CommitService.Committed c = new CommitService(engine()).commitByPerson(f, message);
        if (wantsJson()) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("commit", c.sha());
            o.put("code", c.code());
            o.put("files", c.files());
            sayJson(o);
        } else {
            say("Committed " + c.sha().substring(0, Math.min(10, c.sha().length())) + " (" + c.files().size() + " file(s)"
                    + (c.code() ? ", after a green precheck" : ", documents only") + ").");
        }
        return 0;
    }
}
