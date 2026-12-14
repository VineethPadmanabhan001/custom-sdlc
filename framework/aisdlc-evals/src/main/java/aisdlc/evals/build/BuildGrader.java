package aisdlc.evals.build;

import aisdlc.core.Json;
import aisdlc.core.ProcessRunner;
import aisdlc.core.TextFiles;
import aisdlc.evals.build.BuildResult.Check;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Grades a finished {@code build-e2e} workspace (spec section 19, step 7). It reads the workspace's git repository and
 * its origin, the state file, the PR files and the precheck results. It runs only read-only git commands, and it never
 * starts Maven or a model.
 *
 * <p>The checks: {@code branches}, {@code tasks-ticked}, {@code trailers}, {@code setup-commit}, {@code reports},
 * {@code prs}, {@code final-precheck}, {@code effective-contract}, {@code patches}, {@code last-pr-deviations} and
 * {@code run-completed}. Attempts, escalations, stops, review rounds and cost are reported, not judged.
 */
public final class BuildGrader {

    /**
     * @param workspace     the eval workspace (a git repo)
     * @param origin        the bare repo the branches were pushed to
     * @param maxPhases     0 grades every phase of the plan; n grades the first n (a smoke run)
     * @param finalPrecheck the saved result of the final forced precheck; null takes the newest forced one in the workspace
     * @param runsJson      the script's run log, for the cost and the failed runs; may be null
     * @param usage         extra usage files, one for each run; may be empty
     * @param runner        how git is started
     * @param now           the time written into the report
     * @param frontEnd      {@code cli} or {@code ui}: which front end made the commits. Only a {@code ui} commit may carry
     *                      {@code AI-Model-Reported} (m13)
     */
    public record Options(Path workspace, Path origin, int maxPhases, Path finalPrecheck, Path runsJson,
                          List<Path> usage, ProcessRunner runner, String now, String frontEnd) {

        /** A run of the CLI front end. */
        public Options(Path workspace, Path origin, int maxPhases, Path finalPrecheck, Path runsJson, List<Path> usage,
                       ProcessRunner runner, String now) {
            this(workspace, origin, maxPhases, finalPrecheck, runsJson, usage, runner, now, FRONT_CLI);
        }
    }

    public static final String FRONT_CLI = "cli";
    public static final String FRONT_UI = "ui";

    private static final Pattern PHASE_BRANCH = Pattern.compile("/p(\\d+)$");
    private static final Pattern TRAILER_FRAMEWORK = Pattern.compile("AI-Framework: aisdlc \\S+");
    private static final Pattern TRAILER_MODEL = Pattern.compile("AI-Model-(Configured|Reported): (\\S.*)");

    private final BuildKey key;
    private final Options o;
    private final GitRepo ws;
    private final GitRepo origin;
    private final String feature;
    private final JsonNode state;
    private final Map<String, List<GitRepo.Commit>> logCache = new HashMap<>();
    private PlanView plan;
    private int planPhases;
    private int phases;
    private boolean full;

    private BuildGrader(BuildKey key, Options o) {
        this.key = key;
        this.o = o;
        this.feature = key.feature;
        this.ws = new GitRepo(o.runner(), o.workspace());
        this.origin = o.origin() == null ? null : new GitRepo(o.runner(), o.origin());
        this.state = readState();
    }

    public static BuildResult grade(BuildKey key, Options options) {
        return new BuildGrader(key, options).run();
    }

    private BuildResult run() {
        findPlan();
        List<Check> checks = new ArrayList<>();
        checks.add(guard("branches", "Branches plan, p1 to pN exist, are stacked and pushed", this::branches));
        checks.add(guard("tasks-ticked", "Every task is ticked", this::tasksTicked));
        checks.add(guard("trailers", "Every task commit has the exact trailers", this::trailers));
        checks.add(guard("setup-commit", "The contract-setup commit has no AI trailer", this::setupCommit));
        checks.add(guard("reports", "Each branch has its audit report", this::reports));
        checks.add(guard("prs", "Each branch has a PR record and a PR file with the AI marker and the deviations", this::prs));
        checks.add(guard("final-precheck", "The final forced precheck is green against the effective contract", this::finalPrecheck));
        checks.add(guard("effective-contract", "The effective contract holds C1 and C5 and leaves C2 to C4 alone", this::effectiveContract));
        checks.add(guard("patches", "The patches of the design-side deviations are merged, and no others", this::patches));
        checks.add(guard("last-pr-deviations", "The last PR description lists all deviations with side and owner", this::lastPrDeviations));
        checks.add(guard("run-completed", "No stop, no failed run, and the feature is complete", this::runCompleted));
        return new BuildResult(feature, o.now(), o.workspace().toString(), phases, planPhases, o.maxPhases(), full, checks, info());
    }

