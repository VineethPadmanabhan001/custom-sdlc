package aisdlc.ui.web.approvals;

import aisdlc.copilot.PermissionAsk;
import aisdlc.copilot.PermissionReply;
import aisdlc.runner.PermissionBroker;
import aisdlc.runner.PermissionOffer;
import aisdlc.ui.UiContext;
import aisdlc.ui.WaitingApprovals;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * The permission requests that reach the developer (section 7.2; D-059). Each repo's runner gets its own
 * {@link PermissionBroker} from {@link #forRepo}, because a request names its feature but not its repo.
 *
 * <p>{@code decide} returns an incomplete future at once (no blocking on SDK threads, section 1) and registers it in
 * {@link WaitingApprovals}, which the banner, the notifications stream and shutdown use. The developer's click completes
 * it through {@link #reply}. When a feature's run ends, its requests still waiting are rejected (B-10).
 *
 * <p><b>Lead's seam for wave C.</b> WP34 owns this class and completes it: the approvals controller
 * ({@code POST /approvals/{requestId}} with {@code once}, {@code run} or {@code deny}), <b>Allow for the run</b> through
 * {@code offer.allowForRun(scopeKey)}, and the deny reason.
 */
@Component
public final class ScreenPermissionBroker {

    /** A request waiting for the developer. */
    public record Pending(String requestId, String repoId, String feature, PermissionAsk ask, PermissionOffer offer,
                          Instant since, CompletableFuture<PermissionReply> reply) {
    }

    private final WaitingApprovals approvals;
    private final UiContext context;
    private final Map<String, Pending> pending = new ConcurrentHashMap<>();

    public ScreenPermissionBroker(WaitingApprovals approvals, UiContext context) {
        this.approvals = approvals;
        this.context = context;
    }

    /** The broker for one repo's runner. */
    public PermissionBroker forRepo(String repoId) {
        Objects.requireNonNull(repoId, "repoId");
        return new PermissionBroker() {
            @Override
            public CompletionStage<PermissionReply> decide(String feature, PermissionAsk ask, PermissionOffer offer) {
                return ScreenPermissionBroker.this.decide(repoId, feature, ask, offer);
            }

            @Override
            public void runEnded(String feature) {
                ScreenPermissionBroker.this.runEnded(repoId, feature);
            }
        };
    }

    /** The requests waiting for a repo's feature, oldest first. */
    public List<Pending> pending(String repoId, String feature) {
        List<Pending> out = new ArrayList<>();
        for (Pending p : pending.values()) {
            if (p.repoId().equals(repoId) && p.feature().equals(feature)) {
                out.add(p);
            }
        }
        out.sort(Comparator.comparing(Pending::since).thenComparing(Pending::requestId));
        return out;
    }

    /** A waiting request by its ID. */
    public Optional<Pending> find(String requestId) {
        return Optional.ofNullable(requestId == null ? null : pending.get(requestId));
    }

    /**
     * Answers a waiting request.
     *
     * @return false when it no longer waits (answered, or its run ended)
     */
    public boolean reply(String requestId, PermissionReply reply) {
        Pending p = requestId == null ? null : pending.get(requestId);
        return p != null && p.reply().complete(Objects.requireNonNull(reply, "reply"));
    }

    private CompletionStage<PermissionReply> decide(String repoId, String feature, PermissionAsk ask,
                                                    PermissionOffer offer) {
        CompletableFuture<PermissionReply> reply = new CompletableFuture<>();
        Pending p = new Pending(ask.requestId(), repoId, feature, ask, offer, context.clock().now(), reply);
        pending.put(p.requestId(), p);
        reply.whenComplete((r, e) -> pending.remove(p.requestId(), p));
        approvals.add(p.requestId(), repoId, feature, reply, PermissionReply.userNotAvailable());
        return reply;
    }

    private void runEnded(String repoId, String feature) {
        for (Pending p : pending(repoId, feature)) {
            p.reply().complete(PermissionReply.reject("the run ended before the developer answered"));
        }
    }
}
