package aisdlc.runner.activity;

/**
 * Counts the subscribers of a feed and runs its poll only while there is at least one (spec 10.3: "Polling runs only
 * while a page is subscribed").
 */
final class PollGate {

    private final PollScheduler scheduler;
    private final long periodMillis;
    private final Runnable tick;
    private int holders;
    private PollScheduler.Handle handle;

    PollGate(PollScheduler scheduler, long periodMillis, Runnable tick) {
        this.scheduler = scheduler;
        this.periodMillis = periodMillis;
        this.tick = tick;
    }

    synchronized void acquire() {
        holders++;
        if (holders == 1) {
            handle = scheduler.every(tick, periodMillis);
        }
    }

    synchronized void release() {
        if (holders == 0) {
            return;
        }
        holders--;
        if (holders == 0 && handle != null) {
            handle.cancel();
            handle = null;
        }
    }

    synchronized boolean running() {
        return handle != null;
    }

    synchronized int holders() {
        return holders;
    }
}
