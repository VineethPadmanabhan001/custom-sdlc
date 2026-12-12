package aisdlc.report.cli;

import aisdlc.core.AisdlcException;
import aisdlc.core.Git;
import aisdlc.core.Json;
import aisdlc.questions.cli.FeatureResolver;
import aisdlc.report.AuditSummary;
import aisdlc.report.Measures;
import aisdlc.report.ReportEnv;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.Spec;

/**
 * {@code aisdlc report [--measures] [--json] [--export <file>]} (N-3, D-041). Without {@code --measures} it prints a short
 * audit summary of every branch and writes nothing. With it, it prints the pilot measures; {@code --json} prints them as
 * JSON; {@code --export <file>} writes the JSON to the named file (and implies {@code --measures}). It reads only local
 * files and git; nothing is fetched. Register it in {@code Main.commands()}.
 */
@Command(name = "report", description = "Print an audit summary of the feature's branches, or its measures (--measures).")
public class ReportCommand implements Callable<Integer> {

    @Option(names = "--feature", description = "Feature name (default: the only feature started here).")
    protected String feature;

    @Option(names = "--measures", description = "Print the pilot measures (lead time, PR outcomes, counts).")
    protected boolean measures;

    @Option(names = "--json", description = "Print JSON instead of text.")
    protected boolean json;

    @Option(names = "--export", paramLabel = "<file>", description = "Write the measures as JSON to this file, to keep them.")
    protected Path export;

    @Option(names = "--repo", hidden = true, description = "Repo root (default: the nearest folder with .git above the current folder).")
    protected Path repo;

    @Spec
    protected CommandSpec spec;

    /** The environment; a test overrides it to inject a clock and a runner. */
    protected ReportEnv env(Path root) {
        return ReportEnv.system(root);
    }

    @Override
    public Integer call() {
        Path root = repoRoot();
        String name = FeatureResolver.resolve(root, feature);
        ReportEnv env = env(root);
        PrintWriter out = spec.commandLine().getOut();
        if (measures || export != null) {
            Measures m = new Measures(env);
            Map<String, Object> data = m.compute(name);
            if (export != null) {
                Path written = m.export(name, export);
                if (!json) {
                    print(out, "Measures written to " + written);
                }
            }
            if (json) {
                print(out, Json.pretty(data));
            } else {
                out.print(Measures.text(data));
                out.flush();
            }
            return 0;
        }
        AuditSummary summary = new AuditSummary(env);
        AuditSummary.Summary s = summary.summarize(name);
        if (json) {
            print(out, Json.pretty(s.toMap()));
        } else {
            out.print(summary.toText(s));
            out.flush();
        }
        return 0;
    }

    private Path repoRoot() {
        if (repo != null) {
            return repo.toAbsolutePath().normalize();
        }
        Path cwd = Path.of("").toAbsolutePath();
        Path found = Git.findRepoRoot(cwd);
        if (found == null) {
            throw AisdlcException.usage("this folder is not inside a git repository");
        }
        return found;
    }

    private static void print(PrintWriter out, String line) {
        out.println(line);
        out.flush();
    }
}
