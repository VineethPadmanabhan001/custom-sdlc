package aisdlc.questions.cli;

import aisdlc.questions.ClarificationsCheck;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import picocli.CommandLine.Command;

/**
 * {@code aisdlc check clarifications}, the stage 5 exit check. Register it as a subcommand of {@code check}.
 * Exit 0 when it passes, 1 when it fails (failures and warnings on stdout, as text or JSON; a warning alone passes).
 */
@Command(name = "clarifications", description = "Check clarifications.md (stage 5 exit check).")
public class CheckClarificationsCommand extends QuestionsBase {

    /**
     * The check's result. The engine's command overrides it to add the skills the jar matched (slice 2, DD-28:
     * {@code knowledge-unlisted}), which need the feature's state.
     */
    protected ClarificationsCheck.Result result(Path root, String name) {
        return ClarificationsCheck.check(root, name);
    }

    @Override
    protected int run() {
        Path root = repoRoot();
        String name = FeatureResolver.resolve(root, feature);
        ClarificationsCheck.Result r = result(root, name);
        List<ClarificationsCheck.Failure> failures = r.blocking();
        List<ClarificationsCheck.Failure> warnings = r.warnings();
        if (json) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("check", "clarifications");
            o.put("feature", name);
            o.put("ok", failures.isEmpty());
            o.put("failures", failures);
            o.put("warnings", warnings);
            printJson(o);
        } else {
            println("check clarifications: " + (failures.isEmpty() ? "passed" : failures.size() + " failure(s)"));
            failures.forEach(f -> println("  - " + f.message()));
            warnings.forEach(w -> println("  warning: " + w.message()));
            if (!failures.isEmpty()) {
                println("To go on anyway, a human runs: aisdlc state advance --override \"<reason>\"");
            }
        }
        return failures.isEmpty() ? 0 : 1;
    }
}
