package aisdlc.build;

import aisdlc.contract.EffectiveContract;
import aisdlc.contract.OpenApiModel;
import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.Config;
import aisdlc.core.Feature;
import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.Ids;
import aisdlc.core.Paths;
import aisdlc.core.ProcessRunner;
import aisdlc.core.TreeState;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * {@code precheck} (spec section 9): the full Maven check of the tree, recorded with its tree hash.
 *
 * <p>What it does, in order: hash the tree (9.2); reuse an earlier result for the same hash, command and contract mode
 * unless {@code force}; refuse a POM that adds repositories (DD-15); take the build lock (exit 3 when held); run the
 * wrapper from {@code precheck.command} with the output going to the log file and the listener; read the Surefire and
 * Failsafe reports and the contract calls; tell infrastructure failures from code failures (9.3); write
 * {@code .aisdlc/local/prechecks/<feature>/PC-nnnn.json}.
 *
 * <p>It never touches the state file, and never holds the state lock. The caller records the index entry
 * ({@link #index}) and, for a counted run, sets the {@code mechanical} marker (through a {@link RunObserver}).
 */
public final class PrecheckService {

    /** A reused result's report files are compared with the run's start minus this much (clock and file-time slack). */
    private static final long REPORT_SLACK_SECONDS = 5;
    private static final int REUSE_WINDOW = 50;

    /**
     * What a call gave. {@code reused}: the result is an earlier one for the same tree (nothing ran).
     * {@code countedNow}: this call is the one that counts for the attempt, either a new counted run or an earlier
     * uncounted result that a counted request has just claimed. When {@code reused} and not {@code countedNow} and
     * the result is counted, it was counted for the attempt named in {@code result.work} and {@code result.attempt}
     * earlier; the caller decides what that means for its own attempt.
     */
    public record Outcome(PrecheckResult result, boolean reused, boolean countedNow) {
    }

    private final Path root;
    private final Paths paths;
    private final Config config;
    private final Clock clock;
    private final BuildStore store;
    private final MavenBuild maven;
    private final TreeState tree;

    public PrecheckService(Path repoRoot, Config config, ProcessRunner runner, Clock clock) {
        this(repoRoot, config, runner, clock, MavenBuild.isWindows());
    }

    PrecheckService(Path repoRoot, Config config, ProcessRunner runner, Clock clock, boolean windows) {
        this.root = repoRoot.toAbsolutePath().normalize();
        this.paths = new Paths(root);
        this.config = config;
        this.clock = clock;
        this.store = new BuildStore(paths);
        this.maven = new MavenBuild(root, config, runner, clock, windows);
        this.tree = new TreeState(root);
    }

    public BuildStore store() {
        return store;
    }

    /** The tree hash of the feature (spec 9.2). */
    public String treeHash(String feature) {
        return tree.hash(feature);
    }

    /** The newest precheck result recorded for this tree hash, whatever its outcome. */
    public Optional<PrecheckResult> findOnTree(String feature, String treeHash) {
        for (PrecheckResult r : store.recentPrechecks(Feature.require(feature), REUSE_WINDOW)) {
            if (treeHash.equals(r.treeHash)) {
                return Optional.of(r);
            }
        }
        return Optional.empty();
    }

    /** Adds the result to the state's index, or replaces its entry when it is there already. */
    public static void index(FeatureState state, PrecheckResult r) {
        for (int i = 0; i < state.prechecks.size(); i++) {
            if (r.id.equals(state.prechecks.get(i).id)) {
                state.prechecks.set(i, r.toIndexEntry());
                return;
            }
        }
        state.addPrecheck(r.toIndexEntry());
    }

    public Outcome run(PrecheckRequest req) {
        String feature = Feature.require(req.feature);
        String mode = contractMode();
        List<String> template = config.getStringList("precheck.command");
        if (template.isEmpty()) {
            throw AisdlcException.usage("config key precheck.command is empty");
        }
        MavenBuild.requireWrapperCommand("precheck.command", template);
        int timeoutMinutes = config.getInt("precheck.timeoutMinutes", 30);
        List<String> logical = maven.logicalCommand(template, null);
        Git git = tree.git();
        String treeHash = tree.hash(feature);
        if (!req.force) {
            Optional<Outcome> reused = reuse(req, feature, treeHash, logical, mode);
            if (reused.isPresent()) {
                return reused.get();
            }
        }
        String branch = git.currentBranch();
        String head = git.headCommit();
        try (BuildLock lock = BuildLock.acquire(paths.buildLock())) {
            String id = store.nextPrecheckId(feature);
            PrecheckResult r = new PrecheckResult();
            r.id = id;
            r.at = clock.iso();
            r.feature = feature;
            r.branch = branch;
            r.head = head;
            r.treeHash = treeHash;
            r.by = req.by;
            r.counted = req.counted();
            r.work = req.work;
            r.attempt = req.attempt;
            r.step = req.step;
            r.forced = req.force;
            r.maven.command = logical;
            r.contract.mode = mode;

            PomChecks.Findings pom = PomChecks.check(root, git, req.startCommit != null ? req.startCommit : head);
            r.pom.addedRepositories = new ArrayList<>(pom.addedRepositories());
            r.pom.testConfigChanges = new ArrayList<>(pom.testConfigChanges());
            if (!pom.addedRepositories().isEmpty()) {
                // DD-15: Maven stays on the mirror, so the build is not even started
                r.maven.exitCode = -1;
                r.result = PrecheckResult.RED;
                r.failure = new PrecheckResult.Failure("pom-repository",
                        "a pom.xml adds " + pom.addedRepositories().size() + " repositories; Maven must stay on the mirror",
                        String.join("\n", pom.addedRepositories()));
                store.write(r);
                return new Outcome(r, false, r.counted);
            }
            List<String> effective = !mode.equals("off") && req.contractName != null
                    ? new EffectiveContract(root, clock, config).verify() : List.of();
            if (!effective.isEmpty()) {
                // review finding A19: the tests would validate against a contract the jar did not generate
                r.maven.exitCode = -1;
                r.result = PrecheckResult.RED;
                r.failure = new PrecheckResult.Failure("effective-contract",
                        "the effective contract is not the one the jar generates: " + effective.get(0), String.join("\n", effective));
                store.write(r);
                return new Outcome(r, false, r.counted);
            }
            runMaven(req, r, template, timeoutMinutes, mode, pom);
            store.write(r);
            return new Outcome(r, false, r.counted);
        }
    }

    // ---- reuse (9.2) ----

    private Optional<Outcome> reuse(PrecheckRequest req, String feature, String treeHash, List<String> logical, String mode) {
        for (PrecheckResult r : store.recentPrechecks(feature, REUSE_WINDOW)) {
            if (!treeHash.equals(r.treeHash) || r.infrastructure() || !logical.equals(r.maven.command)
                    || !mode.equals(r.contract.mode)) {
                continue;
            }
            boolean changed = reevaluate(r, req.acceptedSkips);
            boolean claimed = false;
            if (req.counted() && !r.counted) {
                // an uncounted result (run by hand) is the attempt's check: it counts now, once
                r.by = req.by;
                r.counted = true;
                r.work = req.work;
                r.attempt = req.attempt;
                r.step = req.step;
                claimed = true;
                changed = true;
            }
            if (changed) {
                store.write(r);
            }
            return Optional.of(new Outcome(r, true, claimed));
        }
        return Optional.empty();
    }

    /**
     * Applies the accepted skips to a result that is red only for skipped tests, missing tests or test-configuration
     * changes: when everything is accepted now, it becomes green (spec 8.5, item 5). Returns true when it changed.
     */
    private static boolean reevaluate(PrecheckResult r, List<FeatureState.AcceptedSkip> accepted) {
        if (!r.redOnlyForAcceptance()) {
            return false;
        }
        PrecheckResult.Failure f = ReportChecks.evaluate(r.tests.skippedTests, r.tests.missingTests, r.pom.testConfigChanges, accepted);
        if (f == null) {
            r.result = PrecheckResult.GREEN;
            r.failure = null;
            return true;
        }
        if (!f.kind.equals(r.failure.kind) || !f.items.equals(r.failure.items)) {
            r.failure = f;
            return true;
        }
        return false;
    }

    /**
     * Re-reads the accepted skips for a stored result and writes it back: after the developer accepted the items, a
     * result that was red only for them becomes green. Returns the (possibly changed) result.
     */
    public PrecheckResult applyAcceptances(String feature, String id, List<FeatureState.AcceptedSkip> accepted) {
        PrecheckResult r = store.precheck(Feature.require(feature), id)
                .orElseThrow(() -> AisdlcException.usage("no precheck result " + id + " for feature " + feature));
        if (reevaluate(r, accepted)) {
            store.write(r);
        }
        return r;
    }

    // ---- the run ----

    private void runMaven(PrecheckRequest req, PrecheckResult r, List<String> template, int timeoutMinutes, String mode,
                          PomChecks.Findings pom) {
        boolean contractOn = !mode.equals("off");
        if (contractOn) {
            ContractCalls.clean(root);
        }
        Instant startedAt = clock.now();
        MavenBuild.Run run = maven.run("precheck", r.feature, r.id, template, null, timeoutMinutes, req.listener, req.observer);
        r.maven.javaHome = run.javaHome();
        if (!run.started()) {
            r.maven.exitCode = -1;
            r.result = PrecheckResult.INFRASTRUCTURE;
            r.failure = new PrecheckResult.Failure("wrapper", run.problem(), "");
            if (run.log() != null && Files.exists(run.log())) {
                r.maven.log = paths.rel(run.log());
            }
            return;
        }
        ProcessRunner.Result pr = run.result();
        r.maven.exitCode = pr.exitCode();
        r.maven.durationMs = pr.durationMs();
        r.maven.log = Files.exists(run.log()) ? paths.rel(run.log()) : null;
        if (r.maven.log == null) {
            r.warnings.add("Maven wrote no log file");
        }

        SurefireReports.Report report = SurefireReports.read(root, startedAt.minusSeconds(REPORT_SLACK_SECONDS));
        fillTests(r, report);
        ContractCalls.Analysis calls = contractOn ? contractSection(req, r, mode) : null;
        String serviceMode = ContractCalls.serviceMode(root);
        // 'report' fails nothing either, so it is as good as 'off' (a service with an older base class keeps it)
        if (serviceMode != null && !serviceMode.equals(mode) && !(mode.equals("off") && serviceMode.equals("report"))) {
            r.warnings.add("the service's aisdlc-contract.properties says contract.mode=" + serviceMode
                    + " but contract.tests is " + mode + "; the build and the pipeline will behave differently. "
                    + "`aisdlc contract setup` writes the setting into that file");
        }
        // Review finding A4: a green build that wrote no report (tests switched off) still has missing tests, so a run with
        // fewer tests is red until accepted and never becomes the baseline without that acceptance.
        if (pr.ok() || report.files() > 0) {
            r.tests.missingTests = missingTests(r, report);
        }

        List<String> failing = report.failing().stream().map(SurefireReports.Case::id).toList();
        if (pr.ok()) {
            judgeGreenBuild(req, r, failing, mode, calls);
            return;
        }
        LogScan scan = LogScan.scan(run.log());
        boolean allContract = calls != null && !failing.isEmpty()
                && failing.stream().allMatch(f -> calls.invalidTests().stream().anyMatch(t -> sameTest(f, t)));
        LogVerdict v = LogVerdict.classify(scan, pr.timedOut(), timeoutMinutes, pom.pomChanged(), failing, allContract);
        r.result = v.result();
        r.failure = new PrecheckResult.Failure(v.kind(), v.summary(), failureExcerpt(report, scan, v.kind()));
    }

    /** Exit 0: still red when a test failed behind a {@code testFailureIgnore}, or a skipped, missing or switched-off test is not accepted. */
    private void judgeGreenBuild(PrecheckRequest req, PrecheckResult r, List<String> failing, String mode, ContractCalls.Analysis calls) {
        if (!failing.isEmpty()) {
            r.result = PrecheckResult.RED;
            r.failure = new PrecheckResult.Failure("test", failing.size() + " tests failed although Maven exited 0: "
                    + String.join(", ", failing.subList(0, Math.min(3, failing.size()))), testExcerpt(r));
            return;
        }
        if (mode.equals("on") && calls != null && !calls.violations().isEmpty()) {
            r.result = PrecheckResult.RED;
            r.failure = new PrecheckResult.Failure("contract", calls.violations().size()
                    + " contract violations were recorded although the tests passed (mode on)", violationExcerpt(calls));
            return;
        }
        PrecheckResult.Failure f = ReportChecks.evaluate(r.tests.skippedTests, r.tests.missingTests, r.pom.testConfigChanges,
                req.acceptedSkips);
        if (f != null) {
            r.result = PrecheckResult.RED;
            r.failure = f;
            return;
        }
        r.result = PrecheckResult.GREEN;
        if (r.tests.run == 0) {
            r.warnings.add("no test ran: the build is green but nothing was tested");
        }
    }

    private static void fillTests(PrecheckResult r, SurefireReports.Report report) {
        r.tests.run = report.run();
        r.tests.failed = (int) report.count(TestRunResult.FAILED);
        r.tests.errors = (int) report.count(TestRunResult.ERROR);
        r.tests.skipped = (int) report.count(TestRunResult.SKIPPED);
        r.tests.passed = new ArrayList<>(report.withStatus(TestRunResult.PASSED).stream().map(SurefireReports.Case::id).toList());
        for (SurefireReports.Case c : report.failing()) {
            r.tests.failedTests.add(new PrecheckResult.FailedTest(c.id(), c.message()));
        }
        r.tests.skippedTests = new ArrayList<>(report.withStatus(TestRunResult.SKIPPED).stream().map(SurefireReports.Case::id).toList());
    }

    // ---- contract (9.4) ----

    private ContractCalls.Analysis contractSection(PrecheckRequest req, PrecheckResult r, String mode) {
        if (req.contractName == null) {
            return null;
        }
        Path effective = paths.effectiveContract(req.contractName);
        r.contract.file = paths.rel(effective);
        if (!Files.isRegularFile(effective)) {
            r.warnings.add("the effective contract " + r.contract.file + " does not exist; run `aisdlc contract effective`");
            return null;
        }
        // the file is the jar's own here (checked before Maven ran); it may have been generated again since the state
        // recorded it, for another feature's patches, so a different hash only warns. Line endings alone are no change.
        if (req.expectedEffectiveSha256 != null && !req.expectedEffectiveSha256.equals(Ids.sha256(effective))
                && !req.expectedEffectiveSha256.equals(Ids.sha256(aisdlc.core.TextFiles.normalizeNewlines(
                        aisdlc.core.TextFiles.read(effective))))) {
            r.warnings.add("the effective contract changed since the state recorded it (effectiveSha256 differs); "
                    + "run `aisdlc contract effective`");
        }
        OpenApiModel model;
        try {
            model = OpenApiModel.load(effective);
        } catch (AisdlcException e) {
            r.warnings.add("the effective contract cannot be read: " + e.getMessage());
            return null;
        }
        List<ContractCalls.Call> calls = ContractCalls.read(root);
        ContractCalls.Analysis a = ContractCalls.analyze(model, calls);
        r.contract.calls = a.calls();
        r.contract.violations = new ArrayList<>(a.violations());
        r.contract.uncoveredOperations = new ArrayList<>(a.uncoveredOperations());
        r.contract.uncoveredResponses = new ArrayList<>(a.uncoveredResponses());
        if (a.calls() == 0) {
            r.warnings.add("no contract calls were recorded; the contract tests did not run, or the service has no contract-test setup");
        }
        if (!a.unmatched().isEmpty()) {
            r.warnings.add("calls that match no operation of the effective contract: " + String.join(", ", a.unmatched()));
        }
        if (mode.equals("report") && !a.violations().isEmpty()) {
            r.warnings.add(a.violations().size() + " contract violations recorded in report mode (they do not fail the build)");
        }
        return a;
    }

    /** The recorder may name a test with another package prefix or a trailing {@code ()}: compare {@code Class#method}. */
    private static boolean sameTest(String surefireId, String recorded) {
        return simple(surefireId).equals(simple(recorded));
    }

    private static String simple(String id) {
        String t = id.replaceFirst("\\(\\)$", "");
        int h = t.indexOf('#');
        if (h < 0) {
            return t;
        }
        String cls = t.substring(0, h);
        return cls.substring(cls.lastIndexOf('.') + 1) + t.substring(h);
    }

    // ---- missing tests (9.4) ----

    private List<String> missingTests(PrecheckResult r, SurefireReports.Report report) {
        Optional<PrecheckResult> prev = lastGreenOnBranch(r);
        if (prev.isEmpty()) {
            return new ArrayList<>();
        }
        Set<String> now = new HashSet<>();
        report.cases().forEach(c -> now.add(c.id()));
        Set<String> missing = new LinkedHashSet<>();
        for (String t : prev.get().tests.passed) {
            if (!now.contains(t)) {
                missing.add(t);
            }
        }
        return new ArrayList<>(missing);
    }

    /** The newest green result on this branch whose commit is an ancestor of HEAD (or HEAD itself). */
    private Optional<PrecheckResult> lastGreenOnBranch(PrecheckResult current) {
        Git git = tree.git();
        for (PrecheckResult p : store.recentPrechecks(current.feature, REUSE_WINDOW)) {
            if (p.id.equals(current.id) || !p.green() || p.head == null || !p.branch.equals(current.branch)) {
                continue;
            }
            if (git.exec("merge-base", "--is-ancestor", p.head, "HEAD").exitCode() == 0) {
                return Optional.of(p);
            }
        }
        return Optional.empty();
    }

    // ---- excerpts ----

    private static String failureExcerpt(SurefireReports.Report report, LogScan scan, String kind) {
        if (kind.equals("test") || kind.equals("contract")) {
            List<SurefireReports.Case> failing = report.failing();
            if (!failing.isEmpty()) {
                List<String> lines = new ArrayList<>();
                for (SurefireReports.Case c : failing) {
                    lines.add(c.id() + (c.message() == null ? "" : ": " + c.message()));
                }
                return String.join("\n", lines.size() > LogScan.MAX_ERROR_LINES ? lines.subList(0, LogScan.MAX_ERROR_LINES) : lines);
            }
        }
        return scan.excerpt();
    }

    private static String testExcerpt(PrecheckResult r) {
        List<String> lines = new ArrayList<>();
        for (PrecheckResult.FailedTest t : r.tests.failedTests) {
            lines.add(t.id + (t.message == null ? "" : ": " + t.message));
        }
        return String.join("\n", lines.size() > LogScan.MAX_ERROR_LINES ? lines.subList(0, LogScan.MAX_ERROR_LINES) : lines);
    }

    private static String violationExcerpt(ContractCalls.Analysis a) {
        List<String> lines = new ArrayList<>();
        for (PrecheckResult.Violation v : a.violations()) {
            lines.add(v.operation + " -> " + v.status + (v.test == null ? "" : " (" + v.test + ")") + ": " + v.message);
        }
        return String.join("\n", lines.size() > LogScan.MAX_ERROR_LINES ? lines.subList(0, LogScan.MAX_ERROR_LINES) : lines);
    }

    private String contractMode() {
        String m = config.getString("contract.tests", "on").trim().toLowerCase(java.util.Locale.ROOT);
        return switch (m) {
            case "on", "report", "off" -> m;
            default -> throw AisdlcException.usage("config key contract.tests must be on, report or off, found: " + m);
        };
    }
}
