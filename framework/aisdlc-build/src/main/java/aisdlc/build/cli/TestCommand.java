package aisdlc.build.cli;

import aisdlc.build.ResultText;
import aisdlc.build.TestRequest;
import aisdlc.build.TestRunResult;
import aisdlc.build.TestService;
import aisdlc.core.Clock;
import aisdlc.core.Config;
import aisdlc.core.FeatureState;
import aisdlc.core.ProcessRunner;
import aisdlc.core.StateStore;
import java.nio.file.Path;
import java.util.function.Function;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

/**
 * {@code aisdlc test [<selector>] [--expect-fail]} (spec 9.6): runs chosen tests, never counted. With
 * {@code --expect-fail} a red run is recorded in the open task's {@code redRuns} and exits 0; a green run warns that
 * the test probably does not test the change (R-6) and exits 1.
 */
@Command(name = "test", description = "Run chosen tests (Surefire -Dtest syntax) and record the run. Never counted.")
public class TestCommand extends BuildCommandBase {

    @Parameters(index = "0", arity = "0..1", paramLabel = "<selector>",
            description = "Class, Class#method or a pattern (Surefire -Dtest syntax); none runs all unit tests.")
    String selector;

    @Option(names = "--expect-fail", description = "The test-first red step: a red run is recorded as evidence, a green one warns.")
    boolean expectFail;

    public TestCommand() {
        this(ProcessRunner.system(), Clock.system(), Config::load);
    }

    /** For tests: own process runner, clock and configuration. */
    public TestCommand(ProcessRunner runner, Clock clock, Function<Path, Config> configLoader) {
        super(runner, clock, configLoader);
    }

    @Override
    protected int run() {
        Path root = repoRoot();
        String f = resolveFeature(root);
        Config cfg = configLoader.apply(root);
        StateStore store = new StateStore(root, clock);
        FeatureState state = readState(store, f);
        String work = openWork(state);
        String step = state == null || state.openStep == null ? null : state.openStep.id;
        TestRunResult r = new TestService(root, cfg, runner, clock).run(TestRequest.of(f).selector(selector)
                .expectFail(expectFail).context(work, step).observer(marker(store, f, state != null)));
        boolean recorded = false;
        // a selector that ran no test is red, but it is not the failing test the red step needs (A22)
        boolean redRun = r.red() && (r.failure == null || !TestService.NO_TESTS.equals(r.failure.kind));
        if (expectFail && redRun && work != null) {
            store.update(f, s -> {
                FeatureState.Work w = s.work.get(work);
                if (w != null && !w.redRuns.contains(r.id)) {
                    w.redRuns.add(r.id);
                }
            });
            recorded = true;
        }
        if (json) {
            printJson(r);
        } else {
            ResultText.test(r).forEach(this::println);
            if (expectFail && redRun) {
                println(recorded ? "recorded as a red run of " + work + " (evidence for the report)"
                        : "red as expected, but no task is open: nothing recorded");
            }
        }
        if (expectFail) {
            return redRun ? 0 : 1;
        }
        return r.green() ? 0 : 1;
    }
}
