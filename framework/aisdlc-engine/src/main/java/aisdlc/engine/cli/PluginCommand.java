package aisdlc.engine.cli;

import aisdlc.core.Config;
import aisdlc.core.ModelResolver;
import aisdlc.core.PluginRenderer;
import aisdlc.engine.Engine;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Spec;

/** {@code aisdlc plugin render --to <dir>}: the platform's plugin folder, with each agent's model written in. */
@Command(mixinStandardHelpOptions = true, name = "plugin", description = "Work with the platform plugin.", subcommands = PluginCommand.Render.class)
public class PluginCommand implements Runnable {

    @Spec
    CommandSpec spec;

    @Override
    public void run() {
        throw new ParameterException(spec.commandLine(), "plugin needs a subcommand: render --to <dir>");
    }

    /** {@code plugin render --to <dir>}. */
    @Command(name = "render", description = "Copy the platform's plugin folder to <dir>, writing each agent's model from the platform's tiers. "
            + "Refuses a target that is not empty.")
    public static class Render extends EngineCommand {

        @Option(names = "--to", required = true, paramLabel = "<dir>", description = "The folder to write (new or empty).")
        Path to;

        @Override
        protected int run() {
            Engine engine = engine();
            Path home = engine.requirePlatformHome();
            Path source = home.resolve("plugin");
            Config config = engine.config();
            List<PluginRenderer.Change> changes = new PluginRenderer(new ModelResolver(config)).render(source, to.toAbsolutePath().normalize());
            if (json) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("source", source.toString());
                o.put("target", to.toAbsolutePath().normalize().toString());
                List<Map<String, Object>> list = new ArrayList<>();
                for (PluginRenderer.Change c : changes) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("agent", c.agent());
                    m.put("from", c.from());
                    m.put("to", c.to());
                    list.add(m);
                }
                o.put("changes", list);
                printJson(o);
                return 0;
            }
            println("Rendered " + source + " to " + to.toAbsolutePath().normalize());
            if (changes.isEmpty()) {
                println("  no agent model changed");
            }
            for (PluginRenderer.Change c : changes) {
                println("  " + c.agent() + ": model " + c.from() + " -> " + c.to());
            }
            return 0;
        }
    }
}
