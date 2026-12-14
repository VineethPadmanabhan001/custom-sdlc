package aisdlc.build;

import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.Config;
import aisdlc.core.Feature;
import aisdlc.core.Paths;
import aisdlc.core.ProcessRunner;
import aisdlc.core.TreeState;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

/**
 * {@code aisdlc test [<selector>] [--expect-fail]} (spec 9.6): runs {@code test.command} with the selector in Surefire
 * {@code -Dtest} syntax (with no selector the {@code -Dtest} argument is left out), takes the build lock, and writes
 * {@code .aisdlc/local/tests/<feature>/T-nnnn.json} and a log. A test run is never counted. It does not touch the state.
 */
public final class TestService {

    /**
     * The failure kind of a run whose selector ran no test: red, but not a failing test, so it is neither green evidence
     * nor a red run for {@code --expect-fail}.
     */
    public static final String NO_TESTS = "no-tests";

    private static final int MAX_PASSED_RECORDED = 500;
    private static final long REPORT_SLACK_SECONDS = 5;

    private final Path root;
    private final Paths paths;
    private final Config config;
    private final Clock clock;
    private final BuildStore store;
    private final MavenBuild maven;
    private final TreeState tree;

    public TestService(Path repoRoot, Config config, ProcessRunner runner, Clock clock) {
        this(repoRoot, config, runner, clock, MavenBuild.isWindows());
    }

    TestService(Path repoRoot, Config config, ProcessRunner runner, Clock clock, boolean windows) {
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

    public TestRunResult run(TestRequest req) {
        String feature = Feature.require(req.feature);
        String selector = MavenBuild.requireSelector(req.selector);
        List<String> template = config.getStringList("test.command");
        if (template.isEmpty()) {
            throw AisdlcException.usage("config key test.command is empty");
        }
        MavenBuild.requireWrapperCommand("test.command", template);
        int timeoutMinutes = config.getInt("test.timeoutMinutes", 15);
        String treeHash = tree.hash(feature);
        try (BuildLock lock = BuildLock.acquire(paths.buildLock())) {
            TestRunResult r = new TestRunResult();
            r.id = store.nextTestId(feature);
            r.at = clock.iso();
            r.selector = selector;
            r.expectFail = req.expectFail;
            r.treeHash = treeHash;
            r.branch = tree.git().currentBranch();
            r.work = req.work;
            r.step = req.step;

            Instant startedAt = clock.now();
            MavenBuild.Run run = maven.run("test", feature, r.id, template, selector, timeoutMinutes, req.listener, req.observer);
            if (!run.started()) {
                r.result = PrecheckResult.INFRASTRUCTURE;
                r.failure = new PrecheckResult.Failure("wrapper", run.problem(), "");
                store.write(feature, r);
                return r;
            }
            ProcessRunner.Result pr = run.result();
            r.durationMs = pr.durationMs();
            r.log = Files.exists(run.log()) ? paths.rel(run.log()) : null;
            SurefireReports.Report report = SurefireReports.read(root, startedAt.minusSeconds(REPORT_SLACK_SECONDS));
            int passed = 0;
            for (SurefireReports.Case c : report.cases()) {
                if (c.status().equals(TestRunResult.PASSED) && ++passed > MAX_PASSED_RECORDED) {
                    continue;
                }
                r.tests.add(new TestRunResult.TestCase(c.id(), c.status(), c.message()));
            }
            List<String> failing = report.failing().stream().map(SurefireReports.Case::id).toList();
            if (pr.ok() && failing.isEmpty() && selector != null && report.count(TestRunResult.PASSED) == 0) {
                // Review finding A22: a selector that ran no test proves nothing, so it is never green
                r.result = PrecheckResult.RED;
                r.failure = new PrecheckResult.Failure(NO_TESTS, "no test ran for the selector " + selector
                        + (report.run() > 0 ? " (every test it matched was skipped)" : "")
                        + "; check its spelling, and that the test still exists and is not disabled", "");
            } else if (pr.ok() && failing.isEmpty()) {
                r.result = PrecheckResult.GREEN;
            } else {
                LogScan scan = pr.ok() ? LogScan.scan(List.<String>of()) : LogScan.scan(run.log());
                LogVerdict v = pr.ok()
                        ? new LogVerdict(PrecheckResult.RED, "test", failing.size() + " tests failed although Maven exited 0")
                        : LogVerdict.classify(scan, pr.timedOut(), timeoutMinutes, false, failing, false);
                r.result = v.result();
                r.failure = new PrecheckResult.Failure(v.kind(), v.summary(), excerpt(report, scan));
            }
            if (req.expectFail && r.green()) {
                String w = "the test passed although it was expected to fail; it probably does not test the change (R-6)";
                r.warning = r.warning == null ? w : r.warning + "; " + w;
            }
            store.write(feature, r);
            return r;
        }
    }

    private static String excerpt(SurefireReports.Report report, LogScan scan) {
        List<SurefireReports.Case> failing = report.failing();
        if (failing.isEmpty()) {
            return scan.excerpt();
        }
        List<String> lines = new java.util.ArrayList<>();
        for (SurefireReports.Case c : failing) {
            lines.add(c.id() + (c.message() == null ? "" : ": " + c.message()));
        }
        return String.join("\n", lines.size() > LogScan.MAX_ERROR_LINES ? lines.subList(0, LogScan.MAX_ERROR_LINES) : lines);
    }
}
