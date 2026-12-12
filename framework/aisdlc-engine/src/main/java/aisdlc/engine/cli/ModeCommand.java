package aisdlc.engine.cli;

import aisdlc.engine.Lifecycle;
import java.util.LinkedHashMap;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Spec;

/** {@code aisdlc mode full}: human-only. */
@Command(mixinStandardHelpOptions = true, name = "mode", description = "Human-only. Change the mode of a feature.", subcommands = ModeCommand.Full.class)
public class ModeCommand implements Runnable {

    @Spec
    CommandSpec spec;

    @Override
    public void run() {
        throw new ParameterException(spec.commandLine(), "mode needs a subcommand: full");
    }

    /** {@code mode full}. */
    @Command(name = "full", description = "Turn a feature started in understand mode into mode full, without starting again.")
    public static class Full extends EngineCommand {
        @Override
        protected int run() {
            String f = resolveFeature();
            String msg = new Lifecycle(engine()).modeFull(f);
            if (json) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("feature", f);
                o.put("mode", "full");
                o.put("message", msg);
                printJson(o);
            } else {
                println(msg);
            }
            return 0;
        }
    }
}
