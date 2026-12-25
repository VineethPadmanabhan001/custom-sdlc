package aisdlc.engine.cli;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.engine.Engine;
import aisdlc.engine.PrSteps;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * {@code aisdlc pr open --kind plan|phase [--phase pN]} (spec sections 7 and 8.7; DD-18, A-14): the same mechanical steps
 * as stages 7 and 10 inside {@code step}, for the {@code open-pr} skill or by hand. It commits the pending documents and
 * the branch's audit report, pushes the branch, writes the PR file and records the PR as prepared; then it prints the
 * developer's steps in ADO. It never merges. Registered under {@code pr} by {@code Main}.
 */
@Command(name = "open", mixinStandardHelpOptions = true, description = "Prepare a pull request: commit the documents and "
        + "the audit report, push the branch, write the title and description to a file, and print the link and the steps "
        + "to open it in ADO. Never merges.")
public class PrOpenCommand extends EngineCommand {

    private static final Pattern PHASE = Pattern.compile("^[pP](\\d+)$");

    @Option(names = "--kind", required = true, paramLabel = "<plan|phase>", description = "plan: the plan PR (stage 7); "
            + "phase: a phase PR (stage 10; the one PR in quick mode).")
    String kind;

    @Option(names = "--phase", paramLabel = "<pN>", description = "With --kind phase: the phase, such as p1 (default: the "
            + "current phase).")
    String phase;

    @Override
    protected int run() {
        String f = resolveFeature();
        Engine engine = engine();
        aisdlc.engine.ConflictPath.refuseMidRebase(engine, "pr open");
        FeatureState s = engine.store().read(f);
        if (s.openStep != null && !engine.clock().isExpired(s.openStep.leaseUntil)) {
            throw AisdlcException.refused("a step is open (" + s.openStep.kind + " " + s.openStep.id + "); report it with "
                    + "`aisdlc step --after`, or a human ends it with `aisdlc step --abandon`");
        }
        PrSteps steps = new PrSteps(engine);
        PrSteps.Target t;
        String k = kind == null ? "" : kind.toLowerCase(Locale.ROOT);
        if (PrSteps.KIND_PLAN.equals(k)) {
            if (phase != null) {
                throw AisdlcException.usage("--phase goes with --kind phase");
            }
            t = steps.planTarget(s);
        } else if (PrSteps.KIND_PHASE.equals(k)) {
            int n = Math.max(1, s.phase);
            if (phase != null) {
                Matcher m = PHASE.matcher(phase.strip());
                if (!m.matches() || Integer.parseInt(m.group(1)) < 1) {
                    throw AisdlcException.usage("--phase takes a phase such as p1, not '" + phase + "'");
                }
                n = Integer.parseInt(m.group(1));
            }
            t = steps.phaseTarget(s, n);
        } else {
            throw AisdlcException.usage("--kind must be plan or phase, not '" + kind + "'");
        }
        PrSteps.Prepared p = steps.prepare(f, t);
        FeatureState after = engine.store().read(f);
        String record = PrSteps.recordCommand(after, t)
                + (engine.store().list().size() > 1 ? " --feature " + f : "");
        boolean recorded = p.pr() != null && p.pr().number != null;
        if (wantsJson()) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("feature", f);
            o.put("kind", t.kind());
            o.put("phase", t.phase());
            o.put("branch", t.branch());
            o.put("target", p.pr() != null && p.pr().target != null ? p.pr().target : t.target());
            o.put("link", p.link());
            o.put("title", p.title());
            o.put("descriptionFile", p.descriptionFile());
            o.put("headCommit", p.pr() == null ? null : p.pr().headCommit);
            o.put("preparedAt", p.pr() == null ? null : p.pr().preparedAt);
            o.put("number", p.pr() == null ? null : p.pr().number);
            o.put("again", p.again());
            o.put("commits", p.commits());
            o.put("record", recorded ? null : record);
            sayJson(o);
            return 0;
        }
        if (recorded) {
            say("The PR of " + t.branch() + " is recorded already: #" + p.pr().number + " (target " + p.pr().target + ").");
            return 0;
        }
        say(PrSteps.openPrMessage(t, p, record));
        say("Link: " + (p.link() == null ? "(none) " + p.byHand() : p.link()));
        say("Title: " + p.title());
        say("Description: " + p.descriptionFile());
        return 0;
    }
}
