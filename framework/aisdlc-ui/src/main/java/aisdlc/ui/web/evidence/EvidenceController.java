package aisdlc.ui.web.evidence;

import aisdlc.build.BuildStore;
import aisdlc.build.PrecheckResult;
import aisdlc.build.TestRunResult;
import aisdlc.core.Clock;
import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.TextFiles;
import aisdlc.runner.activity.AgentView;
import aisdlc.runner.activity.RunActivity;
import aisdlc.ui.NotFoundException;
import aisdlc.ui.web.evidence.Evidence.Block;
import aisdlc.ui.web.evidence.Evidence.DiffLine;
import aisdlc.ui.web.evidence.Evidence.Fact;
import aisdlc.ui.web.features.FeatureTargets;
import aisdlc.ui.web.live.LiveController;
import aisdlc.ui.web.sessions.TerminalSessions;
import aisdlc.ui.web.stages.StageTexts;
import aisdlc.ui.web.stages.Times;
import aisdlc.ui.web.trail.Trail;
import aisdlc.ui.web.trail.Trails;
import aisdlc.watch.Agent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

/**
 * The proofs behind the stage record and the audit trail (UI redesign plan, step 4), read-only: {@code briefs/{id}} what an
 * agent was given, {@code runs/{step}} its run step by step, {@code checks/{id}} a full check, {@code tests/{id}} a test
 * run, and {@code attempts/{work}/{n}} what an attempt changed.
 *
 * <p>An address names an ID only, never a path: the ID must have the tool's own form <em>and</em> stand in the feature's
 * state or records. Anything else is a 404. Each text is cut at {@value #MAX_CHARS} characters, and escaped by the template.
 */
@Controller
public class EvidenceController {

    private static final String BASE = "/r/{repo}/f/{feature}";

    /** The longest text a page shows. */
    static final int MAX_CHARS = 200_000;
    /** The most lines of a change a page shows. */
    static final int MAX_DIFF = 4000;

