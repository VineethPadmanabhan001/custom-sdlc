package aisdlc.ui;

import aisdlc.core.Feature;
import aisdlc.core.Json;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * {@code GET /notifications/stream} (section 9.11): what every page hears, across all repos.
 * <ul>
 *   <li>{@code approvals}: {@code {"waiting":n,"repo":"<id>","feature":"<f>"}}, sent on each change of
 *       {@link WaitingApprovals} and first to each new subscriber. {@code repo} and {@code feature} name the oldest waiting
 *       request, for the banner's link; they are absent when nothing waits.</li>
 *   <li>{@code run}: {@code {"repo":"<id>","feature":"<f>","status":"<RunView.Status>"}}, on each run state change.</li>
 * </ul>
 *
 * <p><b>Seam for the runner side:</b> the screens' {@code RunEvents} (WP34) call {@link #runChanged} from
 * {@code RunEvents.answer(feature, view)} with {@code view.status().name()}. Nothing here carries a token.
 */
@Component
public final class Notifications {

    public static final String APPROVALS = "approvals";
    public static final String RUN = "run";

    private static final Pattern STATUS = Pattern.compile("^[A-Z][A-Z_]{0,39}$");

    private final WaitingApprovals approvals;
    private final SseChannel channel;
    private final AtomicLong seq = new AtomicLong();

    public Notifications(WaitingApprovals approvals, SseChannels channels) {
        this.approvals = approvals;
        this.channel = channels.create("notifications");
        approvals.onChange(() -> channel.broadcast(nextId(), APPROVALS, approvalsJson()));
    }

    /** A new subscriber; it gets the approvals as they are now, then every change. */
    public SseEmitter subscribe() {
        return channel.subscribe(sink -> {
            try {
                sink.send(nextId(), APPROVALS, approvalsJson());
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
    }

    /**
     * A run's state changed: the timeline's box refreshes (9.11).
     *
     * @param repoId  the repo's URL ID
     * @param feature the feature
     * @param status  the {@code RunView.Status} name, such as {@code AGENT_RUNNING}
     */
    public void runChanged(String repoId, String feature, String status) {
        if (repoId == null || !RepoRegistry.ID.matcher(repoId).matches() || !Feature.isValid(feature)
                || status == null || !STATUS.matcher(status).matches()) {
            return; // only IDs, names and status words ever go out
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("repo", repoId);
        m.put("feature", feature);
        m.put("status", status);
        channel.broadcast(nextId(), RUN, Json.compact(m));
    }

    public int subscribers() {
        return channel.subscribers();
    }

    String approvalsJson() {
        List<WaitingApprovals.Entry> all = approvals.list();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("waiting", all.size());
        if (!all.isEmpty()) {
            WaitingApprovals.Entry first = all.get(0);
            if (first.repoId() != null && RepoRegistry.ID.matcher(first.repoId()).matches()
                    && Feature.isValid(first.feature())) {
                m.put("repo", first.repoId());
                m.put("feature", first.feature());
            }
        }
        return Json.compact(m);
    }

    private String nextId() {
        return Long.toString(seq.incrementAndGet());
    }
}
