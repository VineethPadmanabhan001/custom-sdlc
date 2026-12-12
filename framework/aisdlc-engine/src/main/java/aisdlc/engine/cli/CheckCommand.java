package aisdlc.engine.cli;

import aisdlc.core.Feature;
import aisdlc.core.StateStore;
import aisdlc.questions.cli.CheckClarificationsCommand;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Spec;

/** {@code aisdlc check contract|clarifications|state}. */
@Command(mixinStandardHelpOptions = true, name = "check", description = "Run a check: contract (stage 3), clarifications (stage 5) or state.",
        subcommands = {CheckContractCommand.class, CheckClarificationsCommand.class, CheckCommand.State.class})
public class CheckCommand implements Runnable {

    @Spec
    CommandSpec spec;

    @Override
    public void run() {
        throw new ParameterException(spec.commandLine(), "check needs a subcommand: contract, clarifications or state");
    }

    /** {@code check state}: was a state file changed outside the jar (DD-5). */
    @Command(name = "state", description = "Report a state file changed outside the jar, or one that cannot be read.")
    public static class State extends EngineCommand {

        @Override
        protected int run() {
            StateStore store = engine().store();
            List<String> features = feature != null ? List.of(Feature.require(feature)) : store.list();
            List<Map<String, Object>> results = new ArrayList<>();
            boolean ok = true;
            for (String f : features) {
                StateStore.Check c = store.check(f);
                ok &= c.ok();
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("feature", f);
                m.put("ok", c.ok());
                m.put("problems", c.problems());
                results.add(m);
                if (!json) {
                    println(c.ok() ? "check state " + f + ": passed" : "check state " + f + ": " + c.problems().size() + " problem(s)");
                    c.problems().forEach(p -> println("  - " + p));
                }
            }
            if (json) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("check", "state");
                o.put("ok", ok);
                o.put("features", results);
                printJson(o);
            } else if (features.isEmpty()) {
                println("check state: no feature is started here");
            }
            return ok ? 0 : 1;
        }
    }
}
