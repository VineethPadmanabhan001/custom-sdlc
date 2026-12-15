package aisdlc.ui.web.timeline;

import aisdlc.build.PrecheckResult;
import aisdlc.build.PrecheckService;
import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.engine.HumanActions;
import aisdlc.ui.UiContext;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

/**
 * <b>Run the precheck</b> (6.7, {@code run-precheck}; {@code precheck --force}): {@code HumanActions.precheckForce} on a
 * thread of its own, so the page does not wait for Maven, which can take many minutes. The build lines go to the live
 * panel through the repo's build feed ({@code current.json}, 10.4). One precheck per repo at a time. The last outcome of
 * each feature is kept in memory for the timeline.
 */
@Component
public final class PrecheckJobs implements DisposableBean {

    private static final Logger LOG = LoggerFactory.getLogger(PrecheckJobs.class);

    /** Where a feature's forced precheck stands. */
    public record Status(boolean running, String line, String at) {
    }

    private final Clock clock;
    private final ExecutorService pool = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "aisdlc-precheck");
        t.setDaemon(true);
        return t;
    });
    private final Set<String> runningRepos = ConcurrentHashMap.newKeySet();
    private final Map<String, Status> last = new ConcurrentHashMap<>();

    public PrecheckJobs(UiContext context) {
        this.clock = context.clock();
    }

    /**
     * Starts the precheck of the feature's tree.
     *
     * @throws AisdlcException (refused) while a precheck of the repo runs
     */
    public void start(String repoId, String feature, HumanActions actions) {
        if (!runningRepos.add(repoId)) {
            throw AisdlcException.refused("a precheck of this repo is running already; wait for it to end");
        }
        String key = key(repoId, feature);
        last.put(key, new Status(true, "The full check is running.", clock.iso()));
        try {
            pool.execute(() -> {
                try {
                    PrecheckService.Outcome o = actions.precheckForce(feature, null);
                    last.put(key, new Status(false, describe(o), clock.iso()));
                } catch (RuntimeException e) {
                    LOG.warn("{}: the forced precheck failed: {}", feature, e.getMessage());
                    last.put(key, new Status(false, "The full check could not run: " + firstLine(e.getMessage()),
                            clock.iso()));
                } finally {
                    runningRepos.remove(repoId);
                }
            });
        } catch (RuntimeException e) {
            runningRepos.remove(repoId);
            last.remove(key);
            throw AisdlcException.refused("the precheck could not be started: the UI is stopping");
        }
    }

    /** The feature's last forced precheck, if one ran since the UI started. */
    public Optional<Status> status(String repoId, String feature) {
        return Optional.ofNullable(last.get(key(repoId, feature)));
    }

    /** Waits until no precheck runs (tests). */
    public boolean awaitIdle(long millis) {
        long end = System.currentTimeMillis() + millis;
        while (!runningRepos.isEmpty()) {
            if (System.currentTimeMillis() > end) {
                return false;
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    @Override
    public void destroy() throws InterruptedException {
        pool.shutdownNow();
        pool.awaitTermination(2, TimeUnit.SECONDS);
    }

    private static String describe(PrecheckService.Outcome o) {
        PrecheckResult r = o.result();
        if (r == null) {
            return "The full check ended without a result.";
        }
        String what = r.green() ? "green" : r.red() ? "red" : r.infrastructure() ? "an infrastructure failure" : r.result;
        return "The full check " + (r.id == null ? "" : r.id + " ") + "is " + what + (o.reused() ? " (reused)" : "") + ".";
    }

    private static String key(String repoId, String feature) {
        return repoId + "/" + feature;
    }

    private static String firstLine(String s) {
        return s == null ? "" : s.strip().lines().findFirst().orElse("");
    }
}
