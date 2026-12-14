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
import java.util.Locale;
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
 * it through {@link #answer} ({@code POST /approvals/{requestId}}, {@link ApprovalsController}): <b>Allow once</b>,
 * <b>Allow for the rest of this run</b> with one of the offered scopes ({@code offer.allowForRun(scopeKey)}, which the
 * runner remembers and which answers {@code ALLOW_ONCE}), or <b>Deny</b> with the reason the agent sees. Nothing is
 * approved automatically and there is no timeout (O-66). When a feature's run ends, its requests still waiting are
 * rejected (B-10).
 *
 * <p>Requests the guards refuse, and those a choice for the run allows, never come here: the runner's
 * {@code PermissionPolicy} decides them before the broker (7.2, steps 2 and 3).
 */
@Component
public final class ScreenPermissionBroker {

    /** The reason the agent sees when the developer denies without one. */
    public static final String DENIED = "denied by the developer";
    /** The reason the agent sees when its run ended while a request waited. */
    public static final String RUN_ENDED = "the run ended before the developer answered";
    /** The reason when the agent's turn ended (stop, timeout, error, a stopped engine) while a request waited (m11). */
    public static final String TURN_ENDED = "the agent's turn ended before the developer answered";
    /** The longest deny reason kept; the rest is cut. */
    public static final int MAX_REASON = 500;

    /** A request waiting for the developer. */
    public record Pending(String requestId, String repoId, String feature, PermissionAsk ask, PermissionOffer offer,
                          Instant since, CompletableFuture<PermissionReply> reply) {
    }

    /** The developer's three buttons (7.2, step 4). */
    public enum Decision {
        /** <b>Allow once</b>. */
        ONCE,
        /** <b>Allow for the rest of this run</b>, with a scope. */
        RUN,
        /** <b>Deny</b>, with a reason. */
        DENY;

        /** {@code once}, {@code run} or {@code deny}; null for anything else. */
        public static Decision parse(String word) {
            if (word == null) {
                return null;
            }
            return switch (word.strip().toLowerCase(Locale.ROOT)) {
                case "once" -> ONCE;
                case "run" -> RUN;
                case "deny" -> DENY;
                default -> null;
            };
        }
    }

    /** What a click did. */
    public enum Outcome {
        /** The request was allowed once. */
        ALLOWED_ONCE,
        /** The request was allowed, and its scope is kept for the rest of the run. */
        ALLOWED_FOR_RUN,
        /** The request was denied. */
        DENIED,
        /** The request no longer waits: answered already, or its run ended. */
        GONE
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

            @Override
            public void turnEnded(String feature) {
                ScreenPermissionBroker.this.end(repoId, feature, TURN_ENDED);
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

    /**
     * The developer's click on one of the three buttons.
     *
     * @param scopeKey for {@link Decision#RUN}: the key of one of the offered scopes
     * @param reason   for {@link Decision#DENY}: what the agent is told; blank gives {@value #DENIED}
     * @return what happened; {@link Outcome#GONE} when the request no longer waits
     * @throws IllegalArgumentException for {@link Decision#RUN} on a request that offers no scope, or a scope it does
     *                                  not offer; nothing is answered then
     */
    public Outcome answer(String requestId, Decision decision, String scopeKey, String reason) {
        Objects.requireNonNull(decision, "decision");
        Pending p = find(requestId).orElse(null);
        if (p == null || p.reply().isDone()) {
            return Outcome.GONE;
        }
        return switch (decision) {
            case ONCE -> p.reply().complete(PermissionReply.allowOnce()) ? Outcome.ALLOWED_ONCE : Outcome.GONE;
            case RUN -> {
                if (!p.offer().offersRun()) {
                    throw new IllegalArgumentException("this request can be allowed once only");
                }
                if (scopeKey == null || p.offer().scopes().stream().noneMatch(s -> s.key().equals(scopeKey))) {
                    throw new IllegalArgumentException("choose one of the scopes offered for this request");
                }
                PermissionReply r = p.offer().allowForRun(scopeKey);
                yield p.reply().complete(r) ? Outcome.ALLOWED_FOR_RUN : Outcome.GONE;
            }
            case DENY -> p.reply().complete(PermissionReply.reject(reason(reason))) ? Outcome.DENIED : Outcome.GONE;
        };
    }

    /** The deny reason as the agent gets it: one line, at most {@value #MAX_REASON} characters. */
    static String reason(String typed) {
        if (typed == null || typed.isBlank()) {
            return DENIED;
        }
        String one = typed.strip().replaceAll("\\s*\\R\\s*", " ");
        return one.length() <= MAX_REASON ? one : one.substring(0, MAX_REASON);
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
        end(repoId, feature, RUN_ENDED);
    }

    /** Rejects the feature's waiting requests with the reason: they leave the banner, and a late click is GONE. */
    private void end(String repoId, String feature, String reason) {
        for (Pending p : pending(repoId, feature)) {
            p.reply().complete(PermissionReply.reject(reason));
        }
    }
}
