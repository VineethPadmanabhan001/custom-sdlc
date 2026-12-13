package aisdlc.runner.activity;

import java.util.ArrayList;
import java.util.List;

/** A scheduler the test drives by hand: {@link #tick()} runs every task that is still scheduled. */
final class ManualScheduler implements PollScheduler {

    private final List<Runnable> active = new ArrayList<>();
    int started;
    int cancelled;

    @Override
    public synchronized Handle every(Runnable task, long periodMillis) {
        active.add(task);
        started++;
        return () -> {
            synchronized (ManualScheduler.this) {
                if (active.remove(task)) {
                    cancelled++;
                }
            }
        };
    }

    void tick() {
        List<Runnable> copy;
        synchronized (this) {
            copy = new ArrayList<>(active);
        }
        copy.forEach(Runnable::run);
    }

    synchronized int scheduled() {
        return active.size();
    }
}
