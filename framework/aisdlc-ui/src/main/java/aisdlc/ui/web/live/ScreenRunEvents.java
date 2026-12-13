package aisdlc.ui.web.live;

import aisdlc.runner.RunEvents;
import aisdlc.runner.RunView;
import aisdlc.ui.Notifications;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * What the screens hear from each repo's runner (B-10). Each repo's runner gets its own {@link RunEvents} from
 * {@link #forRepo}, because an event names its feature but not its repo. The methods run on the runner's one event
 * thread and must return at once.
 *
 * <p>Now: a run state change refreshes every page's timeline box through the notifications stream (9.11).
 *
 * <p><b>Lead's seam for wave C.</b> WP34 owns this class and completes it: the live panel's streams (items, agents,
 * permissions, build lines, output and usage; 9.5, section 10).
 */
@Component
public final class ScreenRunEvents {

    private final Notifications notifications;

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
            }
        };
    }
}