    private static final Pattern BRIEF = Pattern.compile("[0-9a-f]{16}");
    private static final Pattern STEP = Pattern.compile("S-[0-9a-zA-Z]{1,40}");
    private static final Pattern PRECHECK = Pattern.compile("PC-\\d{1,9}");
    private static final Pattern TEST_RUN = Pattern.compile("T-\\d{1,9}");
    private static final Pattern WORK = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,60}");

    private final FeatureTargets targets;
    private final ObjectProvider<TerminalSessions> sessions;
    private final Times when = Times.local();

    public EvidenceController(FeatureTargets targets, ObjectProvider<TerminalSessions> sessions) {
        this.targets = targets;
        this.sessions = sessions;
    }

    // ---- an agent's run ----

    /** What the run of a step was: its {@code step.issued} record. */
    private record Run(String step, String agent, String work, int stage, String at, String brief, int number) {

        String name() {
            return agent.isEmpty() ? "Agent" : Character.toUpperCase(agent.charAt(0)) + agent.substring(1);
        }

        String title() {
            return name() + " run " + number + (work == null ? "" : ", on " + work);
        }
    }

    private static List<Run> runs(FeatureState s) {
        List<Run> out = new ArrayList<>();
        Map<String, Integer> n = new java.util.HashMap<>();
        for (FeatureState.HistoryEntry h : s.history) {
            Map<String, Object> d = h.detail;
            if (!"step.issued".equals(h.event) || d == null || !"agent".equals(String.valueOf(d.get("kind")))) {
                continue;
            }
            String agent = d.get("agent") == null ? "" : Agent.shortName(d.get("agent").toString());
            out.add(new Run(String.valueOf(d.get("id")), agent, d.get("work") == null ? null : d.get("work").toString(),
                    d.get("stage") instanceof Number x ? x.intValue() : 0, h.at, d.get("brief") == null ? null
                    : d.get("brief").toString().replace('\\', '/'), n.merge(agent, 1, Integer::sum)));
        }
        return out;
    }

    @GetMapping(BASE + "/briefs/{id}")
    public String brief(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                        @PathVariable("id") String id, Model model) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        FeatureState s = t.engine().store().read(feature);
        Run run = null;
        if (BRIEF.matcher(id).matches()) {
            for (Run r : runs(s)) {
                if (r.brief() != null && r.brief().endsWith("/" + id + ".md")) {
                    run = r;
                }
            }
        }
        if (run == null) {
            throw new NotFoundException("no brief " + id + " in " + feature);
        }
        Path file = t.engine().paths().briefFile(id);
        String text = Files.isRegularFile(file) ? TextFiles.read(file) : null;
        List<Fact> facts = facts(run, usage(t, run.step()));
        if (text != null) {
            facts.add(new Fact("Length", text.length() + " characters", false));
        }
        return page(t, model, run.stage(), run.work(), new Evidence("Brief of " + lower(run.title()), null, "",
                "Everything the agent was given for this run. It starts with no memory of earlier runs, so what is not here it "
                        + "had to look up.", facts, text == null ? "The brief is no longer on this machine." : cutNote(text),
                text == null ? List.of() : List.of(Block.text("The brief", cut(text))), List.of(), null, null));
    }

    @GetMapping(BASE + "/runs/{step}")
    public String run(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                      @PathVariable("step") String step, Model model) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        FeatureState s = t.engine().store().read(feature);
        Run run = !STEP.matcher(step).matches() ? null : runs(s).stream().filter(r -> r.step().equals(step)).findFirst()
                .orElse(null);
        if (run == null) {
            throw new NotFoundException("no agent run " + step + " in " + feature);
        }
        String session = null;
        for (FeatureState.HistoryEntry h : s.history) {
            if ("step.session".equals(h.event) && h.detail != null && step.equals(String.valueOf(h.detail.get("id")))
                    && h.detail.get("sdkSessionId") != null) {
                session = h.detail.get("sdkSessionId").toString();
            }
        }
        List<LiveController.Call> calls = List.of();
        String note;
        List<Fact> facts = facts(run, usage(t, step));
        TerminalSessions ts = sessions.getIfAvailable();
        if (session == null) {
            note = "This run was made from a terminal, so the UI has no record of its session. Its brief and its checks are "
                    + "kept all the same.";
        } else {
            RunActivity a = new RunActivity(feature, Clock.system());
            int events;
            try {
                events = ts == null ? -1 : a.rebuild(ts.finder(t.root()), session, run.agent(), step);
            } catch (RuntimeException e) {
                events = -1;
            }
            note = events >= 0 ? null : "Copilot's own log of this run is gone from this machine. Copilot keeps it for a "
                    + "while only. The brief, the model, the time and the check results are the tool's own records, and stay.";
            if (events >= 0) {
                List<aisdlc.runner.activity.ItemView> items = new ArrayList<>();
                for (AgentView v : a.agents()) {
                    items.addAll(a.agentItems(v.key(), 0));
                }
                items.sort(java.util.Comparator.comparingLong(aisdlc.runner.activity.ItemView::seq));
                calls = LiveController.calls(items);
                facts.add(new Fact("Tool calls", String.valueOf(a.agents().stream().mapToInt(AgentView::toolCalls).sum()),
                        false));
            }
        }
        return page(t, model, run.stage(), run.work(), new Evidence(run.title() + ", step by step", null, "",
                "What the agent did, read from Copilot's own log of the session. The tool wrote none of it.", facts, note,
                List.of(), calls, null, null));
    }

    private static List<Fact> facts(Run run, Trail.Use u) {
        Times when = Times.local();
        List<Fact> f = new ArrayList<>();
        f.add(new Fact("Started", when.at(run.at()), false));
        if (u != null) {
            f.add(new Fact("Took", when.took(u.millis()), false));
            if (u.model() != null) {
                f.add(new Fact("Model", u.model(), false));
            }
        }
        return f;
    }

    private static Trail.Use usage(FeatureTargets.Target t, String step) {
        return Trail.uses(Trails.usage(t.engine(), t.feature())).get(step);
    }

    // ---- checks and test runs ----

    @GetMapping(BASE + "/checks/{id}")
    public String check(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                        @PathVariable("id") String id, Model model) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        PrecheckResult r = !PRECHECK.matcher(id).matches() ? null : read(() -> new BuildStore(t.engine().paths())
                .precheck(feature, id).orElse(null));
        if (r == null) {
            throw new NotFoundException("no check " + id + " in " + feature);
        }
        List<Fact> facts = new ArrayList<>();
        facts.add(new Fact("Ran", when.at(r.at), false));
        if (r.maven.durationMs > 0) {
            facts.add(new Fact("Took", when.took(r.maven.durationMs), false));
        }
        if (r.work != null) {
            facts.add(new Fact("For", r.work + (r.attempt == null ? "" : ", attempt " + r.attempt), false));
        }
        facts.add(new Fact("Tests", r.tests.run + " run, " + (r.tests.failed + r.tests.errors) + " failed, " + r.tests.skipped
                + " skipped", false));
        if (!r.maven.command.isEmpty()) {
            facts.add(new Fact("Command", String.join(" ", r.maven.command), true));
        }
        List<Block> blocks = new ArrayList<>();
        if (r.failure != null && r.failure.summary != null) {
            blocks.add(Block.text("What failed", r.failure.summary + (r.failure.items.isEmpty() ? "" : "\n\n"
                    + String.join("\n", r.failure.items))));
        }
        if (!r.tests.failedTests.isEmpty()) {
            blocks.add(Block.lines("Failed tests", r.tests.failedTests.stream().map(x -> x.id + (x.message == null ? "" : ": "
                    + x.message)).toList()));
        }
        if (!r.tests.missingTests.isEmpty()) {
            blocks.add(Block.lines("Tests the plan names that did not run", r.tests.missingTests));
        }
        if (!r.tests.skippedTests.isEmpty()) {
            blocks.add(Block.lines("Skipped tests", r.tests.skippedTests));
        }
        if (!r.contract.violations.isEmpty()) {
            blocks.add(Block.lines("Calls that broke the contract", r.contract.violations.stream().map(x -> x.message)
                    .toList()));
        }
        if (r.failure != null && r.failure.excerpt != null && !r.failure.excerpt.isBlank()) {
            blocks.add(Block.text("The lines of the build log that matter", cut(r.failure.excerpt)));
        }
        if (!r.warnings.isEmpty()) {
            blocks.add(Block.lines("It also warned", r.warnings));
        }
        if (!r.tests.passed.isEmpty()) {
            blocks.add(Block.lines("Passed tests", r.tests.passed));
        }
        String work = r.work;
        FeatureState s = t.engine().store().read(feature);
        int stage = work != null && work.contains("review") ? 9 : 8;
        return page(t, model, stage, work != null ? work : phaseNow(s), new Evidence("Check " + r.id, r.result,
                r.green() ? "ok" : r.red() ? "bad" : "warn", "A full check: the tool itself ran the whole build and every test. No "
                + "agent can write this record.", facts, null, blocks, List.of(), null, null));
    }

    @GetMapping(BASE + "/tests/{id}")
    public String tests(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                        @PathVariable("id") String id, Model model) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        TestRunResult r = !TEST_RUN.matcher(id).matches() ? null : read(() -> new BuildStore(t.engine().paths())
                .testRun(feature, id).orElse(null));
        if (r == null) {
            throw new NotFoundException("no test run " + id + " in " + feature);
        }
        List<Fact> facts = new ArrayList<>();
        facts.add(new Fact("Ran", when.at(r.at), false));
        facts.add(new Fact("Took", when.took(r.durationMs), false));
        facts.add(new Fact("Tests", r.selector == null ? "all" : r.selector, true));
        List<Block> blocks = new ArrayList<>();
        if (!r.tests.isEmpty()) {
            blocks.add(Block.lines("The tests", r.tests.stream().map(x -> x.status + "  " + x.id + (x.message == null
                    || x.message.isBlank() ? "" : ": " + x.message)).toList()));
        }
        if (r.failure != null && r.failure.summary != null) {
            blocks.add(Block.text("What failed", r.failure.summary));
        }
        if (r.failure != null && r.failure.excerpt != null && !r.failure.excerpt.isBlank()) {
            blocks.add(Block.text("The lines of the build log that matter", cut(r.failure.excerpt)));
        }
        return page(t, model, r.work != null && r.work.contains("review") ? 9 : 8, r.work, new Evidence("Test run " + r.id,
                r.result, r.green() ? "ok" : "bad", r.expectFail ? "A test run an agent asked for. It expected the test to fail, "
                + "because the code did not exist yet." : "A test run an agent asked for. The tool ran it and wrote this record.",
                facts, r.warning, blocks, List.of(), null, null));
    }

    // ---- what an attempt changed ----

    @GetMapping(BASE + "/attempts/{work}/{n}")
    public String attempt(@PathVariable("repo") String repoId, @PathVariable("feature") String feature,
                          @PathVariable("work") String work, @PathVariable("n") String n, Model model) {
        FeatureTargets.Target t = targets.require(repoId, feature);
        FeatureState s = t.engine().store().read(feature);
        FeatureState.Work w = WORK.matcher(work).matches() ? s.work.get(work) : null;
        FeatureState.Attempt a = null;
        if (w != null) {
            for (FeatureState.Attempt x : w.attempts) {
                if (String.valueOf(x.n).equals(n)) {
                    a = x;
                }
            }
        }
        if (a == null) {
            throw new NotFoundException("no attempt " + n + " on " + work + " in " + feature);
        }
        String to = Trail.saved(w, a);
        List<DiffLine> diff = new ArrayList<>();
        String note = null;
        if (to == null) {
            note = "Nothing was saved for this attempt: it changed no file, it is still running, or a later attempt's commit "
                    + "holds its work.";
        } else {
            Git.Result r = t.engine().git().exec("diff", "--no-color", "--no-ext-diff", "--no-textconv", "--end-of-options",
                    to + "^", to);
            if (r.exitCode() != 0) {
                note = "The saved code of this attempt is not in this clone of the repo any more.";
            } else {
                String text = r.out();
                for (String line : text.split("\n", -1)) {
                    if (diff.size() >= MAX_DIFF) {
                        note = "Only the first " + MAX_DIFF + " lines are shown.";
                        break;
                    }
                    diff.add(new DiffLine(kind(line), line.endsWith("\r") ? line.substring(0, line.length() - 1) : line));
                }
                if (text.isBlank()) {
                    diff.clear();
                    note = "This attempt changed no file.";
                }
            }
        }
        List<Fact> facts = new ArrayList<>();
        facts.add(new Fact("Agent", a.agent == null ? "" : Agent.shortName(a.agent), false));
        facts.add(new Fact("Started", when.at(a.issuedAt), false));
        if (a.precheck != null) {
            facts.add(new Fact("Check", a.precheck, false));
        }
        if (to != null) {
            facts.add(new Fact(a.ref != null ? "Kept as" : "Commit", a.ref != null ? a.ref : shortHash(to), true));
        }
        return page(t, model, work.contains("review") ? 9 : 8, work, new Evidence("Attempt " + a.n + " on " + work, a.result,
                "green".equals(a.result) ? "ok" : a.result == null ? "" : "bad", "green".equals(a.result)
                ? "What the attempt changed. Its check was green, so the tool committed it."
                : "What the attempt changed. It is kept for the record only: it is not in the branch.", facts, note,
                diff.isEmpty() ? List.of() : List.of(new Block("The change", null, List.of(), diff)), List.of(), null, null));
    }

    private static String kind(String line) {
        if (line.startsWith("diff --git") || line.startsWith("index ") || line.startsWith("--- ") || line.startsWith("+++ ")
                || line.startsWith("new file") || line.startsWith("deleted file")) {
            return "file";
        }
        return line.startsWith("@@") ? "hunk" : line.startsWith("+") ? "add" : line.startsWith("-") ? "del" : "same";
    }

    // ---- the page ----

    /** Fills the model; the page goes back to the stage the proof belongs to. */
    private static String page(FeatureTargets.Target t, Model model, int stage, String work, Evidence e) {
        String phase = work != null && work.matches("P\\d{1,4}(-.*)?") && stage >= 8 && stage <= 10
                ? work.replaceFirst("-.*$", "") : null;
        int at = Math.max(1, stage);
        model.addAttribute("e", new Evidence(e.title(), e.status(), e.tone(), e.what(), e.facts(), e.note(), e.blocks(),
                e.steps(), "/r/" + t.repoId() + "/f/" + t.feature() + "/stages/" + at + (phase == null ? "" : "?phase=" + phase),
                StageTexts.name(at)));
        model.addAttribute("repoId", t.repoId());
        model.addAttribute("feature", t.feature());
        return "evidence/page";
    }

    private static String phaseNow(FeatureState s) {
        return "P" + Math.max(1, s.phase);
    }

    private static String cut(String text) {
        return text.length() <= MAX_CHARS ? text : text.substring(0, MAX_CHARS);
    }

    private static String cutNote(String text) {
        return text.length() <= MAX_CHARS ? null : "The text is long: only its first " + MAX_CHARS + " characters are shown.";
    }

    private static String shortHash(String h) {
        return h.length() > 7 ? h.substring(0, 7) : h;
    }

    private static String lower(String x) {
        return x.isEmpty() ? x : Character.toLowerCase(x.charAt(0)) + x.substring(1);
    }

    private static <T> T read(java.util.function.Supplier<T> r) {
        try {
            return r.get();
        } catch (RuntimeException e) {
            return null;
        }
    }
}