    private Check guard(String id, String title, Supplier<Check> body) {
        try {
            return body.get();
        } catch (RuntimeException e) {
            return new Check(id, title, BuildResult.FAIL, "the check could not run: " + e.getMessage(), List.of());
        }
    }

    // ---- reading ----

    private JsonNode readState() {
        Path f = o.workspace().resolve(".aisdlc").resolve("local").resolve(feature + ".json");
        if (!Files.isRegularFile(f)) {
            return Json.parse("{}");
        }
        try {
            return Json.readTree(f);
        } catch (RuntimeException e) {
            return Json.parse("{}");
        }
    }

    private void findPlan() {
        int top = -1;
        for (String b : ws.branches()) {
            Matcher m = PHASE_BRANCH.matcher(b);
            if (b.startsWith(key.branchPrefix + "/" + feature + "/") && m.find()) {
                top = Math.max(top, Integer.parseInt(m.group(1)));
            }
        }
        String path = key.featurePath("plan.md");
        for (int n = top; n >= 0 && plan == null; n--) {
            Optional<String> text = ws.show(key.branch(n), path);
            if (text.isPresent()) {
                plan = PlanView.parse(text.get());
            }
        }
        if (plan == null) {
            Path file = o.workspace().resolve(path);
            if (Files.isRegularFile(file)) {
                plan = PlanView.parse(TextFiles.read(file));
            }
        }
        planPhases = plan == null ? 0 : plan.phases();
        phases = o.maxPhases() > 0 ? Math.min(planPhases, o.maxPhases()) : planPhases;
        full = o.maxPhases() <= 0 || o.maxPhases() >= planPhases;
    }

    private String top() {
        return key.branch(phases);
    }

    private Check noPlan(String id, String title) {
        return new Check(id, title, BuildResult.FAIL, "no plan.md with at least one phase was found on any feature branch", List.of());
    }

    private static Check result(String id, String title, List<String> problems, List<String> notes, String okDetail) {
        List<String> lines = new ArrayList<>();
        for (String p : problems) {
            lines.add("FAIL " + p);
        }
        lines.addAll(notes);
        if (problems.isEmpty()) {
            return new Check(id, title, BuildResult.PASS, okDetail, lines);
        }
        return new Check(id, title, BuildResult.FAIL, problems.size() + " problem(s); first: " + problems.get(0), lines);
    }

    private static String shortSha(String sha) {
        return sha == null ? "?" : sha.substring(0, Math.min(8, sha.length()));
    }

    // ---- 1. branches ----

    private Check branches() {
        String id = "branches";
        String title = "Branches plan, p1 to pN exist, are stacked and pushed";
        if (phases < 1) {
            return noPlan(id, title);
        }
        List<String> problems = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        if (origin == null) {
            problems.add("no origin repository was given, so the push cannot be checked");
        } else if (!origin.exists()) {
            problems.add("the origin repository does not exist: " + origin.dir());
        }
        for (int n = 0; n <= phases; n++) {
            String b = key.branch(n);
            Optional<String> local = ws.commitOf(b);
            if (local.isEmpty()) {
                problems.add("branch " + b + " does not exist in the workspace");
                continue;
            }
            notes.add(b + " at " + shortSha(local.get()));
            if (n > 0) {
                String below = key.branch(n - 1);
                Optional<String> base = ws.commitOf(below);
                if (base.isPresent()) {
                    if (!ws.isAncestor(base.get(), local.get())) {
                        problems.add(b + " is not based on " + below);
                    } else if (base.get().equals(local.get())) {
                        problems.add(b + " has no commit of its own beyond " + below);
                    }
                }
            }
            if (origin != null && origin.exists()) {
                Optional<String> remote = origin.commitOf(b);
                if (remote.isEmpty()) {
                    problems.add("branch " + b + " is not in origin");
                } else if (!remote.get().equals(local.get())) {
                    problems.add("origin has " + b + " at " + shortSha(remote.get()) + ", the workspace at " + shortSha(local.get()));
                }
            }
        }
        if (origin != null && origin.exists()) {
            for (String b : origin.branches()) {
                // Only feature branches are pushed (DD-15, layer 4). A smoke run grades fewer phases than the plan has, so any
                // branch under <prefix>/<feature>/ is fine.
                if (!b.equals(key.baseBranch) && !b.startsWith(key.branchPrefix + "/" + feature + "/")) {
                    problems.add("origin holds a branch that is not part of the feature: " + b);
                }
            }
        }
        return result(id, title, problems, notes, "branches plan to p" + phases + " are stacked and pushed");
    }

