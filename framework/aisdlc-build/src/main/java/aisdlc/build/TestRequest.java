package aisdlc.build;

import aisdlc.core.LineListener;

/** What {@link TestService#run} needs to know about one {@code aisdlc test} run. */
public final class TestRequest {

    final String feature;
    String selector;
    boolean expectFail;
    String work;
    String step;
    LineListener listener;
    RunObserver observer = RunObserver.NONE;

    private TestRequest(String feature) {
        this.feature = feature;
    }

    public static TestRequest of(String feature) {
        return new TestRequest(feature);
    }

    /** Surefire {@code -Dtest} syntax; null runs all unit tests. */
    public TestRequest selector(String selector) {
        this.selector = selector;
        return this;
    }

    /** The test-first red step: a green run then gets the warning of R-6. */
    public TestRequest expectFail(boolean expectFail) {
        this.expectFail = expectFail;
        return this;
    }

    /** The open work item and step this run belongs to, for the record. */
    public TestRequest context(String work, String step) {
        this.work = work;
        this.step = step;
        return this;
    }

    public TestRequest listener(LineListener listener) {
        this.listener = listener;
        return this;
    }

    public TestRequest observer(RunObserver observer) {
        this.observer = observer == null ? RunObserver.NONE : observer;
        return this;
    }
}
