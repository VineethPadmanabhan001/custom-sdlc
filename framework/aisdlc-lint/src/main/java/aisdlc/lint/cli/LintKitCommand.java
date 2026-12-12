package aisdlc.lint.cli;

import aisdlc.core.AisdlcException;
import aisdlc.core.Config;
import aisdlc.core.Json;
import aisdlc.core.Locations;
import aisdlc.lint.KitLinter;
import aisdlc.lint.LintFinding;
import aisdlc.lint.LintOptions;
import aisdlc.lint.LintResult;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/**
 * {@code aisdlc lint-kit [<dir>] [--team] [--json] [--update-budget]} (spec section 15.6). Exit 0 when nothing fails
 * (warnings do not fail), 1 when a rule fails, 2 when the folder cannot be found.
 *
 * <p>With no {@code <dir>}: the team kit ({@code AISDLC_TEAM_DIR}, linted as a team kit), else the platform plugin
 * ({@code <platform home>/plugin}).
 */
@Command(name = "lint-kit", description = "Lint a plugin or team kit folder: names, front matter, agents limited to aisdlc briefs,"
        + " skills never model-invoked, links, size budgets, and for a team kit no hooks and no platform names.")
public class LintKitCommand implements Callable<Integer> {

    @Parameters(index = "0", arity = "0..1", paramLabel = "<dir>",
            description = "The plugin or kit folder (default: the team kit, else the platform plugin).")
    Path dir;

    @Option(names = "--team", description = "Lint as a team kit (no hooks, no platform names, team.yaml parses).")
    boolean team;

    @Option(names = "--json", description = "Print one JSON object instead of text.")
    boolean json;

    @Option(names = "--update-budget",
            description = "Lower lint-budget.json entries to the current file sizes first. Never raises an entry.")
    boolean updateBudget;

    @Spec
    CommandSpec spec;

    private final Locations locations;

    public LintKitCommand() {
        this(null);
    }

    /** For tests: where the platform home and the team kit are (null: from the environment). */
    public LintKitCommand(Locations locations) {
        this.locations = locations;
    }

    @Override
    public Integer call() {
        Locations loc = locations != null ? locations : Locations.fromEnvironment();
        Path target = dir;
        boolean asTeam = team;
        if (target == null) {
            if (loc.teamDir() != null) {
                target = loc.teamDir();
                asTeam = true;
            } else if (loc.platformHome() != null) {
                target = loc.platformHome().resolve("plugin");
            } else {
                throw AisdlcException.usage("No folder given, no team kit and no platform home found. Give a folder: aisdlc lint-kit <dir>");
            }
        }
        if (!Files.isDirectory(target)) {
            throw AisdlcException.usage("folder not found: " + target);
        }
        Path platformPlugin = loc.platformHome() == null ? null : loc.platformHome().resolve("plugin");
        Config config = Config.load(Path.of("").toAbsolutePath(), loc);
        LintOptions options = new LintOptions(asTeam,
                config.getInt("lint.maxLines.skill", LintOptions.DEFAULT_MAX_SKILL_LINES),
                config.getInt("lint.maxLines.agent", LintOptions.DEFAULT_MAX_AGENT_LINES),
                platformPlugin);

        KitLinter linter = new KitLinter();
        List<String> budgetChanges = new ArrayList<>();
        if (updateBudget) {
            budgetChanges = linter.updateBudget(target, options).changes();
        }
        LintResult result = linter.lint(target, options);
        if (json) {
            print(Json.pretty(toJson(result, budgetChanges)));
        } else {
            budgetChanges.forEach(c -> print("budget: " + c));
            for (LintFinding f : result.findings()) {
                print((f.severity() == LintFinding.Severity.FAIL ? "FAIL " : "WARN ") + f.code() + "  " + f.file() + ": " + f.message());
            }
            print("lint-kit " + result.dir() + (result.team() ? " (team kit)" : "") + ": "
                    + (result.ok() ? "OK" : "FAILED") + " - " + result.failures().size() + " failure(s), "
                    + result.warnings().size() + " warning(s)");
        }
        return result.ok() ? 0 : 1;
    }

    private static Map<String, Object> toJson(LintResult r, List<String> budgetChanges) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("dir", r.dir().toString().replace('\\', '/'));
        o.put("team", r.team());
        o.put("ok", r.ok());
        o.put("failures", r.failures().stream().map(LintKitCommand::finding).toList());
        o.put("warnings", r.warnings().stream().map(LintKitCommand::finding).toList());
        o.put("budgetChanges", budgetChanges);
        return o;
    }

    private static Map<String, Object> finding(LintFinding f) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("code", f.code());
        o.put("file", f.file());
        o.put("message", f.message());
        return o;
    }

    private void print(String line) {
        PrintWriter out = spec.commandLine().getOut();
        out.print(line + "\n");
        out.flush();
    }
}
