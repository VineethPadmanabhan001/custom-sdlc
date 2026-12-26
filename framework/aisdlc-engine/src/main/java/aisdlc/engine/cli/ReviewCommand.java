package aisdlc.engine.cli;

import aisdlc.core.AisdlcException;
import aisdlc.engine.ReviewRecorder;
import java.util.LinkedHashMap;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Spec;

/**
 * {@code aisdlc review record}: the reviewer's way to write its findings (spec section 8.6). The phase and the round come
 * from the open reviewer step. A finding without proof is refused (R-26).
 */
@Command(mixinStandardHelpOptions = true, name = "review", description = "Record the reviewer's findings (reviewer only).",
        subcommands = ReviewCommand.Record.class)
public class ReviewCommand implements Runnable {

    @Spec
    CommandSpec spec;

    @Override
    public void run() {
        throw new ParameterException(spec.commandLine(), "review needs a subcommand: record");
    }

    /** {@code review record}: a new finding, or the status of an earlier one. */
    @Command(name = "record", description = {"Record a finding with its proof, or set the status of an earlier finding.",
        "  review record --severity blocking|non-blocking --title <t> --detail <d> [--task <id>] [--rule <id>:<Mn>]",
        "                (--test-run <T-id> | --ref <file>:<line> --against <FR-xx|TR-xx|C-xxx|D-xxx|A-xxx|Pn-Tm>",
        "                 | --ref <file>:<line> --rule <id>:<Mn>)",
        "  review record --finding <RF-id> --status open|resolved --note <n> [--test-run <T-id>]",
        "  review record --from <file.json>   (the same fields, from a file in the feature folder)"})
    public static class Record extends EngineCommand {

        @Option(names = "--severity", paramLabel = "<blocking|non-blocking>", description = "How serious the finding is.")
        String severity;

        @Option(names = "--title", paramLabel = "<t>", description = "A short, plain title.")
        String title;

        @Option(names = "--detail", paramLabel = "<d>", description = "What is wrong, what was asked, what the code does.")
        String detail;

        @Option(names = "--task", paramLabel = "<id>", description = "The task the finding belongs to, such as P1-T2.")
        String task;

        @Option(names = "--test-run", paramLabel = "<T-id>", description = "Proof: a red `aisdlc test` run on the current tree. "
                + "With --finding: the run that backs the new status.")
        String testRun;

        @Option(names = "--ref", paramLabel = "<file>:<line>", description = "Proof: a file and a line, with --against.")
        String ref;

        @Option(names = "--against", paramLabel = "<ID>", description = "Proof: the FR-, TR-, C-, D- or A- item, or task, the reference is about.")
        String against;

        @Option(names = "--rule", paramLabel = "<id>:<Mn>", description = "The microskill rule the finding breaks, such as "
                + "security.endpoint-auth:M2 (slice 2, DD-28). With --ref and no --against, the reference is against the "
                + "rule. An unknown skill or rule gives a warning.")
        String rule;

        @Option(names = "--finding", paramLabel = "<RF-id>", description = "Set the status of this earlier finding.")
        String finding;

        @Option(names = "--status", paramLabel = "<open|resolved>", description = "The new status of --finding.")
        String status;

        @Option(names = "--note", paramLabel = "<n>", description = "Why: what the code does now.")
        String note;

        @Option(names = "--from", paramLabel = "<file>", description = "The same fields as one JSON object, in a file inside "
                + "the feature folder (severity, title, detail, task, testRun, ref, against; or finding, status, note, "
                + "testRun). The jar deletes the file once recorded.")
        java.nio.file.Path from;

        @Override
        protected int run() {
            String f = resolveFeature();
            ReviewRecorder recorder = new ReviewRecorder(engine());
            ReviewRecorder.Recorded r;
            if (from != null) {
                if (severity != null || title != null || detail != null || task != null || testRun != null || ref != null
                        || against != null || finding != null || status != null || note != null || rule != null) {
                    throw AisdlcException.usage("use either --from or the other flags, not both");
                }
                r = recorder.recordFrom(f, from);
            } else if (finding != null) {
                if (severity != null || title != null || detail != null || task != null || ref != null || against != null
                        || rule != null) {
                    throw AisdlcException.usage("--finding sets the status of an earlier finding: use it with --status, --note and "
                            + "--test-run only");
                }
                if (status == null) {
                    throw AisdlcException.usage("--finding needs --status open|resolved");
                }
                r = recorder.update(f, finding, status, note, testRun);
            } else {
                if (status != null || note != null) {
                    throw AisdlcException.usage("--status and --note go with --finding");
                }
                if (severity == null) {
                    throw AisdlcException.usage("a new finding needs --severity, --title, --detail and a proof");
                }
                r = recorder.record(f, new ReviewRecorder.NewFinding(severity, title, detail, task, testRun, ref, against, rule));
            }
            if (wantsJson()) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("id", r.id());
                o.put("phase", r.phase());
                o.put("round", r.round());
                o.put("status", r.status());
                sayJson(o);
            } else {
                say(r.message());
            }
            return 0;
        }
    }
}
