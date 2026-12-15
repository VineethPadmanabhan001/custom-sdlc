package aisdlc.runner;

import aisdlc.copilot.PermissionAsk;
import aisdlc.core.Json;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A permission request of a run, as the live panel lists it and the SSE {@code permission} event carries it (sections
 * 7.2, 9.5, 10.5). It is sent when the request waits for the developer, again when it is answered, and once for a
 * request the runner decided alone. The raw request is not included.
 *
 * @param requestId  the request's ID (the approval URL's)
 * @param feature    the feature whose run asks
 * @param sessionId  the SDK session that asks
 * @param toolCallId the tool call it is for, or null
 * @param kind       {@code shell}, {@code write}, {@code read}, {@code url}, {@code mcp}, ...
 * @param toolName   an MCP tool's name, or null
 * @param command    a shell request's command, or null
 * @param path       a write or read request's file, or null
 * @param url        a url request's address, or null
 * @param intention  the engine's account of the request, or null
 * @param scopes     what <b>Allow for the rest of this run</b> covers; empty for <b>Allow once</b> only
 * @param state      where the request stands
 * @param note       one line: the guard's reason, the developer's reason, the choice that allowed it; or null
 * @param since      when the request came
 */
public record PendingPermission(String requestId, String feature, String sessionId, String toolCallId, String kind,
                                String toolName, String command, String path, String url, String intention,
                                List<PermissionOffer.Scope> scopes, State state, String note, Instant since) {

    /** Where a request stands. */
    public enum State {
        /** It waits for the developer: the banner shows, with its three buttons. */
        WAITING,
        /** The developer allowed it once. */
        ALLOWED_ONCE,
        /** The developer allowed it for the rest of the run, with the scope in {@code note}. */
        ALLOWED_FOR_RUN,
        /** Allowed without the screen: "allowed: your choice for this run" (7.2, step 3). */
        ALLOWED_BY_CHOICE,
        /** Allowed without the screen: a read inside the repo needs no approval (D-082). */
        ALLOWED_BY_RULE,
        /** The developer denied it; {@code note} holds the reason the agent sees. */
        DENIED,
        /** Refused before the screen: "refused by the guard" (7.2, step 2). */
        REFUSED_BY_GUARD,
        /** Nobody could answer (the UI shut down, the run ended, or the broker failed). */
        NOT_AVAILABLE;

        /** True once the request is answered. */
        public boolean answered() {
            return this != WAITING;
        }
    }

    public PendingPermission {
        Objects.requireNonNull(state, "state");
        scopes = scopes == null ? List.of() : List.copyOf(scopes);
    }

    /** The request's fields, with a state. */
    public static PendingPermission of(String feature, PermissionAsk ask, List<PermissionOffer.Scope> scopes, State state,
                                       String note, Instant since) {
        return new PendingPermission(ask.requestId(), feature, ask.sessionId(), ask.toolCallId(), ask.kind(),
                ask.toolName(), ask.command(), ask.path(), ask.url(), ask.intention(), scopes, state, note, since);
    }

    /** The same request in another state. */
    public PendingPermission with(State newState, String newNote) {
        return new PendingPermission(requestId, feature, sessionId, toolCallId, kind, toolName, command, path, url,
                intention, scopes, newState, newNote, since);
    }

    /** The SSE data: keys in a fixed order. */
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("requestId", requestId);
        m.put("feature", feature);
        m.put("sessionId", sessionId);
        m.put("toolCallId", toolCallId);
        m.put("kind", kind);
        m.put("toolName", toolName);
        m.put("command", command);
        m.put("path", path);
        m.put("url", url);
        m.put("intention", intention);
        List<Map<String, Object>> s = new ArrayList<>();
        for (PermissionOffer.Scope scope : scopes) {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("key", scope.key());
            x.put("label", scope.label());
            s.add(x);
        }
        m.put("scopes", s);
        m.put("state", state.name());
        m.put("note", note);
        m.put("since", since == null ? null : since.toString());
        return m;
    }

    /** One compact JSON line. */
    public String json() {
        return Json.compact(toMap());
    }
}
