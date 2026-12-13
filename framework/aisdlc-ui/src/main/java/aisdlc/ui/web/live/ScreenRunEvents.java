package aisdlc.ui.web.live;

import aisdlc.runner.PendingPermission;
import aisdlc.runner.RunEvents;
import aisdlc.runner.RunView;
import aisdlc.runner.UsageLine;
import aisdlc.runner.activity.Subscription;
import aisdlc.ui.Notifications;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.stereotype.Component;

/**
 * What the screens hear from each repo's runner (B-10). Each repo's runner gets its own {@link RunEvents} from
 * {@link #forRepo}, because an event names its feature but not its repo. The methods run on the runner's one event
 * thread and return at once: listeners only queue their SSE writes.
 *
 * <ul>
 *   <li>{@code answer}: a run state change refreshes every page's timeline box through the notifications stream (9.11),
 *       and goes to the feature's live streams.</li>
 *   <li>{@code permission}: the runner's view of each request, already masked (6.3). The requests that wait are kept
 *       here, so the live panel and its stream show them with their text; an answered one is dropped.</li>
 *   <li>{@code usage}: an agent step's usage line, to the feature's live streams.</li>
 * </ul>
 *
 * Items, agents and build lines do not pass here: each live stream subscribes to the feature's {@code RunActivity} and
 * the repo's {@code BuildFeed} itself, so a reconnect with {@code Last-Event-ID} gets the items it missed (10.2).
 */
@Component
public final class ScreenRunEvents {

    /** Hears one feature's events. Called on the runner's event thread: return at once. */
    public interface Listener {
        default void answer(RunView view) {
        }

        default void permission(PendingPermission permission) {
        }

        default void usage(UsageLine line) {
        }
    }

    private record Key(String repoId, String feature) {
    }

    private static final class Topic {
        final List<Listener> listeners = new CopyOnWriteArrayList<>();
        final Map<String, PendingPermission> waiting = new ConcurrentHashMap<>();
    }

    private final Notifications notifications;
    private final Map<Key, Topic> topics = new ConcurrentHashMap<>();

    public ScreenRunEvents(Notifications notifications) {
        this.notifications = notifications;
    }

    /** The events of one repo's runner. */
    public RunEvents forRepo(String repoId) {
        Objects.requireNonNull(repoId, "repoId");
        return new RunEvents() {
            @Override
            public void answer(String feature, RunView view) {
                notifications.runChanged(repoId, feature, view.status().name());
                for (Listener l : topic(repoId, feature).listeners) {
                    safely(() -> l.answer(view));
                }
            }

            @Override
            public void permission(String feature, PendingPermission p) {
                Topic t = topic(repoId, feature);
                if (p.state() == PendingPermission.State.WAITING) {
                    t.waiting.put(p.requestId(), p);
                } else {
                    t.waiting.remove(p.requestId());
                }
                for (Listener l : t.listeners) {
                    safely(() -> l.permission(p));
                }
            }

            @Override
            public void usage(String feature, UsageLine line) {
                for (Listener l : topic(repoId, feature).listeners) {
                    safely(() -> l.usage(line));
                }
            }
        };
    }

    /** Registers a listener for one feature's events until the subscription is closed. */
    public Subscription listen(String repoId, String feature, Listener listener) {
        Topic t = topic(repoId, feature);
        t.listeners.add(listener);
        return () -> t.listeners.remove(listener);
    }

    /** The runner's (masked) view of the feature's requests that wait for the developer, oldest first. */
    public List<PendingPermission> waiting(String repoId, String feature) {
        Topic t = topics.get(new Key(repoId, feature));
        if (t == null) {
            return List.of();
        }
        List<PendingPermission> out = new ArrayList<>(t.waiting.values());
        out.sort(Comparator.comparing(PendingPermission::since, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(PendingPermission::requestId));
        return out;
    }

    /** The runner's (masked) view of one waiting request, once its event has come. */
    public Optional<PendingPermission> waiting(String repoId, String feature, String requestId) {
        Topic t = topics.get(new Key(repoId, feature));
        return Optional.ofNullable(t == null || requestId == null ? null : t.waiting.get(requestId));
    }

    private Topic topic(String repoId, String feature) {
        return topics.computeIfAbsent(new Key(repoId, feature), k -> new Topic());
    }

    private static void safely(Runnable r) {
        try {
            r.run();
        } catch (RuntimeException e) {
            // one page's problem never stops the runner's events
        }
    }
}
