package aisdlc.evals.parity;

import aisdlc.evals.sdk.AllowList;
import aisdlc.questions.Round;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The parity comparator (slice 1c, 12.3; O-83; D-053): do the CLI route and the SDK route do the same work?
 *
 * <p><b>It passes when</b>
 * <ul>
 *   <li><b>quality:</b> each route meets D-063's pass mark on its own: mean recall at least {@link Thresholds#minRecall()}
 *       over its runs, and in each run at most {@link Thresholds#maxNeither()} question matching neither an issue nor a
 *       deviation; and
 *   <li><b>margin:</b> the two routes' mean recall differs by at most {@link Thresholds#margin()}; and
 *   <li><b>shape</b>, checked by code for every run: {@code questions.json} validates; one round was recorded, a batch round;
 *       the same agent ({@code aisdlc:griller}) ran; the model reported is the tier model; the brief's text equals the other
 *       route's, after replacing the workspace path; no guard refusal of a command the allow list allows; no permission
 *       request outside the allow list, reported only (B-19: the SDK route's log; the CLI route refuses them silently).</li>
 * </ul>
 * A shape check a route cannot observe is {@code n/a}, which never fails a run.
 */
public final class Parity {

    /** D-063's pass mark and O-83's margin. */
    public record Thresholds(double minRecall, int maxNeither, double margin, String model, String agent) {

        public static Thresholds standard() {
            return new Thresholds(0.80, 1, 0.10, "claude-sonnet-5.5", "aisdlc:griller");
        }
    }

    /** One check: {@code pass}, {@code fail} or {@code n/a}. */
    public record Check(String id, String status, String detail) {

        static Check pass(String id, String detail) {
            return new Check(id, "pass", detail);
        }

        static Check fail(String id, String detail) {
            return new Check(id, "fail", detail);
        }

        static Check na(String id, String detail) {
            return new Check(id, "n/a", detail);
        }

        public boolean failed() {
            return "fail".equals(status);
        }
    }

    /** One run's figures and shape checks. */
    public record RunResult(String route, String name, Double recall, Integer neither, List<Check> shape) {

        public boolean shapeOk() {
            return shape.stream().noneMatch(Check::failed);
        }
    }

    /** One route's figures. */
    public record RouteResult(String route, int runs, Double meanRecall, int maxNeither, boolean meetsPassMark, String detail) {
    }

    /** The comparison. */
    public record Result(Thresholds thresholds, List<String> allow, RouteResult cli, RouteResult sdk, Double difference,
                         List<Check> checks, List<RunResult> runs) {

        public boolean passed() {
            return checks.stream().noneMatch(Check::failed);
        }
    }

    private Parity() {
    }

    /** Reads both folders and compares them. No run count is expected, so a missing run cannot be seen. */
    public static Result compare(Path cliDir, Path sdkDir, Thresholds t, AllowList allow) {
        return compare(cliDir, sdkDir, t, allow, 0);
    }

    /**
     * Reads both folders and compares them.
     *
     * @param expectedRuns how many graded runs each route must have (M6); 0 expects no particular number. A route with fewer
     *                     fails, and a run folder with no {@code report.json} is a run that could not be graded (12.4)
     */
    public static Result compare(Path cliDir, Path sdkDir, Thresholds t, AllowList allow, int expectedRuns) {
        boolean keep = expectedRuns > 0;
        return compare(ParityRun.readAll("cli", cliDir, keep), ParityRun.readAll("sdk", sdkDir, keep), t, allow, expectedRuns);
    }

    static Result compare(List<ParityRun> cli, List<ParityRun> sdk, Thresholds t, AllowList allow) {
        return compare(cli, sdk, t, allow, 0);
    }

    static Result compare(List<ParityRun> cli, List<ParityRun> sdk, Thresholds t, AllowList allow, int expectedRuns) {
        List<RunResult> runs = new ArrayList<>();
        String reference = null;
        String referenceName = null;
        for (ParityRun r : cli) {
            if (reference == null && r.normalizedBrief() != null) {
                reference = r.normalizedBrief();
                referenceName = "cli/" + r.name;
            }
        }
        if (reference == null) {
            for (ParityRun r : sdk) {
                if (r.normalizedBrief() != null) {
                    reference = r.normalizedBrief();
                    referenceName = "sdk/" + r.name;
                    break;
                }
            }
        }
        for (ParityRun r : cli) {
            runs.add(runResult(r, t, allow, reference, referenceName));
        }
        for (ParityRun r : sdk) {
            runs.add(runResult(r, t, allow, reference, referenceName));
        }
        RouteResult cliRoute = route("cli", cli, t, expectedRuns);
        RouteResult sdkRoute = route("sdk", sdk, t, expectedRuns);

        List<Check> checks = new ArrayList<>();
        checks.add(cliRoute.runs() == 0 ? Check.fail("quality-cli", "no graded run found for the cli route")
                : cliRoute.meetsPassMark() ? Check.pass("quality-cli", cliRoute.detail()) : Check.fail("quality-cli", cliRoute.detail()));
        checks.add(sdkRoute.runs() == 0 ? Check.fail("quality-sdk", "no graded run found for the sdk route")
                : sdkRoute.meetsPassMark() ? Check.pass("quality-sdk", sdkRoute.detail()) : Check.fail("quality-sdk", sdkRoute.detail()));
        Double diff = null;
        if (cliRoute.meanRecall() != null && sdkRoute.meanRecall() != null) {
            diff = Math.abs(cliRoute.meanRecall() - sdkRoute.meanRecall());
            String d = "mean recall " + pct(cliRoute.meanRecall()) + " on the cli route, " + pct(sdkRoute.meanRecall())
                    + " on the sdk route: " + points(diff) + " apart (at most " + points(t.margin()) + ")";
            checks.add(diff <= t.margin() + 1e-9 ? Check.pass("margin", d) : Check.fail("margin", d));
        } else {
            checks.add(Check.fail("margin", "a route has no graded run, so the margin cannot be measured"));
        }
        long bad = runs.stream().filter(x -> !x.shapeOk()).count();
        checks.add(bad == 0 ? Check.pass("shape", runs.size() + " run(s) have the expected shape")
                : Check.fail("shape", bad + " of " + runs.size() + " run(s) do not have the expected shape: "
                        + String.join("; ", runs.stream().filter(x -> !x.shapeOk()).map(x -> x.route() + "/" + x.name() + " ("
                        + String.join(", ", x.shape().stream().filter(Check::failed).map(Check::id).toList()) + ")").toList())));
        return new Result(t, allow.patterns(), cliRoute, sdkRoute, diff, checks, runs);
    }

    // ---- quality ----

    private static RouteResult route(String name, List<ParityRun> runs, Thresholds t, int expectedRuns) {
        List<ParityRun> graded = runs.stream().filter(r -> r.graded != null).toList();
        boolean shortRuns = expectedRuns > 0 && graded.size() < expectedRuns;
        String shortfall = graded.size() + " of the " + expectedRuns + " expected run(s) were graded"
                + (runs.size() > graded.size() ? " (" + (runs.size() - graded.size()) + " run folder(s) have no usable report.json)" : "");
        if (graded.isEmpty()) {
            return new RouteResult(name, 0, null, 0, false, "no graded run" + (shortRuns ? ": " + shortfall : ""));
        }
        double sum = 0;
        int maxNeither = 0;
        List<String> worst = new ArrayList<>();
        for (ParityRun r : graded) {
            sum += r.graded.recall();
            maxNeither = Math.max(maxNeither, r.graded.neither());
            if (r.graded.neither() > t.maxNeither()) {
                worst.add(r.name + " has " + r.graded.neither());
            }
        }
        double mean = sum / graded.size();
        boolean recallOk = mean + 1e-9 >= t.minRecall();
        boolean neitherOk = worst.isEmpty();
        String detail = graded.size() + " run(s): mean recall " + pct(mean) + " (at least " + pct(t.minRecall()) + "); most questions"
                + " matching neither an issue nor a deviation in one run: " + maxNeither + " (at most " + t.maxNeither() + ")"
                + (neitherOk ? "" : "; too many in " + String.join(", ", worst));
        if (shortRuns) {
            detail = shortfall + "; " + detail;
        }
        return new RouteResult(name, graded.size(), mean, maxNeither, recallOk && neitherOk && !shortRuns, detail);
    }

    // ---- shape ----

    private static RunResult runResult(ParityRun r, Thresholds t, AllowList allow, String reference, String referenceName) {
        List<Check> shape = new ArrayList<>();
        for (String p : r.problems) {
            shape.add(Check.fail("files", p));
        }
        shape.add(questionsValid(r));
        shape.add(oneRound(r));
        shape.add(sameAgent(r, t));
        shape.add(tierModel(r, t));
        shape.add(sameBrief(r, reference, referenceName));
        shape.add(guardRefusals(r, allow));
        shape.add(permissions(r));
        return new RunResult(r.route, r.name, r.graded == null ? null : r.graded.recall(),
                r.graded == null ? null : r.graded.neither(), shape);
    }

    private static Check questionsValid(ParityRun r) {
        List<String> p = r.questionProblems();
        if (p == null) {
            return Check.fail("questions-valid", "there is no readable run/questions.json");
        }
        return p.isEmpty() ? Check.pass("questions-valid", r.questions.questions.size() + " question(s), no problem")
                : Check.fail("questions-valid", "questions.json has problems: " + String.join("; ", p.stream().limit(3).toList()));
    }

    private static Check oneRound(ParityRun r) {
        if (r.questions == null || r.state == null) {
            return Check.fail("one-round", "needs run/questions.json and run/state.json");
        }
        List<String> problems = new ArrayList<>();
        if (r.questions.rounds.size() != 1) {
            problems.add(r.questions.rounds.size() + " round(s) in questions.json");
        } else {
            Round round = r.questions.rounds.get(0);
            if (!round.batch) {
                problems.add("round " + round.n + " is not a batch round");
            }
        }
        if (r.questions.questions.stream().anyMatch(q -> q.round != 1)) {
            problems.add("a question belongs to a later round");
        }
        int done = r.roundsCompleted();
        if (done != 1) {
            problems.add("the state records " + done + " completed round(s)");
        }
        return problems.isEmpty() ? Check.pass("one-round", "one batch round recorded") : Check.fail("one-round", String.join("; ", problems));
    }

    private static Check sameAgent(ParityRun r, Thresholds t) {
        List<String> agents = r.agentsIssued();
        if (agents == null) {
            return Check.fail("same-agent", "needs run/state.json");
        }
        List<String> problems = new ArrayList<>();
        if (agents.size() != 1 || !agents.get(0).equals(t.agent())) {
            problems.add("the state issued " + (agents.isEmpty() ? "no agent step" : "agent step(s) for " + agents) + ", not one for "
                    + t.agent());
        }
        if (r.usageSessions != null) {
            List<String> used = new ArrayList<>();
            r.usageSessions.forEach(s -> used.add(s.path("agent").asText("")));
            if (used.size() != 1 || !used.get(0).equals(t.agent())) {
                problems.add("the sessions ran " + used + ", not one for " + t.agent());
            }
        }
        return problems.isEmpty() ? Check.pass("same-agent", t.agent() + " ran once") : Check.fail("same-agent", String.join("; ", problems));
    }

    private static Check tierModel(ParityRun r, Thresholds t) {
        if ("sdk".equals(r.route)) {
            List<String> reported = new ArrayList<>();
            List<String> inState = r.modelsReportedInState();
            if (inState != null) {
                reported.addAll(inState);
            }
            if (r.usageSessions != null) {
                // M7: a usage line with no assistant.usage event holds the configured model, not one the agent ran on
                r.usageSessions.forEach(s -> {
                    if (s.path("usageEvents").asInt(0) > 0) {
                        reported.add(s.path("model").asText(""));
                    }
                });
            }
            if (reported.isEmpty()) {
                return Check.fail("tier-model", "no model was reported (no step.reported reportedModel, no usage line with usageEvents above 0)");
            }
            List<String> wrong = reported.stream().filter(m -> !m.equals(t.model())).distinct().toList();
            return wrong.isEmpty() ? Check.pass("tier-model", "reported " + t.model())
                    : Check.fail("tier-model", "reported " + wrong + ", not the tier model " + t.model());
        }
        if (r.graded == null || r.graded.models().isEmpty()) {
            return Check.fail("tier-model", "the CLI's usage names no model");
        }
        boolean has = r.graded.models().stream().anyMatch(m -> m.equals(t.model()));
        if (!has) {
            return Check.fail("tier-model", "the CLI's usage names " + r.graded.models() + ", not the tier model " + t.model());
        }
        return Check.pass("tier-model", "the CLI's usage names " + r.graded.models()
                + (r.graded.models().size() > 1 ? " (it counts every agent's model, so extra models are not a failure)" : ""));
    }

    private static Check sameBrief(ParityRun r, String reference, String referenceName) {
        String mine = r.normalizedBrief();
        if (mine == null) {
            return Check.fail("same-brief", "there is no run/brief.md");
        }
        if (reference == null || mine.equals(reference)) {
            return Check.pass("same-brief", reference == null ? "the only brief" : "equals " + referenceName);
        }
        String[] a = reference.split("\n", -1);
        String[] b = mine.split("\n", -1);
        int i = 0;
        while (i < a.length && i < b.length && a[i].equals(b[i])) {
            i++;
        }
        String line = i < b.length ? b[i] : "(ends)";
        return Check.fail("same-brief", "differs from " + referenceName + " at line " + (i + 1) + ": '" + clip(line) + "'");
    }

    private static Check guardRefusals(ParityRun r, AllowList allow) {
        List<String> bad = new ArrayList<>();
        for (ParityRun.Refusal x : r.guardRefusals) {
            if (r.wouldBeAllowed(x, allow)) {
                bad.add(x.kind() + " " + clip(x.command() != null ? x.command() : String.valueOf(x.path())));
            }
        }
        if (!bad.isEmpty()) {
            return Check.fail("no-guard-refusal", "the guard refused " + bad.size() + " call(s) the allow list allows: " + String.join("; ", bad));
        }
        return Check.pass("no-guard-refusal", r.guardRefusals.isEmpty() ? "the guard refused nothing"
                : "the guard refused " + r.guardRefusals.size() + " call(s), none of them allowed by the list");
    }

    private static Check permissions(ParityRun r) {
        if (r.listRefusals == null) {
            return Check.na("no-permission-outside-list", "the CLI route does not show its permission requests");
        }
        if (r.listRefusals.isEmpty()) {
            return Check.pass("no-permission-outside-list", "every request was inside the allow list");
        }
        List<String> bad = r.listRefusals.stream().map(x -> x.kind() + " " + clip(x.command() != null ? x.command() : String.valueOf(x.path()))
                + " (" + clip(String.valueOf(x.reason())) + ")").toList();
        // B-19: report only. The eval broker refused these as the CLI's --allow-tool does; the CLI route refuses them without
        // a request it could log, so failing the SDK route alone on the same model behaviour would be one-sided.
        return Check.pass("no-permission-outside-list", "report only: " + r.listRefusals.size() + " request(s) outside the "
                + "allow list were refused, as the CLI route refuses them silently: " + String.join("; ", bad));
    }

    // ---- writing ----

    static String pct(double v) {
        return String.format(Locale.ROOT, "%.1f%%", v * 100);
    }

    static String points(double v) {
        return String.format(Locale.ROOT, "%.1f point(s)", v * 100);
    }

    private static String clip(String s) {
        String t = s == null ? "" : s.replaceAll("\\s+", " ").strip();
        return t.length() <= 120 ? t : t.substring(0, 117) + "...";
    }

    /** {@code parity.json}'s content. */
    public static Map<String, Object> toMap(Result r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("schema", 1);
        m.put("passed", r.passed());
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("minRecall", r.thresholds().minRecall());
        t.put("maxNeitherPerRun", r.thresholds().maxNeither());
        t.put("margin", r.thresholds().margin());
        t.put("model", r.thresholds().model());
        t.put("agent", r.thresholds().agent());
        m.put("thresholds", t);
        m.put("allow", r.allow());
        Map<String, Object> routes = new LinkedHashMap<>();
        routes.put("cli", routeMap(r.cli()));
        routes.put("sdk", routeMap(r.sdk()));
        m.put("routes", routes);
        m.put("difference", r.difference());
        List<Object> checks = new ArrayList<>();
        for (Check c : r.checks()) {
            checks.add(checkMap(c));
        }
        m.put("checks", checks);
        List<Object> runs = new ArrayList<>();
        for (RunResult x : r.runs()) {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("route", x.route());
            e.put("run", x.name());
            e.put("recall", x.recall());
            e.put("questionsMatchingNeither", x.neither());
            e.put("shapeOk", x.shapeOk());
            List<Object> shape = new ArrayList<>();
            for (Check c : x.shape()) {
                shape.add(checkMap(c));
            }
            e.put("shape", shape);
            runs.add(e);
        }
        m.put("runs", runs);
        return m;
    }

    private static Map<String, Object> routeMap(RouteResult x) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("runs", x.runs());
        e.put("meanRecall", x.meanRecall());
        e.put("mostQuestionsMatchingNeither", x.maxNeither());
        e.put("meetsPassMark", x.meetsPassMark());
        e.put("detail", x.detail());
        return e;
    }

    private static Map<String, Object> checkMap(Check c) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("id", c.id());
        e.put("status", c.status());
        e.put("detail", c.detail());
        return e;
    }

    /** {@code parity.md}'s text. */
    public static String toMarkdown(Result r) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Parity: CLI route and SDK route\n\n");
        sb.append("**Result: ").append(r.passed() ? "PASS" : "FAIL").append("**\n\n");
        sb.append("Pass mark (D-063): mean recall at least ").append(pct(r.thresholds().minRecall())).append(" on each route, at most ")
                .append(r.thresholds().maxNeither()).append(" question per run matching neither an issue nor a deviation. Margin (O-83): the routes' mean recall within ")
                .append(points(r.thresholds().margin())).append(". Tier model ").append(r.thresholds().model()).append(", agent ")
                .append(r.thresholds().agent()).append(".\n\n");
        sb.append("## Checks\n\n| Check | Result | Detail |\n|---|---|---|\n");
        for (Check c : r.checks()) {
            sb.append("| ").append(c.id()).append(" | ").append(c.status()).append(" | ").append(esc(c.detail())).append(" |\n");
        }
        sb.append("\n## Routes\n\n| Route | Runs | Mean recall | Most questions matching neither | Meets the pass mark |\n|---|---|---|---|---|\n");
        for (RouteResult x : List.of(r.cli(), r.sdk())) {
            sb.append("| ").append(x.route()).append(" | ").append(x.runs()).append(" | ")
                    .append(x.meanRecall() == null ? "n/a" : pct(x.meanRecall())).append(" | ").append(x.maxNeither()).append(" | ")
                    .append(x.meetsPassMark() ? "yes" : "no").append(" |\n");
        }
        sb.append("\n## Runs\n\n");
        for (RunResult x : r.runs()) {
            sb.append("### ").append(x.route()).append(" / ").append(x.name()).append("\n\n");
            sb.append("Recall ").append(x.recall() == null ? "n/a" : pct(x.recall())).append("; questions matching neither: ")
                    .append(x.neither() == null ? "n/a" : x.neither()).append("\n\n");
            for (Check c : x.shape()) {
                sb.append("- ").append(c.status().toUpperCase(Locale.ROOT)).append(" ").append(c.id()).append(": ").append(c.detail()).append("\n");
            }
            sb.append("\n");
        }
        return sb.toString();
    }

    private static String esc(String s) {
        return s.replace("|", "\\|").replace("\n", " ");
    }
}
