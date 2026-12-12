package aisdlc.build.cli;

import aisdlc.build.RunObserver;
import aisdlc.core.Clock;
import aisdlc.core.Config;
import aisdlc.core.FeatureState;
import aisdlc.core.ProcessRunner;
import aisdlc.core.StateStore;
import aisdlc.ingest.FeatureResolver;
import aisdlc.ingest.cli.CommandBase;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.Function;
import picocli.CommandLine.Option;

/** Shared parts of {@code precheck} and {@code test}: the feature, the injected runner, clock and configuration, and the state marker. */
abstract class BuildCommandBase extends CommandBase {

    @Option(names = "--feature", paramLabel = "<feature>", description = "The feature (default: the only feature in .aisdlc/local).")
    String feature;

    protected final ProcessRunner runner;
    protected final Clock clock;
    protected final Function<Path, Config> configLoader;

    BuildCommandBase(ProcessRunner runner, Clock clock, Function<Path, Config> configLoader) {
        this.runner = runner;
        this.clock = clock;
        this.configLoader = configLoader;
    }

    protected String resolveFeature(Path root) {
        return FeatureResolver.resolve(root, feature);
    }

    /** The state, or null when the feature has none yet. */
    protected FeatureState readState(StateStore store, String f) {
        return store.exists(f) ? store.read(f) : null;
    }

    /** Sets the {@code mechanical} marker while a run goes, and clears it after (best effort: a marker problem never stops a build). */
    protected RunObserver marker(StateStore store, String f, boolean hasState) {
        if (!hasState) {
            return RunObserver.NONE;
        }
        return new RunObserver() {
            @Override
            public void started(String kind, String id, long pid) {
                try {
                    store.update(f, s -> {
                        FeatureState.Mechanical m = new FeatureState.Mechanical();
                        m.kind = kind;
                        m.id = id;
                        m.startedAt = clock.iso();
                        m.pid = pid;
                        s.mechanical = m;
                    });
                } catch (RuntimeException e) {
                    // best effort
                }
            }

            @Override
            public void finished(String kind, String id) {
                try {
                    store.update(f, s -> {
                        if (s.mechanical != null && id.equals(s.mechanical.id)) {
                            s.mechanical = null;
                        }
                    });
                } catch (RuntimeException e) {
                    // best effort
                }
            }
        };
    }

    /** The work item that is open now: the last one with status {@code open}, or null. */
    protected static String openWork(FeatureState s) {
        String found = null;
        if (s != null) {
            for (Map.Entry<String, FeatureState.Work> e : s.work.entrySet()) {
                if ("open".equals(e.getValue().status)) {
                    found = e.getKey();
                }
            }
        }
        return found;
    }
}
