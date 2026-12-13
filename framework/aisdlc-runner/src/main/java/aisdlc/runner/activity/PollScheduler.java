package aisdlc.runner.activity;

import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Runs a task again and again. The feeds use it only while they have subscribers; tests pass their own, which runs
 * the task by hand.
 */
public interface PollScheduler {

    /** Starts the task: first at once, then {@code periodMillis} after each run ended. */
    Handle every(Runnable task, long periodMillis);

    /** Stops what {@link #every} started. */
    interface Handle {
        void cancel();
    }

    /** One daemon thread shared by every feed. A task that throws is run again at the next tick. */
    static PollScheduler system() {
        return Real.INSTANCE;
    }

    /** The real scheduler. */
    final class Real implements PollScheduler {

        private static final Real INSTANCE = new Real();

        private final ScheduledThreadPoolExecutor pool = new ScheduledThreadPoolExecutor(1, r -> {
            Thread t = new Thread(r, "aisdlc-activity-poll");
            t.setDaemon(true);
            return t;
        });

        private Real() {
            pool.setRemoveOnCancelPolicy(true);
        }

        @Override
        public Handle every(Runnable task, long periodMillis) {
            ScheduledFuture<?> f = pool.scheduleWithFixedDelay(() -> {
                try {
                    task.run();
                } catch (RuntimeException e) {
                    // one failed poll must not stop the next
                }
            }, 0, Math.max(1, periodMillis), TimeUnit.MILLISECONDS);
            return () -> f.cancel(false);
        }
    }
}
