package aisdlc.plan.cli;

import aisdlc.core.Git;
import aisdlc.core.Json;
import aisdlc.plan.PlanCheck;
import aisdlc.questions.cli.FeatureResolver;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/**
 * {@code aisdlc check plan [--feature f] [--json]}, the stage 6 exit check. Register it as a subcommand of {@code check}.
 * Exit 0 when it passes, 1 when it fails (failures on stdout, as text or JSON).
 */
@Command(name = "plan", description = "Check plan.md (stage 6 exit check).")
public class CheckPlanCommand implements Callable<Integer> {

    @Option(names = "--feature", description = "Feature name (default: the only feature started here).")
    protected String feature;

    @Option(names = "--json", description = "Print one JSON object instead of text.")
    protected boolean json;

    @Option(names = "--repo", hidden = true, description = "Repo root (default: the nearest folder with .git above the current folder).")
    protected Path repo;

    @Spec
    protected CommandSpec spec;

    @Override
    public Integer call() {
        Path root = repoRoot();
        String name = FeatureResolver.resolve(root, feature);
        PlanCheck.Result r = PlanCheck.check(root, name);
        PrintWriter out = spec.commandLine().getOut();
        if (json) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("check", "plan");
            o.put("feature", name);
            o.put("ok", r.ok());
            List<Map<String, Object>> failures = new ArrayList<>();
            for (PlanCheck.Failure f : r.failures()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("code", f.code());
                m.put("item", f.item());
                m.put("message", f.message());
                failures.add(m);
            }
            o.put("failures", failures);
            print(out, Json.pretty(o));
        } else if (r.ok()) {
            print(out, "check plan: passed");
        } else {
            print(out, "check plan: " + r.failures().size() + " failure(s)");
            for (PlanCheck.Failure f : r.failures()) {
                print(out, "  - [" + f.code() + "] " + f.message());
            }
            print(out, "To go on anyway, a human runs: aisdlc state advance --override \"<reason>\"");
        }
        return r.ok() ? 0 : 1;
    }

    private Path repoRoot() {
        if (repo != null) {
            return repo.toAbsolutePath().normalize();
        }
        Path cwd = Path.of("").toAbsolutePath();
        Path found = Git.findRepoRoot(cwd);
        return found != null ? found : cwd;
    }

    private static void print(PrintWriter out, String line) {
        out.print(line + "\n");
        out.flush();
    }
}