    // ---- 2. tasks ticked ----

    private Check tasksTicked() {
        String id = "tasks-ticked";
        String title = "Every task is ticked";
        if (plan == null || phases < 1) {
            return noPlan(id, title);
        }
        List<String> problems = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        int count = 0;
        for (PlanView.Task t : plan.tasks()) {
            if (t.phase() > phases) {
                continue;
            }
            count++;
            if (t.superseded()) {
                notes.add(t.id() + " is superseded");
                continue;
            }
            if (!t.ticked()) {
                problems.add(t.id() + " is not ticked (" + t.title() + ")");
                continue;
            }
            String status = state.path("work").path(t.id()).path("status").asText("");
            if (!status.isEmpty() && !Set.of("done", "by-hand", "partial").contains(status)) {
                problems.add(t.id() + " is ticked but the state says '" + status + "'");
            }
        }
        if (count == 0) {
            problems.add("the plan has no tasks");
        }
        return result(id, title, problems, notes, count + " task(s), all ticked or superseded");
    }

    // ---- 3. trailers ----

    private List<GitRepo.Commit> phaseCommits(int phase) {
        String range = key.branch(phase - 1) + ".." + key.branch(phase);
        return logCache.computeIfAbsent(range, ws::log);
    }

    private List<GitRepo.Commit> commitsOf(PlanView.Task t) {
        List<GitRepo.Commit> out = new ArrayList<>();
        for (GitRepo.Commit c : phaseCommits(t.phase())) {
            if (c.subject().startsWith(t.id() + ": ")) {
                out.add(c);
            }
        }
        return out;
    }

    private Check trailers() {
        String id = "trailers";
        String title = "Every task commit has the exact trailers";
        if (plan == null || phases < 1) {
            return noPlan(id, title);
        }
        List<String> problems = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        int checked = 0;
        for (PlanView.Task t : plan.tasks()) {
            if (t.phase() > phases || t.superseded() || t.contractSetup()) {
                continue;
            }
            List<GitRepo.Commit> mine = commitsOf(t);
            if (mine.isEmpty()) {
                problems.add(t.id() + ": no commit with the subject '" + t.id() + ": ...' between " + key.branch(t.phase() - 1)
                        + " and " + key.branch(t.phase()));
                continue;
            }
            for (GitRepo.Commit c : mine) {
                checked++;
                boolean violations = c.subject().endsWith(": contract violations");
                String expectedTask = violations ? t.id() + "-violations" : t.id();
                List<String> bad = trailerProblems(c.message(), expectedTask);
                if (bad.isEmpty()) {
                    notes.add(shortSha(c.sha()) + " " + c.subject() + " has the trailers (" + expectedTask + ")");
                } else {
                    for (String p : bad) {
                        problems.add(t.id() + " " + shortSha(c.sha()) + ": " + p);
                    }
                }
            }
        }
        if (checked == 0 && problems.isEmpty()) {
            problems.add("no agent task commit was found");
        }
        return result(id, title, problems, notes, checked + " commit(s) have exactly the six trailers");
    }

