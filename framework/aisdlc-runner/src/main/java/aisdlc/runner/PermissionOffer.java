package aisdlc.runner;

import aisdlc.copilot.PermissionReply;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * What <b>Allow for the rest of this run</b> may cover for one permission request (section 7.3, O-65), and the way to
 * choose it. {@link PermissionPolicy} makes one for every request it hands to the {@link PermissionBroker}.
 *
 * <ul>
 *   <li>{@code shell}, one {@code aisdlc} command: every call of that command ("all {@code aisdlc test} calls");</li>
 *   <li>{@code shell}, any other: this exact command, whitespace folded;</li>
 *   <li>{@code write}: this file, or every file inside the repo;</li>
 *   <li>{@code read}: this path, or every path inside the repo;</li>
 *   <li>{@code url}, {@code mcp}, anything else: none, so <b>Allow once</b> only.</li>
 * </ul>
 *
 * The choice is kept in the runner's memory only, and dropped when the run ends or is abandoned. A later request it
 * covers is still put through the guards first, then allowed once without the screen.
 */
public final class PermissionOffer {

    /**
     * One scope.
     *
     * @param key   what the runner remembers ({@code aisdlc:test}, {@code shell:git status}, {@code write:repo}, ...)
     * @param label the scope in words, for the button ("all `aisdlc test` calls", "every file inside the repo")
     */
    public record Scope(String key, String label) {

        public Scope {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(label, "label");
        }
    }

    private final String requestId;
    private final List<Scope> scopes;
    private final Predicate<String> remember;
    private volatile Scope chosen;

    /**
     * @param requestId the request's ID
     * @param scopes    the scopes offered, narrowest first; empty for <b>Allow once</b> only
     * @param remember  keeps a scope's key for the run; false when the run has ended meanwhile
     */
    public PermissionOffer(String requestId, List<Scope> scopes, Predicate<String> remember) {
        this.requestId = requestId;
        this.scopes = scopes == null ? List.of() : List.copyOf(scopes);
        this.remember = Objects.requireNonNull(remember, "remember");
    }

    /** An offer with no scope: <b>Allow once</b> only. */
    public static PermissionOffer onceOnly(String requestId) {
        return new PermissionOffer(requestId, List.of(), key -> false);
    }

    public String requestId() {
        return requestId;
    }

    /** The scopes offered, narrowest first; empty when only <b>Allow once</b> is offered. */
    public List<Scope> scopes() {
        return scopes;
    }

    /** True when <b>Allow for the rest of this run</b> is offered. */
    public boolean offersRun() {
        return !scopes.isEmpty();
    }

    /** The scope the developer chose with {@link #allowForRun}, or null. */
    public Scope chosen() {
        return chosen;
    }

    /**
     * The developer chose <b>Allow for the rest of this run</b> with this scope: the runner keeps it for the run, and
     * this request is allowed once. Complete the broker's future with the reply.
     *
     * @return {@link PermissionReply#allowOnce()}; never an approval for the session
     * @throws IllegalArgumentException when the key is not one of {@link #scopes()}
     */
    public PermissionReply allowForRun(String scopeKey) {
        Scope s = scopes.stream().filter(x -> x.key().equals(scopeKey)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("'" + scopeKey + "' is not a scope offered for request "
                        + requestId));
        if (remember.test(s.key())) {
            chosen = s;
        }
        return PermissionReply.allowOnce();
    }
}
