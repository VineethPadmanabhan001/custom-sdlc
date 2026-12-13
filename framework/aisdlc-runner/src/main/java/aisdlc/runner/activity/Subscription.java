package aisdlc.runner.activity;

/** A listener's registration. Closing it twice is harmless. */
public interface Subscription extends AutoCloseable {

    @Override
    void close();
}
