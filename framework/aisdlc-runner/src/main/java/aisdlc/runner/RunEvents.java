package aisdlc.runner;

import aisdlc.runner.activity.AgentView;
import aisdlc.runner.activity.BuildFeed;
import aisdlc.runner.activity.ItemView;
import java.util.List;

/**
 * What a run tells the screens (section 6.1): the UI turns each call into an SSE event (10.5), and
 * {@link #answer} into {@code Notifications.runChanged(repoId, feature, view.status().name())} (B-7). The evals pass
 * {@link #NONE}, or a recorder.
 *
 * <p><b>Never a token.</b> No payload holds a step token: views carry the answer without it, items come from
 * {@code RunActivity}, which masks every token the runner registers (B-4), and permission requests are masked too.
 *
 * <p><b>Threads.</b> Every call comes from the runner's own event thread, one at a time and in order, never from an
 * engine thread and never under a lock. An implementation should still return quickly (queue the SSE write): the next
 * event waits for it. A method that throws is logged and the next event goes on. Every method does nothing by default.
 */
public interface RunEvents {

    /** Does nothing. */
    RunEvents NONE = new RunEvents() {
    };

    /** The feature's {@link RunView} changed. */
    default void answer(String feature, RunView view) {
    }

    /** A new item of the run's live stream (not output, not usage). */
    default void item(String feature, ItemView item) {
    }

    /** The run's agent list after a change. */
    default void agents(String feature, List<AgentView> agents) {
    }

    /**
     * A permission request of the run: when it waits for the developer, when it is answered, and when the runner
     * decided it without the developer (refused by the guard, or allowed by a choice made for this run).
     */
    default void permission(String feature, PendingPermission permission) {
    }

    /**
     * A line of a precheck or test build that the runner's step-engine call ran (10.4). {@code line.important()} follows
     * 1b 9.8's filter. Lines are {@link BuildFeed.Line}, with their own sequence (B-4).
     */
    default void build(String feature, BuildFeed.Line line) {
    }

    /** An agent step's session ended, and its usage line was appended to {@code usage/<feature>.jsonl} (section 11). */
    default void usage(String feature, UsageLine line) {
    }
}
