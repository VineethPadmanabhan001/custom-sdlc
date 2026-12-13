package aisdlc.engine.cli;

import aisdlc.engine.AgentFolders;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

/**
 * {@code aisdlc mkdir <folder>...} (WP41): creates folders for an agent during a build, because the agents' file tools do
 * not create folders. The checks and the work are {@link AgentFolders}'s; this class only reads the arguments and prints.
 */
@Command(name = "mkdir", mixinStandardHelpOptions = true, description = "For agents during a build: create each folder, "
        + "with its parents, relative to the repo root (the file tools do not create folders). Only while a build or fix "
        + "step is open; in a task attempt each folder must lie inside the task's Files. Refused: absolute paths, '..', "
        + "paths that leave the repo, anything under .git/, docs/aisdlc/ or .aisdlc/, and paths that exist as files. "
        + "Without --feature, the feature is the one whose build or fix step is open.")
public class MkdirCommand extends EngineCommand {

    @Parameters(index = "0", arity = "1..*", paramLabel = "<folder>", description = "A folder relative to the repo root, "
            + "such as src/main/java/com/example/orders/oms.")
    List<String> folders = new ArrayList<>();

    @Override
    protected int run() {
        AgentFolders.Result r = new AgentFolders(engine()).make(feature, folders);
        if (wantsJson()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("feature", r.feature());
            m.put("work", r.work());
            List<Map<String, Object>> list = new ArrayList<>();
            for (AgentFolders.Made made : r.folders()) {
                Map<String, Object> x = new LinkedHashMap<>();
                x.put("folder", made.folder());
                x.put("created", made.created());
                list.add(x);
            }
            m.put("folders", list);
            sayJson(m);
            return 0;
        }
        for (AgentFolders.Made made : r.folders()) {
            say((made.created() ? "Created " : "Exists already: ") + made.folder());
        }
        return 0;
    }
}
