package aisdlc.ui.web.live;

import aisdlc.runner.PendingPermission;
import aisdlc.ui.web.approvals.ScreenPermissionBroker;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * The permission requests of a feature that wait for the developer, as a page shows them: for the live panel and for the
 * current stage's "Your turn" (UI redesign plan, step 3). Reads only.
 */
@Component
public class WaitingRequests {

    private final ScreenPermissionBroker broker;
    private final ScreenRunEvents events;

    public WaitingRequests(ScreenPermissionBroker broker, ScreenRunEvents events) {
        this.broker = broker;
        this.events = events;
    }

    /** The waiting requests, oldest first: the runner's masked view of each once its event has come. */
    public List<LiveController.Approval> of(String repoId, String feature) {
        List<LiveController.Approval> out = new ArrayList<>();
        for (ScreenPermissionBroker.Pending p : broker.pending(repoId, feature)) {
            PendingPermission m = events.waiting(repoId, feature, p.requestId()).orElse(null);
            out.add(m == null
                    ? new LiveController.Approval(p.requestId(), p.ask().kind(), null, null, null, null, null,
                            p.offer().scopes(), p.since().toString())
                    : new LiveController.Approval(m.requestId(), m.kind(), m.command(), m.path(), m.url(), m.toolName(),
                            m.intention(), p.offer().scopes(), p.since().toString()));
        }
        return out;
    }
}
