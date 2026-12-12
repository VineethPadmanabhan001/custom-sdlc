package aisdlc.cli;

import aisdlc.core.AisdlcException;
import aisdlc.core.Config;
import aisdlc.core.Json;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

/** {@code aisdlc config get <key>}. */
@Command(name = "config", description = "Read the merged configuration.", subcommands = ConfigCommand.Get.class)
public class ConfigCommand implements Runnable {

    @picocli.CommandLine.Spec
    picocli.CommandLine.Model.CommandSpec spec;

    @Override
    public void run() {
        throw new picocli.CommandLine.ParameterException(spec.commandLine(), "config needs a subcommand: get <key>");
    }

    @Command(name = "get", description = "Print one value: text for a scalar, JSON for a map or list.")
    public static class Get extends BaseCommand {

        @Parameters(index = "0", paramLabel = "<key>", description = "Dotted path, such as steps.leaseMinutes.")
        String key;

        @Override
        protected int run() {
            Config config = Config.load(repoRoot());
            for (String w : config.warnings()) {
                printlnErr("warning: " + w);
            }
            Object value = config.get(key);
            if (value == null) {
                throw AisdlcException.usage("no configuration value for '" + key + "'");
            }
            if (json) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("key", key);
                o.put("value", value);
                printJson(o);
            } else if (value instanceof Map || value instanceof List) {
                println(Json.pretty(value));
            } else {
                println(String.valueOf(value));
            }
            return 0;
        }
    }
}
