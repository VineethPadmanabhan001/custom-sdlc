package aisdlc.build;

/**
 * Told when a Maven run starts and ends, for the engine's {@code mechanical} marker (spec 8.3) and the UI. Calls are
 * short; the state lock is not held across the run. A reused precheck result starts no run, so it calls nothing.
 */
public interface RunObserver {

    /** The Maven process has started; called once. {@code kind} is {@code precheck} or {@code test}; {@code pid} is the Maven process. */
    void started(String kind, String id, long pid);

    /** The run has ended (also after a failure or a timeout). */
    void finished(String kind, String id);

    /** Does nothing. */
    RunObserver NONE = new RunObserver() {
        @Override
        public void started(String kind, String id, long pid) {
        }

        @Override
        public void finished(String kind, String id) {
        }
    };
}