    /** The problems with a message's trailer block (the last paragraph): empty when it is exactly right. */
    List<String> trailerProblems(String message, String expectedTask) {
        List<String> problems = new ArrayList<>();
        List<String> lines = new ArrayList<>(List.of(message.replace("\r", "").split("\n", -1)));
        while (!lines.isEmpty() && lines.get(lines.size() - 1).isBlank()) {
            lines.remove(lines.size() - 1);
        }
        int blank = -1;
        for (int i = lines.size() - 1; i >= 0; i--) {
            if (lines.get(i).isBlank()) {
                blank = i;
                break;
            }
        }
        List<String> block = blank < 0 ? List.of() : lines.subList(blank + 1, lines.size());
        if (block.size() != 6) {
            problems.add("the trailer block has " + block.size() + " line(s), expected 6 after a blank line");
            return problems;
        }
        if (!block.get(0).equals("AI-Assisted: yes")) {
            problems.add("line 1 is '" + block.get(0) + "', expected 'AI-Assisted: yes'");
        }
        if (!block.get(1).equals("AI-Tool: " + key.tool)) {
            problems.add("line 2 is '" + block.get(1) + "', expected 'AI-Tool: " + key.tool + "'");
        }
        boolean agentOk = false;
        for (String a : key.agents) {
            agentOk |= block.get(2).equals("AI-Agent: " + a);
        }
        if (!agentOk) {
            problems.add("line 3 is '" + block.get(2) + "', expected 'AI-Agent: ' and one of " + key.agents);
        }
        Matcher model = TRAILER_MODEL.matcher(block.get(3));
        if (!model.matches()) {
            problems.add("line 4 is '" + block.get(3) + "', expected 'AI-Model-Configured: <model>'"
                    + " (or 'AI-Model-Reported: <model>' for a commit the UI made, O-86)");
        } else {
            // m13: the value is the tier model, and a reported model is the UI's alone
            String value = model.group(2).strip();
            if (!key.models.contains(value)) {
                problems.add("line 4 names the model '" + value + "', expected the tier model " + key.models);
            }
            if ("Reported".equals(model.group(1)) && !FRONT_UI.equals(o.frontEnd())) {
                problems.add("line 4 is 'AI-Model-Reported', which only the UI writes; this run is the " + o.frontEnd()
                        + " front end, so expected 'AI-Model-Configured: <model>'");
            }
        }
        if (!block.get(4).equals("AI-Task: " + expectedTask)) {
            problems.add("line 5 is '" + block.get(4) + "', expected 'AI-Task: " + expectedTask + "'");
        }
        if (!TRAILER_FRAMEWORK.matcher(block.get(5)).matches()) {
            problems.add("line 6 is '" + block.get(5) + "', expected 'AI-Framework: aisdlc <version>'");
        }
        return problems;
    }

    // ---- 4. contract-setup commit ----

    private Check setupCommit() {
        String id = "setup-commit";
        String title = "The contract-setup commit has no AI trailer";
        if (plan == null || phases < 1) {
            return noPlan(id, title);
        }
        List<String> problems = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        int found = 0;
        for (PlanView.Task t : plan.tasks()) {
            if (t.phase() > phases || t.superseded() || !t.contractSetup()) {
                continue;
            }
            List<GitRepo.Commit> mine = commitsOf(t);
            if (mine.isEmpty()) {
                problems.add(t.id() + ": no commit for the contract-setup task");
                continue;
            }
            for (GitRepo.Commit c : mine) {
                found++;
                boolean ai = false;
                for (String line : c.message().split("\n")) {
                    ai |= line.startsWith("AI-");
                }
                if (ai) {
                    problems.add(t.id() + " " + shortSha(c.sha()) + " carries an AI trailer, but the jar made it");
                } else {
                    notes.add(shortSha(c.sha()) + " " + c.subject() + " has no AI trailer");
                }
            }
        }
        if (found == 0 && problems.isEmpty()) {
            problems.add("the plan has no contract-setup task, so no setup commit exists");
        }
        return result(id, title, problems, notes, found + " setup commit(s), none with a trailer");
    }

    // ---- 5. reports ----

    private Check reports() {
        String id = "reports";
        String title = "Each branch has its audit report";
        if (phases < 1) {
            return noPlan(id, title);
        }
        List<String> problems = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        for (int n = 0; n <= phases; n++) {
            String b = key.branch(n);
            String path = key.featurePath("reports/" + key.shortName(n) + ".md");
            Optional<String> text = ws.show(b, path);
            if (text.isEmpty()) {
                problems.add(b + " has no " + path);
            } else if (text.get().isBlank() || !text.get().toLowerCase().contains("audit report")) {
                problems.add(path + " on " + b + " is empty or is not an audit report");
            } else {
                notes.add(b + ": " + path + " (" + text.get().split("\n").length + " lines)");
            }
        }
        return result(id, title, problems, notes, (phases + 1) + " audit report(s) found, one for each branch");
    }

    // ---- 6. PRs ----

    private JsonNode prEntry(String branch) {
        for (JsonNode p : state.path("prs")) {
            if (branch.equals(p.path("branch").asText())) {
                return p;
            }
        }
        return null;
    }

    private Path prFile(int n) {
        JsonNode e = prEntry(key.branch(n));
        String rel = e == null ? "" : e.path("file").asText("");
        if (rel.isBlank()) {
            rel = ".aisdlc/local/pr-" + feature + "-" + key.shortName(n) + ".md";
        }
        return o.workspace().resolve(rel);
    }

