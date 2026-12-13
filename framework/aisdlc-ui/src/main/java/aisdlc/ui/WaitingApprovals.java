package aisdlc.ui;

import aisdlc.core.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * <b>Seam for the permission broker.</b> Every permission request that waits for the developer, across all repos
 * (sections 7.2 and 9.11). WP34's {@code ScreenPermissionBroker} registers each request it shows with {@link #add}: its
 * reply future, and the reply to give when nobody will answer, which is {@code PermissionReply.userNotAvailable()}. The
 * broker completes the future on the developer's click; a completed future leaves this list by itself.
 *
 * <p>The shell reads it for the banner on every page and the notifications stream, and at shutdown answers every request
 * still waiting with its not-available reply (8.6, step 1; O-66: there is no timeout). After that, a new request is
 * answered at once with its not-available reply.
 *
 * <p>The reply type is the caller's, so this class needs nothing from {@code aisdlc-copilot}.
 */
@Component
public final class WaitingApprovals {

    /** One waiting request: where it is, for the banner's link and the features list. */
    public record Entry(String requestId, String repoId, String feature, Instant since) { }

    private record Waiting(Entry entry, Runnable answerNotAvailable) { }

    private final Clock clock;
    private final Map<String, Waiting> waiting = new ConcurrentHashMap<>();
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private volatile boolean closed;

    @Autowired
    public WaitingApprovals(UiContext context) {
        this(context.clock());
    }

    public WaitingApprovals(Clock clock) {
        this.clock = clock;
    }

    /**
     * Registers a request that waits for the developer.
     *
     * @param requestId       the request's ID, unique while it waits ({@code PermissionAsk.requestId})
     * @param repoId          the repo's URL ID ({@link RepoRegistry#idOf})
     * @param feature         the feature whose run asked
     * @param reply           the future the broker returned to the SDK; the developer's click completes it
     * @param whenNotAvailable the reply when nobody will answer ({@code USER_NOT_AVAILABLE})
     */
    public <T> void add(String requestId, String repoId, String feature, CompletableFuture<T> reply, T whenNotAvailable) {
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(reply, "reply");
        Objects.requireNonNull(whenNotAvailable, "whenNotAvailable");
        if (closed) {
            reply.complete(whenNotAvailable);
            return;
        }
        Entry entry = new Entry(requestId, repoId, feature, clock.now());
        waiting.put(requestId, new Waiting(entry, () -> reply.complete(whenNotAvailable)));
        reply.whenComplete((r, e) -> {
            if (waiting.remove(requestId) != null) {
                changed();
            }
        });
        if (closed) { // shutdown began meanwhile
            reply.complete(whenNotAvailable);
            return;
        }
        if (!reply.isDone()) {
            changed();
        }
    }

    /** The waiting requests, oldest first. */
    public List<Entry> list() {
        List<Entry> out = new ArrayList<>();
        for (Waiting w : waiting.values()) {
            out.add(w.entry());
        }
        out.sort(Comparator.comparing(Entry::since).thenComparing(Entry::requestId));
        return out;
    }

    /** The waiting requests of one feature, oldest first. */
    public List<Entry> list(String repoId, String feature) {
        return list().stream().filter(e -> Objects.equals(e.repoId(), repoId) && Objects.equals(e.feature(), feature))
                .toList();
    }

    public int count() {
        return waiting.size();
    }

    /**
     * Shutdown, step 1 (8.6): every waiting request gets its not-available reply, and later ones get it at once.
     *
     * @return how many were waiting
     */
    public int answerAllNotAvailable() {
        closed = true;
        int n = 0;
        for (Waiting w : List.copyOf(waiting.values())) {
            w.answerNotAvailable().run();
            n++;
        }
        return n;
    }

    /** Called after each change of the list, on the thread that changed it. Listeners return at once. */
    public void onChange(Runnable listener) {
        listeners.add(listener);
    }

    private void changed() {
        for (Runnable l : listeners) {
            try {
                l.run();
            } catch (RuntimeException e) {
                // a listener's failure never blocks an approval
            }
        }
    }
}
