package aisdlc.runner;

import aisdlc.copilot.PermissionAsk;
import aisdlc.copilot.PermissionReply;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * A {@link PermissionBroker} for tests, playing the developer at the screen: each request is kept with its offer and an
 * incomplete future, which the test completes with {@link #allowOnce}, {@link #allowForRun} or {@link #deny}, as the
 * screen's buttons do. With {@link #autoReply} it answers at once instead. Nothing is allowed unless a test says so.
 */
public final class TestPermissions implements PermissionBroker {

    /** One request the broker was given. */
    public record Request(String feature, PermissionAsk ask, PermissionOffer offer,
                          CompletableFuture<PermissionReply> reply) {
    }

    private final List<Request> requests = new CopyOnWriteArrayList<>();
    private final List<String> ended = new CopyOnWriteArrayList<>();
    private final List<String> turns = new CopyOnWriteArrayList<>();
    private volatile Function<PermissionAsk, PermissionReply> auto;

    /** Answers every later request at once with the rule's reply (null: wait for the test). */
    public TestPermissions autoReply(Function<PermissionAsk, PermissionReply> rule) {
        this.auto = rule;
        return this;
    }

    @Override
    public CompletionStage<PermissionReply> decide(String feature, PermissionAsk ask, PermissionOffer offer) {
        CompletableFuture<PermissionReply> f = new CompletableFuture<>();
        requests.add(new Request(feature, ask, offer, f));
        Function<PermissionAsk, PermissionReply> rule = auto;
        if (rule != null) {
            f.complete(rule.apply(ask));
        }
        return f;
    }

    @Override
    public void runEnded(String feature) {
        ended.add(feature);
    }

    @Override
    public void turnEnded(String feature) {
        turns.add(feature);
    }

    /** The features whose agent turns ended, in order (one entry per turn). */
    public List<String> turnsEnded() {
        return List.copyOf(turns);
    }

    /** Every request given, in order. */
    public List<Request> requests() {
        return List.copyOf(requests);
    }

    /** The features whose runs ended, in order. */
    public List<String> runsEnded() {
        return List.copyOf(ended);
    }

    /** Waits until the broker has been given {@code n} requests; returns the {@code n}th. */
    public Request awaitRequest(int n, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (requests.size() < n) {
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException("only " + requests.size() + " permission request(s) came, not " + n);
            }
            try {
                Thread.sleep(5);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        return requests.get(n - 1);
    }

    /** <b>Allow once</b>. */
    public void allowOnce(Request r) {
        r.reply().complete(PermissionReply.allowOnce());
    }

    /** <b>Allow for the rest of this run</b>, with the offer's scope of this key. */
    public void allowForRun(Request r, String scopeKey) {
        r.reply().complete(r.offer().allowForRun(scopeKey));
    }

    /** <b>Deny</b>, with the reason the agent sees. */
    public void deny(Request r, String reason) {
        r.reply().complete(PermissionReply.reject(reason));
    }
}
