package aisdlc.engine.cli;

import aisdlc.core.Feature;
import aisdlc.engine.Lifecycle;
import java.util.LinkedHashMap;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

/** {@code aisdlc close <feature>}: ends a dropped feature without a report (N-12). */
@Command(name = "close", description = "End a dropped feature without a report. The repo's guards are removed when no open feature is left.")
public class CloseCommand extends EngineCommand {

    @Parameters(index = "0", paramLabel = "<feature>", description = "The feature to close.")
    String name;

    @Override
    protected int run() {
        String f = Feature.require(name);
        String msg = new Lifecycle(engine()).close(f);
        if (json) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("feature", f);
            o.put("closed", true);
            o.put("message", msg);
            printJson(o);
        } else {
            println(msg);
        }
        return 0;
    }
}
