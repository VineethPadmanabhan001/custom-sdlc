package aisdlc.watch;

/** Waits between polls; tests pass their own, which can change files or stop the loop by throwing. */
@FunctionalInterface
public interface Sleeper {

    void sleep(long millis) throws InterruptedException;

    static Sleeper system() {
        return Thread::sleep;
    }
}