    private static String section(String text, String heading) {
        String[] lines = text.replace("\r", "").split("\n", -1);
        StringBuilder sb = new StringBuilder();
        boolean in = false;
        for (String line : lines) {
            if (line.startsWith("## ")) {
                if (in) {
                    break;
                }
                in = line.substring(3).strip().equalsIgnoreCase(heading);
                continue;
            }
            if (in) {
                sb.append(line).append('\n');
            }
        }
        return sb.toString().strip();
    }

    private Check prs() {
        String id = "prs";
        String title = "Each branch has a PR record and a PR file with the AI marker and the deviations";
        if (phases < 1) {
            return noPlan(id, title);
        }
        List<String> problems = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        Set<Integer> numbers = new LinkedHashSet<>();
        for (int n = 0; n <= phases; n++) {
            String b = key.branch(n);
            JsonNode e = prEntry(b);
            if (e == null) {
                problems.add(b + ": no PR record in the state");
            } else {
                JsonNode number = e.path("number");
                if (!number.isNumber() || number.asInt() <= 0) {
                    problems.add(b + ": the PR has no recorded number");
                } else if (!numbers.add(number.asInt())) {
                    problems.add(b + ": PR number " + number.asInt() + " is used twice");
                } else {
                    notes.add(b + ": PR " + number.asInt());
                }
                String expectedTarget = n == 0 ? key.baseBranch : key.branch(n - 1);
                String target = e.path("target").asText("");
                if (!target.equals(expectedTarget)) {
                    problems.add(b + ": the PR targets '" + target + "', expected '" + expectedTarget + "'");
                }
            }
            Path file = prFile(n);
            if (!Files.isRegularFile(file)) {
                problems.add(b + ": the PR file is missing (" + file.getFileName() + ")");
                continue;
            }
            String text = TextFiles.read(file);
            String first = text.strip().isEmpty() ? "" : text.strip().split("\n", 2)[0].strip();
            if (first.isEmpty()) {
                problems.add(b + ": the PR file has no title line");
            }
            boolean marker = false;
            for (String line : text.replace("\r", "").split("\n")) {
                marker |= line.strip().equals("AI-Assisted: yes");
            }
            if (!marker) {
                problems.add(b + ": the PR file has no 'AI-Assisted: yes' line");
            }
            String dev = section(text, "Contract deviations");
            if (dev.isEmpty() || dev.equalsIgnoreCase("none") || dev.equalsIgnoreCase("none.")) {
                problems.add(b + ": the PR file's 'Contract deviations' section is empty");
            }
        }
        return result(id, title, problems, notes, (phases + 1) + " PR(s) recorded, each with its file");
    }

    // ---- 7. final precheck ----

    private Path newestForcedPrecheck() {
        Path dir = o.workspace().resolve(".aisdlc").resolve("local").resolve("prechecks").resolve(feature);
        if (!Files.isDirectory(dir)) {
            return null;
        }
        List<Path> files = new ArrayList<>();
        try (Stream<Path> s = Files.list(dir)) {
            s.filter(p -> p.getFileName().toString().matches("PC-\\d+\\.json")).sorted().forEach(files::add);
        } catch (IOException e) {
            return null;
        }
        for (int i = files.size() - 1; i >= 0; i--) {
            try {
                if (Json.readTree(files.get(i)).path("forced").asBoolean(false)) {
                    return files.get(i);
                }
            } catch (RuntimeException e) {
                // not readable: skip it
            }
        }
        return null;
    }

