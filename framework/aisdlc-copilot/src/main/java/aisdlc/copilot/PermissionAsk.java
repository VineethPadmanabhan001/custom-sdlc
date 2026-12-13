package aisdlc.copilot;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * One permission request from the engine, read tolerantly (section 7.2, step 1). Both adapters build it with
 * {@link #of}, from the SDK's request: its kind and tool call ID, and the rest of its fields as {@code raw}.
 *
 * @param requestId  the request's ID, unique in the process; it goes into the approval URL (section 9.2)
 * @param sessionId  the session that asks
 * @param toolCallId the tool call it is for, or null
 * @param kind       {@code shell}, {@code write}, {@code read}, {@code url}, {@code mcp}, or another kind the engine
 *                   names
 * @param toolName   the tool's name, when the request gives one (an MCP tool), else null
 * @param command    the command text of a {@code shell} request, else null
 * @param path       the file of a {@code write} or {@code read} request, else null
 * @param url        the address of a {@code url} request, else null
 * @param intention  the engine's one-line account of the request, else null
 * @param raw        the request as the engine gave it (a JSON object; never null)
 */
public record PermissionAsk(String requestId, String sessionId, String toolCallId, String kind, String toolName,
                            String command, String path, String url, String intention, JsonNode raw) {

    public PermissionAsk {
        if (raw == null || raw.isNull() || raw.isMissingNode()) {
            raw = JsonNodeFactory.instance.objectNode();
        }
        if (requestId == null || requestId.isBlank()) {
            requestId = UUID.randomUUID().toString();
        }
    }

    /**
     * Reads a request tolerantly. Each field is looked for in {@code raw}, then in its {@code permissionRequest} or
     * {@code request} object (the shape of the {@code permission.requested} event):
     * <ul>
     *   <li>command: {@code fullCommandText}, {@code commandText}, {@code command}, or {@code commands} (a list, joined
     *       with {@code "; "});</li>
     *   <li>path: {@code fileName}, then {@code path};</li>
     *   <li>{@code url}, {@code intention}, {@code toolName}.</li>
     * </ul>
     * A null {@code requestId}, {@code toolCallId} or {@code kind} is read from {@code raw} too; a request with no ID gets
     * a random one.
     */
    public static PermissionAsk of(String requestId, String sessionId, String toolCallId, String kind, JsonNode raw) {
        JsonNode r = raw == null || !raw.isObject() ? JsonNodeFactory.instance.objectNode() : raw;
        List<JsonNode> places = new ArrayList<>(3);
        places.add(r);
        for (String nested : new String[] {"permissionRequest", "request"}) {
            if (r.path(nested).isObject()) {
                places.add(r.get(nested));
            }
        }
        String command = text(places, "fullCommandText", "commandText", "command");
        if (command == null) {
            command = commands(places);
        }
        return new PermissionAsk(
                orElse(requestId, text(places, "requestId")),
                sessionId,
                orElse(toolCallId, text(places, "toolCallId")),
                orElse(kind, text(places, "kind")),
                text(places, "toolName"),
                command,
                text(places, "fileName", "path"),
                text(places, "url"),
                text(places, "intention"),
                r);
    }

    private static String orElse(String given, String found) {
        return given != null && !given.isBlank() ? given : found;
    }

    /** The first non-blank text value of the names, looking in each place in turn for each name. */
    private static String text(List<JsonNode> places, String... names) {
        for (String name : names) {
            for (JsonNode place : places) {
                JsonNode v = place.get(name);
                if (v != null && v.isValueNode() && !v.isNull()) {
                    String s = v.asText();
                    if (!s.isBlank()) {
                        return s;
                    }
                }
            }
        }
        return null;
    }

    private static String commands(List<JsonNode> places) {
        for (JsonNode place : places) {
            JsonNode list = place.get("commands");
            if (list == null || !list.isArray()) {
                continue;
            }
            List<String> parts = new ArrayList<>();
            for (JsonNode item : list) {
                String s = item.isValueNode() ? item.asText()
                        : text(List.of(item), "fullCommandText", "commandText", "command", "text", "identifier");
                if (s != null && !s.isBlank()) {
                    parts.add(s.strip());
                }
            }
            if (!parts.isEmpty()) {
                return String.join("; ", parts);
            }
        }
        return null;
    }
}
