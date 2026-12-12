package aisdlc.build.cli;

import aisdlc.build.PrecheckRequest;
import aisdlc.build.PrecheckResult;
import aisdlc.build.PrecheckService;
import aisdlc.build.ResultText;
import aisdlc.core.Clock;
import aisdlc.core.Config;
import aisdlc.core.FeatureState;
import aisdlc.core.ProcessRunner;
import aisdlc.core.StateStore;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.Function;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * {@code aisdlc precheck [--force]} (spec section 9): the full Maven check of the tree, recorded with its tree hash.
 * Exit 0 when green, 1 when red or infrastructure, 3 when refused (the build lock is held). A run typed by a person is
 * recorded with {@code counted: false}; with a pending check open (precheck.inStep false, 9.7) it fulfils the check
 * and counts ({@code by: pending-check}). {@code --force} (human only) runs again on an unchanged tree.
 */
@Command(name = "precheck", description = "Run the full Maven check (build, unit and contract tests) and record the result.")
public class PrecheckCommand extends BuildCommandBase {

    @Option(names = "--force", description = "Run again on an unchanged tree (human only); the new result replaces the earlier one.")
    boolean force;

    public PrecheckCommand() {
        this(ProcessRunner.system(), Clock.system(), Config::load);
    }

    /** For tests: own process runner, clock and configuration. */
    public PrecheckCommand(ProcessRunner runner, Clock clock, Function<Path, Config> configLoader) {
        super(runner, clock, configLoader);
    }

    @Override
    protected int run() {
        Path root = repoRoot();
        String f = resolveFeature(root);
        Config cfg = configLoader.apply(root);
        StateStore store = new StateStore(root, clock);
        FeatureState state = readState(store, f);
        PrecheckService service = new PrecheckService(root, cfg, runner, clock);
        PrecheckRequest req = PrecheckRequest.of(f).force(force).observer(marker(store, f, state != null));
        if (state != null) {
            req.state(state);
            pendingCheck(state, service, f).ifPresent(p -> req.by(PrecheckResult.BY_PENDING_CHECK).forAttempt(p.work, p.attempt, p.step));
        }
        PrecheckService.Outcome out = service.run(req);
        PrecheckResult r = out.result();
        if (state != null && (!out.reused() || out.countedNow())) {
            store.update(f, s -> PrecheckService.index(s, r));
        }
        if (json) {
            ObjectNode n = aisdlc.core.Json.mapper().valueToTree(r);
            n.put("reused", out.reused());
            n.put("countedNow", out.countedNow());
            printJson(n);
        } else {
            ResultText.precheck(r, out.reused(), out.countedNow()).forEach(this::println);
        }
        return r.green() ? 0 : 1;
    }

    private record Pending(String work, int attempt, String step) {
    }

    /**
     * The one open work item with a {@code pendingCheck} whose tree (when the check names it, key {@code treeHash}) is
     * the current tree. The shape of {@code pendingCheck} belongs to the engine (WP17/WP19); only {@code treeHash} is read.
     */
    private java.util.Optional<Pending> pendingCheck(FeatureState state, PrecheckService service, String feature) {
        String found = null;
        for (Map.Entry<String, FeatureState.Work> e : state.work.entrySet()) {
            if ("open".equals(e.getValue().status) && e.getValue().pendingCheck != null) {
                if (found != null) {
                    return java.util.Optional.empty();
                }
                found = e.getKey();
            }
        }
        if (found == null) {
            return java.util.Optional.empty();
        }
        FeatureState.Work w = state.work.get(found);
        Object hash = w.pendingCheck.get("treeHash");
        if (hash != null && !String.valueOf(hash).equals(service.treeHash(feature))) {
            return java.util.Optional.empty();
        }
        FeatureState.Attempt last = w.attempts.isEmpty() ? null : w.attempts.get(w.attempts.size() - 1);
        return java.util.Optional.of(new Pending(found, last == null ? 1 : last.n, last == null ? null : last.step));
    }
}