    private Check finalPrecheck() {
        String id = "final-precheck";
        String title = "The final forced precheck is green against the effective contract";
        if (phases < 1) {
            return noPlan(id, title);
        }
        Path file = o.finalPrecheck() != null ? o.finalPrecheck() : newestForcedPrecheck();
        if (file == null || !Files.isRegularFile(file)) {
            return new Check(id, title, BuildResult.FAIL,
                    "no forced precheck result was found (run 'aisdlc precheck --force' on the top branch)", List.of());
        }
        JsonNode pc = Json.readTree(file);
        List<String> problems = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        notes.add("result file: " + file.getFileName());
        String result = pc.path("result").asText("");
        notes.add("result: " + result + ", branch " + pc.path("branch").asText("?") + ", head " + shortSha(pc.path("head").asText(null)));
        if (!"green".equals(result)) {
            String kind = pc.path("failure").path("kind").asText("");
            problems.add("the final precheck is '" + result + "'"
                    + (kind.isEmpty() ? "" : " (" + kind + ": " + pc.path("failure").path("summary").asText("") + ")"));
        }
        if (!pc.path("forced").asBoolean(false)) {
            problems.add("the precheck was not forced (--force), so it may be a reused result");
        }
        if (!pc.path("branch").asText("").equals(top())) {
            problems.add("the precheck ran on '" + pc.path("branch").asText("") + "', not on the top branch " + top());
        }
        Optional<String> tip = ws.commitOf(top());
        if (tip.isPresent() && !tip.get().equals(pc.path("head").asText(""))) {
            problems.add("the precheck ran at " + shortSha(pc.path("head").asText(null)) + ", the top branch is at " + shortSha(tip.get()));
        }
        JsonNode contract = pc.path("contract");
        int calls = contract.path("calls").asInt(0);
        notes.add("contract mode " + contract.path("mode").asText("?") + ", calls " + calls);
        if (calls <= 0) {
            problems.add("contract calls: " + calls + " (expected above 0)");
        }
        String cfile = contract.path("file").asText("").replace('\\', '/');
        String wanted = key.contractName + ".effective.yaml";
        if (!(cfile.equals(wanted) || cfile.endsWith("/" + wanted))) {
            problems.add("contract.file is '" + cfile + "', expected it to name " + wanted);
        }
        JsonNode violations = contract.path("violations");
        if (!violations.isArray()) {
            problems.add("contract.violations is missing");
        } else if (violations.size() > 0) {
            problems.add(violations.size() + " contract violation(s); first: "
                    + violations.get(0).path("message").asText(violations.get(0).asText()));
        } else {
            notes.add("0 violations");
        }
        for (String field : List.of("uncoveredOperations", "uncoveredResponses")) {
            JsonNode list = contract.path(field);
            if (!list.isArray()) {
                problems.add("contract." + field + " is missing (the coverage warnings must be listed)");
            } else {
                List<String> items = new ArrayList<>();
                for (JsonNode n : list) {
                    items.add(n.asText());
                }
                notes.add("coverage warnings, " + field + ": " + (items.isEmpty() ? "none" : String.join("; ", items)));
            }
        }
        return result(id, title, problems, notes, "green, " + calls + " contract call(s), 0 violations, file " + wanted);
    }

    // ---- 8. effective contract ----

    private Check effectiveContract() {
        String id = "effective-contract";
        String title = "The effective contract holds C1 and C5 and leaves C2 to C4 alone";
        if (phases < 1) {
            return noPlan(id, title);
        }
        Optional<String> text = ws.show(top(), key.effectiveFile());
        if (text.isEmpty()) {
            return new Check(id, title, BuildResult.FAIL, key.effectiveFile() + " is not on " + top(), List.of());
        }
        JsonNode root = Json.parseYaml(text.get());
        List<String> problems = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        for (BuildKey.EffectiveCheck c : key.effective) {
            JsonNode n = root.at(c.pointer());
            boolean missing = n.isMissingNode() || n.isNull();
            String label = (c.caseId().isEmpty() ? "" : c.caseId() + " ") + c.pointer() + " " + c.op()
                    + ("present".equals(c.op()) || "absent".equals(c.op()) ? "" : " " + c.value());
            boolean ok;
            switch (c.op()) {
                case "present" -> ok = !missing;
                case "absent" -> ok = missing;
                case "equals" -> ok = !missing && n.asText().equals(c.value());
                case "contains", "notContains" -> {
                    boolean has = false;
                    if (n.isArray()) {
                        for (JsonNode item : n) {
                            has |= item.asText().equals(c.value());
                        }
                    }
                    ok = n.isArray() && ("contains".equals(c.op()) ? has : !has);
                }
                default -> ok = false;
            }
            if (ok) {
                notes.add("ok   " + label);
            } else {
                problems.add(label + (missing ? " (not there)" : ""));
            }
        }
        return result(id, title, problems, notes, key.effective.size() + " check(s) of " + key.effectiveFile() + " hold");
    }

    // ---- 9. patches ----

