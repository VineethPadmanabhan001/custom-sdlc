package aisdlc.guard;

import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One tool call as the CLI's {@code preToolUse} hook reports it, parsed tolerantly. The CLI 1.0.96 sends
 * {@code {"sessionId","timestamp","cwd","toolName","toolArgs":{...},"traceparent"}}; shell tool {@code powershell}
 * with {@code toolArgs.command}, edit tool {@code edit} with {@code toolArgs.path}. Other spellings are accepted
 * too: {@code toolName|tool_name|tool|name}, {@code toolArgs|tool_input|toolInput|input|arguments|args|parameters}
 * (an object, or a string holding JSON, or a plain command string), {@code command|cmd|script}, and
 * {@code path|file_path|filePath|file|filename|target_file}.
 *
 * <p>Parsing never throws. A problem is kept in {@link #parseProblem()}; the original text in {@link #raw()}.
 */
public final class HookInput {

    private static final String[] TOOL_KEYS = {"toolName", "tool_name", "tool", "name", "toolname"};
    private static final String[] ARGS_KEYS = {"toolArgs", "tool_input", "toolInput", "input", "arguments", "args",
        "parameters"};
    private static final String[] COMMAND_KEYS = {"command", "cmd", "script", "commandLine", "command_line"};
    private static final String[] PATH_KEYS = {"path", "file_path", "filePath", "file", "filename", "target_file",
        "filepath"};
    private static final String[] PATH_LIST_KEYS = {"paths", "files"};
    private static final String[] PATCH_KEYS = {"patch", "input", "diff"};
    private static final String[] CWD_KEYS = {"cwd", "workingDirectory", "working_directory"};
    private static final Pattern PATCH_FILE = Pattern.compile("(?m)^\\*\\*\\* (?:Add|Update|Delete) File:\\s*(.+?)\\s*$");

    private final String raw;
    private final String toolName;
    private final String command;
    private final List<String> paths;
    private final String cwd;
    private final String sessionId;
    private final JsonNode toolArgs;
    private final String parseProblem;

    private HookInput(String raw, String toolName, String command, List<String> paths, String cwd, String sessionId,
            JsonNode toolArgs, String problem) {
        this.raw = raw == null ? "" : raw;
        this.toolName = toolName == null ? "" : toolName;
        this.command = command == null ? "" : command;
        this.paths = List.copyOf(paths);
        this.cwd = cwd == null ? "" : cwd;
        this.sessionId = sessionId == null ? "" : sessionId;
        this.toolArgs = toolArgs != null ? toolArgs : Json.mapper().createObjectNode();
        this.parseProblem = problem;
    }

    /** Builds an input directly (for tests). */
    public static HookInput of(String toolName, String command, List<String> paths, String cwd) {
        return new HookInput("", toolName, command, paths == null ? List.of() : paths, cwd, "", null, null);
    }

    public static HookInput parse(String rawText) {
        String text = rawText == null ? "" : rawText;
        if (text.isBlank()) {
            return problem(text, "the hook input is empty");
        }
        JsonNode root;
        try {
            root = Json.mapper().readTree(text.startsWith("﻿") ? text.substring(1) : text);
        } catch (Exception e) {
            return problem(text, "the hook input is not valid JSON");
        }
        if (root == null || !root.isObject()) {
            return problem(text, "the hook input is not a JSON object");
        }
        String tool = firstText(root, TOOL_KEYS);
        JsonNode args = firstNode(root, ARGS_KEYS);
        String plainCommand = null;
        if (args != null && args.isTextual()) {
            String s = args.asText();
            JsonNode inner = null;
            if (s.trim().startsWith("{")) {
                try {
                    inner = Json.mapper().readTree(s);
                } catch (Exception e) {
                    inner = null;
                }
            }
            if (inner != null && inner.isObject()) {
                args = inner;
            } else {
                plainCommand = s;
                args = null;
            }
        } else if (args != null && !args.isObject()) {
            args = null;
        }
        String command = null;
        List<String> paths = new ArrayList<>();
        if (args != null) {
            command = commandOf(args);
            collectPaths(args, paths);
        }
        if (command == null) {
            command = commandOf(root);
        }
        if (command == null) {
            command = plainCommand;
        }
        collectPaths(root, paths);
        JsonNode argsNode = args;
        if (argsNode == null && plainCommand != null) {
            argsNode = Json.mapper().createObjectNode().put("command", plainCommand);
        }
        return new HookInput(text, tool, command, paths, firstText(root, CWD_KEYS),
                firstText(root, new String[] {"sessionId", "session_id"}), argsNode, null);
    }

    private static HookInput problem(String raw, String why) {
        return new HookInput(raw, "", "", List.of(), "", "", null, why);
    }

    private static String firstText(JsonNode o, String[] keys) {
        for (String k : keys) {
            JsonNode v = o.get(k);
            if (v != null && v.isTextual() && !v.asText().isEmpty()) {
                return v.asText();
            }
        }
        return null;
    }

    private static JsonNode firstNode(JsonNode o, String[] keys) {
        for (String k : keys) {
            JsonNode v = o.get(k);
            if (v != null && !v.isNull()) {
                return v;
            }
        }
        return null;
    }

    private static String commandOf(JsonNode o) {
        for (String k : COMMAND_KEYS) {
            JsonNode v = o.get(k);
            if (v == null) {
                continue;
            }
            if (v.isTextual() && !v.asText().isEmpty()) {
                return v.asText();
            }
            if (v.isArray() && !v.isEmpty()) {
                List<String> parts = new ArrayList<>();
                v.forEach(x -> parts.add(x.asText()));
                return String.join(" ", parts);
            }
        }
        return null;
    }

    private static void collectPaths(JsonNode o, List<String> out) {
        for (String k : PATH_KEYS) {
            JsonNode v = o.get(k);
            if (v != null && v.isTextual() && !v.asText().isEmpty() && !out.contains(v.asText())) {
                out.add(v.asText());
            }
        }
        for (String k : PATH_LIST_KEYS) {
            JsonNode v = o.get(k);
            if (v != null && v.isArray()) {
                for (JsonNode x : v) {
                    if (x.isTextual() && !x.asText().isEmpty() && !out.contains(x.asText())) {
                        out.add(x.asText());
                    }
                }
            }
        }
        for (String k : PATCH_KEYS) {
            JsonNode v = o.get(k);
            if (v != null && v.isTextual()) {
                Matcher m = PATCH_FILE.matcher(v.asText());
                while (m.find()) {
                    if (!out.contains(m.group(1))) {
                        out.add(m.group(1));
                    }
                }
            }
        }
    }

    /** The original hook text, for logs. */
    public String raw() {
        return raw;
    }

    /** The tool's name, or empty. */
    public String toolName() {
        return toolName;
    }

    /** The shell command, or empty. */
    public String command() {
        return command;
    }

    /** Every file path named by the arguments, in the order found. */
    public List<String> paths() {
        return paths;
    }

    /** The working folder the CLI reports, or empty. */
    public String cwd() {
        return cwd;
    }

    /**
     * The session ID. The CLI's hook input names no agent; a subagent's calls carry their own session ID (the
     * {@code agentId} of the {@code subagentStop} hook), so this tells the main session's calls from a subagent's.
     */
    public String sessionId() {
        return sessionId;
    }

    /**
     * The tool's arguments as an object (empty when there were none; a plain command string becomes
     * {@code {"command": ...}}). Used for the watch feed's summary, never for a decision.
     */
    public JsonNode toolArgs() {
        return toolArgs;
    }

    /** Null when the input could be read; else what was wrong. */
    public String parseProblem() {
        return parseProblem;
    }

    public boolean parsed() {
        return parseProblem == null;
    }
}
