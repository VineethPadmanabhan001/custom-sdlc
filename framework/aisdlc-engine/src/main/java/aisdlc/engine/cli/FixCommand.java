package aisdlc.engine.cli;

import aisdlc.engine.FixPath;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * {@code aisdlc fix --phase <pN> [--comments <file>]} (spec sections 7 and 8.8; N-2, O-20): fix a phase after review
 * comments on its PR. It records the fix; the next {@code aisdlc step} switches to the phase's branch and runs the builder
 * on the comments, then commits, refreshes the audit report and pushes. The {@code fix} skill runs it.
 */
@Command(name = "fix", mixinStandardHelpOptions = true, description = "Fix a phase after review comments on its pull "
        + "request: the next `aisdlc step` switches to the phase's branch and runs the builder on the comments, then commits "
        + "(with the refreshed audit report) and pushes. Then run `aisdlc restack`.")
public class FixCommand extends EngineCommand {

    @Option(names = "--phase", required = true, paramLabel = "<pN>", description = "The phase whose PR got the comments, "
            + "such as p1.")
    String phase;

    @Option(names = "--comments", paramLabel = "<file>", description = "A file with the PR comments; it is copied to "
            + "reviews/<phase>-pr.md in the feature folder (default: that file, as you wrote it).")
    Path comments;

    @Override
    protected int run() {
        String f = resolveFeature();
        FixPath.Started s = new FixPath(engine()).start(f, phase, comments);
        if (wantsJson()) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("feature", s.feature());
            o.put("phase", s.phase());
            o.put("work", s.work());
            o.put("branch", s.branch());
            o.put("comments", s.comments());
            o.put("returnTo", s.returnTo());
            o.put("guardsInstalled", s.guardsInstalled());
            sayJson(o);
            return 0;
        }
        say("Opened the fix " + s.work() + " of " + s.phase() + " on " + s.branch() + ", for the comments in " + s.comments()
                + ".");
        if (s.guardsInstalled()) {
            say("The feature is complete, so the repo's guards were installed again for the fix; they are removed when it "
                    + "ends (O-20).");
        }
        say("Next: `aisdlc step` (or the /aisdlc:fix skill) switches to " + s.branch() + " and runs the builder. When it is "
                + "done, run `aisdlc restack`, then `git switch " + s.returnTo() + "`.");
        return 0;
    }
}