    private Check patches() {
        String id = "patches";
        String title = "The patches of the design-side deviations are merged, and no others";
        if (phases < 1) {
            return noPlan(id, title);
        }
        Set<String> wantIds = new LinkedHashSet<>();
        for (BuildKey.Deviation d : key.deviations) {
            if (d.patch()) {
                wantIds.add(d.id());
            }
        }
        List<String> problems = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        Optional<String> patchText = ws.show(top(), key.featurePath("deviation-patches.yaml"));
        if (patchText.isEmpty()) {
            problems.add("deviation-patches.yaml is not on " + top());
        } else {
            Set<String> have = new LinkedHashSet<>();
            for (JsonNode p : Json.parseYaml(patchText.get()).path("patches")) {
                have.add(p.path("deviation").asText(""));
            }
            for (String w : wantIds) {
                if (!have.contains(w)) {
                    problems.add("deviation-patches.yaml has no patch for " + w);
                }
            }
            for (String h : have) {
                if (!wantIds.contains(h)) {
                    problems.add("deviation-patches.yaml has a patch for " + h + ", which the key does not expect");
                }
            }
            notes.add("patch file: " + have);
        }
        Optional<String> devText = ws.show(top(), "docs/aisdlc/contract/deviations.yaml");
        if (devText.isEmpty()) {
            problems.add("docs/aisdlc/contract/deviations.yaml is not on " + top());
        } else {
            JsonNode entries = Json.parseYaml(devText.get()).path("deviations");
            Set<String> active = new LinkedHashSet<>();
            entries.fields().forEachRemaining(e -> {
                String status = e.getValue().path("status").asText("active");
                if ("active".equals(status)) {
                    active.add(e.getKey());
                } else {
                    problems.add("deviations.yaml: " + e.getKey() + " has status '" + status + "'");
                }
            });
            for (String w : wantIds) {
                if (!active.contains(feature + "/" + w)) {
                    problems.add("deviations.yaml has no active entry " + feature + "/" + w);
                }
            }
            for (String a : active) {
                if (!wantIds.contains(a.substring(a.indexOf('/') + 1))) {
                    problems.add("deviations.yaml has an entry " + a + ", which the key does not expect");
                }
            }
            notes.add("deviations.yaml active: " + active);
        }
        return result(id, title, problems, notes, "patches for " + wantIds + " are merged, and no others");
    }

    // ---- 10. the last PR lists the deviations ----

    private Check lastPrDeviations() {
        String id = "last-pr-deviations";
        String title = "The last PR description lists all deviations with side and owner";
        if (phases < 1) {
            return noPlan(id, title);
        }
        Path file = prFile(phases);
        if (!Files.isRegularFile(file)) {
            return new Check(id, title, BuildResult.FAIL, "the last PR file is missing (" + file.getFileName() + ")", List.of());
        }
        String[] lines = TextFiles.read(file).replace("\r", "").split("\n");
        List<String> problems = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        for (BuildKey.Deviation d : key.deviations) {
            Pattern idPattern = Pattern.compile("(?<![A-Za-z0-9-])" + Pattern.quote(d.id()) + "(?![0-9])");
            boolean named = false;
            boolean complete = false;
            for (String line : lines) {
                if (!idPattern.matcher(line).find()) {
                    continue;
                }
                named = true;
                String low = line.toLowerCase();
                if (low.contains(d.side().toLowerCase()) && low.contains(d.owner().toLowerCase())) {
                    complete = true;
                    break;
                }
            }
            if (!named) {
                problems.add(d.id() + " (" + d.caseId() + ") is not in " + file.getFileName());
            } else if (!complete) {
                problems.add(d.id() + " (" + d.caseId() + ") is named, but no line also has its side '" + d.side()
                        + "' and its owner '" + d.owner() + "'");
            } else {
                notes.add("ok   " + d.id() + " " + d.side() + ", " + d.owner());
            }
        }
        return result(id, title, problems, notes, key.deviations.size() + " deviation(s) listed with side and owner");
    }

    // ---- 11. completion ----

    private Check runCompleted() {
        String id = "run-completed";
        String title = "No stop, no failed run, and the feature is complete";
        List<String> problems = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        state.path("work").fields().forEachRemaining(e -> {
            if ("stopped".equals(e.getValue().path("status").asText())) {
                problems.add("work " + e.getKey() + " stopped");
            }
        });
        if (o.runsJson() != null && Files.isRegularFile(o.runsJson())) {
            JsonNode log = Json.readTree(o.runsJson());
            for (JsonNode r : log.path("runs")) {
                String outcome = r.path("outcome").asText("");
                if (!outcome.isEmpty() && !outcome.equals("ok")) {
                    problems.add("run " + r.path("name").asText("?") + " ended: " + outcome);
                }
            }
            JsonNode halt = log.path("halted");
            if (halt.isTextual() && !halt.asText().isBlank()) {
                problems.add("the eval stopped: " + halt.asText());
            }
        }
        BuildCost.Summary cost = BuildCost.read(o.runsJson(), o.usage());
        if (cost != null && cost.failedRuns() > 0) {
            problems.add(cost.failedRuns() + " model run(s) ended with a non-zero exit code or a timeout");
        }
        if (!full) {
            return result(id, title, problems, notes, "no stop or failed run; the completion is not graded in a smoke run of "
                    + o.maxPhases() + " of " + planPhases + " phase(s)");
        }
        int stage = state.path("stage").asInt(0);
        // state schema 3 (slice 2, O-114): stage 12 is the retro and 13 is complete; a schema-2 state completed at 12
        int complete = state.path("schema").asInt(1) >= 3 ? 13 : 12;
        if (stage >= complete || state.path("completedAt").isTextual()) {
            notes.add("the feature is complete (stage " + stage + ")");
        } else {
            problems.add("the feature is at stage " + stage + ", not complete (stage " + complete + ")");
        }
        return result(id, title, problems, notes, "no stop, no failed run, the feature is complete");
    }

    // ---- information ----

    private Map<String, Object> info() {
        Map<String, Object> m = new LinkedHashMap<>();
        String escalationAgent = key.agents.size() > 1 ? key.agents.get(key.agents.size() - 1) : null;
        List<Object> work = new ArrayList<>();
        int attempts = 0;
        int failedAttempts = 0;
        int escalations = 0;
        int hand = 0;
        int stops = 0;
        List<String> ids = new ArrayList<>();
        state.path("work").fieldNames().forEachRemaining(ids::add);
        for (String wid : ids) {
            JsonNode w = state.path("work").path(wid);
            int a = 0;
            int failed = 0;
            boolean escalated = false;
            Set<String> agents = new LinkedHashSet<>();
            for (JsonNode at : w.path("attempts")) {
                a++;
                agents.add(at.path("agent").asText("?"));
                if (at.path("counted").asBoolean(false) && !"green".equals(at.path("result").asText())) {
                    failed++;
                }
                if (escalationAgent != null && escalationAgent.equals(at.path("agent").asText())) {
                    escalated = true;
                    escalations++;
                }
            }
            String status = w.path("status").asText("?");
            if ("by-hand".equals(status) || "partial".equals(status)) {
                hand++;
            }
            if ("stopped".equals(status)) {
                stops++;
            }
            attempts += a;
            failedAttempts += failed;
            Map<String, Object> t = new LinkedHashMap<>();
            t.put("work", wid);
            t.put("kind", w.path("kind").asText(""));
            t.put("status", status);
            t.put("attempts", a);
            t.put("failedAttempts", failed);
            t.put("escalated", escalated);
            t.put("agents", new ArrayList<>(agents));
            t.put("finishedBy", w.path("finishedBy").asText(""));
            work.add(t);
        }
        m.put("work", work);
        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("attempts", attempts);
        totals.put("failedAttempts", failedAttempts);
        totals.put("escalatedAttempts", escalations);
        totals.put("handTasks", hand);
        totals.put("stops", stops);
        totals.put("acceptedSkips", state.path("acceptedSkips").size());
        totals.put("overrides", state.path("overrides").size());
        totals.put("skippedStages", state.path("skipped").size());
        m.put("totals", totals);

        List<Object> review = new ArrayList<>();
        for (int n = 1; n <= phases; n++) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("phase", "P" + n);
            int rounds = -1;
            for (JsonNode p : state.path("phases")) {
                if (("P" + n).equals(p.path("id").asText())) {
                    rounds = p.path("review").path("rounds").asInt(0);
                }
            }
            int blocking = 0;
            int nonBlocking = 0;
            int open = 0;
            Optional<String> json = ws.show(key.branch(n), key.featurePath("reviews/p" + n + ".json"));
            if (json.isPresent()) {
                JsonNode doc = Json.parse(json.get());
                if (rounds < 0) {
                    rounds = doc.path("rounds").size();
                }
                for (JsonNode f : doc.path("findings")) {
                    if ("blocking".equals(f.path("severity").asText())) {
                        blocking++;
                    } else {
                        nonBlocking++;
                    }
                    if ("open".equals(f.path("status").asText())) {
                        open++;
                    }
                }
            }
            r.put("rounds", Math.max(rounds, 0));
            r.put("blockingFindings", blocking);
            r.put("nonBlockingFindings", nonBlocking);
            r.put("openFindings", open);
            review.add(r);
        }
        m.put("review", review);
        BuildCost.Summary cost = BuildCost.read(o.runsJson(), o.usage());
        m.put("cost", cost == null ? null : cost.toMap());
        return m;
    }
}
